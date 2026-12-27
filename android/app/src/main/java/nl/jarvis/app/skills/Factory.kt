package nl.jarvis.app.skills

import nl.jarvis.app.App
import nl.jarvis.app.device.Progress
import nl.jarvis.app.data.newId
import nl.jarvis.app.logic.Json
import nl.jarvis.app.logic.Level
import nl.jarvis.app.logic.Selfmade
import nl.jarvis.app.logic.Shop
import nl.jarvis.app.net.*
import nl.jarvis.app.service.Notes
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** A skill that is being made, or that waits for the user's approval. */
class Job(val id: String, val request: String, val improve: String) { @Volatile var step = ""; @Volatile var n = 0; @Volatile var state = "wacht"; @Volatile var error = ""; /** The technical reason, for who wants to know. */ @Volatile var why = ""; @Volatile var maker = ""; @Volatile var draft: JSONObject? = null; @Volatile var test: JSONObject? = null; @Volatile var scan: JSONObject? = null; @Volatile var stop = false }

/** Makes skills on the phone in the same twelve steps as the computer. Nothing is installed without passed tests, a clean check and approval. */
class Factory(private val app: App) {
    val jobs = CopyOnWriteArrayList<Job>(); private val line = Executors.newSingleThreadExecutor { Thread(it, "factory") }; private val sk get() = app.skills; private val nl get() = app.nl
    init { try { JSONArray(app.prefs.state("skills.drafts").ifEmpty { "[]" }).list().forEach { d -> jobs.add(Job(d.s("id"), d.s("request"), d.s("improve")).apply { state = "klaar"; draft = d.getJSONObject("draft"); test = d.optJSONObject("test"); scan = d.optJSONObject("scan") }) } } catch (_: Exception) {} }
    private fun keep() { app.prefs.state("skills.drafts", JSONArray(jobs.filter { it.state == "klaar" }.map { obj("id" to it.id, "request" to it.request, "improve" to it.improve, "draft" to it.draft, "test" to it.test, "scan" to it.scan) }).toString()); app.changed("skills") }
    fun start(request: String, improve: String = ""): Job {
        val r = request.trim(); if (r.length < 8) throw ApiError(400, if (nl) "Beschrijf iets uitgebreider wat de skill moet doen." else "Describe in a bit more detail what the skill should do."); if (!app.brain.ready()) throw ApiError(0, if (nl) "Er is nog geen AI ingesteld. Stel bij Meer, Alles, AI-modellen een aanbieder in of download een model." else "No AI is set up yet. Add a provider or download a model under More, Everything, AI models.")
        Shop.impossible(r, nl)?.let { throw ApiError(400, it, "impossible") }
        jobs.firstOrNull { it.state in setOf("wacht", "bezig") && it.request.equals(r, true) }?.let { return it }; val j = Job(newId("job"), r, improve); jobs.add(j); app.keepAlive("skill", true); app.changed("skills")
        line.execute { if (!j.stop) try { j.state = "bezig"; try { make(j) } catch (e: Exception) { /* one fresh start, with what went wrong: small models often get it right the second time */ if (j.stop || (e as? ApiError)?.code in setOf("stopped", "impossible")) throw e; make(j, "\nEen eerdere poging mislukte: ${e.message?.take(400)}\nMaak het daarom zo eenvoudig mogelijk: één actie, weinig code, geen onnodige diensten.") } } catch (e: Exception) { if (j.stop) jobs.remove(j) else { j.state = "mislukt"; j.why = e.message ?: ""; j.error = Shop.sorry(j.why, (e as? ApiError)?.let { if (it.status == 429) "limit" else it.code } ?: "", nl); if ((e as? ApiError)?.code == "tests") Progress.failed(app, j.maker); val own = told?.job === j; if (own) { told = null; app.toast(j.error) }; if (!app.visible || own) Notes.show(app, if (nl) "Skill nog niet gelukt" else "Skill not ready yet", j.error, Notes.ALERT, Notes.open(app, "skills")) } } finally { keep(); if (jobs.none { it.state in setOf("wacht", "bezig") }) app.keepAlive("skill", false) } }; return j
    }
    fun drop(j: Job) { j.stop = true; jobs.remove(j); keep() }
    fun approve(j: Job): JSONObject { val o = sk.install(j.draft!!, "factory"); Progress.add(app, "skill"); jobs.remove(j); keep(); return o }

    // ---- by itself ---------------------------------------------------------------------------------------------------------
    private class Told(val job: Job?, val skill: String, val back: Boolean, val at: Long); @Volatile private var told: Told? = null; private val tried = HashSet<String>(); private val times = ArrayList<Long>()
    /** Starts making a skill for something JARVIS could not do. True when it really began. */
    fun self(request: String): Boolean {
        val now = System.currentTimeMillis(); val b = app.battery(); if (!app.prefs.autoSkill || app.grants.level("skills") == Level.OFF || !b.charging && (b.level < 30 || b.powerSave)) return false; times.removeAll { now - it > 86_400_000L }
        if (times.size >= 6 || jobs.any { it.state in setOf("wacht", "bezig") } || !tried.add(request.trim().lowercase())) return false; return try { told = Told(start(request), "", false, now); times += now; true } catch (_: ApiError) { false }
    }
    /** "Stop", "nee" or "klaar", shortly after JARVIS said that it makes or made a skill. Null when there is nothing to undo. */
    fun undo(): String? { val x = told ?: return null; val j = x.job; val name: String
        if (j != null && jobs.contains(j)) { told = null; drop(j); return if (nl) "Goed, ik maak die skill niet." else "All right, I won't make that skill." }; if (x.skill.isEmpty() || System.currentTimeMillis() - x.at > 5 * 60_000L) return null; told = null; val o = sk[x.skill] ?: return null; name = sk.man(o).s("name"); if (x.back) sk.rollback(x.skill) else sk.remove(x.skill); return if (nl) "Goed, de skill “$name” is weer weg." else "All right, the skill “$name” is gone again." }

    private fun make(j: Job, hint: String = "") {
        val p = sk.prompts; val ai = app.brain; val old = j.improve.takeIf { it.isNotEmpty() }?.let { sk[it]?.getJSONObject("bundle") }
        fun go(n: Int, a: String, b: String) { if (j.stop) throw ApiError(0, "Gestopt.", "stopped"); j.n = n; j.step = if (nl) a else b; app.changed("skills") }
        val api = p.s("api") + "\nTelefoonfuncties voor jarvis.tool (phone.control tenzij anders vermeld):\n" + app.tools.forSkills()
        go(1, "Opdracht begrijpen", "Understanding the request")
        /* no separate planning call: every call to the AI costs seconds */ val goal = "Verzoek: ${j.request}$hint"
        go(2, "Bestaande skills bekijken", "Checking existing skills"); val have = sk.list().joinToString("; ") { "${sk.id(it)}: ${sk.man(it).s("description")}" }
        go(3, "Bepalen wat er ontbreekt", "Finding what is missing"); val perms = p.getJSONArray("permissions").list().joinToString(", ") { it.s("id") }
        go(4, "Ontwerp maken", "Making a design")
        fun wrong(m: JSONObject): String? {
            m.put("author", "JARVIS Skill Factory"); if (old != null) { val o = old.getJSONObject("manifest"); m.put("id", o.s("id")).put("version", bump(o.s("version"))) } else m.put("version", "1.0.0"); for (k in listOf("hosts", "permissions")) if (m.optJSONArray(k) == null) m.put(k, JSONArray())
            val r = sk.inspect(obj("manifest" to m, "code" to "", "docs" to "", "tests" to JSONArray())); val e = r.getJSONArray("problems").strings() + (r.optJSONArray("computer")?.strings()?.map { "permissions: $it kan niet op de telefoon" } ?: emptyList()) + (if (old == null && sk[m.s("id")] != null) listOf("id ${m.s("id")} bestaat al") else emptyList()); return e.joinToString("; ").ifEmpty { null } }
        // A strong online AI writes everything in one go, which saves two waits. What is not right is made separately below.
        var first: Triple<JSONObject, String, JSONArray>? = null
        if (old == null && hint.isEmpty() && ai.strong()) try {
            val a = Shop.blocks(ai.ask("Je maakt een complete skill in modern JavaScript. Vraag zo min mogelijk permissies. Toegestaan: $perms.\n$api\nSchema van het manifest: ${p.s("manifest")}\nSchema van de tests: {\"tests\":${p.s("tests")}}\nDiensten worden in tests nagebootst met \"mocks\"; er is geen echt internet. Voor jarvis.tool gebruik je \"mocks\":{\"tool\":[{\"match\":\"naam\",\"result\":\"wat de functie teruggeeft\"}]}. Minstens twee tests, waarvan één foutgeval.\nControleer invoer en behandel fouten. Geen plaatshouders.\nAntwoord met precies drie codeblokken, in deze volgorde: ```json met het manifest, ```js met de code (actions.naam = async function (args, jarvis) {...}), ```json met {\"tests\":[...]}. Geen andere tekst.", goal + "\nDeze skills bestaan al, kies een ander id: $have", 6000, true)); if (j.stop) throw ApiError(0, "Gestopt.", "stopped")
            val js = a.firstOrNull { it.first.startsWith("j") && it.first != "json" }?.second ?: ""; val o = a.filter { it.first == "json" }.map { JSONObject(it.second) }; val m = o.firstOrNull { it.has("actions") }; val ts = o.firstOrNull { it.has("tests") }?.optJSONArray("tests")
            if (m != null && ts != null && ts.length() >= 2 && js.contains("actions") && wrong(m) == null) first = Triple(m, js, ts)
        } catch (e: ApiError) { if (e.code == "stopped") throw e } catch (_: org.json.JSONException) {}
        val man = first?.first ?: ai.json("Je schrijft het manifest van een skill. Vraag zo min mogelijk permissies. Toegestaan: $perms.\n$api\nSchema: ${p.s("manifest")}\nLaat secrets en settings weg als ze niet nodig zijn.", goal + (if (old == null) "\nDeze skills bestaan al, kies een ander id: $have" else "\nHuidig manifest:\n${old.getJSONObject("manifest")}\nGevraagde wijziging: ${j.request}\nHoud hetzelfde id."), 2500, ::wrong)
        go(5, "Permissies kiezen", "Choosing permissions"); go(6, "Code en tests schrijven", "Writing code and tests"); var code = old?.s("code") ?: ""
        val sys = "Je schrijft de code van een skill in modern JavaScript.\n$api\nControleer invoer, behandel fouten en lege antwoorden. Schrijf complete code zonder plaatshouders.\nAntwoord met alleen één codeblok ```js."
        fun write(extra: String) { for (i in 0..2) { val c = Json.code(ai.ask(sys, "Manifest:\n$man\n$goal${if (code.isNotEmpty()) "\nHuidige code:\n$code\nWijziging: ${j.request}" else ""}$extra" + if (i > 0) "\nGeef alleen het codeblok met actions.naam = async function (args, jarvis) {...}" else "", 3500, true)); if (Regex("actions\\s*\\.\\s*\\w+\\s*=").containsMatchIn(c)) { code = c; return } }; throw ApiError(0, "Het model gaf geen bruikbare code. Kies bij AI-modellen een slimmer model.", "tests") }
        fun tests(extra: String = ""): JSONArray = ai.json("Je schrijft tests voor een skill. Diensten worden nagebootst met \"mocks\"; er is geen echt internet. Voor jarvis.tool gebruik je \"mocks\":{\"tool\":[{\"match\":\"naam\",\"result\":\"wat de functie teruggeeft\"}]}. Test ook minstens één foutgeval. Verwacht alleen wat de code echt teruggeeft.\nSchema: {\"tests\":${p.s("tests")}}", "Manifest:\n$man\nCode:\n$code\n$goal$extra", 3500) { v -> val t = v.optJSONArray("tests")?.list().orEmpty(); val acts = man.getJSONObject("actions"); val bad = t.firstOrNull { it.s("name").isEmpty() || !acts.has(it.s("action")) || (it.optJSONObject("expect")?.length() ?: 0) == 0 }; if (t.size < 2) "Minstens twee tests nodig." else if (bad != null) "Test “${bad.s("name")}” is onvolledig of gebruikt een onbekende actie." else if (t.all { it.getJSONObject("expect").has("error") }) "Er moet ook een test zijn waarin het lukt." else null }.getJSONArray("tests")
        var tests = first?.let { code = it.second; it.third } ?: run { write(""); tests() }; j.maker = ai.by
        fun bundle() = obj("manifest" to man, "code" to code, "docs" to "# ${man.s("name")}\n\n${man.s("description")}\n\nGemaakt op de telefoon naar aanleiding van: “${j.request}”.", "tests" to tests)
        go(7, "Testen in de zandbak", "Testing in the sandbox"); var r = sk.test(bundle()); var i = 1
        while (!r.optBoolean("ok") && i <= 3) {
            val bad = r.getJSONArray("results").list().filter { !it.optBoolean("ok") }.joinToString("\n") { "- ${it.s("name")}: ${it.s("error")}" }; go(7, "Fout gevonden, herstelronde $i van 3", "Found a mistake, repair round $i of 3")
            val v = ai.json("Een skill faalt voor zijn tests. Zoek de echte oorzaak. Pas de code aan, of de test als die iets verwacht wat niet gevraagd is. Haal nooit een controle weg om te slagen.\nSchema: {\"cause\":\"oorzaak\",\"fix\":\"code|tests\"}", "Manifest: $man\nCode:\n$code\nTests:\n$tests\nMislukt:\n$bad", 800) { if (it.s("fix") in setOf("code", "tests")) null else "\"fix\" moet code of tests zijn." }
            if (v.s("fix") == "code" || i >= 2) write("\nMislukte tests:\n$bad\nOorzaak: ${v.s("cause")}\nGeef de volledige verbeterde code.") else tests = tests("\nEerdere tests hadden een verkeerde verwachting:\n$bad"); r = sk.test(bundle()); i++
        }
        if (!r.optBoolean("ok")) throw ApiError(0, "De skill slaagt na 3 herstelrondes niet voor zijn tests en is daarom niet geïnstalleerd. ${r.getJSONArray("results").list().firstOrNull { !it.optBoolean("ok") }?.s("error")}", "tests")
        go(8, "Veiligheid controleren", "Checking safety"); val c = sk.inspect(bundle()); sk.problems(c).takeIf { it.isNotEmpty() }?.let { throw ApiError(0, it) }
        // Harmless skills go in by themselves; installing checks and tests them once more. Anything that reaches private things still waits for the user.
        if (app.prefs.autoSkill && Selfmade.free(man.getJSONArray("permissions").strings(), man.optJSONArray("secrets")?.length() ?: 0) && !j.stop) {
            go(9, "In gebruik nemen", "Putting it to use"); sk.install(JSONObject(bundle().toString()), "factory"); Progress.add(app, "skill"); Progress.made(app, j.maker); jobs.remove(j); if (j.stop) { sk.remove(man.s("id")); return }; told = Told(null, man.s("id"), old != null, System.currentTimeMillis()); val say = if (nl) "Ik heb een skill gemaakt: ${man.s("name")}. Vraag het nu nog eens. Wil je hem niet? Zeg stop." else "I made a skill: ${man.s("name")}. Ask me again now. Don't want it? Say stop."
            app.toast(if (nl) "Nieuwe skill: ${man.s("name")}. Zeg stop als je hem niet wilt." else "New skill: ${man.s("name")}. Say stop if you don't want it."); Notes.show(app, if (nl) "Nieuwe skill: ${man.s("name")}" else "New skill: ${man.s("name")}", say, Notes.ALERT, Notes.open(app, "skills")); app.changed("skills"); return }
        go(9, "Wacht op jouw toestemming", "Waiting for your approval"); Progress.made(app, j.maker); j.draft = JSONObject(bundle().toString()); j.test = r; j.scan = c.getJSONObject("scan"); j.state = "klaar"
        if (app.visible) app.changed("skill.ready") else Notes.show(app, if (nl) "${man.s("name")} is klaar" else "${man.s("name")} is ready", if (nl) "Gebouwd en getest. Tik om te bekijken en te installeren." else "Built and tested. Tap to review and install.", Notes.ASK, Notes.open(app, "skills"))
    }
    private fun bump(v: String): String { val x = v.split('.').map { it.toIntOrNull() ?: 0 }; return "${x[0]}.${x.getOrElse(1) { 0 }}.${x.getOrElse(2) { 0 } + 1}" }
}
