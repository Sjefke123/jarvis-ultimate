package nl.jarvis.app.service

import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.service.quicksettings.TileService
import nl.jarvis.app.App
import nl.jarvis.app.net.*
import nl.jarvis.app.ui.MainActivity
import nl.jarvis.app.voice.Talk
import nl.jarvis.app.voice.Wake
import org.json.JSONArray

/** Visible background work: live connection, model download and the wake word. Stops as soon as no reason is left. */
class Keep : Service() {
    private var wake: Wake? = null; private var bubble: Bubble? = null; private val app get() = application as App; private val watch: (String) -> Unit = { if (it == "voice") talk() else if (it == "wake") { note(); revive() } else if (it == "pc" || it == "models" || it == "make") note() }
    companion object { @Volatile var up = false; private set }
    override fun onBind(i: Intent?): IBinder? = null
    private val power = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { wake?.power(when (i.action) { Intent.ACTION_SCREEN_ON -> true; Intent.ACTION_SCREEN_OFF -> false; else -> null }) } }; private var types = -1
    override fun onCreate() { super.onCreate(); app.listeners.add(watch); registerReceiver(power, android.content.IntentFilter().apply { for (a in listOf(Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF, Intent.ACTION_POWER_CONNECTED, Intent.ACTION_POWER_DISCONNECTED, android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)) addAction(a) }) }
    /** Android restarted JARVIS by itself; the microphone is only allowed again after a tap. */
    private var lost = false
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i == null && app.reasons.isEmpty()) { val p = app.prefs; if (p.wake && p.wakeConsent && app.voice.granted) { app.reasons.add("wake"); if (Build.VERSION.SDK_INT >= 30 && !app.visible) { lost = true; Notes.show(app, "JARVIS", if (app.nl) "Tik hier, dan luister ik weer naar je." else "Tap here and I will listen to you again.", tap = Notes.open(app, "chat")) } }; if (p.bubble && android.provider.Settings.canDrawOverlays(this)) app.reasons.add("bubble"); if (p.notify == "direct" && p.paired) app.reasons.add("link") } else if (app.visible) lost = false
        if (i?.action == "bubble-off") { app.prefs.bubble = false; app.reasons.remove("bubble") }
        if (i?.action == "wake-off") { app.prefs.wake = false; app.reasons.remove("wake") }
        if (!note()) { quit(); return START_NOT_STICKY }; if ("wake" in app.reasons) { if (wake?.alive == false) { wake?.stop(); wake = null }; if (wake == null) wake = Wake(app, ::heard).also { it.start(); app.voice.ready() } } else { wake?.stop(); wake = null }; if ("bubble" in app.reasons) { if (bubble == null) bubble = Bubble(app).also { it.start() } } else { bubble?.stop(); bubble = null }; if ("link" in app.reasons) app.pc.connect(); return START_STICKY
    }
    /** Android ends the app when a service that was started this way stops without ever having shown itself. */
    private fun quit() { if (!up) try { startForeground(1, Notes.builder(app, Notes.LINK).setContentTitle("JARVIS").build()) } catch (_: Exception) {}; @Suppress("DEPRECATION") stopForeground(true); stopSelf() }
    private fun note(): Boolean {
        if (i18nReasons().isEmpty()) return false; val n = app.nl; val w = "wake" in app.reasons
        val b = Notes.builder(app, Notes.LINK).setOngoing(true).setAutoCancel(false).setContentTitle(if (w) (if (lost) (if (n) "Tik hier, dan luister ik weer" else "Tap here and I will listen again") else if (wake?.error?.isNotEmpty() == true) (if (wake?.busy == true) (if (n) "Hey JARVIS wacht op de microfoon" else "Hey JARVIS is waiting for the microphone") else if (n) "Hey JARVIS is gestopt" else "Hey JARVIS stopped") else if (app.voice.state != Talk.IDLE) (if (n) "JARVIS is in gesprek" else "JARVIS is talking") else if (wake?.resting == true) (if (n) "JARVIS rust om batterij te sparen" else "JARVIS is resting to save battery") else if (n) "JARVIS luistert naar “Jarvis”" else "JARVIS is listening for “Jarvis”") else "JARVIS").setContentText(i18nReasons().joinToString(" · ")).setContentIntent(Notes.open(app, "chat"))
        if (w) b.addAction(android.app.Notification.Action.Builder(null, if (n) "Microfoon uit" else "Microphone off", android.app.PendingIntent.getService(this, 7, Intent(this, Keep::class.java).setAction("wake-off"), android.app.PendingIntent.FLAG_IMMUTABLE)).build())
        if ("bubble" in app.reasons) b.addAction(android.app.Notification.Action.Builder(null, if (n) "Logo verbergen" else "Hide logo", android.app.PendingIntent.getService(this, 8, Intent(this, Keep::class.java).setAction("bubble-off"), android.app.PendingIntent.FLAG_IMMUTABLE)).build())
        // After a restart Android refuses the microphone until JARVIS has been opened; the rest then works without it.
        return up(b, w || "talk" in app.reasons || "bubble" in app.reasons && app.voice.granted) || up(b, false)
    }
    private fun up(b: android.app.Notification.Builder, mic: Boolean): Boolean {
        return try { if (Build.VERSION.SDK_INT >= 29) { var t = 0; if (mic && Build.VERSION.SDK_INT >= 30) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE; if (app.reasons.any { it == "model" || it == "ears" || it == "make" || it == "skill" }) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC; if ("link" in app.reasons || t == 0) t = t or (if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC); if (up && t == types) getSystemService(android.app.NotificationManager::class.java)!!.notify(1, b.build()) else { startForeground(1, b.build(), t); types = t } } else startForeground(1, b.build()); up = true; true } catch (e: Exception) { false }
    }
    private fun i18nReasons() = app.reasons.map { when (it) { "link" -> if (app.pc.live) (if (app.nl) "Verbonden met ${app.pc.host}" else "Connected to ${app.pc.host}") else if (app.nl) "Zoekt ${app.pc.host}" else "Looking for ${app.pc.host}"; "model" -> app.local.downloads.values.firstOrNull { d -> d.error.isEmpty() }?.let { d -> (if (app.nl) "Model downloaden " else "Downloading model ") + (if (d.total > 0) "${d.done * 100 / d.total}%" else "") } ?: "Model"; "ears" -> (if (app.nl) "Betere spraakherkenning ophalen " else "Fetching better speech recognition ") + (app.voice.ears.load?.let { d -> "${d.done * 100 / d.total}%" } ?: ""); "make" -> nl.jarvis.app.make.Makes.of(app).status(); "skill" -> if (app.nl) "Skill bouwen en testen" else "Building and testing a skill"; "code" -> if (app.nl) "Volgt een opdracht op je computer" else "Following a task on your computer"; "tunnel" -> if (app.nl) "Beveiligde verbinding met je server" else "Secure connection to your server"; "talk" -> if (app.nl) "In gesprek met jou" else "Talking with you"; "bubble" -> if (app.nl) "Zweeft op je scherm" else "Floating on your screen"; else -> wake?.error?.ifEmpty { null } ?: if (app.nl) "Alleen op deze telefoon, er wordt niets bewaard" else "Only on this phone, nothing is stored" } }
    /** Listening for the name stopped by a failure: start it again, a few times at most. */
    private var fails = 0; private fun revive() { if (wake?.alive == false && "wake" in app.reasons && fails++ < 5) app.main.postDelayed({ if (up && wake?.alive == false && "wake" in app.reasons) wake = Wake(app, ::heard).also { it.start() } }, 5000L * fails) }
    /** Works without anything on the screen: JARVIS answers from the background. */
    private fun heard(r: android.media.AudioRecord, said: List<ShortArray>) { app.main.post { app.voice.called(r, said); app.main.postDelayed({ if (app.voice.state == Talk.IDLE) wake?.paused = false }, 1500) } }
    private fun talk() { val w = wake ?: return; if (app.voice.state == Talk.IDLE) app.main.postDelayed({ if (app.voice.state == Talk.IDLE) w.paused = false }, 600) else w.paused = true; note() }
    override fun onTimeout(startId: Int, type: Int) { app.reasons.removeAll(setOf("model", "ears", "make", "skill")); if (!note()) stopSelf() }
    override fun onDestroy() { up = false; try { unregisterReceiver(power) } catch (_: Exception) {}; app.listeners.remove(watch); wake?.stop(); wake = null; bubble?.stop(); bubble = null; super.onDestroy() }
}

/** Battery-friendly check every 15 minutes: new notifications, permission requests and synchronising. */
class CheckJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean { val app = application as App; app.io { check(app); jobFinished(p, false) }; return true }
    override fun onStopJob(p: JobParameters) = false
    companion object {
        fun plan(app: App) { val s = app.getSystemService(JobScheduler::class.java)!!; if (app.prefs.notify == "zuinig" && app.prefs.paired) { if (s.getPendingJob(1) == null) s.schedule(JobInfo.Builder(1, ComponentName(app, CheckJob::class.java)).setPeriodic(15 * 60_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()) } else s.cancel(1) }
        fun check(app: App) { if (!app.pc.probe()) return; try {
            val last = app.prefs.lastNote; val l = (app.pc.get("/api/notifications") as JSONArray).list().filter { it.optLong("ts") > last }; if (last > 0) for (n in l.filter { !it.optBoolean("read") && it.optInt("read") != 1 }.take(5)) app.note(n); l.maxOfOrNull { it.optLong("ts") }?.let { app.prefs.lastNote = it }; if (last == 0L && l.isEmpty()) app.prefs.lastNote = System.currentTimeMillis()
            for (a in app.pc.getObj("/api/approvals").optJSONArray("pending")?.list().orEmpty()) Notes.approval(app, a); app.sync.run() } catch (_: Exception) {} }
    }
}
/** Looks at the step counter a few times a day, so that JARVIS knows where a day began. Only after the user allowed it. */
class StepJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean { val app = application as App; app.io { app.tools.steps.note(); jobFinished(p, false) }; return true }
    override fun onStopJob(p: JobParameters) = false
    companion object { fun plan(app: App) { val s = app.getSystemService(JobScheduler::class.java)!!; if (Build.VERSION.SDK_INT >= 29 && app.checkSelfPermission(nl.jarvis.app.device.Steps.MOVE) == 0) { if (s.getPendingJob(9) == null) s.schedule(JobInfo.Builder(9, ComponentName(app, StepJob::class.java)).setPeriodic(2 * 3600_000L).setPersisted(true).build()) } else s.cancel(9) } }
}
class Boot : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { val app = c.applicationContext as App; CheckJob.plan(app); if (app.prefs.notify == "direct" && app.prefs.paired) app.keepAlive("link", true); if (app.prefs.bubble) app.applyBackground(); if (app.prefs.wake) Notes.show(app, "Hey JARVIS", if (app.nl) "Na opnieuw opstarten mag de microfoon pas aan als je JARVIS opent. Tik hier." else "After a restart the microphone may only turn on when you open JARVIS. Tap here.", tap = Notes.open(app, "chat")) } }
class Tile : TileService() { override fun onClick() { val i = Intent(this, MainActivity::class.java).putExtra("screen", "voice").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 3, i, android.app.PendingIntent.FLAG_IMMUTABLE)) else @Suppress("DEPRECATION") startActivityAndCollapse(i) } }
