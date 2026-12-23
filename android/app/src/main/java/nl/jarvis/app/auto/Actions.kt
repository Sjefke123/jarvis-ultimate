package nl.jarvis.app.auto

import nl.jarvis.app.App
import nl.jarvis.app.R
import nl.jarvis.app.ai.Turn
import nl.jarvis.app.data.newId
import nl.jarvis.app.logic.StatusProbe
import nl.jarvis.app.net.*
import nl.jarvis.app.server.Health
import nl.jarvis.app.service.Notes
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/** One input of an action; the form in the app and the AI tool are made from these. */
class Field(val key: String, val label: String, val kind: Kind = Kind.TEXT, val optional: Boolean = false, val options: List<Pair<String, String>> = emptyList()) { enum class Kind { TEXT, LONG, NUMBER, CHOICE, BOOL } }
/** One run. [state] is kept between runs of the same automation. */
class Run(val app: App, val rule: Rule, val why: String, var state: String) { val args get() = rule.args }

/** Something an automation can do. Add one with [Actions.register]; it then appears in the form, the AI tool and the log. */
interface AutoAction {
    val id: String; val icon: Int
    /** Needs a connection; the run then waits until there is one. */
    val network: Boolean get() = false
    /** Finishes within a second or two without a connection. */
    val quick: Boolean get() = false
    fun title(nl: Boolean): String
    /** The keys of [fields] for the AI, with ? when optional. */
    val inputs: String get() = ""
    /** May depend on what was chosen before, such as the inputs of a chosen tool. */
    fun fields(app: App, args: JSONObject): List<Field>
    /** Short line for lists, such as the text of a notification. */
    fun summary(app: App, args: JSONObject): String
    /** Runs on a background thread. Returns what happened for the log; throws with a readable message when it failed. */
    fun run(r: Run): String
}

object Actions {
    private val list = CopyOnWriteArrayList<AutoAction>(listOf(Notify, Ask, ServerCheck, SkillRun, Tool))
    fun register(a: AutoAction) { list.removeAll { it.id == a.id }; list += a }
    val all: List<AutoAction> get() = list
    fun get(id: String) = list.firstOrNull { it.id == id }
    /** Refuses missing or unknown values before an automation is stored. */
    fun check(app: App, id: String, args: JSONObject) { val a = get(id) ?: throw ApiError(400, if (app.nl) "Onbekende actie: $id." else "Unknown action: $id."); for (f in a.fields(app, args)) { val v = args.s(f.key); if (v.isBlank()) { if (!f.optional && f.kind != Field.Kind.BOOL) throw ApiError(400, (if (app.nl) "Vul in: " else "Fill in: ") + f.label) } else if (f.kind == Field.Kind.CHOICE && f.options.none { it.first == v }) throw ApiError(400, "${f.label}: “$v” ${if (app.nl) "bestaat niet" else "does not exist"}.") else if (f.kind == Field.Kind.NUMBER && v.toDoubleOrNull() == null) throw ApiError(400, f.label + if (app.nl) " moet een getal zijn." else " must be a number.") } }

    private object Notify : AutoAction {
        override val id = "notify"; override val inputs get() = "title, text?"; override val icon = R.drawable.ic_bell; override val quick = true
        override fun title(nl: Boolean) = if (nl) "Melding tonen" else "Show notification"
        override fun fields(app: App, args: JSONObject) = listOf(Field("title", if (app.nl) "Titel" else "Title"), Field("text", if (app.nl) "Tekst" else "Text", Field.Kind.LONG, true))
        override fun summary(app: App, args: JSONObject) = args.s("title")
        override fun run(r: Run): String { if (!Notes.show(r.app, r.args.s("title"), r.args.s("text"), id = r.rule.id.hashCode())) throw ApiError(403, if (r.app.nl) "Meldingen staan uit voor JARVIS op deze telefoon." else "Notifications are off for JARVIS on this phone."); return if (r.app.nl) "Melding getoond." else "Notification shown." }
    }
    /** Asks the same JARVIS as the chat, with the same choice of computer, online provider or model on the phone. */
    private object Ask : AutoAction {
        override val id = "ask"; override val inputs get() = "prompt"; override val icon = R.drawable.ic_chat
        override fun title(nl: Boolean) = if (nl) "JARVIS iets vragen" else "Ask JARVIS something"
        override fun fields(app: App, args: JSONObject) = listOf(Field("prompt", if (app.nl) "Vraag of opdracht" else "Question or task", Field.Kind.LONG))
        override fun summary(app: App, args: JSONObject) = args.s("prompt")
        override fun run(r: Run): String {
            var n = 0; while (r.app.brain.active) { if (n++ > 120) throw ApiError(409, if (r.app.nl) "JARVIS was bezig met een ander gesprek." else "JARVIS was busy with another conversation."); Thread.sleep(1000) }
            if (r.state.isEmpty()) r.state = newId("cnv"); var text = ""; var good = false
            r.app.brain.send(r.args.s("prompt"), r.state, emptyList(), false, object : Turn {
                override fun route(label: String, local: Boolean) {}; override fun delta(t: String) {}; override fun reset() {}; override fun step(title: String, state: Int) {}
                override fun approval(d: JSONObject) { if (!r.app.visible) Notes.approval(r.app, d) }; override fun approvalDone(id: String) { Notes.cancel(r.app, id.hashCode()) }
                override fun done(text0: String, ok: Boolean, meta: JSONObject, chat: String) { text = text0; good = ok; r.state = chat } })
            r.app.changed("chats"); if (!good) throw ApiError(502, text.ifEmpty { "Geen antwoord." }); Notes.show(r.app, r.rule.name, text.take(1500), tap = Notes.open(r.app, "chat"), id = r.rule.id.hashCode()); return text
        }
    }
    /** Only reports what changed, so a full disk gives one notification and not one every hour. */
    private object ServerCheck : AutoAction {
        override val id = "servers"; override val inputs get() = "server?, always?"; override val icon = R.drawable.ic_server; override val network = true
        override fun title(nl: Boolean) = if (nl) "Servers controleren" else "Check servers"
        override fun fields(app: App, args: JSONObject) = listOf(Field("server", "Server", Field.Kind.CHOICE, true, listOf("" to if (app.nl) "Alle servers op deze telefoon" else "All servers on this phone") + app.servers.list().map { it.id to it.name }), Field("always", if (app.nl) "Ook melden als alles goed is" else "Also report when all is well", Field.Kind.BOOL, true))
        override fun summary(app: App, args: JSONObject) = app.servers.list().firstOrNull { it.id == args.s("server") }?.name ?: if (app.nl) "Alle servers op deze telefoon" else "All servers on this phone"
        override fun run(r: Run): String {
            val nl = r.app.nl; val l = r.app.servers.list().filter { r.args.s("server").isEmpty() || it.id == r.args.s("server") }; if (l.isEmpty()) throw ApiError(404, if (nl) "Deze server staat niet meer op de telefoon." else "This server is no longer on the phone.")
            val bad = ArrayList<String>(); val all = ArrayList<String>(); for (s in l) { val x = r.app.servers.refresh(s); val p = x.status?.let { StatusProbe.problems(it, nl) } ?: listOf(x.error); all += x.status?.let { StatusProbe.describe(s.name, it, nl) } ?: "${s.name}: ${x.error}"; if (p.isNotEmpty()) bad += "${s.name}: ${p.joinToString("; ")}"; if (x.status != null && r.app.finder.list().any { it.server == s.id && !it.hidden }) try { r.app.finder.check(s.id).filter { it.server == s.id && !it.hidden && it.health in setOf(Health.DOWN, Health.OFF) }.takeIf { it.isNotEmpty() }?.let { d -> bad += "${s.name}: " + (if (nl) "werkt niet: " else "not working: ") + d.joinToString(", ") { it.name } } } catch (_: Exception) {} }
            val now = bad.joinToString("\n"); val key = now.replace(Regex("[\\d.,]+"), "#"); val old = r.state; r.state = key; val tap = Notes.open(r.app, "servers"); val n = r.rule.id.hashCode()
            if (bad.isNotEmpty()) { if (key != old || r.args.optBoolean("always")) Notes.show(r.app, if (nl) "Serverprobleem" else "Server problem", now, Notes.ALERT, tap, n) } else if (old.isNotEmpty()) Notes.show(r.app, if (nl) "Servers weer in orde" else "Servers are fine again", all.joinToString("\n"), Notes.INFO, tap, n) else if (r.args.optBoolean("always")) Notes.show(r.app, if (nl) "Servers in orde" else "Servers are fine", all.joinToString("\n"), Notes.INFO, tap, n)
            return all.joinToString("\n")
        }
    }
    /** Runs an installed skill and shows what it says. */
    private object SkillRun : AutoAction {
        override val id = "skill"; override val inputs get() = "skill (id.actie) en de invoer als arg.<naam>"; override val icon = R.drawable.ic_puzzle; override val network = true
        override fun title(nl: Boolean) = if (nl) "Skill uitvoeren" else "Run a skill"
        private fun choices(app: App) = app.skills.list().filter { it.optBoolean("on") }.flatMap { o -> val m = app.skills.man(o); m.getJSONObject("actions").let { a -> a.keys().asSequence().map { k -> Triple("${app.skills.id(o)}.$k", "${m.s("name")}: ${a.getJSONObject(k).s("description")}", a.getJSONObject(k)) }.toList() } }
        private fun params(app: App, k: String) = choices(app).firstOrNull { it.first == k }?.third
        override fun fields(app: App, args: JSONObject): List<Field> { val l = choices(app); val out = arrayListOf(Field("skill", "Skill", Field.Kind.CHOICE, false, l.map { it.first to it.second })); params(app, args.s("skill"))?.let { a -> val req = a.optJSONArray("required")?.strings().orEmpty(); val ps = a.optJSONObject("params") ?: JSONObject(); for (k in ps.keys()) { val x = ps.getJSONObject(k); out += Field("arg.$k", x.s("description").ifEmpty { k }, when (x.s("type")) { "boolean" -> Field.Kind.BOOL; "integer", "number" -> Field.Kind.NUMBER; else -> Field.Kind.TEXT }, k !in req) } }; return out }
        override fun summary(app: App, args: JSONObject) = (choices(app).firstOrNull { it.first == args.s("skill") }?.second ?: args.s("skill")) + args.keys().asSequence().filter { it.startsWith("arg.") && args.s(it).isNotEmpty() }.joinToString("") { " · " + args.s(it) }
        override fun run(r: Run): String { val (id, act) = r.args.s("skill").split('.', limit = 2).let { it[0] to it.getOrElse(1) { "" } }; val ps = params(r.app, r.args.s("skill"))?.optJSONObject("params") ?: if (r.app.skills[id] == null) throw ApiError(404, if (r.app.nl) "Deze skill staat niet meer op de telefoon." else "This skill is no longer on the phone.") else JSONObject(); val a = JSONObject()
            for (k in ps.keys()) { val v = r.args.s("arg.$k"); if (v.isNotEmpty()) a.put(k, when (ps.getJSONObject(k).s("type")) { "boolean" -> v == "true"; "integer" -> v.toDouble().toInt(); "number" -> v.toDouble(); "array" -> JSONArray(v.split(',').map { it.trim() }); else -> v }) }
            val text = r.app.skills.say(r.app.skills.run(id, act, a)); Notes.show(r.app, r.rule.name, text.take(1500), id = r.rule.id.hashCode()); return text }
    }
    /** Runs a function of the phone. The ones that need permission still ask for it every time. */
    private object Tool : AutoAction {
        override val id = "tool"; override val inputs get() = "tool (naam van een telefoonfunctie) en de invoer als arg.<naam>"; override val icon = R.drawable.ic_phone
        override fun title(nl: Boolean) = if (nl) "Functie van de telefoon" else "Phone function"
        private fun specs(app: App) = app.tools.openai().list().map { it.getJSONObject("function") }.filter { val n = it.s("name"); !n.startsWith("automation_") && n != "memory_search" }
        override fun fields(app: App, args: JSONObject): List<Field> { val l = specs(app); val f = l.firstOrNull { it.s("name") == args.s("tool") }; val out = arrayListOf(Field("tool", if (app.nl) "Functie" else "Function", Field.Kind.CHOICE, false, l.map { it.s("name") to app.tools.title(it.s("name")) }))
            f?.getJSONObject("parameters")?.let { p -> val req = p.optJSONArray("required")?.strings().orEmpty(); val ps = p.optJSONObject("properties") ?: JSONObject(); for (k in ps.keys()) { val x = ps.getJSONObject(k); out += Field("arg.$k", x.s("description").ifEmpty { k }, when (x.s("type")) { "boolean" -> Field.Kind.BOOL; "integer", "number" -> Field.Kind.NUMBER; "object" -> Field.Kind.LONG; else -> if (x.optJSONArray("enum") != null) Field.Kind.CHOICE else Field.Kind.TEXT }, k !in req, x.optJSONArray("enum")?.strings().orEmpty().map { it to it }) } }; return out }
        override fun summary(app: App, args: JSONObject) = app.tools.title(args.s("tool")) + args.keys().asSequence().filter { it.startsWith("arg.") && args.s(it).isNotEmpty() }.joinToString("") { " · " + args.s(it) }
        override fun run(r: Run): String { val f = specs(r.app).firstOrNull { it.s("name") == r.args.s("tool") } ?: throw ApiError(404, if (r.app.nl) "Deze functie bestaat niet meer." else "This function no longer exists."); val ps = f.getJSONObject("parameters").optJSONObject("properties") ?: JSONObject(); val a = JSONObject()
            for (k in ps.keys()) { val v = r.args.s("arg.$k"); if (v.isEmpty()) continue; a.put(k, when (ps.getJSONObject(k).s("type")) { "boolean" -> v == "true"; "integer" -> v.toDouble().toInt(); "number" -> v.toDouble(); "object" -> try { JSONObject(v) } catch (e: org.json.JSONException) { throw ApiError(400, "$k moet JSON zijn, zoals {\"plaats\":\"Breda\"}.") }; else -> v }) }; return r.app.tools.say(r.app.tools.run(f.s("name"), a, nl.jarvis.app.device.By.AI)) }
    }
}
