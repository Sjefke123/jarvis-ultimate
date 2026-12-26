package nl.jarvis.app.server

import nl.jarvis.app.App
import nl.jarvis.app.logic.Home
import nl.jarvis.app.net.ApiError

/** All Docker containers on all servers of the user, by name. Changing one goes through the same permission as everything on a server. */
class Containers(private val app: App) {
    private fun t(a: String, b: String) = if (app.nl) a else b
    private fun all(server: String): Pair<List<Pair<ServerInfo, Service>>, List<String>> {
        val servers = if (server.isNotEmpty()) listOf(app.servers.find(server)) else app.servers.list()
        if (servers.isEmpty()) throw ApiError(404, t("Er staat nog geen server op de telefoon. Voeg er een toe bij Meer, Servers.", "There is no server on the phone yet. Add one under More, Servers."))
        val out = ArrayList<Pair<ServerInfo, Service>>(); val bad = ArrayList<String>()
        val work = servers.map { s -> s to java.util.concurrent.FutureTask { app.servers.access.use(s, "docker ps", app.servers.access.judge(s, "docker ps -a"), false, false) { it.containers() } }.also { f -> app.io { f.run() } } }
        for ((s, f) in work) try { out += f.get(45, java.util.concurrent.TimeUnit.SECONDS).map { s to it } } catch (e: Exception) { f.cancel(true); bad += "${s.name}: ${e.cause?.message ?: t("geen antwoord", "no answer")}" }
        return out to bad
    }
    fun describe(server: String = ""): String {
        val (l, bad) = all(server)
        val lines = l.groupBy { it.first.name }.map { (name, c) -> val up = c.filter { it.second.up }; val down = c.filter { !it.second.up }
            t("$name: ${up.size} van ${c.size} draaien. ", "$name: ${up.size} of ${c.size} are running. ") + up.joinToString(", ") { it.second.name } + if (down.isEmpty()) "" else t(". Uit: ", ". Off: ") + down.joinToString(", ") { it.second.name } }
        return (lines + bad).joinToString("\n").ifEmpty { t("Geen Docker-containers gevonden.", "No Docker containers found.") }
    }
    fun control(name: String, action: String, server: String = ""): String {
        if (action !in setOf("start", "stop", "restart")) throw ApiError(400, t("Kies start, stop of restart.", "Choose start, stop or restart."))
        val (l, bad) = all(server); val hits = Home.match(name, l.map { it.second.name })
        if (hits.isEmpty()) throw ApiError(404, t("Ik vind geen container “$name”.", "I can't find a container “$name”.") + if (bad.isEmpty()) "" else " " + bad.joinToString(" "))
        if (hits.size > 1) return t("Welke bedoel je: ", "Which one do you mean: ") + hits.take(5).joinToString(", ") { l[it].second.name + if (l.map { x -> x.first.id }.distinct().size > 1) " (${l[it].first.name})" else "" } + "?"
        val (s, c) = l[hits[0]]; val verb = when (action) { "start" -> t("starten", "start"); "stop" -> t("stoppen", "stop"); else -> t("opnieuw starten", "restart") }
        return try { app.servers.access.service(s, "$action container ${c.name}", t("Container ${c.name} $verb op ${s.name}.", "$verb container ${c.name} on ${s.name}."), false) { it.control(c.name, "", action) } } catch (e: SshError) { throw ApiError(502, e.message ?: "SSH", e.code) }
    }
}
