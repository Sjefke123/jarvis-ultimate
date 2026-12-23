package nl.jarvis.app.server

import android.content.Context
import android.content.Intent
import android.net.Uri
import nl.jarvis.app.App
import nl.jarvis.app.data.newId
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** What is known about an app right now. Only a real check makes it [UP]. */
enum class Health(val nl: String, val en: String) { UP("Werkt", "Working"), DOWN("Antwoordt niet", "Not answering"), OFF("Staat uit", "Stopped"), GONE("Niet meer gevonden", "No longer found"), UNKNOWN("Nog niet gecontroleerd", "Not checked yet") }

/** One app in the launcher. [tunnel] is the address on the server itself when this phone can only get there through SSH. */
data class AppLink(val id: String, val server: String, val name: String, val kind: Kind, val about: String, val url: String, val port: Int, val source: String, val container: String = "", val unit: String = "", val tunnel: String = "", val health: Health = Health.UNKNOWN, val checked: Long = 0, val favorite: Boolean = false, val hidden: Boolean = false, val login: Boolean = false, val project: String = "", val image: String = "", val deck: String = "", val own: Boolean = false) {
    fun json() = obj("id" to id, "server" to server, "name" to name, "kind" to kind.name, "about" to about, "url" to url, "port" to port, "source" to source, "container" to container, "unit" to unit, "tunnel" to tunnel, "health" to health.name, "checked" to checked, "favorite" to favorite, "hidden" to hidden, "login" to login, "project" to project, "image" to image, "deck" to deck, "own" to own)
    companion object { fun of(o: JSONObject) = AppLink(o.s("id"), o.s("server"), o.s("name"), Kind.of(o.s("kind")), o.s("about"), o.s("url"), o.optInt("port"), o.s("source"), o.s("container"), o.s("unit"), o.s("tunnel"), Health.entries.firstOrNull { it.name == o.s("health") } ?: Health.UNKNOWN, o.optLong("checked"), o.optBoolean("favorite"), o.optBoolean("hidden"), o.optBoolean("login"), o.s("project"), o.s("image"), o.s("deck"), o.optBoolean("own")) }
}

/** Finds, remembers, checks, opens and controls the apps on the user's servers. Passwords never come here. */
class Finder(private val app: App) {
    private val sp = app.getSharedPreferences("apps", Context.MODE_PRIVATE); private val pool = Executors.newFixedThreadPool(12) { Thread(it, "apps").apply { isDaemon = true } }
    private fun t(a: String, b: String) = if (app.nl) a else b
    @Volatile private var mem: List<AppLink>? = null
    fun list(): List<AppLink> = mem ?: synchronized(this) { mem ?: JSONArray(sp.getString("list", "[]")).list().map(AppLink::of).also { mem = it } }
    @Synchronized private fun edit(f: (List<AppLink>) -> List<AppLink>) { val l = f(list()); mem = l; sp.edit().putString("list", JSONArray(l.map { it.json() }).toString()).apply(); app.changed("apps") }
    private fun put(id: String, f: (AppLink) -> AppLink) = edit { l -> l.map { if (it.id == id) f(it) else it } }
    fun get(id: String) = list().firstOrNull { it.id == id }
    fun host(a: AppLink): ServerInfo? = app.servers.list().firstOrNull { it.id == a.server }
    fun favorite(id: String, on: Boolean) = put(id) { it.copy(favorite = on) }
    fun hide(id: String, on: Boolean) = put(id) { it.copy(hidden = on) }
    fun rename(id: String, name: String, kind: Kind) = put(id) { it.copy(name = name.trim().take(60).ifEmpty { it.name }, kind = kind, own = true) }
    fun remove(id: String) = edit { l -> l.filter { it.id != id } }
    /** Apps of a server that was removed go with it. */
    fun clean() { val ids = app.servers.list().map { it.id }.toSet(); if (list().any { it.server.isNotEmpty() && it.server !in ids }) edit { l -> l.filter { it.server.isEmpty() || it.server in ids } } }

    /** By name, also misspelled; [server] narrows it down. Apps that are gone are only found when nothing else fits. */
    fun find(q: String, server: String = ""): AppLink? {
        val l = list().filter { !it.hidden && (server.isEmpty() || it.server == server) }.sortedWith(compareBy({ it.health == Health.GONE }, { !it.favorite }, { it.name.length })); val n = fold(q); if (n.isEmpty()) return null
        return l.firstOrNull { fold(it.name) == n } ?: l.firstOrNull { fold(it.name).startsWith(n) } ?: (if (n.length >= 4) l.firstOrNull { n in fold(it.name) || fold(it.name).length >= 4 && fold(it.name) in n } else null) ?: Mend.best(q, l.map { it.name })?.let { l[it] }
    }
    private fun fold(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^a-z0-9]"), "")

    // ---- searching ---------------------------------------------------------------------------------------------------------
    class Report(val found: Int, val fresh: Int, val tunnel: Int, val silent: List<String>, val note: String)
    /** Progress of a running search: server id to (done, total). */
    val busy = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Int>>()

    fun inventory(s: ServerInfo): Inventory {
        if (s.os != Os.LINUX) throw SshError(t("Apps zoeken werkt nu op Linux-servers. ${s.name} is ${s.os.title}.", "Finding apps works on Linux servers for now. ${s.name} is ${s.os.title}.")); val m = app.servers.machine(s)
        val x = m.script(AppScan.SCRIPT, 90_000); if (x.timedOut) throw SshError(t("${s.name} deed te lang over het zoeken.", "${s.name} took too long.")); var out = x.out
        // This user may not talk to Docker directly; the same question then goes through sudo, if that is set up.
        if (Regex("^!.*permission denied", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)).containsMatchIn(out)) try { val d = m.dockerRows(); out = out.replace(Regex("(?s)@docker\n.*?\n@ports")) { "@docker\n$d\n@ports" } } catch (_: SshError) {}
        val i = AppScan.parse(out, s.port) ?: throw SshError(t("${s.name} gaf geen bruikbaar antwoord.", "${s.name} gave no usable answer.")); sp.edit().putString("inv:${s.id}", keep(i).toString()).apply(); return i
    }
    private fun keep(i: Inventory) = obj("at" to System.currentTimeMillis(), "os" to i.os, "host" to i.host, "docker" to i.docker, "tools" to JSONArray(i.tools.map { obj("name" to it.name, "version" to it.version, "path" to it.path) }), "units" to JSONArray(i.units), "projects" to JSONObject(i.projects.mapValues { JSONArray(it.value) }), "stopped" to JSONArray(i.stopped), "folders" to JSONArray(i.folders), "packages" to i.packages, "ips" to JSONArray(i.addresses), "helpers" to JSONArray(i.helpers), "sites" to JSONArray(i.sites.map { obj("domain" to it.domain, "https" to it.https, "port" to it.port, "from" to it.from) }))
    /** What was found on this server the last time, for the knowledge page and the AI. */
    fun known(id: String): JSONObject? = sp.getString("inv:$id", null)?.let { JSONObject(it) }

    /** Looks what runs on a server and stores only addresses where a website really answered. */
    fun scan(s: ServerInfo): Report {
        if (busy.putIfAbsent(s.id, 0 to 0) != null) throw SshError(t("JARVIS zoekt al op ${s.name}.", "JARVIS is already searching ${s.name}.")); app.changed("apps")
        try {
            val inv = inventory(s); val target = app.servers.target(s); val groups = inv.spots.groupBy { it.container.ifEmpty { "p${it.port}" } }.values.toList(); var done = 0; busy[s.id] = 0 to groups.size; app.changed("apps"); val silent = ArrayList<String>(); val now = System.currentTimeMillis()
            class Try(val spot: Spot, val hit: Web.Hit?, val direct: Boolean, val open: Boolean)
            fun test(x: Spot): Try { if (!x.local && Web.reachable(s.host, x.port)) return Try(x, Web.probe(s.host, x.port) ?: if (x.container.isNotEmpty()) Web.probe(s.host, x.port, 9000) else null, true, true)
                val a = x.address.let { if (it in setOf("*", "0.0.0.0", "::", "")) "127.0.0.1" else it }; val p = try { Ssh.forward(target, a, x.port) } catch (_: SshError) { return Try(x, null, false, false) }; return Try(x, Web.probe("127.0.0.1", p, 7000), false, false) }
            val fresh = groups.map { g -> pool.submit(Callable {
                val r = g.map { test(it) }; val web = r.filter { it.hit != null }.sortedWith(compareBy({ !it.direct }, { it.hit!!.title.isEmpty() }, { it.spot.port })); val out = ArrayList<AppLink>()
                fun link(x: Try, name: String): AppLink { val site = AppScan.domain(inv.sites, x.spot.port); val hit = x.hit; val real = site?.let { Web.site(it.domain, it.https) }; val k = Known.title(name)
                    return AppLink("", s.id, name, if (x.spot.kind != Kind.WEB) x.spot.kind else k?.kind ?: Kind.WEB, x.spot.about.ifEmpty { k?.about.orEmpty() }, real?.url ?: ((hit?.url?.substringBefore("://") ?: "http") + "://${Web.name(s.host)}:${x.spot.port}"), x.spot.port, if (x.spot.container.isNotEmpty()) "docker" else "poort", x.spot.container, unitOf(inv, x.spot), if (real == null && !x.direct) (x.spot.address.let { if (it in setOf("*", "0.0.0.0", "::", "")) "127.0.0.1" else it } + ":" + x.spot.port) else "", if (hit != null) Health.UP else Health.DOWN, now, login = hit?.login == true, project = x.spot.project, image = x.spot.image) }
                if (web.isNotEmpty()) { val a = web[0]; val title = AppScan.short(a.hit!!.title); out += link(a, a.spot.name.ifEmpty { Known.title(title)?.name?.ifEmpty { null } ?: title.ifEmpty { a.spot.process.ifEmpty { null }?.let { Known.pretty(it) } ?: "Poort ${a.spot.port}" } })
                    // A second port only counts when something else is on it.
                    for (e in web.drop(1).filter { it.hit!!.title.isNotEmpty() && it.hit.title != a.hit.title }.distinctBy { it.hit!!.title }) out += link(e, e.spot.name.ifEmpty { AppScan.short(e.hit!!.title) } + " (${AppScan.short(e.hit!!.title)})") }
                else r.firstOrNull { it.spot.known && it.spot.container.isNotEmpty() }?.let { out += link(it, it.spot.name); synchronized(silent) { silent += it.spot.name } }
                synchronized(busy) { busy[s.id] = ++done to groups.size }; app.changed("apps"); out }) }.flatMap { try { it.get() } catch (e: java.util.concurrent.ExecutionException) { emptyList() } }
            // Names in a reverse proxy that lead to something else than the apps above, such as another machine; only when they answer.
            val more = inv.sites.filter { x -> fresh.none { Sites.domain(it.url) == x.domain } }.take(40).map { x -> pool.submit(Callable { Web.site(x.domain, x.https)?.let { h -> val title = AppScan.short(h.title); val k = Known.title(title.ifEmpty { x.domain }); AppLink("", s.id, k?.name?.ifEmpty { null } ?: title.ifEmpty { x.domain }, k?.kind ?: Kind.WEB, k?.about.orEmpty(), h.url, x.port ?: 0, x.from, health = Health.UP, checked = now, login = h.login) } }) }.mapNotNull { try { it.get() } catch (e: java.util.concurrent.ExecutionException) { null } }.distinctBy { it.url }
            val all = fresh + more; var n = 0
            edit { old -> val mine = old.filter { it.server == s.id }.toMutableList(); val next = all.map { a -> val o = mine.firstOrNull { it.container.isNotEmpty() && it.container == a.container && it.port == a.port } ?: mine.firstOrNull { it.port == a.port && a.port > 0 } ?: mine.firstOrNull { it.url == a.url }; if (o == null) { n++; a.copy(id = newId("app")) } else { mine.remove(o); a.copy(id = o.id, name = if (o.own || o.deck.isNotEmpty()) o.name else a.name, kind = if (o.own) o.kind else a.kind, favorite = o.favorite, hidden = o.hidden, deck = o.deck, own = o.own) } }
                // Not found any more: kept and marked, so a stopped app does not silently disappear.
                old.filter { it.server != s.id } + next + mine.map { if (it.source == "eigen") it else it.copy(health = if (it.container.isNotEmpty() && it.container in inv.stopped) Health.OFF else Health.GONE, checked = now) } }
            val note = when { inv.docker == "none" -> t("Docker staat niet op deze server.", "Docker is not on this server."); inv.docker.contains("denied", true) -> t("JARVIS mag Docker hier niet bekijken. Zet bij deze server het sudo-wachtwoord erbij, dan kan het wel.", "JARVIS may not look at Docker here. Add the sudo password for this server to allow it."); inv.docker.isNotEmpty() -> "Docker: ${inv.docker.take(160)}"; else -> "" }
            return Report(all.size, n, all.count { it.tunnel.isNotEmpty() }, silent, note)
        } finally { busy.remove(s.id); app.changed("apps") }
    }
    /** The systemd unit that belongs to a program, when the name is the same. Without that no start or stop button. */
    private fun unitOf(i: Inventory, x: Spot): String = if (x.container.isNotEmpty() || x.process.isEmpty()) "" else i.units.firstOrNull { it.removeSuffix(".service").equals(x.process, true) } ?: i.units.firstOrNull { it.startsWith(x.process, true) } ?: ""

    fun tell(s: ServerInfo, r: Report): String = (if (r.found == 0) t("Geen apps gevonden op ${s.name}.", "No apps found on ${s.name}.") else t("${r.found} ${if (r.found == 1) "app" else "apps"} gevonden op ${s.name}", "Found ${r.found} ${if (r.found == 1) "app" else "apps"} on ${s.name}") + (if (r.fresh > 0) t(", ${r.fresh} nieuw", ", ${r.fresh} new") else "") + ".") + (if (r.tunnel > 0) t(" ${r.tunnel} via de beveiligde SSH-verbinding, omdat je telefoon er niet rechtstreeks bij kan.", " ${r.tunnel} through the secure SSH connection, because your phone can't reach them directly.") else "") + (if (r.silent.isNotEmpty()) t(" Antwoordt nu niet: ", " Not answering now: ") + r.silent.joinToString(", ") + "." else "") + (if (r.note.isNotEmpty()) " " + r.note else "")

    // ---- state -------------------------------------------------------------------------------------------------------------
    /** Checks every app again. Returns the ones that worked before and don't any more. */
    fun check(server: String? = null): List<AppLink> {
        val before = list().filter { server == null || it.server == server }; val now = System.currentTimeMillis()
        val facts = before.map { it.server }.filter { it.isNotEmpty() }.distinct().map { id -> id to pool.submit(Callable { app.servers.list().firstOrNull { it.id == id }?.let { s -> try { app.servers.machine(s).alive() } catch (_: SshError) { null } } }) }.associate { (id, f) -> id to try { f.get() } catch (_: Exception) { null } }
        val res = before.map { a -> pool.submit(Callable { val f = facts[a.server]; val h = when {
            a.container.isNotEmpty() && f != null && f.first.isNotEmpty() && f.first[a.container] != "running" -> if (a.container in f.first) Health.OFF else Health.GONE
            a.tunnel.isNotEmpty() -> if (f == null) Health.DOWN else if (a.port in f.second) Health.UP else Health.DOWN
            else -> if (Web.answers(a.url) || Web.answers(a.url)) Health.UP else if (a.health == Health.GONE) Health.GONE else Health.DOWN }; a.id to h }) }.mapNotNull { try { it.get() } catch (_: Exception) { null } }.toMap()
        edit { l -> l.map { a -> res[a.id]?.let { a.copy(health = it, checked = now) } ?: a } }; return before.filter { it.health == Health.UP && res[it.id] != null && res[it.id] != Health.UP && !it.hidden }.mapNotNull { get(it.id) }
    }

    // ---- opening and controlling -------------------------------------------------------------------------------------------
    /** The address that works from this phone at this moment: direct, or through SSH with a name of its own, so sign-ins of apps don't mix. */
    fun address(a: AppLink): String {
        val (h, p) = Web.parts(a.url) ?: return a.url; val s = host(a); if (a.tunnel.isEmpty() && (s == null || h != s.host || Web.reachable(h, p, 2500))) return a.url; s ?: return a.url
        val to = a.tunnel.ifEmpty { "127.0.0.1:$p" }; val local = Ssh.forward(app.servers.target(s), to.substringBeforeLast(':').removeSurrounding("[", "]"), to.substringAfterLast(':').toInt()); val u = Uri.parse(a.url)
        val slug = a.name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "app" }; return "${u.scheme}://$slug.localhost:$local${u.encodedPath.orEmpty()}${u.encodedQuery?.let { "?$it" }.orEmpty()}${u.encodedFragment?.let { "#$it" }.orEmpty()}"
    }
    fun intent(url: String): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    enum class Act(val id: String, val nl: String, val en: String) { START("start", "Starten", "Start"), STOP("stop", "Stoppen", "Stop"), RESTART("restart", "Opnieuw starten", "Restart") }
    fun canControl(a: AppLink) = a.container.isNotEmpty() || a.unit.isNotEmpty()
    /** The question shows what happens, where, what to expect and whether a backup is needed. */
    fun control(a: AppLink, act: Act, sure: Boolean): String {
        val s = host(a) ?: throw SshError(t("Deze app hoort niet bij een server op de telefoon.", "This app does not belong to a server on this phone.")); if (!canControl(a)) throw SshError(t("JARVIS weet niet welke dienst bij ${a.name} hoort, dus starten of stoppen kan hier niet.", "JARVIS doesn't know which service belongs to ${a.name}, so it can't be started or stopped here."))
        val what = "${act.id} ${if (a.container.isNotEmpty()) "container ${a.container}" else a.unit}"
        val detail = t("Wat: ${a.name} ${when (act) { Act.START -> "starten"; Act.STOP -> "stoppen"; Act.RESTART -> "opnieuw starten" }} (${a.container.ifEmpty { a.unit }})\nWaar: ${s.name}\nGevolg: ${when (act) { Act.START -> "de app gaat weer werken"; Act.STOP -> "de app werkt niet meer tot je hem weer start"; Act.RESTART -> "de app is even weg en komt terug" }}\nKopie nodig: nee, er worden geen gegevens gewijzigd", "What: ${act.id} ${a.name} (${a.container.ifEmpty { a.unit }})\nWhere: ${s.name}\nResult: ${when (act) { Act.START -> "the app works again"; Act.STOP -> "the app stops working until you start it"; Act.RESTART -> "the app is gone for a moment and comes back" }}\nBackup needed: no, no data is changed")
        val r = app.servers.access.service(s, what, detail, sure) { it.control(a.container, a.unit, act.id) }
        Thread.sleep(1500); check(s.id); return r
    }
    fun logs(a: AppLink, lines: Int = 120): String { val s = host(a) ?: throw SshError(t("Deze app hoort niet bij een server op de telefoon.", "This app does not belong to a server on this phone.")); if (!canControl(a)) throw SshError(t("Van deze app is geen logboek bekend.", "No log is known for this app.")); return app.servers.machine(s).logs(a.unit, a.container, lines) }

    /** A website of the user's own choice, stored after it answered. */
    fun add(name: String, address: String, kind: Kind): AppLink { val url = Sites.url(address) ?: address.trim().takeIf { Web.parts(it) != null && it.contains("://") } ?: throw SshError(t("Vul een geldig webadres in.", "Fill in a valid web address.")); val (h, p) = Web.parts(url)!!; val up = Web.answers(url) || address.trim().let { !it.contains("://") } && Web.probe(h, p) != null
        val a = AppLink(newId("app"), "", name.trim().take(60).ifEmpty { Sites.domain(url) }, kind, "", url, p, "eigen", health = if (up) Health.UP else Health.DOWN, checked = System.currentTimeMillis(), own = true); edit { l -> l.filter { it.url != url || it.source != "eigen" } + a }; return a }
    /** Apps from ServerDeck keep their name, group and star, and remember which card they are there. */
    fun adopt(l: List<AppLink>) = edit { old -> val rest = old.toMutableList(); val add = l.map { a -> val o = rest.firstOrNull { it.deck.isNotEmpty() && it.deck == a.deck } ?: rest.firstOrNull { it.server == a.server && a.port > 0 && it.port == a.port } ?: rest.firstOrNull { it.url == a.url }; if (o == null) a.copy(id = newId("app")) else { rest.remove(o); o.copy(name = a.name, kind = a.kind, about = a.about.ifEmpty { o.about }, favorite = a.favorite || o.favorite, hidden = a.hidden, deck = a.deck, container = o.container.ifEmpty { a.container }, tunnel = o.tunnel.ifEmpty { a.tunnel }) } }; rest + add }

    /** For the AI and spoken questions: short, without addresses of other people's networks beyond the user's own list. */
    fun describe(q: String): String { val names = app.servers.list().associate { it.id to it.name }; val l = list().filter { !it.hidden && (q.isBlank() || q.lowercase() in (it.name + " " + it.about + " " + it.kind.nl + " " + it.kind.en + " " + names[it.server]).lowercase()) }; if (l.isEmpty()) return if (list().isEmpty()) t("Er zijn nog geen apps bekend. Laat JARVIS eerst een server doorzoeken.", "No apps are known yet. Let JARVIS search a server first.") else t("Geen app gevonden die daarbij past.", "No app matches that.")
        return l.sortedWith(compareBy({ it.server }, { it.name.lowercase() })).take(80).joinToString("\n") { "${it.name} (${names[it.server] ?: "web"}): ${if (app.nl) it.health.nl else it.health.en}, ${it.url}${if (it.login) t(", vraagt om inloggen", ", asks to sign in") else ""}${if (it.tunnel.isNotEmpty()) t(", via SSH", ", through SSH") else ""}" } }
}
