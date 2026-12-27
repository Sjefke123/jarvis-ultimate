package nl.jarvis.app.ui

import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.ai.Provider
import nl.jarvis.app.data.newId
import nl.jarvis.app.logic.Preset
import nl.jarvis.app.logic.Route
import nl.jarvis.app.logic.Source
import nl.jarvis.app.net.ApiError

private class Way(val key: String, val icon: Int, val title: String, val sub: String)
private fun ways(m: MainActivity): List<Way> { val app = m.app; fun t(a: String, b: String) = if (app.nl) a else b
    return listOfNotNull(
    Way("auto", R.drawable.ic_zap, t("Automatisch", "Automatic"), if (app.prefs.paired) t("Eerst je computer. Anders: met wifi online, zonder wifi op je telefoon", "Your computer first. Otherwise online with wifi, on your phone without") else t("Met wifi online, zonder wifi op je telefoon", "Online with wifi, on your phone without")),
    Way("online", R.drawable.ic_globe, t("Alleen online", "Only online"), t("Alleen de API's die jij aanvinkt", "Only the APIs you tick")),
    Way("phone", R.drawable.ic_cpu, t("Alleen op je telefoon", "Only on your phone"), t("Werkt zonder internet. Niets verlaat je telefoon", "Works without internet. Nothing leaves your phone")),
    if (app.prefs.paired) Way("pc", R.drawable.ic_monitor, t("Alleen mijn computer", "Only my computer"), app.pc.host) else null) }
/** The same choice behind the name at the top of the conversation. */
fun pickRoute(m: MainActivity, done: () -> Unit) { val w = ways(m); val app = m.app; val nl = app.nl
    m.ui.choose(if (nl) "Welke AI geeft antwoord?" else "Which AI answers?", w.map { Triple(it.title, it.sub, app.prefs.route == it.key) } + Triple(if (nl) "API's aanvinken" else "Tick APIs", if (nl) "FreeLLMAPI, Gemini, Groq en meer" else "FreeLLMAPI, Gemini, Groq and more", false)) { i -> if (i < w.size) { app.prefs.route = w[i].key; app.changed("models"); done() } else m.open(SourcesScreen(m)) } }

/** Which AI answers: online services with a tick, the model on the phone, or both by turns. */
class SourcesScreen(m: MainActivity) : Screen(m) {
    override val title get() = t("AI kiezen", "Choose AI"); private lateinit var box: LinearLayout
    override fun build(): View { box = ui.col(gap = 10); draw(); return ui.page(box).first }
    override fun shown() = draw()
    override fun event(what: String) { if (what in setOf("net", "models", "pc", "battery")) draw() }
    private fun draw() {
        val p = app.prefs; val l = app.link(); val mine = p.sources; val v = ArrayList<View>(); val have = app.local.installed()
        val net = when { l.wifi && l.net -> t("Je hebt nu wifi.", "You have wifi now."); l.mobile && l.net -> t("Je hebt nu mobiele data, geen wifi.", "You are on mobile data now, not wifi."); l.any -> t("Verbonden, maar er is geen internet.", "Connected, but there is no internet."); else -> t("Je hebt nu geen internet.", "You have no internet now.") }
        val now = ui.text("…", 16, C.TEXT, true); app.io { val s = app.brain.current(); app.main.post { now.text = t("Nu: ", "Now: ") + s } }
        v += ui.card(now, ui.note(net), gap = 4)
        v += ui.group(*ways(m).map { w -> ui.item(w.icon, w.title, w.sub, if (p.route == w.key) ui.icon(R.drawable.ic_check, C.BRIGHT, 20) else null) { p.route = w.key; app.changed("models") } }.toTypedArray())
        v += ui.section(t("Online AI", "Online AI"))
        v += ui.note(t("Zet aan wat JARVIS mag gebruiken. Doet de bovenste het niet, dan pakt hij de volgende.", "Turn on what JARVIS may use. If the top one fails, he takes the next one."))
        val rows = mine.map { s -> val bad = app.brain.trouble(s.id)
            ui.item(0, s.name, if (!s.on) t("Uit", "Off") else bad.ifEmpty { s.model.ifEmpty { "auto" } }, ui.toggle(s.on, s.name) { on -> put(s.copy(on = on)) }) { m.open(SourceScreen(m, s, null)) } } +
            Route.known.filter { k -> mine.none { it.name == k.name } }.map { k -> ui.item(0, k.name, if (nl) k.nl else k.en, ui.toggle(false, k.name) { m.open(SourceScreen(m, null, k)) }) { m.open(SourceScreen(m, null, k)) } } +
            ui.item(0, t("Een andere", "Another one"), t("Elk adres dat werkt zoals OpenAI", "Any address that works like OpenAI"), ui.arrow()) { m.open(SourceScreen(m, null, null)) }
        v += ui.group(*rows.toTypedArray())
        v += ui.group(ui.switchItem(0, t("Online ook met mobiele data", "Online also over mobile data"), t("Uit: zonder wifi antwoordt eerst je telefoon. Lukt dat niet, dan toch online.", "Off: without wifi your phone answers first. If it can't, online is still used."), p.mobileAi) { p.mobileAi = it; app.changed("models") })
        v += ui.section(t("AI op je telefoon", "AI on your phone"))
        v += ui.group(ui.item(R.drawable.ic_cpu, if (have.isEmpty()) t("Nog geen model", "No model yet") else have.joinToString(", ") { it.name }, if (!app.local.available) t("Deze telefoon kan dat niet", "This phone can't do that") else if (have.isEmpty()) t("Haal er een op. Anders werkt JARVIS niet zonder internet", "Fetch one. Otherwise JARVIS won't work without internet") else t("Klaar voor als er geen internet is", "Ready for when there is no internet"), ui.arrow(), if (have.isEmpty()) C.WARN else C.ACCENT) { m.open(if (have.isEmpty()) SpeedScreen(m) else ModelsScreen(m)) })
        box.swap(*v.toTypedArray())
    }
    private fun put(s: Source) { app.prefs.sources = app.prefs.sources.map { if (it.id == s.id) s else it }; app.changed("models") }
}

/** One online AI: its address, key and model. */
class SourceScreen(m: MainActivity, private var src: Source?, private val known: Preset?) : Screen(m) {
    override val title get() = src?.name ?: known?.name ?: t("Online AI toevoegen", "Add online AI")
    override fun build(): View {
        val s0 = src; val k0 = known ?: Route.known.firstOrNull { it.name == s0?.name }; val home = k0?.url?.startsWith("http://") == true
        val name = ui.field(t("Naam", "Name"), s0?.name ?: ""); val url = ui.field("https://…/v1", s0?.url ?: k0?.url ?: "https://", url = true); val has = s0 != null && app.secrets.has(s0.secret); val out = ui.col(gap = 10)
        val key = ui.field(if (has) t("Sleutel is bewaard. Laat leeg om te houden", "Key is saved. Leave empty to keep it") else t("Plak hier je sleutel", "Paste your key here"), secret = true); val v = ArrayList<View>()
        if (k0 == null) { v += ui.section(t("Naam", "Name")); v += name }
        if (k0 == null || home) { v += ui.section(t("Adres", "Address")); v += url; if (home) v += ui.note(t("Zet hier het adres van je eigen pc of server.", "Put the address of your own PC or server here.")) }
        v += ui.section(t("API-sleutel", "API key")); v += key
        if (k0 != null && k0.keyUrl.isNotEmpty()) v += ui.button(if (home) t("Uitleg openen", "Open instructions") else t("Sleutel ophalen", "Get a key"), false, icon = R.drawable.ic_globe) { try { m.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(k0.keyUrl))) } catch (_: Exception) { app.toast(k0.keyUrl) } }
        v += ui.note(t("De sleutel staat versleuteld op je telefoon. Hij gaat alleen naar deze AI.", "The key is stored encrypted on your phone. It only goes to this AI."))
        v += ui.button(t("Testen en aanzetten", "Test and turn on"), icon = R.drawable.ic_check) {
            val u = Route.address(url.text.toString()); val old = src; val k = key.text.toString().trim().ifEmpty { if (old != null && old.host == Source("", "", u, "").host) app.secrets[old.secret] ?: "" else "" }
            val n = (k0?.name ?: name.text.toString().trim()).ifEmpty { Uri.parse(u).host ?: "Online" }; out.swap(ui.note(t("Verbinden…", "Connecting…")))
            load({ if (!Regex("^https?://[^\\s/]+.*").matches(u)) throw ApiError(0, t("Dit adres klopt niet.", "This address is not right.")); val ai = Provider(n, u, k); val l = ai.models(); ai.check(old?.model?.takeIf { it in l } ?: Route.suggest(l)); l }, { out.swap(ui.card(ui.row(ui.icon(R.drawable.ic_x, C.BAD), ui.grow(ui.text(it, 15))))) }) { l ->
                val s = Source(old?.id ?: newId("ai"), n, u, old?.model?.takeIf { it in l } ?: Route.suggest(l), true); app.secrets[s.secret] = k
                app.prefs.sources = if (old == null) app.prefs.sources + s else app.prefs.sources.map { if (it.id == s.id) s else it }; src = s; app.brain.worked(s); app.changed("models"); pick(out, l) } }
        v += out
        if (s0 != null) { if (app.prefs.sources.firstOrNull()?.id != s0.id) v += ui.button(t("Deze als eerste gebruiken", "Use this one first"), false) { app.prefs.sources = app.prefs.sources.sortedBy { it.id != s0.id }; app.changed("models"); app.toast(t("${s0.name} gaat nu voor.", "${s0.name} now goes first.")); m.back() }
            v += ui.button(t("Verwijderen", "Remove"), false, true) { ui.confirm(t("${s0.name} verwijderen?", "Remove ${s0.name}?"), t("De sleutel gaat ook weg.", "The key is removed too."), t("Verwijderen", "Remove"), true) { app.prefs.sources = app.prefs.sources.filter { it.id != s0.id }; app.secrets[s0.secret] = null; app.changed("models"); m.back() } } }
        return ui.page(*v.toTypedArray()).first
    }
    private fun pick(out: LinearLayout, l: List<String>) { val s = src ?: return; out.swap(ui.row(ui.icon(R.drawable.ic_check, C.ACCENT), ui.grow(ui.text(t("Het werkt. ${s.name} staat aan.", "It works. ${s.name} is on."), 15))), ui.section(t("Model", "Model")), ui.group(*(listOf(s.model) + l.filter { it != s.model }).filter { it.isNotEmpty() }.take(150).map { x -> ui.item(0, x, "", if (x == s.model) ui.icon(R.drawable.ic_check, C.BRIGHT, 20) else null) { src = s.copy(model = x); app.prefs.sources = app.prefs.sources.map { if (it.id == s.id) s.copy(model = x) else it }; app.changed("models"); pick(out, l) } }.toTypedArray())) }
}
