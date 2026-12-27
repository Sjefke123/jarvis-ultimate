package nl.jarvis.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams.*
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import nl.jarvis.app.App
import nl.jarvis.app.R
import nl.jarvis.app.device.Asks
import nl.jarvis.app.logic.SentenceSplitter
import nl.jarvis.app.ui.*
import nl.jarvis.app.voice.Talk
import kotlin.math.abs

/** The app logo, floating over other apps. Drag it anywhere. One tap: talk, only the logo moves along. Two taps: also the bar with the text and the keyboard. The microphone only opens after a tap or "Hey JARVIS". */
class Bubble(private val app: App) {
    companion object { fun allowed(c: Context) = Settings.canDrawOverlays(c) }
    private val ui = Ui(android.view.ContextThemeWrapper(app, R.style.App)); private val wm = app.getSystemService(WindowManager::class.java)!!; private val v get() = app.voice; private val nl get() = app.nl
    private val wave = Orb(ui.a).apply { visibility = View.GONE; scaleX = 1.3f; scaleY = 1.3f }; private val logo = ImageView(ui.a).apply { setImageResource(R.drawable.ic_launcher_fg); scaleX = 1.55f; scaleY = 1.55f; /* calm while nothing happens, bright once tapped */ alpha = 0.55f }
    private val orb = FrameLayout(ui.a).apply { contentDescription = if (app.nl) "JARVIS, tik om te praten" else "JARVIS, tap to talk"; background = ui.box(C.BG, 33); clipToOutline = true; addView(logo); addView(wave) }; private var panel: View? = null; private var shown = false; private var moved = false
    private val said = ui.text("", 13, C.MUTED, lines = 1); private val answer = ui.text("", 16, lines = 2); private val head = ui.text("JARVIS", 15, C.BRIGHT, true); private val sc = ScrollView(ui.a); private val mic = ui.iconButton(R.drawable.ic_mic, if (app.nl) "Praten" else "Talk", C.BRIGHT) { if (v.state == Talk.LISTENING) v.release() else talk() }
    private val at = WindowManager.LayoutParams(ui.dp(66), ui.dp(66), TYPE_APPLICATION_OVERLAY, FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
    private val listen: (String) -> Unit = { when (it) { "voice" -> update(); "level" -> wave.level = v.level; "visible" -> place(); "ask" -> asks() } }

    fun start() { app.listeners.add(listen); place() }
    fun stop() { app.listeners.remove(listen); close(); app.floating = false; if (shown) { wm.removeView(orb); shown = false } }
    private fun size() = app.resources.displayMetrics
    /** Not shown on top of JARVIS itself. */
    private fun place() {
        val want = !app.visible && allowed(app); if (!want) { close(); app.floating = false; if (shown) { wm.removeView(orb); shown = false }; return }; if (shown) return
        at.x = (app.prefs.bubbleX * size().widthPixels).toInt().coerceIn(0, size().widthPixels - at.width); at.y = (app.prefs.bubbleY * size().heightPixels).toInt().coerceIn(0, size().heightPixels - at.height); drag(); try { wm.addView(orb, at); shown = true; app.floating = true; update(); asks() } catch (e: Exception) { android.util.Log.w("JARVIS", "Zwevende JARVIS kan niet worden getoond") }
    }
    @SuppressLint("ClickableViewAccessibility") private fun drag() {
        var x0 = 0f; var y0 = 0f; var sx = 0; var sy = 0; val slop = ViewConfiguration.get(app).scaledTouchSlop; var last = 0L; var up = 0L; orb.setOnClickListener { /* the moment of the finger, not of a busy app */ val now = if (up > 0) up else android.os.SystemClock.uptimeMillis(); up = 0; val twice = now - last < 350; last = if (twice) 0 else now
            if (twice) { if (panel != null) close() else { open(); if (v.state == Talk.IDLE) talk() } } else when (v.state) { Talk.LISTENING -> v.stop(); Talk.IDLE -> talk(); else -> { v.stop(); talk() } } }
        // Holding it still takes the logo off the screen; the switch in the settings brings it back.
        var held = false; val hold = Runnable { held = true; orb.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); close(); app.prefs.bubble = false; app.applyBackground(); app.toast(if (nl) "Zwevend logo uit. Aanzetten kan bij Meer, Instellingen." else "Floating logo off. Turn it on under More, Settings.") }
        orb.setOnTouchListener { o, e -> when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { held = false; app.main.postDelayed(hold, 800); logo.alpha = 1f; x0 = e.rawX; y0 = e.rawY; sx = at.x; sy = at.y; moved = false; true }
            MotionEvent.ACTION_MOVE -> { if (!moved && (abs(e.rawX - x0) > slop || abs(e.rawY - y0) > slop)) { moved = true; app.main.removeCallbacks(hold); close() }; if (moved && !held) { at.x = (sx + e.rawX - x0).toInt().coerceIn(0, size().widthPixels - at.width); at.y = (sy + e.rawY - y0).toInt().coerceIn(0, size().heightPixels - at.height); wm.updateViewLayout(orb, at) }; true }
            MotionEvent.ACTION_UP -> { app.main.removeCallbacks(hold); if (held) { } else if (moved) { logo.alpha = 0.55f; app.prefs.bubbleX = at.x / size().widthPixels.toFloat(); app.prefs.bubbleY = at.y / size().heightPixels.toFloat() } else { up = e.eventTime; o.performClick() }; true }; else -> { app.main.removeCallbacks(hold); false } } }
    }
    /** Taps don't count while another app covers the question. */
    private fun View.safe() = apply { filterTouchesWhenObscured = true }
    private val question = ui.col(gap = 8).apply { setPadding(0, 0, 0, ui.dp(10)) }
    /** A question about permission, answered here without leaving the app someone is using. */
    private fun asks() { val a = Asks.first(); if (a == null || !shown || app.prefs.lock) return question.swap(); if (panel == null) open(); question.swap(ui.text(a.title, 16, C.TEXT, true), ui.text(a.detail.take(1500), 14, C.MUTED), *(if (a.danger) arrayOf<View>(ui.note(if (nl) "Dit is misschien niet terug te draaien." else "This may not be reversible.", C.WARN)) else emptyArray()), ui.row(ui.grow(ui.button(if (nl) "Toestaan" else "Allow", true, a.danger) { a.answer(true); question.swap() }.safe()), ui.grow(ui.button(if (nl) "Weigeren" else "Deny", false) { a.answer(false); question.swap() }))); sc.post { sc.fullScroll(View.FOCUS_DOWN) } }
    fun talk() { if (!v.granted) { app.toast(if (nl) "Open JARVIS en geef toestemming voor de microfoon. Typen kan wel." else "Open JARVIS and allow the microphone. Typing does work."); return }; v.listen(true) }
    private fun open() {
        if (panel != null) return; val field = ui.field(if (nl) "Vraag iets of geef een opdracht" else "Ask something or give a command").apply { isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI }
        fun send() { val t = field.text.toString().trim(); if (t.isEmpty()) return; field.setText(""); if (v.state != Talk.IDLE) v.stop(); v.ask(t, true) }; field.setOnEditorActionListener { _, a, e -> if (a == EditorInfo.IME_ACTION_SEND || e?.keyCode == KeyEvent.KEYCODE_ENTER) { send(); true } else false }
        (sc.parent as? LinearLayout)?.removeView(sc); (head.parent as? LinearLayout)?.removeView(head); (mic.parent as? LinearLayout)?.removeView(mic); if (sc.childCount == 0) sc.addView(ui.col(said, answer, question, gap = 8)); sc.isVerticalScrollBarEnabled = false
        // Talking is the normal way; the keyboard only comes after its button.
        val typing = ui.row(ui.grow(field), mic, ui.iconButton(R.drawable.ic_send, if (nl) "Versturen" else "Send", C.BRIGHT) { send() }, gap = 0).apply { visibility = View.GONE }; var type = {}
        val top = ui.row(ui.grow(head), ui.iconButton(R.drawable.ic_keyboard, if (nl) "Typen" else "Type") { type() }, ui.iconButton(R.drawable.ic_app, if (nl) "JARVIS openen" else "Open JARVIS") { close(); app.startActivity(Intent(app, MainActivity::class.java).putExtra("screen", "chat").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, ui.iconButton(R.drawable.ic_x, if (nl) "Sluiten" else "Close") { if (v.state != Talk.IDLE) v.stop(); close() }, gap = 0)
        val card = LinearLayout(ui.a).apply { orientation = LinearLayout.VERTICAL; background = ui.box(C.CARD, 22); setPadding(ui.dp(16), ui.dp(6), ui.dp(8), ui.dp(10)); addView(top); addView(sc, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)); addView(typing) }
        val root = object : FrameLayout(ui.a) { override fun dispatchKeyEvent(e: KeyEvent): Boolean { if (e.keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) { close(); return true }; return super.dispatchKeyEvent(e) } }; root.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        /* little text; a tap on the answer shows all of it */ answer.maxLines = 2; answer.setOnClickListener { answer.maxLines = if (answer.maxLines == 2) 200 else 2 }; val d = size(); val h = ui.dp(132).coerceAtMost(d.heightPixels / 2); val w = minOf(d.widthPixels - ui.dp(24), ui.dp(420)); val below = at.y + at.height + h + ui.dp(12) < d.heightPixels
        // Touches outside the panel go to the app below it, so the phone stays usable while JARVIS answers.
        val p = WindowManager.LayoutParams(w, h, TYPE_APPLICATION_OVERLAY, FLAG_NOT_TOUCH_MODAL or FLAG_WATCH_OUTSIDE_TOUCH or FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = (at.x + at.width / 2 - w / 2).coerceIn(ui.dp(12), d.widthPixels - w - ui.dp(12)); y = (if (below) at.y + at.height + ui.dp(8) else at.y - h - ui.dp(8)).coerceAtLeast(ui.dp(24)); softInputMode = SOFT_INPUT_ADJUST_RESIZE or SOFT_INPUT_STATE_HIDDEN }
        // Once the user starts something else, the keyboard belongs to that app again.
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE && p.flags and FLAG_NOT_FOCUSABLE == 0) { p.flags = p.flags or FLAG_NOT_FOCUSABLE; try { wm.updateViewLayout(root, p) } catch (_: Exception) {} }; false }
        field.setOnTouchListener { _, _ -> if (p.flags and FLAG_NOT_FOCUSABLE != 0) { p.flags = p.flags and FLAG_NOT_FOCUSABLE.inv(); wm.updateViewLayout(root, p) }; false }
        type = { typing.visibility = View.VISIBLE; v.stop(); p.flags = p.flags and FLAG_NOT_FOCUSABLE.inv(); wm.updateViewLayout(root, p); field.requestFocus(); field.postDelayed({ app.getSystemService(android.view.inputmethod.InputMethodManager::class.java)!!.showSoftInput(field, 0) }, 150) }
        try { wm.addView(root, p); panel = root; update() } catch (e: Exception) { panel = null }
    }
    private var told = ""; private var seen = v.answer
    /** Goes away by itself once the conversation is over, unless someone is typing or has to answer something. */
    private val away = Runnable { if (v.state == Talk.IDLE && Asks.first() == null && (panel?.layoutParams as? WindowManager.LayoutParams)?.let { it.flags and FLAG_NOT_FOCUSABLE != 0 } == true) close() }
    private fun close() { app.main.removeCallbacks(away); panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }; panel = null }
    private fun update() {
        val quiet = v.state == Talk.IDLE; wave.mode = v.state; wave.visibility = if (quiet) View.GONE else View.VISIBLE; logo.visibility = if (quiet) View.VISIBLE else View.GONE; logo.alpha = if (quiet && panel == null) 0.55f else 1f; app.main.removeCallbacks(away); if (quiet && panel != null) app.main.postDelayed(away, if (v.problem.isNotEmpty()) 9000 else 7000); if (panel == null) {
            // Without the bar problems still have to be seen, and so do answers that are not read aloud.
            if (shown && v.problem.isNotEmpty() && v.problem != told) { told = v.problem; app.toast(v.problem) } else if (v.problem.isEmpty()) told = ""
            if (shown && quiet && v.answer.isNotEmpty() && v.answer != seen && (!app.prefs.speak || !v.hasSpeech)) open() else return }; seen = v.answer
        head.text = if (v.problem.isNotEmpty()) (if (nl) "Dat lukte niet" else "That didn't work") else when (v.state) { Talk.LISTENING -> if (nl) "Ik luister" else "I'm listening"; Talk.THINKING -> if (nl) "Even denken" else "Thinking"; else -> "JARVIS" }
        said.visibility = if (v.state == Talk.SPEAKING && v.problem.isEmpty()) View.GONE else View.VISIBLE; said.text = v.problem.ifEmpty { v.heard }.ifEmpty { if (nl) "Zeg wat ik moet doen." else "Say what I should do." }; answer.text = if (v.state == Talk.LISTENING) "" else v.answer.split('\n').joinToString("\n") { SentenceSplitter.speakable(it) }.trim(); if (v.state != Talk.IDLE) sc.post { sc.fullScroll(View.FOCUS_DOWN) }
    }
}
