package nl.jarvis.app

import nl.jarvis.app.voice.Talk
import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import nl.jarvis.app.ai.Brain
import nl.jarvis.app.ai.Local
import nl.jarvis.app.data.Prefs
import nl.jarvis.app.data.Secrets
import nl.jarvis.app.data.Store
import nl.jarvis.app.device.Browser
import nl.jarvis.app.device.Grants
import nl.jarvis.app.device.Tools
import nl.jarvis.app.logic.BatteryState
import nl.jarvis.app.logic.Link
import nl.jarvis.app.make.Makes
import nl.jarvis.app.net.*
import nl.jarvis.app.auto.Auto
import nl.jarvis.app.server.Coders
import nl.jarvis.app.server.Finder
import nl.jarvis.app.server.Proton
import nl.jarvis.app.server.Watch
import nl.jarvis.app.server.Servers
import nl.jarvis.app.server.Ssh
import nl.jarvis.app.service.CheckJob
import nl.jarvis.app.service.Keep
import nl.jarvis.app.service.Notes
import nl.jarvis.app.service.StepJob
import nl.jarvis.app.skills.Factory
import nl.jarvis.app.skills.Skills
import nl.jarvis.app.ui.MainActivity
import nl.jarvis.app.voice.Voice
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

class App : Application(), Application.ActivityLifecycleCallbacks {
    lateinit var prefs: Prefs; lateinit var secrets: Secrets; lateinit var store: Store; lateinit var pc: Pc; lateinit var sync: Sync; lateinit var tools: Tools; lateinit var local: Local; lateinit var brain: Brain; lateinit var voice: Voice; lateinit var skills: Skills; lateinit var factory: Factory
    @Volatile private var screen: MainActivity? = null
    val main = Handler(Looper.getMainLooper()); val listeners = CopyOnWriteArraySet<(String) -> Unit>(); val reasons: MutableSet<String> = ConcurrentHashMap.newKeySet(); private val pool = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    val finder by lazy { Finder(this) }; val watch by lazy { Watch(this) }; val proton by lazy { Proton(this) }; val browser by lazy { Browser(this) }; val coders by lazy { Coders(this) }
    val servers by lazy { Servers(this) }; val auto by lazy { Auto(this) }
    @Volatile var visible = false; private set
    val nl get() = prefs.lang == "nl"; val phoneLang: String get() = java.util.Locale.getDefault().language

    override fun onCreate() {
        super.onCreate(); if (android.os.Process.isIsolated()) return // the sandbox for skills has no access to anything
        prefs = Prefs(this); secrets = Secrets(this); store = Store(this); pc = Pc(this); sync = Sync(this); tools = Tools(this); local = Local(this); brain = Brain(this); voice = Voice(this); skills = Skills(this); factory = Factory(this)
        Ssh.onTunnels = { n -> keepAlive("tunnel", n > 0); changed("tunnels") }
        auto.start(); watchNet(); Notes.channels(this); registerActivityLifecycleCallbacks(this)
        registerReceiver(object : BroadcastReceiver() { private var last = 0L; override fun onReceive(c: Context, i: Intent) { changed("battery"); if (local.running.isNotEmpty() && local.limits().threads == 0) io { local.stop() }; if (System.currentTimeMillis() - last > 60_000) { last = System.currentTimeMillis(); pc.sendInfo() } } }, IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply { addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) })
    }
    fun io(f: () -> Unit) { pool.execute { try { f() } catch (e: Exception) { android.util.Log.w("JARVIS", "achtergrondtaak: ${e.javaClass.simpleName}") } } }
    /** Is there really internet, not just a wifi network without it? */
    fun internet(): Boolean = try { val c = getSystemService(android.net.ConnectivityManager::class.java)!!; c.getNetworkCapabilities(c.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true } catch (e: Exception) { true }
    /** Wifi or mobile data, and whether it really has internet. */
    fun link(): Link = try { val c = getSystemService(android.net.ConnectivityManager::class.java)!!; val n = c.getNetworkCapabilities(c.activeNetwork); if (n == null) Link(false, false, false) else { val cell = n.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR); Link(!cell || n.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI), cell, n.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED), n.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) } } catch (e: Exception) { Link(true, false, true) }
    /** Follows the connection, so the right AI is ready the moment wifi comes or goes. */
    private fun watchNet() { var was = link(); val look = Runnable { val now = link(); if (now != was) { was = now; brain.rested(); changed("net"); if (visible) brain.warm() } }
        try { getSystemService(android.net.ConnectivityManager::class.java)!!.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() { private fun soon() { main.removeCallbacks(look); main.postDelayed(look, 700) }; override fun onAvailable(n: android.net.Network) = soon(); override fun onLost(n: android.net.Network) = soon(); override fun onCapabilitiesChanged(n: android.net.Network, c: android.net.NetworkCapabilities) = soon() }) } catch (_: RuntimeException) {} }
    /** The user wants everything to stay on this phone. */
    val offline get() = prefs.route == "phone"
    fun changed(what: String) { if (Looper.myLooper() == Looper.getMainLooper()) listeners.forEach { it(what) } else main.post { listeners.forEach { it(what) } } }
    fun toast(t: String) { main.post { Toast.makeText(this, t, Toast.LENGTH_LONG).show() } }
    fun battery(): BatteryState { val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)); val lv = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1; val sc = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100; val pm = getSystemService(PowerManager::class.java)!!; return BatteryState(if (lv < 0 || sc <= 0) 100 else lv * 100 / sc, (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0, pm.isPowerSaveMode, if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else 0) }

    /** Starts, updates or stops the visible background service. */
    fun keepAlive(why: String, on: Boolean) { if (on) reasons.add(why) else reasons.remove(why); val i = Intent(this, Keep::class.java); main.post { try { if (reasons.isNotEmpty()) startForegroundService(i) else if (Keep.up) stopService(i) } catch (e: Exception) { android.util.Log.w("JARVIS", "achtergronddienst mag nu niet starten") } } }
    fun applyBackground() { keepAlive("link", prefs.notify == "direct" && prefs.paired); if (prefs.wake && prefs.wakeConsent && voice.granted) keepAlive("wake", true) else if ("wake" in reasons) keepAlive("wake", false); keepAlive("bubble", prefs.bubble && android.provider.Settings.canDrawOverlays(this)); CheckJob.plan(this) }

    fun event(name: String, d: JSONObject) { when (name) { "notification" -> { prefs.lastNote = maxOf(prefs.lastNote, d.optLong("ts")); note(d) }; "approval.request" -> if (!visible) Notes.approval(this, d); "approval.done" -> Notes.cancel(this, d.s("id").hashCode()); "voice.stop" -> main.post { voice.stop() }; "chat.message", "settings.changed" -> io { sync.run() }; "status" -> {} }; changed("event:$name") }
    fun note(d: JSONObject) { if (prefs.notify != "uit") Notes.show(this, d.s("title"), d.s("body"), if (d.s("level") in setOf("error", "warn")) Notes.ALERT else Notes.INFO, id = d.s("id").hashCode()) }

    /** Everything off: listening, the floating logo, the model and the screens. Opening the app starts it again. */
    fun quit() {
        toast(if (nl) "JARVIS is gestopt. Open de app om hem weer te starten." else "JARVIS stopped. Open the app to start it again.")
        voice.stop(); io { local.stop() }; reasons.clear(); stopService(Intent(this, Keep::class.java))
        getSystemService(android.app.ActivityManager::class.java)!!.appTasks.forEach { it.finishAndRemoveTask() }
        main.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 1500)
    }

    override fun onActivityStarted(a: Activity) { visible = true; changed("visible"); screen = a as? MainActivity; io { tools.steps.note() }; StepJob.plan(this); io { Makes.of(this).resume() }; voice.prepare(); main.postDelayed({ if (visible) io { voice.ears.auto() } }, 4000); main.postDelayed({ if (visible) io { local.tune() } }, 25_000); if (prefs.paired) { pc.connect(); io { pc.probe() } }; applyBackground() }
    override fun onActivityStopped(a: Activity) { visible = false; changed("visible"); if (prefs.notify != "direct") main.postDelayed({ if (!visible && "link" !in reasons && voice.state == Talk.IDLE) pc.disconnect() }, 60_000) }
    override fun onActivityCreated(a: Activity, b: Bundle?) {}; override fun onActivityResumed(a: Activity) {}; override fun onActivityPaused(a: Activity) {}; override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}; override fun onActivityDestroyed(a: Activity) { if (screen === a) screen = null }
    /** Shows Android's own question and waits for the answer; only works while JARVIS is on screen. Call from a background thread. */
    fun askPermission(p: String): Boolean { if (checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED) return true; return wait { s, done -> s.ask(p) { done(it) } } ?: false }
    val grants by lazy { Grants(this) }
    /** The floating JARVIS is on the screen and can show a question. */
    @Volatile var floating = false; get() = field && !prefs.lock
    fun askFolder(): android.net.Uri? = wait { s, done -> s.folder { done(it) } }
    private fun <T : Any> wait(f: (MainActivity, (T) -> Unit) -> Unit): T? { val s = screen; if (!visible || s == null || Looper.myLooper() == Looper.getMainLooper()) return null; val l = java.util.concurrent.CountDownLatch(1); var r: T? = null; main.post { f(s) { r = it; l.countDown() } }; l.await(90, java.util.concurrent.TimeUnit.SECONDS); return r }
}
