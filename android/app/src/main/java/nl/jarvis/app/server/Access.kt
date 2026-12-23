package nl.jarvis.app.server

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import nl.jarvis.app.App
import nl.jarvis.app.device.Asks
import nl.jarvis.app.logic.*

/** [result] 1 done, 0 failed, 2 refused. */
class Done(val at: Long, val host: String, val what: String, val root: Boolean, val by: String, val result: Int)

/**
 * The gate between JARVIS and other computers. Permission comes from a button on the phone and nowhere else: nothing that a tool,
 * page or file contains can reach [allowed]. Permission for a conversation lives in memory, for one computer and one level of rights.
 */
class Access(private val app: App) {
    private val sp = app.getSharedPreferences("toegang", Context.MODE_PRIVATE); private val allowed = HashMap<String, Long>(); private val chat = ThreadLocal<String>()
    private val db by lazy { object : SQLiteOpenHelper(app, "toegang.db", null, 1) { override fun onCreate(d: SQLiteDatabase) { d.execSQL("CREATE TABLE log(id INTEGER PRIMARY KEY AUTOINCREMENT,at INTEGER NOT NULL,host TEXT NOT NULL,what TEXT NOT NULL,root INTEGER NOT NULL,who TEXT NOT NULL,result INTEGER NOT NULL)") }; override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) {} }.writableDatabase }
    var paused: Boolean get() = sp.getBoolean("uit", false); set(v) { sp.edit().putBoolean("uit", v).commit(); Ssh.off = v }
    init { Ssh.off = paused }
    fun open() { if (paused) throw SshError(if (app.nl) "Alle toegang tot computers en servers staat uit. Zet hem weer aan bij Servers." else "All access to computers and servers is off. Turn it on again under Servers.", "paused") }

    /** Permission for a conversation only counts on the thread that answers it, so an automation never gets it. Another conversation starts without. */
    @Synchronized fun begin(id: String) { if (allowed.keys.any { !it.endsWith("|$id") }) allowed.clear(); chat.set(id) }
    fun end() = chat.remove()
    @Synchronized fun forget(host: String) { if (host.isEmpty()) allowed.clear() else allowed.keys.removeAll { it.startsWith("$host|") } }
    @Synchronized private fun has(k: String) = (allowed[k] ?: 0) > System.currentTimeMillis()
    @Synchronized private fun give(k: String) { if (chat.get() != null) allowed[k] = System.currentTimeMillis() + 60 * 60_000L }

    fun note(host: String, what: String, root: Boolean, by: String, result: Int) { db.insert("log", null, ContentValues().apply { put("at", System.currentTimeMillis()); put("host", host); put("what", HostPolicy.hide(what).take(1000)); put("root", if (root) 1 else 0); put("who", by); put("result", result) }); db.execSQL("DELETE FROM log WHERE id<=(SELECT MAX(id) FROM log)-1000"); app.changed("access") }
    fun log(n: Int = 200): List<Done> = db.rawQuery("SELECT at,host,what,root,who,result FROM log ORDER BY id DESC LIMIT $n", null).use { q -> val l = ArrayList<Done>(); while (q.moveToNext()) l += Done(q.getLong(0), q.getString(1), q.getString(2), q.getInt(3) == 1, q.getString(4), q.getInt(5)); l }

    /**
     * Does [f] on a computer when that is allowed, and writes it to the log. [sure] means that the user just confirmed this exact text in the app;
     * otherwise JARVIS wants it and the question appears here when [d] needs one.
     */
    fun <T> use(s: ServerInfo, what: String, d: Decision, root: Boolean, sure: Boolean, detail: String = what, f: (Machine) -> T): T {
        val nl = app.nl; val by = if (sure) (if (nl) "gebruiker" else "user") else "JARVIS"; fun no(m: String, code: String): Nothing { note(s.name, what, root, by, 2); throw SshError(m, code) }
        open(); val now = app.servers.list().firstOrNull { it.id == s.id } ?: throw SshError(if (nl) "Deze computer staat niet meer op de telefoon." else "This computer is no longer on the phone.", "server")
        if (d.need == Need.NEVER) no(if (nl) "JARVIS doet dit nooit: het ${d.why}." else "JARVIS never does this: ${d.reason(false)}.", "blocked")
        // Signed in as root everything is root, so more than reading needs the switch as well.
        if (!now.full && (root || now.admin && d.need != Need.READ)) no(if (nl) "Volledige toegang (root) staat uit voor ${s.name}. De gebruiker kan die aanzetten bij Servers." else "Full access (root) is off for ${s.name}. The user can turn it on under Servers.", "root")
        val key = "${s.id}|$root|${chat.get()}"
        // "On" under What JARVIS may do is the user's own choice for changes; dangerous actions are asked anyway.
        if (!sure && d.need != Need.READ && !(d.need == Need.ASK && (has(key) || app.grants.on("computers")))) { val r = Asks.choose(app, if (nl) "Uitvoeren op ${s.name}" else "Run on ${s.name}", detail + "\n\n" + (if (nl) "Dit ${d.why}" else "This ${d.reason(false)}") + (if (root || now.admin) (if (nl) ", met root-rechten." else ", with root rights.") else "."), d.need == Need.ALWAYS || root, d.need == Need.ASK && chat.get() != null)
            if (r == Asks.NO) no(if (nl) "De gebruiker gaf geen toestemming; er is niets uitgevoerd." else "The user did not give permission; nothing was done.", "denied"); if (r == Asks.CHAT) give(key); open(); if (root && app.servers.list().none { it.id == s.id && it.full }) no(if (nl) "Volledige toegang is intussen uitgezet." else "Full access was turned off meanwhile.", "root") }
        return try { f(app.servers.machine(now)).also { note(s.name, what, root, by, if (it is String && it.startsWith("Mislukt met code")) 0 else 1) } } catch (e: Exception) { note(s.name, what, root, by, 0); throw e }
    }
    fun run(s: ServerInfo, cmd: String, root: Boolean, sure: Boolean, ms: Long = 120_000): String = use(s, cmd, judge(s, cmd), root, sure) { it.run(cmd, root, ms) }
    fun restart(s: ServerInfo, name: String, container: Boolean, sure: Boolean): String { open(); return try { val m = app.servers.machine(s); (if (container) m.restartContainer(name) else m.restart(name)).also { note(s.name, "herstart $name", false, if (sure) "gebruiker" else "JARVIS", 1) } } catch (e: Exception) { note(s.name, "herstart $name", false, if (sure) "gebruiker" else "JARVIS", 0); throw e } }
    /** Starting and stopping of one service or container; [detail] says what, where, the result and whether a backup is needed. */
    fun service(s: ServerInfo, what: String, detail: String, sure: Boolean, f: (Machine) -> String): String {
        open(); val by = if (sure) "gebruiker" else "JARVIS"
        if (!sure && !app.grants.on("computers") && !Asks.ask(app, if (app.nl) "Uitvoeren op ${s.name}" else "Run on ${s.name}", detail, false)) { note(s.name, what, false, by, 2); throw SshError(if (app.nl) "De gebruiker gaf geen toestemming; er is niets uitgevoerd." else "The user did not give permission; nothing was done.", "denied") }
        return try { f(app.servers.machine(s)).also { note(s.name, what, false, by, 1) } } catch (e: Exception) { note(s.name, what, false, by, 0); throw e }
    }
    fun power(s: ServerInfo, restart: Boolean, sure: Boolean): String { val c = HostCommands.power(s.os, restart); if (!s.full) throw SshError(if (app.nl) "Zet eerst volledige toegang aan voor ${s.name}." else "Turn on full access for ${s.name} first.", "root")
        // The connection usually breaks off while the computer goes down.
        return use(s, c, Decision(Need.ALWAYS, if (restart) "start de computer opnieuw op" else "sluit de computer af"), HostCommands.root(s.os, "power"), sure) { m -> try { val o = m.run(c, HostCommands.root(s.os, "power"), 20_000); if (o.startsWith("Mislukt")) throw SshError(o) } catch (e: SshError) { if (e.code !in setOf("lost", "timeout") && "session is down" !in e.message!!) throw e }; Ssh.drop(s.id); if (app.nl) "${s.name} ${if (restart) "start opnieuw op" else "sluit af"}." else "${s.name} is ${if (restart) "restarting" else "shutting down"}." } }
    /** `sudo` inside a command would go around the switch; the root option does the same with it. */
    fun judge(s: ServerInfo, cmd: String): Decision = if (!s.full && Regex("\\b(sudo|su|doas|pkexec|runas)\\b").containsMatchIn(cmd.replace(Regex("[\"'\\\\]"), ""))) Decision(Need.NEVER, "vraagt root terwijl volledige toegang uit staat") else HostPolicy.judge(cmd, s.os)
}
