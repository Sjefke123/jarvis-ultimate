package nl.jarvis.app.auto

import nl.jarvis.app.App
import nl.jarvis.app.device.Asks
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import org.json.JSONArray
import org.json.JSONObject

/** A tool for the AI on the phone, in the same shape as the ones in device/Tools.kt. */
class PhoneTool(val name: String, val nl: String, val en: String, val desc: String, val params: JSONObject, val required: List<String>, val permission: String, val run: (JSONObject) -> Any)

/** Servers and automations as tools. Whatever changes something waits for permission with the exact text on the screen. */
object AiTools {
    private fun p(vararg x: Triple<String, String, String>) = JSONObject().apply { for ((n, t, d) in x) put(n, obj("type" to t, "description" to d)) }
    private fun ask(app: App, title: String, detail: String, danger: Boolean) { if (!Asks.ask(app, title, detail, danger)) throw ApiError(403, if (app.nl) "De gebruiker gaf geen toestemming; er is niets uitgevoerd." else "The user did not give permission; nothing was done.", "denied") }
    private val server = Triple("server", "string", "Naam van de server; leeg als er maar één is")

    fun list(app: App): List<PhoneTool> = listOf(
        PhoneTool("server_status", "Serverstatus", "Server status", "Processor, geheugen, schijf, uptime, mislukte diensten en Docker van de servers die op deze telefoon staan. Leeg voor alle servers.", p(server), listOf(), "read") { app.servers.describe(it.s("server")) },
        PhoneTool("server_logs", "Serverlogboek", "Server logs", "Laatste regels uit het logboek van een server, dienst of Docker-container.", p(server, Triple("unit", "string", "Dienst, bijvoorbeeld nginx"), Triple("container", "string", "Docker-container"), Triple("lines", "integer", "Aantal regels, standaard 80"), Triple("errors", "boolean", "Alleen fouten")), listOf(), "read") { a -> app.servers.linux(app.servers.find(a.s("server"))).logs(a.s("unit"), a.s("container"), a.optInt("lines", 80), a.optBoolean("errors")).takeLast(6000) },
        PhoneTool("server_restart", "Dienst herstarten", "Restart service", "Herstart een dienst of Docker-container op een server. De gebruiker moet dit goedkeuren.", p(server, Triple("unit", "string", "Dienst, bijvoorbeeld nginx"), Triple("container", "string", "Of een Docker-container")), listOf(), "ask") { a -> val s = app.servers.find(a.s("server")); val l = app.servers.linux(s); val c = a.s("container"); val u = a.s("unit"); if (c.isEmpty() == u.isEmpty()) throw ApiError(400, "Geef een dienst of een container op."); ask(app, (if (app.nl) "Herstarten op ${s.name}: " else "Restart on ${s.name}: ") + c.ifEmpty { u }, if (app.nl) "Wat hiervan afhangt is even niet bereikbaar." else "What depends on it will be unavailable for a moment.", false); if (c.isNotEmpty()) l.restartContainer(c) else l.restart(u) },
        PhoneTool("server_run", "Opdracht op server", "Run on server", "Voer een shell-opdracht uit op een Linux-server. De gebruiker ziet de opdracht en moet hem goedkeuren.", p(server, Triple("command", "string", "De volledige opdracht, zonder sudo"), Triple("root", "boolean", "Als beheerder uitvoeren")), listOf("command"), "ask") { a -> val s = app.servers.find(a.s("server")); val c = a.getString("command"); val root = a.optBoolean("root") && s.user != "root"; val v = ShellGuard.judge(c); if (v.risk == Risk.BLOCKED) throw ApiError(403, "JARVIS voert dit niet uit: ${v.why}.", "blocked")
            ask(app, if (app.nl) "Opdracht uitvoeren op ${s.name}" else "Run a command on ${s.name}", c + "\n\n" + (if (app.nl) "Dit ${v.why}" else "Assessment: ${v.why}") + (if (root || s.user == "root") (if (app.nl) ", als beheerder." else ", as administrator.") else "."), v.risk == Risk.DANGER || root); app.servers.linux(s).run(c, root).takeLast(6000) },
        PhoneTool("automation_list", "Automatiseringen bekijken", "List automations", "De automatiseringen op deze telefoon, met wanneer ze lopen en hoe de laatste keer ging.", p(), listOf(), "read") { JSONArray(app.auto.list().map { r -> val l = app.auto.log(r.id, 1).firstOrNull(); obj("name" to r.name, "when" to r.trigger.text(app.nl), "action" to (Actions.get(r.action)?.title(app.nl) ?: r.action), "enabled" to r.enabled, "last" to l?.let { (if (it.result == 1) "gelukt: " else if (it.result == 0) "mislukt: " else "") + it.text.take(200) }) }) },
        PhoneTool("automation_create", "Automatisering maken", "Create automation", "Maak een automatisering die op deze telefoon blijft lopen. De gebruiker keurt hem goed. Velden in args per actie: " + Actions.all.joinToString("; ") { a -> a.id + " (" + a.title(true) + "): " + a.fields(app, JSONObject()).joinToString(", ") { it.key + if (it.optional) "?" else "" } } + ". Bij tool: tool is de naam van een telefoonfunctie en de invoer heet arg.<naam>.",
            p(Triple("name", "string", "Korte naam"), Triple("when", "string", "daily, every, charging, charging_stopped, battery_low, wifi of wifi_lost"), Triple("time", "string", "Bij daily: tijd als 7:30"), Triple("days", "string", "Bij daily: elke dag, werkdagen, weekend of dagen als ma, wo"), Triple("minutes", "integer", "Bij every: minuten, minstens 15"), Triple("percent", "integer", "Bij battery_low: grens in procent"), Triple("action", "string", Actions.all.joinToString(" of ") { it.id }), Triple("args", "object", "Velden van de actie")), listOf("name", "when", "action"), "ask") { a -> create(app, a) },
    )
    private fun create(app: App, a: JSONObject): String {
        val t = try { when (a.s("when")) { "daily" -> { val (h, m) = Schedule.time(a.s("time")) ?: throw ApiError(400, "Geef een tijd op, zoals 7:30."); Moment.daily(h, m, Schedule.days(a.s("days")) ?: throw ApiError(400, "Deze dagen begrijp ik niet: ${a.s("days")}.")) }; "every" -> Moment.every(a.optInt("minutes")); "charging" -> Moment.Charging(true); "charging_stopped" -> Moment.Charging(false); "battery_low" -> Moment.low(a.optInt("percent", 20)); "wifi" -> Moment.Wifi(true); "wifi_lost" -> Moment.Wifi(false); else -> throw ApiError(400, "Onbekend moment: ${a.s("when")}.") } } catch (e: IllegalArgumentException) { throw ApiError(400, e.message!!) }
        val args = a.optJSONObject("args") ?: JSONObject(); val act = a.s("action"); if (act == "servers" && args.s("server").isNotEmpty()) args.put("server", app.servers.find(args.s("server")).id); Actions.check(app, act, args); val x = Actions.get(act)!!
        ask(app, (if (app.nl) "Automatisering maken: " else "Create automation: ") + a.s("name"), t.text(app.nl) + "\n" + x.title(app.nl) + ": " + x.summary(app, args), false); val r = app.auto.save(null, a.s("name"), t, act, args); return if (app.nl) "Automatisering “${r.name}” staat aan: ${t.text(true)}." else "Automation “${r.name}” is on: ${t.text(false)}."
    }
}
