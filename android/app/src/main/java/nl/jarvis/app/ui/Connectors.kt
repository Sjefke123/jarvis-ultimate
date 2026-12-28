package nl.jarvis.app.ui

import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.logic.Auth
import nl.jarvis.app.logic.Plug
import nl.jarvis.app.logic.Plugs
import nl.jarvis.app.logic.Proof
import nl.jarvis.app.net.*
import org.json.JSONObject

/** All services that can be connected, with their real status: only what really answered counts as connected. */
class ConnectorsScreen(m: MainActivity) : Screen(m) {
    override val title get() = t("Verbindingen zoeken", "Browse connectors"); private lateinit var out: LinearLayout; private lateinit var chips: LinearLayout; private lateinit var q: android.widget.EditText; private var group = ""; private var found: List<Plug>? = null; private var searched = ""
    override fun build(): View { out = ui.col(gap = 10); chips = LinearLayout(m); q = ui.field(t("Zoeken", "Search")); q.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(s: android.text.Editable?) = draw(); override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} }); draw()
        return ui.page(q, android.widget.HorizontalScrollView(m).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, out).first }
    override fun shown() = draw()
    override fun event(what: String) { if (what == "plugins") draw() }
    private fun all(): List<Plug> { val ha = app.prefs.haUrl; return if (ha.isEmpty()) emptyList() else listOf(Plug("Home Assistant", "$ha/api/mcp", Auth.KEY, "Huis", "Home Assistant", "Je slimme huis", "Your smart home", "https://www.home-assistant.io/integrations/mcp_server", Proof.DOCS)) }
    private fun mine(p: Plug): JSONObject? = app.tools.plugins.list().firstOrNull { it.s("name") == p.name || p.url.isNotEmpty() && it.s("url") == p.url }
    private fun count(o: JSONObject) = o.getJSONArray("tools").length()
    private fun status(p: Plug): String { val o = mine(p); return if (o != null) t("Verbonden · ${count(o)} functies", "Connected · ${count(o)} tools") + if (o.optBoolean("on")) "" else t(" · uit", " · off") else t("Niet ingesteld", "Not configured") }
    private fun draw() {
        chips.removeAllViews(); for (g in listOf("") + Plugs.groups) chips.addView(ui.chip(g.ifEmpty { t("Alles", "All") }, group == g) { group = g; draw() }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ui.dp(6) })
        val text = q.text.toString(); val l = Plugs.search(text, group) + all().filter { group.isEmpty() && it.name.contains(text, true) }
        val rows = l.map { p -> ui.item(R.drawable.ic_link, p.name, "${if (nl) p.nl else p.en}\n${status(p)} · ${if (nl) p.auth.nl else p.auth.en}" + if (p.proof == Proof.ANSWERED) t(" · gecontroleerd", " · checked") else "", ui.arrow(), if (mine(p) != null) C.ACCENT else C.MUTED) { details(p) } }
        val more = ArrayList<View>()
        found?.takeIf { searched == text.trim() }?.let { f -> more += ui.section(t("Uit de openbare lijst: ${f.size}", "From the public list: ${f.size}")); more += ui.note(t("Deze zijn door anderen gemaakt en niet gecontroleerd. Koppel alleen wat je vertrouwt: wat je stuurt, gaat naar hun server.", "These are made by others and not checked. Only connect what you trust: what you send goes to their server."), C.WARN)
            if (f.isEmpty()) more += ui.note(t("Niets gevonden met een vast adres.", "Nothing found with a fixed address.")) else more += ui.group(*f.map { p -> ui.item(R.drawable.ic_globe, p.name, "${p.nl}\n${status(p)}", ui.arrow(), if (mine(p) != null) C.ACCENT else C.MUTED) { details(p) } }.toTypedArray()) }
        if (text.trim().length >= 2) more += ui.button(t("Zoek “${text.trim()}” in duizenden openbare verbindingen", "Search thousands of public connectors for “${text.trim()}”"), false, icon = R.drawable.ic_globe) { val w = text.trim(); app.toast(t("Zoeken…", "Searching…")); load({ Registry.search(w) }) { found = it; searched = w; draw() } }
        out.swap(*more.toTypedArray().let { extra -> listOfNotNull<View>(if (l.isEmpty()) ui.note(t("Niets gevonden.", "Nothing found.")) else ui.group(*rows.toTypedArray()), ui.button(t("Eigen adres toevoegen", "Add your own address"), false, icon = R.drawable.ic_plus) { connect(Plug("", "", Auth.ADDRESS, "", "", "", "", "", Proof.NONE)) }) + extra }.toTypedArray())
    }
    private fun web(u: String) { try { m.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (e: Exception) { app.toast(u) } }
    private fun details(p: Plug) {
        var d: android.app.Dialog? = null; val o = mine(p)
        val v = ArrayList<View>(); v += ui.text(if (nl) p.nl else p.en, 15); v += ui.note(listOf(t("Maker: ", "Author: ") + p.author, t("Groep: ", "Category: ") + p.group, t("Inloggen: ", "Sign-in: ") + (if (nl) p.auth.nl else p.auth.en), t("Adres: ", "URL: ") + p.url.ifEmpty { t("geen vast adres", "no fixed address") }, if (nl) p.proof.nl else p.proof.en, t("Functies: ", "Tools: ") + (o?.let { count(it).toString() } ?: t("onbekend tot je verbindt", "unknown until connected"))).joinToString("\n")).apply { setTextIsSelectable(true) }
        v += ui.button(t("Uitleg van de maker", "Maker's documentation"), false, icon = R.drawable.ic_globe) { web(p.docs) }
        if (o == null) v += ui.button(t("Verbinden", "Connect"), icon = R.drawable.ic_link) { d?.dismiss(); connect(p) }
        else { v += ui.note(o.getJSONArray("tools").list().joinToString(", ") { it.s("name") }.take(600))
            v += ui.button(t("Testen", "Test"), icon = R.drawable.ic_check) { d?.dismiss(); load({ app.tools.plugins.test(o.s("id")) }) { n -> ui.sheet(p.name, ui.text(t("Werkt: $n functies.", "Works: $n tools."), 15)) } }
            v += ui.button(t("Verbreken", "Disconnect"), false, true) { d?.dismiss(); app.tools.plugins.remove(o.s("id")); draw() } }
        d = ui.sheet(p.name, *v.toTypedArray())
    }
    private fun connect(p: Plug) {
        val name = ui.field(t("Naam", "Name"), p.name); val url = ui.field("https://…/mcp", p.url, url = true); val key = ui.field(if (p.keyNeeded) t("Sleutel of toegangstoken (verplicht)", "Key or access token (required)") else t("Sleutel (mag leeg)", "Key (may be empty)"), secret = true); val out = ui.col(gap = 8); var d: android.app.Dialog? = null
        val v = ArrayList<View>(); if (p.name.isEmpty()) v += name; if (p.url.isEmpty()) v += url
        if (p.auth == Auth.OWN_APP) v += ui.note(t("Deze dienst wil dat je eerst zelf een app aanmeldt bij ${p.author}. Met één tik inloggen kan hier nog niet. Heb je een toegangstoken, plak hem hieronder.", "This service requires you to register your own app with ${p.author} first. One-tap sign-in is not possible yet. If you have an access token, paste it below."), C.WARN)
        v += key
        if (p.keyUrl.isNotEmpty()) v += ui.button(t("Sleutel ophalen", "Get a key"), false, icon = R.drawable.ic_globe) { web(p.keyUrl) }
        fun ready() = name.text.toString().trim().isNotEmpty() && url.text.toString().trim().isNotEmpty()
        if (p.auth == Auth.LOGIN || p.auth == Auth.ADDRESS) v += ui.button(t("Inloggen in de browser", "Sign in with the browser"), false, icon = R.drawable.ic_link) { if (!ready()) app.toast(t("Vul een naam en een adres in.", "Enter a name and an address.")) else { out.swap(ui.note(t("Inlogpagina zoeken…", "Looking for the sign-in page…"))); load({ app.tools.plugins.signIn(name.text.toString().trim(), url.text.toString().trim()) }, { out.swap(ui.note(it, C.WARN)) }) { page -> d?.dismiss(); web(page) } } }
        v += ui.button(t("Verbinden", "Connect"), icon = R.drawable.ic_check) { if (!ready()) app.toast(t("Vul een naam en een adres in.", "Enter a name and an address.")) else if (p.keyNeeded && key.text.isBlank()) app.toast(t("Zonder sleutel kan dit niet.", "This needs a key.")) else { out.swap(ui.note(t("Verbinden…", "Connecting…"))); load({ app.tools.plugins.add(name.text.toString().trim(), url.text.toString().trim(), key.text.toString()) }, { out.swap(ui.note(it, C.WARN)) }) { c -> d?.dismiss(); app.toast(t("Gekoppeld: $c functies", "Connected: $c tools")); draw() } } }
        v += ui.note(t("De sleutel staat versleuteld op je telefoon. Voor iets veranderen vraagt JARVIS eerst.", "The key is stored encrypted on your phone. JARVIS asks before changing anything.")); v += out
        d = ui.sheet(p.name.ifEmpty { t("Eigen adres", "Own address") }, *v.toTypedArray())
    }
}
