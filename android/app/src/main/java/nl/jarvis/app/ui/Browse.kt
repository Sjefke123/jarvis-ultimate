package nl.jarvis.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.device.BrowserJob
import nl.jarvis.app.device.Step
import nl.jarvis.app.logic.Browse
import nl.jarvis.app.logic.Sites
import nl.jarvis.app.net.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The browser inside JARVIS: the website, and below it what JARVIS is doing and what only the user can decide. */
class BrowserScreen(m: MainActivity) : Screen(m) {
    override val title get() = "Browser"; override val bar = false; private val b get() = app.browser
    private lateinit var frame: FrameLayout; private lateinit var panel: LinearLayout; private lateinit var address: EditText; private lateinit var busy: View; private var drawn = ""; private var on = false
    private val beat = object : Runnable { override fun run() { if (!on) return; b.tick(); app.main.postDelayed(this, 1500) } }
    override fun build(): View {
        frame = FrameLayout(m).apply { setBackgroundColor(C.BG) }; panel = ui.col(gap = 10).apply { setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(12)) }; busy = View(m).apply { setBackgroundColor(C.ACCENT) }
        address = ui.field(t("Adres of naam van een website", "Address or name of a website"), "", url = true).apply { setSingleLine(); imeOptions = EditorInfo.IME_ACTION_GO; setSelectAllOnFocus(true); setOnEditorActionListener { _, _, _ -> val u = Sites.url(text.toString()); if (u == null) app.toast(t("Dit adres ken ik niet. Typ het hele adres.", "I don't know this address. Type the full address.")) else { clearFocus(); hide(); b.go(u) }; true } }
        val top = ui.row(ui.iconButton(R.drawable.ic_back, t("Terug", "Back")) { m.back() }, ui.grow(address), ui.iconButton(R.drawable.ic_refresh, t("Opnieuw laden", "Reload")) { b.web?.reload() }, ui.iconButton(R.drawable.ic_menu, "Menu") { menu() })
        return LinearLayout(m).apply { orientation = LinearLayout.VERTICAL; isFocusableInTouchMode = true; descendantFocusability = LinearLayout.FOCUS_BEFORE_DESCENDANTS; addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)); addView(busy, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(2))); addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)); addView(panel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
    }
    private fun hide() { m.getSystemService(android.view.inputmethod.InputMethodManager::class.java)!!.hideSoftInputFromWindow(address.windowToken, 0) }
    override fun shown() { on = true; b.shown = true; put(); draw(true); app.main.removeCallbacks(beat); app.main.postDelayed(beat, 800) }
    override fun hidden() { on = false; b.shown = false; app.main.removeCallbacks(beat); b.release(m) }
    override fun back(): Boolean { val w = b.web; if (w != null && w.canGoBack() && b.job == null) { w.goBack(); return true }; return false }
    private fun put() { frame.removeAllViews(); if (b.web == null && b.url.isEmpty()) frame.addView(ui.col(ui.text(t("Zeg bijvoorbeeld:", "Say for example:"), 15, C.MUTED), ui.text(t("“Log in bij GitHub”\n“Stuur een mail naar Jan: ik kom iets later”", "“Log in to GitHub”\n“Send an email to Jan: I will be a bit late”"), 16, C.TEXT), gap = 8).apply { gravity = Gravity.CENTER; setPadding(ui.dp(24), 0, ui.dp(24), 0) }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); else frame.addView(b.attach(m), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
    override fun event(what: String) { if (!on) return; if (what == "browser.open" || what == "browser.gone") { put(); draw(true) }; if (what == "browser") draw() }

    private fun draw(all: Boolean = false) {
        busy.visibility = if (b.loading) View.VISIBLE else View.INVISIBLE; if (!address.hasFocus()) address.setText(b.url.takeIf { it != "about:blank" }?.let { Browse.host(it) } ?: ""); val j = b.job; val k = j?.let { "${System.identityHashCode(it)}${it.step}${it.note}" } ?: ""; if (k == drawn && !all) return; drawn = k
        panel.removeAllViews(); if (j == null) { panel.visibility = View.GONE; return }; panel.visibility = View.VISIBLE; val v = ArrayList<View>(); val l = j.letter
        fun head(s: String, c: Int = C.TEXT) { v += ui.row(ui.grow(ui.text(s, 16, c, true)), ui.iconButton(R.drawable.ic_x, t("Stoppen", "Stop"), C.MUTED) { b.stop() }) }
        fun letter() { l ?: return; v += ui.text("${t("Aan", "To")}: ${l.to}" + (if (l.subject.isEmpty()) "" else "\n${t("Onderwerp", "Subject")}: ${l.subject}") + "\n\n" + l.text.take(600), 14, C.TEXT).apply { maxLines = 9 } }
        when (j.step) {
            Step.PICK -> { head(t("Welke e-mail gebruik je?", "Which email do you use?")); v += ui.group(*Browse.Post.entries.map { p -> ui.item(0, if (p == Browse.Post.OWN) t("Andere webmail", "Other webmail") else p.title, if (p == Browse.Post.APP) t("Via de Gmail-app; Google staat inloggen hier niet toe", "Through the Gmail app; Google does not allow signing in here") else "") { if (p == Browse.Post.OWN) own() else b.choose(p) } }.toTypedArray()) }
            Step.OPEN -> { head(if (l != null) t("E-mail klaarzetten…", "Preparing email…") else t("${j.site} openen…", "Opening ${j.site}…")); if (j.note.isNotEmpty()) { v += ui.note(j.note, C.WARN); if (l != null) v += ui.button(t("Tekst kopiëren", "Copy text"), false, icon = R.drawable.ic_copy) { m.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText("JARVIS", l.text)); app.toast(t("Gekopieerd", "Copied")) } } }
            Step.LOGIN -> { head(t("Inloggen bij ${j.loginsFor.ifEmpty { j.site }}", "Sign in to ${j.loginsFor.ifEmpty { j.site }}")); if (j.note.isNotEmpty()) v += ui.note(j.note); if (j.at != null) v += ui.button(t("Ja, gebruik “${j.at!!.title}”", "Yes, use “${j.at!!.title}”"), icon = R.drawable.ic_lock) { b.yes() } else if (!j.busy) v += help(j) }
            Step.TRYING -> { head(j.note) }
            Step.WRONG -> { head(t("Inloggen lukte niet", "Signing in did not work"), C.WARN); v += ui.note(j.note); v += help(j) }
            Step.CODE -> { head(t("Typ de code die je kreeg", "Type the code you received")); v += ui.note(t("De site stuurde een code naar je telefoon, mail of code-app.", "The site sent a code to your phone, email or code app.")); val f = ui.field(t("Code", "Code")).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }; v += f; v += ui.button(t("Invullen", "Fill in"), icon = R.drawable.ic_check) { if (f.text.isBlank()) app.toast(t("Typ eerst de code.", "Type the code first.")) else { hide(); view.requestFocus(); b.code(f.text.toString()) } }; v += ui.button(t("Ik kreeg geen code", "I got no code"), false) { help2() } }
            Step.READY -> { head(t("Klaar om te versturen", "Ready to send"), C.BRIGHT); letter(); v += ui.button(t("Verzenden", "Send"), icon = R.drawable.ic_send) { b.send() }; v += ui.button(t("Niet versturen", "Don't send"), false) { b.stop() } }
            Step.SENDING -> head(t("Versturen…", "Sending…"))
            Step.SENT -> { head(t("Verstuurd naar ${l?.to}", "Sent to ${l?.to}"), C.BRIGHT); v += ui.note(t("De site zegt: “${j.note}”. JARVIS heeft hem bewaard bij Verstuurd.", "The site says: “${j.note}”. JARVIS saved it under Sent.")) }
            Step.UNSURE -> { head(t("Ik weet niet of hij weg is", "I don't know whether it was sent"), C.WARN); v += ui.note(t("Er is op verzenden gedrukt, maar de site bevestigt het niet. Kijk even bij Verzonden.", "Send was pressed, but the site does not confirm it. Look in Sent.")) }
            Step.DONE -> { head(if (j.sawLogin) t("Klaar", "Done") else j.site); v += ui.note(j.note) } }
        v.forEachIndexed { i, x -> panel.addView(x, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (i > 0) topMargin = ui.dp(10) }) }; panel.background = ui.box(C.CARD, 18, C.LINE)
    }
    private fun help(j: BrowserJob): View = ui.button(t("Ik weet het wachtwoord niet", "I don't know the password"), false) { help2() }
    private fun help2() { var d: android.app.Dialog? = null; d = ui.sheet(t("Een andere manier", "Another way"), ui.note(t("Dit zijn de gewone wegen van de site zelf.", "These are the site's own normal ways.")), ui.button(t("Stuur een code naar mij", "Send me a code"), icon = R.drawable.ic_phone) { d?.dismiss(); b.way(false) }, ui.button(t("Wachtwoord vergeten", "Forgot password"), false, icon = R.drawable.ic_lock) { d?.dismiss(); b.way(true) }, ui.button(t("Proton Pass openen", "Open Proton Pass"), false, icon = R.drawable.ic_search) { d?.dismiss(); m.open(ProtonScreen(m)) }) }
    private fun own() { var d: android.app.Dialog? = null; val f = ui.field(t("Adres van je webmail", "Address of your webmail"), b.ownMail, url = true); d = ui.sheet(t("Andere webmail", "Other webmail"), ui.note(t("Werkt met Roundcube. Voor andere webmail: zet {to}, {subject} en {text} in het adres.", "Works with Roundcube. For other webmail: put {to}, {subject} and {text} in the address.")), f, ui.button(t("Bewaren", "Save")) { val x = f.text.toString().trim(); val u = if ("://" in x) x else "https://$x"; if (x.length < 4 || ' ' in x) app.toast(t("Vul het adres in.", "Fill in the address.")) else { d?.dismiss(); b.choose(Browse.Post.OWN, u) } }) }
    private fun menu() { var d: android.app.Dialog? = null; val post = b.post
        d = ui.sheet("Browser", ui.group(
            ui.item(R.drawable.ic_send, t("Verstuurd door JARVIS", "Sent by JARVIS"), "${b.sent().length()}", ui.arrow()) { d?.dismiss(); val f = SimpleDateFormat("d MMM HH:mm", Locale(app.prefs.lang)); val l = b.sent().list().reversed(); ui.sheet(t("Verstuurd", "Sent"), if (l.isEmpty()) ui.note(t("Nog niets verstuurd.", "Nothing sent yet.")) else ui.group(*l.map { x -> ui.item(0, x.s("to"), f.format(Date(x.optLong("at"))) + (if (x.optBoolean("ok")) "" else t(" · niet bevestigd", " · not confirmed")) + "\n" + (x.s("subject") + " " + x.s("text")).trim().take(160)) }.toTypedArray())) },
            ui.item(R.drawable.ic_settings, t("Mijn e-mail", "My email"), post?.let { if (it == Browse.Post.OWN) Browse.host(b.ownMail) else it.title } ?: t("Nog niet gekozen", "Not chosen yet"), ui.arrow()) { d?.dismiss(); ui.choose(t("Welke e-mail gebruik je?", "Which email do you use?"), Browse.Post.entries.map { Triple(if (it == Browse.Post.OWN) t("Andere webmail", "Other webmail") else it.title, "", it == post) }) { i -> val p = Browse.Post.entries[i]; if (p == Browse.Post.OWN) own() else b.choose(p) } },
            ui.item(R.drawable.ic_lock, t("Wachtwoorden", "Passwords"), "Proton Pass", ui.arrow()) { d?.dismiss(); m.open(ProtonScreen(m)) },
            ui.item(R.drawable.ic_trash, t("Overal uitloggen en wissen", "Sign out everywhere and clear"), t("Alleen in deze browser", "Only in this browser")) { d?.dismiss(); ui.confirm(t("Alles wissen?", "Clear everything?"), t("Je bent dan bij geen enkele site meer ingelogd in JARVIS. De lijst met verstuurde mail in JARVIS gaat ook weg.", "You are then no longer signed in to any site in JARVIS. The list of sent email in JARVIS goes too."), t("Wissen", "Clear"), true) { b.clear() } })) }
}
