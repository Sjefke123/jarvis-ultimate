package nl.jarvis.app.server

import android.content.Context
import nl.jarvis.app.App
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import nl.jarvis.app.service.Notes
import org.json.JSONArray
import org.json.JSONObject

/** One task given to a coding agent on a computer. [state]: loopt, klaar, mislukt, gestopt. */
class CodeJob(val id: String, val server: String, val dir: String, val agent: Coder, val prompt: String, val at: Long, val look: Boolean, var state: String = "loopt", var text: String = "", var changes: String = "", var session: String = "", var save: String = "", var tests: String = "", var ended: Long = 0) {
    fun json() = obj("id" to id, "server" to server, "dir" to dir, "agent" to agent.id, "prompt" to prompt, "at" to at, "look" to look, "state" to state, "text" to text, "changes" to changes, "session" to session, "save" to save, "tests" to tests, "ended" to ended)
    companion object { fun of(o: JSONObject): CodeJob? = Coder.of(o.s("agent"))?.let { CodeJob(o.s("id"), o.s("server"), o.s("dir"), it, o.s("prompt"), o.optLong("at"), o.optBoolean("look"), o.s("state"), o.s("text"), o.s("changes"), o.s("session"), o.s("save"), o.s("tests"), o.optLong("ended")) } }
}
class CoderAt(val agent: Coder, val version: String, val signedIn: Boolean)

/**
 * Claude Code, OpenCode and other coding agents on the user's own computers. JARVIS starts them, waits and reports. What changed is read from
 * git or the files, and a task only counts as done when the program itself ended without an error.
 */
class Coders(private val app: App) {
    private val sp = app.getSharedPreferences("code", Context.MODE_PRIVATE); private fun t(a: String, b: String) = if (app.nl) a else b
    @Volatile private var mem: List<CodeJob>? = null; private val watching = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun jobs(): List<CodeJob> = mem ?: synchronized(this) { mem ?: JSONArray(sp.getString("jobs", "[]")).list().mapNotNull(CodeJob::of).also { mem = it } }
    fun get(id: String) = jobs().firstOrNull { it.id == id }
    @Synchronized private fun store(l: List<CodeJob>) { mem = l.take(60); sp.edit().putString("jobs", JSONArray(mem!!.map { it.json() }).toString()).apply(); app.changed("code") }
    fun forget(id: String) = store(jobs().filter { it.id != id })

    /** Which agents are really there and whether they are signed in. Their keys are never read. */
    fun agents(s: ServerInfo): List<CoderAt> { if (s.os == Os.WINDOWS) throw SshError(t("Dit werkt op Linux en Mac. Op Windows kan het via WSL.", "This works on Linux and Mac. On Windows it can through WSL.")); val x = app.servers.machine(s).script(CodeRun.PATH + "\n" + Coder.entries.joinToString("\n") { "if command -v ${it.id} >/dev/null 2>&1; then V=\$(timeout 10 ${it.id} --version 2>/dev/null </dev/null | head -1); if { ${it.login}; }; then L=1; else L=0; fi; echo \"${it.id}|\$L|\$V\"; fi" }, 60_000)
        return x.out.split('\n').map { it.trim().split('|', limit = 3) }.filter { it.size == 3 }.mapNotNull { r -> Coder.of(r[0])?.let { CoderAt(it, Regex("\\d+(\\.\\d+)+").find(r[2])?.value.orEmpty(), r[1] == "1") } } }
    /** Folders with code: from the search, and the ones used before. */
    fun folders(s: ServerInfo): List<String> { val used = jobs().filter { it.server == s.id }.map { it.dir }; val inv = app.finder.known(s.id)?.optJSONArray("folders")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(); return (used + inv).distinct() }
    fun search(s: ServerInfo): List<String> { val x = app.servers.machine(s).script("find \"\$HOME\" /srv /opt /var/www -maxdepth 4 \\( -name node_modules -o -name .cache \\) -prune -o \\( -name .git -o -name package.json -o -name docker-compose.yml -o -name compose.yml -o -name compose.yaml -o -name pyproject.toml -o -name Cargo.toml -o -name go.mod \\) -print 2>/dev/null | head -150", 40_000); return x.out.split('\n').filter { it.startsWith("/") }.map { it.substringBeforeLast('/') }.distinct() }
    /** "n8n" or "~/site" to a real folder on that computer. */
    fun folder(s: ServerInfo, q: String): String { val w = q.trim(); if (w.startsWith("/")) return w.trimEnd('/').ifEmpty { "/" }; val home = app.servers.machine(s).home().trimEnd('/'); if (w.startsWith("~")) return home + w.drop(1).trimEnd('/'); if (w.isEmpty()) return jobs().firstOrNull { it.server == s.id }?.dir ?: throw SshError(t("In welke map staat het project?", "In which folder is the project?"), "folder")
        val l = (folders(s) + search(s)).distinct(); fun n(x: String) = x.substringAfterLast('/').lowercase()
        return l.firstOrNull { n(it) == w.lowercase() } ?: l.firstOrNull { w.lowercase().replace(' ', '-') in n(it) } ?: Mend.best(w, l.map { n(it) })?.let { l[it] } ?: throw SshError(t("Ik vind geen project “$w” op ${s.name}.${if (l.isEmpty()) "" else " Wel: " + l.take(12).joinToString(", ") { n(it) } + "."}", "I can't find a project “$w” on ${s.name}.${if (l.isEmpty()) "" else " There is: " + l.take(12).joinToString(", ") { n(it) } + "."}"), "folder") }

    /** Asks first unless the user pressed the button, with the exact task on the screen. */
    fun start(s: ServerInfo, dir: String, agent: Coder?, prompt: String, look: Boolean, sure: Boolean, resume: String = ""): CodeJob {
        val here = agents(s); if (here.isEmpty()) throw SshError(t("Er staat geen programma zoals Claude Code of OpenCode op ${s.name}.", "There is no program such as Claude Code or OpenCode on ${s.name}."), "agent"); val a = if (agent == null) here.firstOrNull { it.signedIn } ?: here[0] else here.firstOrNull { it.agent == agent } ?: throw SshError(t("${agent.title} staat niet op ${s.name}. Wel: ${here.joinToString(", ") { it.agent.title }}.", "${agent.title} is not on ${s.name}. There is: ${here.joinToString(", ") { it.agent.title }}."), "agent")
        if (!a.signedIn) throw SshError(t("${a.agent.title} op ${s.name} is niet ingelogd. Log daar één keer in met: ${a.agent.help}", "${a.agent.title} on ${s.name} is not signed in. Sign in there once with: ${a.agent.help}"), "login"); val at = folder(s, dir)
        val detail = t("Wat: ${a.agent.title} ${if (look) "bekijkt het project en geeft advies" else "past het project aan"}\nWaar: ${s.name}, map $at\nOpdracht: $prompt\nGevolg: ${if (look) "er verandert niets" else "bestanden in deze map kunnen veranderen"}\nKopie: ${if (look) "niet nodig" else "JARVIS bewaart eerst hoe het nu is, zodat je terug kunt"}", "What: ${a.agent.title} ${if (look) "looks at the project and gives advice" else "changes the project"}\nWhere: ${s.name}, folder $at\nTask: $prompt\nResult: ${if (look) "nothing changes" else "files in this folder may change"}\nBackup: ${if (look) "not needed" else "JARVIS first keeps the current state, so you can go back"}")
        val id = java.lang.Long.toString(System.currentTimeMillis(), 36) + (1000..9999).random(); val job = CodeJob(id, s.id, at, a.agent, prompt, System.currentTimeMillis(), look, session = resume)
        val r = app.servers.access.service(s, "${a.agent.title} in $at: ${prompt.take(200)}", detail, sure) { m -> val x = m.script("umask 077; mkdir -p \"\$HOME/.jarvis/code/$id\" && cat > \"\$HOME/.jarvis/code/$id/task\"", 20_000, prompt); if (x.code != 0) throw SshError(x.err.ifEmpty { "code ${x.code}" }); val y = m.script(CodeRun.start(id, at, a.agent, look, resume), 90_000); when { "BEGONNEN" in y.out -> y.out.substringAfter("BEGONNEN").trim(); "GEENMAP" in y.out -> throw SshError(t("De map $at bestaat niet op ${s.name}.", "The folder $at does not exist on ${s.name}."), "folder"); else -> throw SshError(t("Starten lukte niet: ", "Starting failed: ") + (y.err + y.out).trim().take(400)) } }
        job.save = r; store(listOf(job) + jobs()); follow(id); return job
    }
    /** Looks at a running task every few seconds, also with the app in the background; the task itself doesn't need the phone. */
    fun follow(id: String) { if (!watching.add(id)) return; app.keepAlive("code", true); app.io { try { var n = 0; var bad = 0; while (true) { Thread.sleep(if (n++ < 20) 3000 else if (app.visible) 10_000 else 30_000); val j = get(id) ?: break; if (j.state != "loopt") break; try { refresh(j); bad = 0 } catch (e: SshError) { if (++bad > 30 || e.code == "paused") break } } } finally { watching.remove(id); if (watching.isEmpty()) app.keepAlive("code", false) } } }
    /** After a restart of the app the open tasks are picked up again. */
    fun resume() = jobs().filter { it.state == "loopt" }.forEach { follow(it.id) }

    fun refresh(j: CodeJob): CodeJob {
        val s = app.servers.list().firstOrNull { it.id == j.server } ?: throw SshError(t("Deze computer staat niet meer op de telefoon.", "This computer is no longer on the phone.")); val o = app.servers.machine(s).script(CodeRun.look(j.id), 40_000).out; val sec = HashMap<String, StringBuilder>(); var cur: StringBuilder? = null
        for (l in o.split('\n')) if (cur !== sec["out"] && Regex("^@(code|alive|save|stat|new|err|out|weg)$").matches(l.trim()) || cur == null) cur = StringBuilder().also { sec[l.trim().drop(1)] = it } else cur.append(l).append('\n'); fun g(k: String) = sec[k]?.toString()?.trim().orEmpty()
        if ("weg" in sec) { j.state = "mislukt"; j.text = t("De gegevens van deze taak staan niet meer op ${s.name}.", "The data of this task is no longer on ${s.name}."); store(jobs()); return j }
        val code = g("code"); val out = g("out"); val (said, err) = answer(j, out); val fresh = g("new"); j.changes = listOf(g("stat"), if (fresh.isEmpty()) "" else t("Nieuwe bestanden:\n", "New files:\n") + fresh).filter { it.isNotEmpty() }.joinToString("\n")
        val was = j.state; if (code.isNotEmpty()) { j.state = if (code == "gestopt") "gestopt" else if (code == "0" && !err) "klaar" else "mislukt"; j.text = said.ifEmpty { g("err") }.take(20_000); if (j.state == "mislukt") j.text = (g("err").takeLast(1500) + "\n" + said).trim().take(20_000).ifEmpty { "Code $code" }; if (j.ended == 0L) j.ended = System.currentTimeMillis() }
        else if (g("alive") != "ja") { j.state = "mislukt"; j.text = t("Het programma is gestopt zonder te zeggen hoe het afliep, bijvoorbeeld omdat de computer opnieuw startte.", "The program stopped without saying how it ended, for example because the computer restarted."); j.ended = System.currentTimeMillis() }
        store(jobs()); if (was == "loopt" && j.state != "loopt") { app.changed("code.done"); Notes.show(app, tell(j).lineSequence().first(), j.text.take(300), if (j.state == "klaar") Notes.INFO else Notes.ALERT, Notes.open(app, "code"), j.id.hashCode()) }; return j
    }
    /** Claude Code answers in JSON with its own verdict; the others in plain text. */
    private fun answer(j: CodeJob, out: String): Pair<String, Boolean> { if (j.agent != Coder.CLAUDE) return out.replace(Regex("\u001B\\[[0-9;?]*[A-Za-z]"), "").trim() to false; val o = try { JSONObject(out.substring(out.indexOf('{').coerceAtLeast(0))) } catch (_: Exception) { return out.trim() to false }; o.s("session_id").ifEmpty { null }?.let { j.session = it }; return o.s("result").ifEmpty { o.s("subtype") } to (o.optBoolean("is_error") || o.s("subtype").startsWith("error")) }
    fun tell(j: CodeJob): String { val w = j.dir.substringAfterLast('/'); val n = j.changes.lines().count { '|' in it } + j.changes.substringAfter(t("Nieuwe bestanden:\n", "New files:\n"), "").lines().count { it.isNotBlank() }
        return when (j.state) { "loopt" -> t("${j.agent.title} is nog bezig in $w.", "${j.agent.title} is still working in $w."); "klaar" -> t("${j.agent.title} is klaar in $w. ", "${j.agent.title} is done in $w. ") + (if (j.look) t("Er is alleen gekeken.", "It only looked.") else if (j.changes.isEmpty()) t("Er zijn geen bestanden gewijzigd.", "No files changed.") else t("$n ${if (n == 1) "bestand" else "bestanden"} gewijzigd of nieuw.", "$n ${if (n == 1) "file" else "files"} changed or new.")) + (if (j.tests.isEmpty() && !j.look) t(" De tests zijn nog niet gedraaid.", " The tests have not run yet.") else "")
            "gestopt" -> t("${j.agent.title} is gestopt in $w.", "${j.agent.title} was stopped in $w."); else -> t("${j.agent.title} is niet gelukt in $w.", "${j.agent.title} did not succeed in $w.") } }
    private fun at(j: CodeJob) = app.servers.list().firstOrNull { it.id == j.server } ?: throw SshError(t("Deze computer staat niet meer op de telefoon.", "This computer is no longer on the phone."))
    fun stop(j: CodeJob) { app.servers.machine(at(j)).script(CodeRun.stop(j.id), 20_000); refresh(j) }
    /** Only after the user confirmed it. */
    fun undo(j: CodeJob): String { val s = at(j); return app.servers.access.service(s, "terugzetten ${j.dir}", j.dir, true) { m -> val x = m.script(CodeRun.undo(j.id), 120_000); if ("TERUG" !in x.out) throw SshError(if ("GEENKOPIE" in x.out) t("Van deze map is geen kopie gemaakt, want hij was te groot.", "No copy was made of this folder, because it was too big.") else t("Terugzetten lukte niet: ", "Going back failed: ") + (x.err + x.out).trim().take(300)); t("Alles staat weer zoals voor deze opdracht. Nieuwe bestanden zijn blijven staan.", "Everything is as it was before this task. New files were kept.") }.also { try { refresh(j) } catch (_: SshError) {} } }
    /** Runs the project's own tests; the verdict is the exit code of those tests. */
    fun test(j: CodeJob): String { val x = app.servers.machine(at(j)).script(CodeRun.tests(j.dir), 920_000); val cmd = Regex("@test (.*)").find(x.out)?.groupValues?.get(1); val code = Regex("@code (\\d+)").find(x.out)?.groupValues?.get(1)
        val r = if ("@geen" in x.out) t("Dit project heeft geen tests die JARVIS herkent.", "This project has no tests that JARVIS recognises.") else if (code == "0") t("Tests geslaagd ($cmd).", "Tests passed ($cmd).") else if (code == null) t("De tests gaven geen uitslag.", "The tests gave no result.") else t("Tests MISLUKT ($cmd, code $code).", "Tests FAILED ($cmd, code $code).") + "\n" + x.out.substringAfter('\n').substringBeforeLast("@code").trim().takeLast(3000); j.tests = r; store(jobs()); return r }
}
