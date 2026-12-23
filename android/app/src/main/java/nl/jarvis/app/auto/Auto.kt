package nl.jarvis.app.auto

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PersistableBundle
import nl.jarvis.app.App
import nl.jarvis.app.data.newId
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.ApiError
import nl.jarvis.app.service.Notes
import org.json.JSONObject
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

class Rule(val id: String, val name: String, val trigger: Moment, val action: String, val args: JSONObject, val enabled: Boolean, val nextAt: Long, val lastAt: Long, val state: String)
/** [result] 1 worked, 0 failed, 2 skipped. */
class Entry(val at: Long, val why: String, val result: Int, val text: String, val ms: Long)

private class AutoDb(c: Context) : SQLiteOpenHelper(c, "auto.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) { db.execSQL("CREATE TABLE rules(id TEXT PRIMARY KEY,name TEXT NOT NULL,trig TEXT NOT NULL,action TEXT NOT NULL,args TEXT NOT NULL,enabled INTEGER NOT NULL,next_at INTEGER NOT NULL DEFAULT 0,last_at INTEGER NOT NULL DEFAULT 0,state TEXT NOT NULL DEFAULT '',created_at INTEGER NOT NULL)"); db.execSQL("CREATE TABLE runs(id INTEGER PRIMARY KEY AUTOINCREMENT,rule TEXT NOT NULL,at INTEGER NOT NULL,why TEXT NOT NULL,result INTEGER NOT NULL,text TEXT NOT NULL,ms INTEGER NOT NULL)"); db.execSQL("CREATE INDEX runs_rule ON runs(rule,at)") }
    override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {}
}

/**
 * Automations that run on the phone itself. Between moments nothing runs: one alarm wakes the phone for the first planned time, and
 * jobs of Android report charging and Wi-Fi. What takes longer or needs a connection runs as a job, so Android keeps the phone awake for it.
 */
class Auto(private val app: App) {
    private val db by lazy { AutoDb(app).writableDatabase }; private val sp = app.getSharedPreferences("auto", Context.MODE_PRIVATE); private val busy = ConcurrentHashMap.newKeySet<String>(); private val nl get() = app.nl

    // ---- storage -------------------------------------------------------------------------------------------------------
    private fun query(where: String, vararg a: String): List<Rule> = db.rawQuery("SELECT id,name,trig,action,args,enabled,next_at,last_at,state FROM rules $where ORDER BY created_at", a).use { q -> val l = ArrayList<Rule>(); while (q.moveToNext()) l += Rule(q.getString(0), q.getString(1), Moment.decode(q.getString(2)) ?: continue, q.getString(3), JSONObject(q.getString(4)), q.getInt(5) == 1, q.getLong(6), q.getLong(7), q.getString(8)); l }
    fun list() = query(""); fun get(id: String) = query("WHERE id=?", id).firstOrNull()
    fun log(id: String, n: Int = 30): List<Entry> = db.rawQuery("SELECT at,why,result,text,ms FROM runs WHERE rule=? ORDER BY id DESC LIMIT $n", arrayOf(id)).use { q -> val l = ArrayList<Entry>(); while (q.moveToNext()) l += Entry(q.getLong(0), q.getString(1), q.getInt(2), q.getString(3), q.getLong(4)); l }
    private fun set(id: String, vararg kv: Pair<String, Any>) { val v = ContentValues(); for ((k, x) in kv) if (x is Number) v.put(k, x.toLong()) else v.put(k, x.toString()); db.update("rules", v, "id=?", arrayOf(id)) }
    private fun write(id: String, why: String, result: Int, text: String, ms: Long = 0) { val v = ContentValues(); v.put("rule", id); v.put("at", System.currentTimeMillis()); v.put("why", why); v.put("result", result); v.put("text", text.take(4000)); v.put("ms", ms); db.insert("runs", null, v); db.execSQL("DELETE FROM runs WHERE rule=? AND id NOT IN (SELECT id FROM runs WHERE rule=? ORDER BY id DESC LIMIT 50)", arrayOf(id, id)) }

    fun save(id: String?, name: String, t: Moment, action: String, args: JSONObject): Rule {
        Actions.check(app, action, args); val rid = id ?: newId("auto"); val title = name.trim().take(80).ifEmpty { Actions.get(action)!!.title(nl) }
        synchronized(this) { if (id == null) db.insertOrThrow("rules", null, ContentValues().apply { put("id", rid); put("name", title); put("trig", t.encode()); put("action", action); put("args", args.toString()); put("enabled", 1); put("created_at", System.currentTimeMillis()) }) else set(rid, "name" to title, "trig" to t.encode(), "action" to action, "args" to args.toString(), "next_at" to 0, "state" to "") }
        update(); return get(rid) ?: throw ApiError(404, if (nl) "Deze automatisering bestaat niet meer." else "This automation no longer exists.")
    }
    fun enable(id: String, on: Boolean) { synchronized(this) { set(id, "enabled" to if (on) 1 else 0, "next_at" to 0) }; update() }
    fun remove(id: String) { synchronized(this) { db.delete("rules", "id=?", arrayOf(id)); db.delete("runs", "rule=?", arrayOf(id)) }; update() }
    private fun update() { tick(); check(); arm(); app.changed("auto") }

    // ---- moments ---------------------------------------------------------------------------------------------------------
    /** Starts what is due and sets the alarm for the next moment. Each moment is moved on before it runs, so it never runs twice. */
    fun tick(replan: Boolean = false) {
        val now = System.currentTimeMillis(); val zone = ZoneId.systemDefault(); val run = ArrayList<Rule>(); var first = Long.MAX_VALUE
        synchronized(this) { for (r in query("WHERE enabled=1")) { if (!r.trigger.timed) continue; var at = r.nextAt; if (at == 0L || replan && at > now) at = Schedule.next(r.trigger, now, zone, r.lastAt)!!
            when (Schedule.due(at, now, GRACE)) { Schedule.Due.RUN -> { run += r; at = Schedule.next(r.trigger, now, zone, at)!! }; Schedule.Due.MISSED -> { write(r.id, if (nl) "gepland" else "scheduled", 2, if (nl) "Overgeslagen: de telefoon stond uit of JARVIS mocht niet draaien." else "Skipped: the phone was off or JARVIS was not allowed to run."); at = Schedule.next(r.trigger, now, zone, at)!! }; Schedule.Due.WAIT -> {} }
            if (at != r.nextAt) set(r.id, "next_at" to at); first = minOf(first, at) } }
        val am = app.getSystemService(AlarmManager::class.java)!!; val pi = PendingIntent.getBroadcast(app, 41, Intent(app, AutoReceiver::class.java).setAction(ALARM), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (first == Long.MAX_VALUE) am.cancel(pi) else if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, first, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, first, pi)
        for (r in run) start(r, if (nl) "gepland" else "scheduled")
    }
    val exact get() = Build.VERSION.SDK_INT < 31 || app.getSystemService(AlarmManager::class.java)!!.canScheduleExactAlarms()

    // ---- changes of the phone ------------------------------------------------------------------------------------------------
    @Suppress("DEPRECATION") private fun wifi(): Boolean { val c = app.getSystemService(ConnectivityManager::class.java)!!; return c.allNetworks.any { n -> c.getNetworkCapabilities(n)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true } }
    /** Compares with the last known state and starts what belongs to the change. */
    fun check() {
        val run = ArrayList<Rule>(); synchronized(this) { val l = query("WHERE enabled=1").filter { !it.trigger.timed }; if (l.isEmpty()) { sp.edit().remove("state").apply(); return }
            val b = app.battery(); val now = PhoneState(b.charging, b.level, wifi()); val old = sp.getString("state", null)?.split('|')?.takeIf { it.size == 3 }?.let { PhoneState(it[0] == "true", it[1].toIntOrNull() ?: now.battery, it[2] == "true") }
            if (now == old) return; sp.edit().putString("state", "${now.charging}|${now.battery}|${now.wifi}").commit(); if (old != null) run += l.filter { Schedule.fires(it.trigger, old, now) } }
        for (r in run) start(r, r.trigger.text(nl))
    }
    /** Jobs wait for charging and Wi-Fi without using power. A look every 15 minutes covers the changes Android does not report. */
    fun arm() {
        val s = app.getSystemService(JobScheduler::class.java)!!; val l = query("WHERE enabled=1").map { it.trigger }; val me = ComponentName(app, AutoJob::class.java); val b = app.battery()
        fun plan(id: Int, on: Boolean, f: JobInfo.Builder.() -> Unit) { if (!on) { if (s.getPendingJob(id) != null) s.cancel(id) } else if (s.getPendingJob(id) == null) s.schedule(JobInfo.Builder(id, me).setPersisted(true).apply(f).build()) }
        plan(LOOK, l.any { !it.timed }) { setPeriodic(15 * 60_000L) }; plan(CHARGE, !b.charging && l.any { it == Moment.Charging(true) }) { setRequiresCharging(true); setMinimumLatency(20_000) }
        plan(WIFI, l.any { it == Moment.Wifi(true) } && !wifi()) { setRequiredNetwork(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()); setMinimumLatency(20_000) }
    }
    /** Once per process. While JARVIS runs, changes are seen at once. */
    fun start() {
        val look = { app.io { check(); arm() } }; var last = ""
        app.registerReceiver(object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { val b = app.battery(); val k = "${b.charging}${b.level}"; if (k != last) { last = k; look() } } }, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        try { app.getSystemService(ConnectivityManager::class.java)!!.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), object : ConnectivityManager.NetworkCallback() { override fun onAvailable(n: Network) { look() }; override fun onLost(n: Network) { app.main.postDelayed({ look() }, 1500) } }) } catch (_: RuntimeException) {}
        app.io { tick(); look() }
    }

    // ---- running -------------------------------------------------------------------------------------------------------------
    private fun start(r: Rule, why: String) {
        val a = Actions.get(r.action); if (a == null || a.quick) { run(r.id, why); return }; if (app.visible) { app.io { run(r.id, why) }; return }
        val s = app.getSystemService(JobScheduler::class.java)!!; val id = RUN + (r.id.hashCode() and 0xFFFFF)
        fun job(fast: Boolean) = JobInfo.Builder(id, ComponentName(app, AutoJob::class.java)).setExtras(PersistableBundle().apply { putString("rule", r.id); putString("why", why) }).apply { if (a.network) setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY); if (fast && Build.VERSION.SDK_INT >= 31) setExpedited(true) else if (!a.network) setOverrideDeadline(0) }.build()
        val ok = try { s.schedule(job(true)) == JobScheduler.RESULT_SUCCESS || s.schedule(job(false)) == JobScheduler.RESULT_SUCCESS } catch (e: RuntimeException) { false }; if (!ok) app.io { run(r.id, why) }
    }
    /** Runs now on this background thread and writes the outcome to the log. */
    fun run(id: String, why: String): Boolean {
        val r = get(id) ?: return false; if (!busy.add(id)) return false; val t = System.currentTimeMillis(); app.changed("auto")
        try { set(id, "last_at" to t); val x = Run(app, r, why, r.state); val before = log(id, 1).firstOrNull()?.result
            val (ok, text) = try { true to (Actions.get(r.action) ?: throw ApiError(404, if (nl) "Deze actie bestaat niet meer." else "This action no longer exists.")).run(x) } catch (e: Exception) { false to (e.message ?: e.javaClass.simpleName) }
            write(id, why, if (ok) 1 else 0, text, System.currentTimeMillis() - t); if (x.state != r.state) set(id, "state" to x.state); if (!ok && before != 0 && !app.visible) Notes.show(app, (if (nl) "Automatisering mislukt: " else "Automation failed: ") + r.name, text.take(500), Notes.ALERT, Notes.open(app, "chat"), id.hashCode()); return ok
        } finally { busy.remove(id); app.changed("auto") }
    }
    fun running(id: String) = id in busy
    companion object { const val ALARM = "nl.jarvis.app.AUTO"; const val LOOK = 4001; const val CHARGE = 4002; const val WIFI = 4003; const val RUN = 0x400000; private const val GRACE = 90 * 60_000L }
}

class AutoJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean { val app = application as App; app.io { try { val r = p.extras.getString("rule"); if (r != null) app.auto.run(r, p.extras.getString("why") ?: "") else app.auto.check() } finally { jobFinished(p, false); if (p.jobId < Auto.RUN) app.main.postDelayed({ app.io { app.auto.arm() } }, 1000) } }; return true }
    /** Android ends a job that lost its connection or takes too long; it may start again by itself. */
    override fun onStopJob(p: JobParameters) = false
}
/** Planned moments, starting the phone, an update of the app and a changed clock or time zone. */
class AutoReceiver : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { val app = c.applicationContext as App; val r = goAsync(); app.io { try { app.auto.tick(replan = i.action != Auto.ALARM); if (i.action != Auto.ALARM) { app.auto.check(); app.auto.arm() } } finally { r.finish() } } } }
