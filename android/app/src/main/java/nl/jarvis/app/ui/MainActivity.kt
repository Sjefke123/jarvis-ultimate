package nl.jarvis.app.ui

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Insets
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import nl.jarvis.app.voice.Ears
import nl.jarvis.app.App
import nl.jarvis.app.R
import nl.jarvis.app.logic.Pairing
import nl.jarvis.app.net.s
import nl.jarvis.app.net.ApiError
import nl.jarvis.app.voice.Talk

/** One page of the app. Views are built when the page opens; [event] keeps it current. */
abstract class Screen(val m: MainActivity) {
    val ui = m.ui; val app = m.app; val nl get() = app.nl; abstract val title: String; open val tab: Int = -1; open val bar = true; lateinit var view: View
    abstract fun build(): View
    open fun event(what: String) {}; open fun shown() {}; open fun hidden() {}; /** True when the page itself went back. */ open fun back(): Boolean = false; open fun actions(): List<View> = emptyList()
    fun t(a: String, b: String) = if (nl) a else b
    /** Background work with the outcome on the main thread, only while this page is still open. */
    fun <T> load(work: () -> T, fail: (String) -> Unit = { app.toast(it) }, ok: (T) -> Unit) { app.io { try { val r = work(); app.main.post { if (m.isOpen(this)) ok(r) } } catch (e: Exception) { app.main.post { if (m.isOpen(this)) fail(e.message ?: "Mislukt") } } } }
}

class MainActivity : Activity() {
    val app get() = application as App; lateinit var ui: Ui; private lateinit var body: FrameLayout; private lateinit var nav: LinearLayout; private lateinit var head: LinearLayout; private lateinit var root: FrameLayout; private var cover: View? = null; private val stack = ArrayList<Screen>(); private var chat: ChatScreen? = null; private var left = 0L; private var unlocking = false; private var perm: ((Boolean) -> Unit)? = null; private var pick: ((Uri) -> Unit)? = null; private var voiceView: VoiceView? = null
    private val listen: (String) -> Unit = { w -> if (w == "browser.open" && app.visible && stack.isNotEmpty() && stack.last() !is BrowserScreen) open(BrowserScreen(this)); if (w == "browser.close" && stack.lastOrNull() is BrowserScreen) back(); stack.lastOrNull()?.event(w); chat?.takeIf { it !== stack.lastOrNull() }?.event(w); if (w == "voice" || w == "level") voice(w); if (w == "ears-ask") askEars(); if (w == "lang" && stack.isNotEmpty()) { refresh(); if (app.voice.state != Talk.IDLE) chat?.attachVoice() }; if (w == "look" && app.visible && stack.lastOrNull() !is LookScreen) open(LookScreen(this)); if (w == "proton.wish" && app.visible && stack.lastOrNull() !is ProtonScreen) open(ProtonScreen(this)); if (w == "called" && app.visible) chat?.attachVoice(); if (w == "ask" && cover == null && app.visible) nl.jarvis.app.device.Asks.show(this); if (w == "event:approval.request") Sheets.approvals(this); if (w == "skill.ready") app.factory.jobs.lastOrNull { it.state == "klaar" }?.let { SkillSheets.review(this, it) }; if (w == "signedout") app.toast(if (app.nl) "Deze telefoon is afgemeld op de computer. Koppel opnieuw." else "This phone was signed out on the computer. Pair again.") }

    override fun onCreate(b: Bundle?) {
        super.onCreate(null); ui = Ui(this); window.statusBarColor = 0; window.navigationBarColor = 0; if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(8), ui.dp(4), ui.dp(4), ui.dp(4)) }; body = FrameLayout(this); nav = LinearLayout(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(head, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(56))); addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)); addView(View(this@MainActivity).apply { setBackgroundColor(C.LINE) }, LinearLayout.LayoutParams(MATCH_PARENT, 1)); addView(nav, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(62))) }
        root = FrameLayout(this).apply { setBackgroundColor(C.BG); addView(col, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }; @Suppress("DEPRECATION") run { root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
        root.setOnApplyWindowInsetsListener { _, i -> if (Build.VERSION.SDK_INT >= 30) { val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); val k = i.getInsets(WindowInsets.Type.ime()); val z = Insets.max(s, k); col.setPadding(z.left, z.top, z.right, z.bottom); nav.visibility = if (k.bottom > 0) View.GONE else tabsVisible() } else @Suppress("DEPRECATION") { col.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); nav.visibility = if (i.systemWindowInsetBottom > ui.dp(150)) View.GONE else tabsVisible() }; i }
        setContentView(root); app.listeners.add(listen); if (!app.prefs.welcomed && intent.data == null) open(Welcome(this)) else tab(0); handle(intent)
        app.main.postDelayed({ val p = app.prefs; if (!isDestroyed && app.visible && cover == null && p.welcomed && nl.jarvis.app.voice.Wake.available) { if (!p.wake && p.wakeOffered < 2) offerWake {} else if (p.wake && !p.stayAsked) stay() } }, 1500)
    }
    override fun onDestroy() { app.listeners.remove(listen); app.browser.release(this); super.onDestroy() }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); handle(i) }
    private fun handle(i: Intent) {
        val s = i.getStringExtra("screen"); i.removeExtra("screen"); i.data?.takeIf { it.scheme == "jarvis" && it.host == "oauth" }?.let { u -> i.data = null; if (stack.isEmpty()) tab(0); app.toast(if (app.nl) "Koppelen…" else "Connecting…"); app.io { try { app.toast(app.tools.plugins.signedIn(u)) } catch (e: ApiError) { app.toast(e.message!!) } } }; i.data?.let { u -> i.data = null; val p = Pairing.parse(u.toString()); if (p == null) app.toast(if (app.nl) "Deze koppelcode is ongeldig." else "This pairing code is not valid.") else { if (stack.isEmpty()) tab(0); open(PairScreen(this, p)) } }
        when { i.action == "nl.jarvis.app.TALK" || i.action == Intent.ACTION_ASSIST || s == "voice" -> { tab(0); if (app.voice.state == Talk.IDLE && s != "voice" || i.action == Intent.ACTION_ASSIST) talk() }; i.action == "nl.jarvis.app.NEW" -> { tab(0); chat?.fresh() }; i.action == "nl.jarvis.app.SERVERS" || s == "servers" -> tab(2); i.action == Intent.ACTION_SEND -> { tab(0); chat?.prefill(i.getStringExtra(Intent.EXTRA_TEXT) ?: "") }; s == "notes" -> { tab(3); open(NotesScreen(this)) }; s == "approvals" -> { if (stack.isEmpty()) tab(0); Sheets.approvals(this) }; s == "chat" -> tab(0); s == "make" -> { tab(3); open(MakeScreen(this)) }; s == "skills" -> { tab(3); open(SkillsScreen(this)) }; s == "code" -> { tab(3); open(AgentsScreen(this)) }; s == "browser" -> { if (stack.isEmpty()) tab(0); if (stack.last() !is BrowserScreen) open(BrowserScreen(this)) }; s == "look" -> { tab(3); open(LookScreen(this)) }; s == "proton" -> { tab(3); open(ProtonScreen(this)) }; s == "apps" -> { tab(3); open(AppsScreen(this)) } }
        i.action = Intent.ACTION_MAIN
    }

    // ---- navigation --------------------------------------------------------------------------------------------------
    fun isOpen(s: Screen) = !isDestroyed && (stack.contains(s) || s === chat)
    private fun tabsVisible() = if (stack.lastOrNull()?.bar == false) View.GONE else View.VISIBLE
    fun tab(i: Int) { stack.lastOrNull()?.hidden(); stack.clear(); show(when (i) { 0 -> chat ?: ChatScreen(this).also { chat = it }; 1 -> SkillsScreen(this); 2 -> ServersScreen(this); else -> MoreScreen(this) }) }
    fun open(s: Screen) { stack.lastOrNull()?.hidden(); show(s) }
    fun back() { if (stack.lastOrNull()?.back() == true) return; if (stack.size > 1) { stack.removeAt(stack.size - 1).hidden(); val s = stack.removeAt(stack.size - 1); show(s) } else if (stack.lastOrNull() !is ChatScreen) tab(0) else moveTaskToBack(true) }
    /** Rebuilds the open page, for example after changing the language. */
    fun refresh() { chat?.let { if (it !== stack.lastOrNull()) chat = null }; val s = stack.removeAt(stack.size - 1); show(s, true) }
    private fun show(s: Screen, again: Boolean = false) {
        stack.add(s); if (s !== chat || again || !s.hasView()) s.view = s.build(); body.removeAllViews(); (s.view.parent as? FrameLayout)?.removeAllViews(); body.addView(s.view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); s.view.appear()
        head.removeAllViews(); head.visibility = if (s.bar) View.VISIBLE else View.GONE; if (stack.size > 1) head.addView(ui.iconButton(R.drawable.ic_back, if (app.nl) "Terug" else "Back") { back() }); if (s is ChatScreen) head.addView(s.header(), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) else head.addView(ui.text(s.title, 20, C.TEXT, true, 1).apply { setPadding(ui.dp(if (stack.size > 1) 4 else 10), 0, 0, 0) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); s.actions().forEach { head.addView(it) }
        tabs(); nav.visibility = tabsVisible(); s.shown(); getSystemService(android.view.inputmethod.InputMethodManager::class.java)!!.hideSoftInputFromWindow(root.windowToken, 0)
    }
    private fun Screen.hasView() = try { view; true } catch (e: UninitializedPropertyAccessException) { false }
    private fun tabs() {
        nav.removeAllViews(); val sel = when (val f = stack.first()) { is ChatScreen -> 0; is SkillsScreen -> 1; is ControlScreen, is ServersScreen -> 2; else -> if (f is Welcome) -1 else 3 }
        listOf(Triple(R.drawable.ic_chat, "Gesprek", "Chat"), Triple(R.drawable.ic_puzzle, "Skills", "Skills"), Triple(R.drawable.ic_server, "Servers", "Servers"), Triple(R.drawable.ic_menu, "Meer", "More")).forEachIndexed { i, (ic, n, e) -> val on = i == sel; val c = if (on) C.BRIGHT else C.MUTED
            nav.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x2234D399), null, null); addView(ui.icon(ic, c, 22), LinearLayout.LayoutParams(ui.dp(22), ui.dp(22))); addView(ui.text(if (app.nl) n else e, 12, c, on), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ui.dp(4) }); isSelected = on; isFocusable = true; contentDescription = if (app.nl) n else e; setOnClickListener { tab(i) } }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
    }
    @Deprecated("oud") override fun onBackPressed() { if (voiceView != null) { app.voice.stop(); return }; back() }

    // ---- voice ---------------------------------------------------------------------------------------------------------
    fun talk(hands: Boolean = app.prefs.handsfree) { ask(Manifest.permission.RECORD_AUDIO) { ok -> if (ok) { chat?.attachVoice(); app.voice.listen(hands) } else app.toast(if (app.nl) "Zonder microfoon kan JARVIS je niet horen. Je kunt dit aanzetten bij de app-instellingen van Android." else "JARVIS can't hear you without the microphone. You can turn it on in Android's app settings.") } }
    /** The microphone only stays on after a clear yes. */
    fun offerWake(end: () -> Unit) {
        val nl = app.nl; val p = app.prefs; p.wakeOffered = 2; var yes = false; var d: android.app.Dialog? = null
        d = ui.sheet(if (nl) "Zal ik op de achtergrond luisteren?" else "Shall I listen in the background?", ui.text(if (nl) "Dan zeg je gewoon: “Jarvis, hoe laat is het?” Je hoeft niets aan te tikken, ook buiten de app.\n\nDe microfoon blijft daarvoor aan. Het luisteren gebeurt op je telefoon zelf. Er wordt niets bewaard, en niets verstuurd voordat ik mijn naam hoor.\n\nJe ziet altijd een melding met een knop om de microfoon uit te zetten. Dit kost extra batterij." else "Then you just say: “Jarvis, what time is it?” No tapping, also outside the app.\n\nThe microphone stays on for that. Listening happens on your phone itself. Nothing is stored, and nothing is sent before I hear my name.\n\nYou always see a notification with a button to turn the microphone off. This uses extra battery.", 15, C.MUTED),
            ui.button(if (nl) "Ja, luister mee" else "Yes, listen") { yes = true; d?.dismiss(); ask(Manifest.permission.RECORD_AUDIO) { ok -> if (!ok) { app.toast(if (nl) "Zonder microfoon werkt dit niet." else "This doesn't work without the microphone."); end() } else askNotify { p.wakeConsent = true; p.wake = true; app.applyBackground(); stay(); end() } } }, ui.button(if (nl) "Niet nu" else "Not now", false) { d?.dismiss() }); d.setOnDismissListener { if (!yes) end() }
    }
    /** Without this Android stops JARVIS after a while, and then it no longer hears its name. Android itself asks. */
    @android.annotation.SuppressLint("BatteryLife") fun stay() { app.prefs.stayAsked = true; if (getSystemService(android.os.PowerManager::class.java)!!.isIgnoringBatteryOptimizations(packageName)) return; app.toast(if (app.nl) "Kies Toestaan. Dan blijf ik luisteren, ook buiten de app." else "Choose Allow. Then I keep listening, also outside the app."); try { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } catch (_: Exception) {} }
    /** On mobile data the big download only starts after a yes. */
    private fun askEars() { val nl = app.nl; var d: android.app.Dialog? = null; d = ui.sheet(if (nl) "Zal ik je beter leren verstaan?" else "Shall I learn to understand you better?", ui.text(if (nl) "Ik haal dan één keer ${Ears.MB} MB op. Je hebt nu geen wifi, dus dat gaat van je databundel af." else "I will fetch ${Ears.MB} MB once. You are not on wifi, so this uses your mobile data.", 15, C.MUTED), ui.button(if (nl) "Ja, ophalen" else "Yes, fetch it") { d?.dismiss(); app.voice.ears.fetch() }, ui.button(if (nl) "Wacht op wifi" else "Wait for wifi", false) { d?.dismiss() }) }
    private fun voice(w: String) { val s = app.voice.state; if (w == "level") { voiceView?.level(); return }; if (s == Talk.IDLE && app.voice.problem.isEmpty()) { voiceView?.let { root.removeView(it); voiceView = null }; return }; if (s == Talk.IDLE && voiceView == null) { if (app.visible) app.toast(app.voice.problem); return }; val v = voiceView ?: (if (s == Talk.IDLE) null else VoiceView(this).also { voiceView = it; root.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); it.appear() }); v?.update() }
    fun closeVoice() { app.voice.stop(); voiceView?.let { root.removeView(it) }; voiceView = null }

    // ---- permissions, files and lock --------------------------------------------------------------------------------------
    fun ask(p: String, f: (Boolean) -> Unit) { if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) f(true) else { perm = f; requestPermissions(arrayOf(p), 5) } }
    fun askAll(l: List<String>, f: () -> Unit) { perm = { f() }; requestPermissions(l.toTypedArray(), 5) }
    fun askNotify(f: (Boolean) -> Unit) { if (Build.VERSION.SDK_INT < 33) f(true) else ask(Manifest.permission.POST_NOTIFICATIONS, f) }
    override fun onRequestPermissionsResult(c: Int, p: Array<String>, r: IntArray) { perm?.invoke(r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED); perm = null }
    fun file(type: String, f: (Uri) -> Unit) { pick = f; try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type), 6) } catch (e: Exception) { app.toast(if (app.nl) "Er is geen app om bestanden te kiezen." else "There is no app to choose files.") } }
    fun folder(f: (Uri) -> Unit) { pick = { u -> contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION); f(u) }; app.toast(if (app.nl) "Kies de map die JARVIS mag gebruiken" else "Choose the folder JARVIS may use"); try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 6) } catch (e: Exception) { app.toast(if (app.nl) "Er is geen app om mappen te kiezen." else "There is no app to choose folders.") } }
    override fun onActivityResult(c: Int, r: Int, d: Intent?) { if (c == 6) { if (r == RESULT_OK) d?.data?.let { pick?.invoke(it) }; pick = null } else if (c == 7) { unlocking = false; if (r == RESULT_OK) unlocked() } }
    fun canLock() = getSystemService(KeyguardManager::class.java)!!.isDeviceSecure
    override fun onResume() { super.onResume(); secure(); if (app.prefs.lock && canLock() && (cover != null || left == 0L || SystemClock.elapsedRealtime() - left > app.prefs.lockMinutes * 60_000L)) lock() else unlocked(); if (app.prefs.wake) app.applyBackground() }
    override fun onPause() { super.onPause(); if (cover == null) left = SystemClock.elapsedRealtime(); nl.jarvis.app.device.Asks.show(this) }
    fun secure() { if (app.prefs.lock) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    private fun lock() { if (cover == null) { cover = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(C.BG); isClickable = true; addView(Orb(this@MainActivity), LinearLayout.LayoutParams(ui.dp(170), ui.dp(170))); addView(ui.text(if (app.nl) "JARVIS is vergrendeld" else "JARVIS is locked", 18, C.TEXT, true).apply { setPadding(0, ui.dp(8), 0, ui.dp(22)) }); addView(ui.button(if (app.nl) "Ontgrendelen" else "Unlock", icon = R.drawable.ic_lock) { prove() }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)) }; root.addView(cover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }; prove() }
    private fun unlocked() { cover?.let { root.removeView(it) }; cover = null; left = SystemClock.elapsedRealtime(); nl.jarvis.app.device.Asks.show(this) }
    private fun prove() {
        if (unlocking) return; unlocking = true; val title = if (app.nl) "JARVIS ontgrendelen" else "Unlock JARVIS"
        if (Build.VERSION.SDK_INT < 29) { @Suppress("DEPRECATION") val i = getSystemService(KeyguardManager::class.java)!!.createConfirmDeviceCredentialIntent(title, null); if (i != null) startActivityForResult(i, 7) else { unlocking = false; unlocked() }; return }
        val b = BiometricPrompt.Builder(this).setTitle(title); if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL) else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        b.build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() { override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { unlocking = false; unlocked() }; override fun onAuthenticationError(c: Int, s: CharSequence) { unlocking = false } })
    }
}
fun org.json.JSONObject.flag(k: String) = opt(k).let { it == true || it == 1 || it == 1L || it == "1" }
@Suppress("unused") private fun keep(o: org.json.JSONObject) = o.s("x")
