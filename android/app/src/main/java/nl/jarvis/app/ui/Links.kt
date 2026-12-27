package nl.jarvis.app.ui

import android.view.View
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.device.HomeAssistant
import nl.jarvis.app.make.Makes
import nl.jarvis.app.net.*
import org.json.JSONArray
import org.json.JSONObject

/** Everything JARVIS is connected to in one place: what really works now, the computer's plugins and the way to the skills. */
class LinksScreen(m: MainActivity) : Screen(m) {
    override val title get() = t("Verbindingen en plugins", "Connections and plugins"); private lateinit var out: LinearLayout; private lateinit var plug: LinearLayout
    /** What the last test found: the name of the connection to (worked, words). */
    private val seen = HashMap<String, Pair<Boolean, String>>()
    override fun build(): View { out = ui.col(gap = 10); plug = ui.col(gap = 10); draw(); return ui.page(out, plug).first }
    override fun shown() { draw(); plugins() }
    override fun event(what: String) { if (what in setOf("pc", "github", "models", "servers")) draw() }

    private class Link(val id: String, val icon: Int, val name: String, val set: Boolean, val about: String, val open: () -> Screen, val test: (() -> String)?)
    private fun links(): List<Link> {
        val p = app.prefs; val ha = HomeAssistant(app); val makes = Makes.of(app); val ai = p.sources.filter { it.on }; val have = app.local.installed(); val servers = app.servers.list()
        return listOf(
            Link("pc", R.drawable.ic_monitor, t("Mijn computer", "My computer"), p.paired, if (p.paired) app.pc.host + if (app.pc.online) t(" · verbonden", " · connected") else t(" · niet bereikbaar", " · not reachable") else t("Niet gekoppeld", "Not linked"), { PairScreen(m) },
                if (p.paired) ({ if (app.pc.probe()) t("Bereikbaar", "Reachable") else throw ApiError(0, t("Je computer antwoordt niet.", "Your computer does not answer.")) }) else null),
            Link("ha", R.drawable.ic_zap, t("Slim huis", "Smart home"), ha.linked, if (ha.linked) "Home Assistant · " + p.haUrl.substringAfter("//") else t("Niet gekoppeld", "Not linked"), { SmartHomeScreen(m) },
                if (ha.linked) ({ t("${ha.entities().size} apparaten", "${ha.entities().size} devices") }) else null),
            Link("ai", R.drawable.ic_globe, t("Online AI", "Online AI"), ai.isNotEmpty(), if (ai.isEmpty()) t("Geen aangezet", "None turned on") else ai.joinToString(", ") { it.name }, { SourcesScreen(m) },
                if (ai.isNotEmpty()) ({ ai.joinToString(", ") { s -> app.brain.provider(s).models(); s.name } + t(" bereikbaar", " reachable") }) else null),
            Link("phone", R.drawable.ic_cpu, t("AI op je telefoon", "AI on your phone"), have.isNotEmpty(), if (have.isEmpty()) t("Nog geen model", "No model yet") else have.joinToString(", ") { it.name }, { ModelsScreen(m) }, null),
            Link("github", R.drawable.ic_app, "GitHub", makes.linked, if (makes.linked) makes.login else t("Niet gekoppeld. Nodig om apps te maken en skills te publiceren", "Not linked. Needed to make apps and publish skills"), { MakeScreen(m) },
                if (makes.linked) ({ makes.test() }) else null),
            Link("servers", R.drawable.ic_server, t("Servers en apparaten", "Servers and devices"), servers.isNotEmpty(), if (servers.isEmpty()) t("Nog geen", "None yet") else servers.joinToString(", ") { it.name }, { ServersScreen(m) }, null))
    }
    private fun draw() {
        val l = links()
        out.swap(ui.group(*l.map { x -> val r = seen[x.id]; ui.item(x.icon, x.name, r?.second ?: x.about, ui.arrow(), if (r != null) (if (r.first) C.ACCENT else C.WARN) else if (x.set) C.ACCENT else C.MUTED) { m.open(x.open()) } }.toTypedArray()),
            ui.button(t("Alles testen", "Test everything"), icon = R.drawable.ic_check) { test(l.filter { it.test != null }) },
            ui.section("Plugins"), mine(),
            ui.section("Skills"), ui.group(ui.item(R.drawable.ic_puzzle, t("Mijn skills", "My skills"), t("Gebruiken, verbeteren en zelf maken", "Use, improve and make your own"), ui.arrow()) { m.open(SkillsScreen(m)) },
                ui.item(R.drawable.ic_download, t("Skillwinkel", "Skill store"), t("Met één tik erbij", "Add with one tap"), ui.arrow()) { m.open(StoreScreen(m)) }))
    }
    private fun test(l: List<Link>) {
        if (l.isEmpty()) return app.toast(t("Er is nog niets gekoppeld om te testen.", "Nothing is linked yet to test."))
        for (x in l) { seen[x.id] = true to t("Testen…", "Testing…"); load({ x.test!!() }, { seen[x.id] = false to it; draw() }) { seen[x.id] = true to it; draw() } }; draw()
    }
    /** Plugins on this phone, added by the user. */
    private fun mine(): View { val pl = app.tools.plugins; val l = pl.list()
        return ui.col(*listOfNotNull<View>(if (l.isEmpty()) null else ui.group(*l.map { o -> val id = o.s("id"); val n = o.getJSONArray("tools").length()
            ui.item(R.drawable.ic_link, o.s("name"), t("$n functies", "$n functions"), ui.toggle(o.optBoolean("on"), o.s("name")) { v -> pl.enable(id, v); draw() }, if (o.optBoolean("on")) C.ACCENT else C.MUTED) { details(o) } }.toTypedArray()),
            ui.button(t("Verbindingen zoeken", "Browse connectors"), false, icon = R.drawable.ic_search) { m.open(ConnectorsScreen(m)) }).toTypedArray(), gap = 10) }
    private fun details(o: JSONObject) { var d: android.app.Dialog? = null
        d = ui.sheet(o.s("name"), ui.note(o.s("url")), ui.text(o.getJSONArray("tools").list().joinToString("\n") { "• " + it.s("name") }, 14),
            ui.button(t("Testen", "Test"), icon = R.drawable.ic_check) { d?.dismiss(); load({ app.tools.plugins.test(o.s("id")) }) { n -> ui.sheet(o.s("name"), ui.text(t("Werkt: $n functies.", "Works: $n functions."), 15)) } },
            ui.button(t("Weghalen", "Remove"), false, true) { d?.dismiss(); app.tools.plugins.remove(o.s("id")); draw() }) }
    /** The plugins run on the computer; from here they can be seen, switched and tested. */
    private fun plugins() {
        if (!app.prefs.paired) return
        load({ (app.pc.get("/api/plugins") as JSONArray).list() }, { plug.swap(ui.section("Plugins"), ui.note(it, C.WARN)) }) { l ->
            plug.swap(ui.section(t("Plugins op ", "Plugins on ") + app.pc.host), if (l.isEmpty()) ui.note(t("Nog geen plugins. Voeg ze toe in JARVIS op je computer, bij Koppelingen.", "No plugins yet. Add them in JARVIS on your computer, under Connections.")) else ui.group(*l.map { o -> val on = o.flag("enabled"); val err = o.s("last_error")
                ui.item(R.drawable.ic_link, o.s("name"), o.s("type") + if (err.isEmpty()) "" else " · $err", ui.toggle(on, o.s("name")) { v -> load({ app.pc.post("/api/plugins/${o.s("id")}/enabled", obj("on" to v)) }, { app.toast(it); plugins() }) {} }, if (!on) C.MUTED else if (err.isEmpty()) C.ACCENT else C.WARN) {
                    load({ app.pc.post("/api/plugins/${o.s("id")}/test", null, 60) as JSONObject }) { r -> ui.sheet(o.s("name"), ui.text(r.s("text"), 15)) } } }.toTypedArray()))
        }
    }
}
