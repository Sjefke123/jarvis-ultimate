package nl.jarvis.app.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import nl.jarvis.app.server.*

fun Kind.icon() = when (this) { Kind.SERVER -> R.drawable.ic_server; Kind.AI -> R.drawable.ic_brain; Kind.DEV -> R.drawable.ic_terminal; Kind.GAMING -> R.drawable.ic_star; Kind.MEDIA -> R.drawable.ic_music; Kind.STORAGE -> R.drawable.ic_folder; Kind.AUTO -> R.drawable.ic_zap; Kind.SECURITY -> R.drawable.ic_lock; Kind.MONITOR -> R.drawable.ic_monitor; Kind.WEB -> R.drawable.ic_globe; Kind.PERSONAL -> R.drawable.ic_app }
fun Health.color() = when (this) { Health.UP -> C.ACCENT; Health.DOWN -> C.BAD; Health.OFF -> C.WARN; else -> 0xFF52625B.toInt() }

/** Opening, checking and controlling an app, shared by the launcher and the page of a server. */
class AppActs(private val s: Screen) {
    private val m = s.m; private val ui = m.ui; private val app = m.app; private fun t(a: String, b: String) = s.t(a, b)
    fun row(a: AppLink, where: String): View = ui.item(a.kind.icon(), a.name, listOf(where, if (app.nl) a.health.nl else a.health.en, if (a.login) t("inloggen nodig", "sign-in needed") else "").filter { it.isNotEmpty() }.joinToString(" · "), ui.row(View(m).apply { background = ui.box(a.health.color(), 5, null); layoutParams = LinearLayout.LayoutParams(ui.dp(9), ui.dp(9)) }, ui.iconButton(R.drawable.ic_menu, t("Meer over ${a.name}", "More about ${a.name}"), C.MUTED) { sheet(a) }, gap = 4)) { open(a) }
    fun open(a: AppLink) { val w = ui.sheet(a.name, ui.text(if (a.tunnel.isNotEmpty()) t("Beveiligde verbinding maken…", "Making a secure connection…") else t("Openen…", "Opening…"), 14, C.MUTED)); s.load({ app.finder.address(a) }, { w.dismiss(); ui.sheet(t("Openen lukt niet", "Can't open"), ui.text(it, 15)) }) { u -> w.dismiss(); try { m.startActivity(app.finder.intent(u)); if (a.login) app.toast(t("${a.name} vraagt om inloggen.", "${a.name} asks you to sign in.")) } catch (e: Exception) { app.toast(t("Er is geen browser op deze telefoon.", "There is no browser on this phone.")) } } }
    fun sheet(a: AppLink) {
        val f = app.finder; val srv = f.host(a); val info = listOfNotNull(a.about.ifEmpty { null }, srv?.let { t("Op ", "On ") + it.name }, a.url, a.container.ifEmpty { null }?.let { "Docker: $it" }, a.unit.ifEmpty { null }?.let { t("Dienst: ", "Service: ") + it }, if (a.tunnel.isNotEmpty()) t("Alleen via SSH bereikbaar; JARVIS regelt dat zelf", "Only reachable through SSH; JARVIS takes care of it") else null, (if (app.nl) a.health.nl else a.health.en) + if (a.checked > 0) " · " + Ago.text(a.checked, System.currentTimeMillis(), app.nl) else "")
        val o = ArrayList<Pair<Triple<String, String, Boolean>, () -> Unit>>(); fun add(n: String, sub: String = "", g: () -> Unit) { o += Triple(n, sub, false) to g }
        add(t("Openen", "Open")) { open(a) }
        add(if (a.favorite) t("Uit favorieten halen", "Remove from favorites") else t("Favoriet maken", "Make favorite")) { f.favorite(a.id, !a.favorite) }
        add(t("Waarom werkt hij niet?", "Why does it not work?"), t("Stap voor stap controleren", "Check step by step")) { diagnose(a) }
        if (f.canControl(a)) { for (x in Finder.Act.entries) add(if (app.nl) x.nl else x.en) { act(a, x) }; add(t("Logboek", "Logs")) { val w = ui.sheet(a.name, ui.note(t("Ophalen…", "Loading…"))); s.load({ f.logs(a) }, { w.dismiss(); ui.sheet(a.name, ui.text(it, 15)) }) { w.dismiss(); ui.sheet(a.name, ui.text(it.takeLast(9000), 12).apply { typeface = Ui.MONO; setTextIsSelectable(true) }) } } }
        add(t("Naam en groep wijzigen", "Change name and group")) { edit(a) }; add(if (a.hidden) t("Weer tonen", "Show again") else t("Verbergen", "Hide")) { f.hide(a.id, !a.hidden) }
        if (a.health == Health.GONE || a.server.isEmpty()) add(t("Uit de lijst halen", "Remove from the list"), t("De app zelf verandert niet", "The app itself does not change")) { f.remove(a.id) }
        val d = ui.sheet(a.name, ui.note(info.joinToString("\n")).apply { setTextIsSelectable(true) }); val c = (d.findViewById<android.view.ViewGroup>(android.R.id.content)!!.getChildAt(0) as android.widget.ScrollView).getChildAt(0) as LinearLayout
        c.addView(ui.group(*o.map { (x, g) -> ui.item(0, x.first, x.second) { d.dismiss(); g() } }.toTypedArray()), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(12) })
    }
    private fun diagnose(a: AppLink) { val w = ui.sheet(a.name, ui.note(t("Controleren…", "Checking…"))); s.load({ val l = ArrayList<String>(); val f = app.finder; f.host(a)?.let { x -> l += if (Web.reachable(x.host, x.port, 4000)) t("✓ ${x.name} is bereikbaar", "✓ ${x.name} is reachable") else t("✗ ${x.name} is niet bereikbaar. Staat hij aan, en staat Tailscale aan?", "✗ ${x.name} is not reachable. Is it on, and is Tailscale on?") }; f.check(a.server.ifEmpty { null }); val now = f.get(a.id) ?: a; if (now.health == Health.OFF) l += t("✗ De app staat uit. Tik op Starten.", "✗ The app is stopped. Tap Start.") else l += try { Web.diagnose(f.address(a), app.nl) } catch (e: SshError) { listOf("✗ ${e.message}") }; l.joinToString("\n") }, { w.dismiss(); ui.sheet(a.name, ui.text(it, 15)) }) { w.dismiss(); ui.sheet(a.name, ui.text(it, 15)) } }
    private fun act(a: AppLink, x: Finder.Act) { val n = app.finder.host(a)?.name ?: ""; ui.confirm("${if (app.nl) x.nl else x.en}: ${a.name}?", t("Op $n. ", "On $n. ") + when (x) { Finder.Act.START -> t("De app gaat weer werken.", "The app works again."); Finder.Act.STOP -> t("De app werkt niet meer tot je hem weer start.", "The app stops working until you start it."); else -> t("De app is even weg en komt terug.", "The app is gone for a moment and comes back.") } + t(" Er gaan geen gegevens verloren.", " No data is lost."), if (app.nl) x.nl else x.en, x != Finder.Act.START) { val w = ui.sheet(t("Bezig…", "Working…"), ui.text(a.name, 14, C.MUTED)); s.load({ app.finder.control(a, x, true) }, { w.dismiss(); ui.sheet(t("Dat lukte niet", "That didn't work"), ui.text(it, 15)) }) { w.dismiss(); app.toast(it) } } }
    fun edit(a: AppLink?) { val n = ui.field(t("Naam", "Name"), a?.name ?: ""); val u = ui.field(t("Webadres, bijvoorbeeld voorbeeld.nl", "Web address, for example example.com"), url = true); var k = a?.kind ?: Kind.WEB; val g = LinearLayout(m); fun draw() { g.removeAllViews(); g.addView(ui.group(ui.item(k.icon(), t("Groep", "Group"), k.title(app.nl), ui.arrow()) { ui.choose(t("Groep", "Group"), Kind.entries.map { Triple(it.title(app.nl), "", it == k) }) { k = Kind.entries[it]; draw() } }), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }; draw(); lateinit var d: android.app.Dialog
        d = ui.sheet(if (a == null) t("Website toevoegen", "Add website") else a.name, *(if (a == null) arrayOf<View>(u) else emptyArray()), n, g, ui.button(t("Opslaan", "Save"), icon = R.drawable.ic_check) { if (a != null) { app.finder.rename(a.id, n.text.toString(), k); d.dismiss() } else { val x = u.text.toString(); val y = n.text.toString(); val z = k; s.load({ app.finder.add(y, x, z) }) { d.dismiss(); app.toast(it.name + if (it.health == Health.UP) t(" toegevoegd", " added") else t(" toegevoegd, maar antwoordt nu niet", " added, but is not answering now")) } } }) }
    /** Asks a server what runs there, with progress on the screen of the caller. */
    fun scan(l: List<ServerInfo>) { for (x in l) s.load({ app.finder.tell(x, app.finder.scan(x)) }, { ui.sheet(x.name, ui.text(it, 15)) }) { app.toast(it) } }
}

/** One place for every app: on servers, own websites and the apps on this phone. */
class AppsScreen(m: MainActivity) : Screen(m) {
    override val title = "Apps"; private lateinit var out: LinearLayout; private lateinit var state: LinearLayout; private var q = ""; private var kind: Kind? = null; private var hidden = false; private val acts by lazy { AppActs(this) }; private lateinit var chips: LinearLayout; private var phone: List<Pair<String, String>> = emptyList()
    override fun build(): View { out = ui.col(gap = 10); state = ui.col(gap = 10); chips = LinearLayout(m); val f = ui.field(t("Zoek een app of website", "Search an app or website")).apply { addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(e: android.text.Editable) { q = e.toString().trim(); draw() }; override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {} }) }
        draw(); return ui.page(f, android.widget.HorizontalScrollView(m).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, state, out).first }
    override fun actions() = listOf(ui.iconButton(R.drawable.ic_plus, t("Website toevoegen", "Add website")) { acts.edit(null) }, ui.iconButton(R.drawable.ic_refresh, t("Servers opnieuw doorzoeken", "Search servers again"), C.MUTED) { search() })
    private fun search() { val l = app.servers.list().filter { it.os == Os.LINUX }; if (l.isEmpty()) app.toast(t("Voeg eerst een server toe bij Servers.", "First add a server under Servers.")) else acts.scan(l) }
    override fun shown() { load({ app.tools.apps() }, {}) { phone = it; draw() }; if (app.finder.list().isNotEmpty() && app.finder.busy.isEmpty()) app.io { app.finder.check() } }
    override fun event(what: String) { if (what == "apps" || what == "servers") draw() }
    private fun draw() {
        val names = app.servers.list().associate { it.id to it.name }; val all = app.finder.list(); val seen = all.filter { hidden || !it.hidden }
        chips.removeAllViews(); val used = seen.map { it.kind }.toSet(); for (k in listOf<Kind?>(null) + Kind.entries.filter { it in used }) chips.addView(ui.chip(k?.title(nl) ?: t("Alles", "All"), k == kind) { kind = k; draw() }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = ui.dp(8) })
        state.removeAllViews(); for ((id, p) in app.finder.busy) state.addView(ui.note(t("Zoekt op ${names[id]}… ", "Searching ${names[id]}… ") + if (p.second > 0) "${p.first}/${p.second}" else "", C.BRIGHT))
        val l = seen.filter { (kind == null || it.kind == kind) && (q.isEmpty() || q.lowercase() in (it.name + " " + it.about + " " + it.url + " " + names[it.server]).lowercase()) }.sortedBy { it.name.lowercase() }; val v = ArrayList<View>(); fun list(title: String, x: List<AppLink>) { if (x.isNotEmpty()) { v += ui.section(title); v += ui.group(*x.map { acts.row(it, names[it.server] ?: Sites.domain(it.url)) }.toTypedArray()) } }
        if (all.isEmpty() && q.isEmpty()) v += ui.empty(R.drawable.ic_app, t("Alle apps op één plek", "All apps in one place"), t("JARVIS zoekt via SSH welke apps op je servers draaien. Hij toont alleen adressen die echt antwoorden.", "JARVIS finds through SSH which apps run on your servers. It only shows addresses that really answer."), *(if (names.isEmpty()) arrayOf(ui.button(t("Server toevoegen", "Add server"), icon = R.drawable.ic_plus) { m.open(ServerEdit(m, null)) }) else arrayOf(ui.button(t("Zoek apps op mijn servers", "Find apps on my servers"), icon = R.drawable.ic_search) { search() })))
        list(t("Favorieten", "Favorites"), l.filter { it.favorite }); for (k in Kind.entries) list(k.title(nl), l.filter { it.kind == k && !it.favorite })
        if (q.isNotEmpty()) { app.servers.list().filter { q.lowercase() in it.name.lowercase() }.takeIf { it.isNotEmpty() }?.let { x -> v += ui.section("Servers"); v += ui.group(*x.map { s -> ui.item(R.drawable.ic_server, s.name, s.host, ui.arrow()) { m.open(PhoneServer(m, s.id)) } }.toTypedArray()) }
            phone.filter { q.lowercase() in it.first.lowercase() }.take(20).takeIf { it.isNotEmpty() }?.let { x -> v += ui.section(t("Op deze telefoon", "On this phone")); v += ui.group(*x.map { p -> ui.item(R.drawable.ic_phone, p.first, "", ui.arrow()) { app.packageManager.getLaunchIntentForPackage(p.second)?.let { m.startActivity(it) } } }.toTypedArray()) }; if (v.isEmpty()) v += ui.note(t("Niets gevonden voor “$q”.", "Nothing found for “$q”.")) }
        val n = all.count { it.hidden }; if (n > 0) v += ui.button(if (hidden) t("Verborgen apps niet tonen", "Don't show hidden apps") else t("Verborgen apps tonen ($n)", "Show hidden apps ($n)"), false) { hidden = !hidden; draw() }
        out.removeAllViews(); v.forEachIndexed { i, x -> out.addView(x, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (i > 0) topMargin = ui.dp(10) }) }
    }
}

/** Lines over time in percent, with gaps where the server did not answer. */
class Graph(c: android.content.Context, private val l: List<Point>, private val from: Long, private val to: Long, private val f: (Point) -> Double, private val color: Int) : View(c) {
    private val d = resources.displayMetrics.density; private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 2 * d; strokeJoin = Paint.Join.ROUND }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (96 * d).toInt())
    override fun onDraw(c: Canvas) { val top = 6 * d; val h = height - top - 2 * d
        fun y(v: Double) = (top + h * (1 - v.coerceIn(0.0, 100.0) / 100)).toFloat()
        p.style = Paint.Style.STROKE; p.color = C.LINE; p.strokeWidth = d; for (v in listOf(0.0, 50.0, 100.0)) c.drawLine(0f, y(v), width.toFloat(), y(v), p)
        p.strokeWidth = 2 * d; p.color = color; val path = Path(); var on = false; val gap = maxOf((to - from) / 40, 3 * 60_000L); var last = 0L; for (x in l) { val px = ((x.at - from).toDouble() / (to - from) * width).toFloat(); if (!x.up) { on = false; continue }; if (!on || x.at - last > gap) { path.moveTo(px, y(f(x))); path.lineTo(px + d, y(f(x))) } else path.lineTo(px, y(f(x))); on = true; last = x.at }; c.drawPath(path, p) }
}
class GraphScreen(m: MainActivity, private val id: String) : Screen(m) {
    private val s get() = app.servers.list().firstOrNull { it.id == id }; override val title = s?.name ?: "Server"; private lateinit var out: LinearLayout; private var hours = 24
    override fun build(): View { out = ui.col(gap = 10); draw(); return ui.page(out).first }
    override fun event(what: String) { if (what == "servers.status" || what == "auto") draw() }
    private fun draw() { val x = s ?: return; val to = System.currentTimeMillis(); val from = to - hours * 3_600_000L; val h = hours; load({ app.watch.points(id, h) to app.watch.report(x, h) }) { (l, r) -> val on = app.auto.list().any { it.action == "servers" && it.enabled && (it.args.optString("server").let { a -> a.isEmpty() || a == id }) }
        val row = LinearLayout(m); for ((n, w) in listOf(1 to t("1 uur", "1 hour"), 24 to t("Dag", "Day"), 168 to t("Week", "Week"), 720 to t("Maand", "Month"))) row.addView(ui.chip(w, n == hours) { hours = n; draw() }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = ui.dp(8) })
        fun g(n: String, c: Int, f: (Point) -> Double) = ui.card(ui.row(ui.grow(ui.text(n, 14, C.MUTED)), ui.text(l.lastOrNull { it.up }?.let { "${f(it).toInt()}%" } ?: "–", 16, C.TEXT, true)), Graph(m, l, from, to, f, c).apply { contentDescription = "$n: " + r })
        out.swap(row, *(if (on) emptyArray() else arrayOf<View>(ui.card(ui.text(t("Deze server wordt nog niet bewaakt", "This server is not watched yet"), 16, C.TEXT, true), ui.note(t("JARVIS kijkt dan elk kwartier en geeft een melding als er iets stopt of vol raakt.", "JARVIS then looks every fifteen minutes and warns you when something stops or fills up.")), ui.button(t("Bewaak deze server", "Watch this server"), icon = R.drawable.ic_shield) { load({ app.auto.save(null, t("Bewaak ", "Watch ") + x.name, Moment.every(15), "servers", obj("server" to id)) }) { app.toast(t("${x.name} wordt bewaakt", "${x.name} is being watched")); draw() } }))),
            g(t("Processor", "Processor"), C.ACCENT) { it.cpu }, g(t("Geheugen", "Memory"), 0xFF5BB8F0.toInt()) { it.ram }, g(t("Schijf", "Disk"), 0xFFE0B04A.toInt()) { it.disk }, ui.card(ui.text(r, 14, C.MUTED))) } }
}
