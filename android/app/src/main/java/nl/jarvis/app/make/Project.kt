package nl.jarvis.app.make

import nl.jarvis.app.net.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class Step(val busy: Boolean) { PLAN(true), WRITE(true), REVIEW(false), PUSH(true), BUILD(true), FIX(true), CHANGE(true), DONE(false), FAILED(false), STOPPED(false) }

/** One thing the user is making. Everything is in one folder, so it survives a restart: project.json, files/ and out/. */
class Project(val dir: File) {
    val id: String get() = dir.name
    var title = ""; var slug = ""; var request = ""; var summary = ""; var kind: Kind? = null; var mc = "1.21.4"; var step = Step.PLAN; var resume = Step.PLAN; var status = ""; var error = ""
    /** Files still to write, with what they are for. */
    val plan = LinkedHashMap<String, String>(); val removed = LinkedHashSet<String>(); val notes = ArrayList<Pair<Long, String>>()
    var repo = ""; var branch = ""; var head = ""; var target = ""; var runId = 0L; var runUrl = ""; var version = 0; var round = 0; var log = ""; var wish = ""; var imported = false; var result = ""; var resultVersion = 0; var created = 0L; var updated = 0L
    val pkg get() = "nl.jarvis.made." + slug.replace("-", "").ifEmpty { "app" }.let { if (it[0].isDigit() || it in JAVA_WORDS) "a$it" else it }
    val out get() = File(dir, "out").apply { mkdirs() }; private val src get() = File(dir, "files").apply { mkdirs() }
    val resultFile: File? get() = result.takeIf { it.isNotEmpty() }?.let { File(out, it) }?.takeIf { it.isFile }

    @Synchronized fun files(): Map<String, String> { val r = src; return r.walkTopDown().filter { it.isFile }.map { it.relativeTo(r).invariantSeparatorsPath to it }.sortedBy { it.first }.associate { it.first to it.second.readText() } }
    @Synchronized fun put(path: String, text: String) { val f = safe(path); f.parentFile!!.mkdirs(); f.writeText(text); removed.remove(path) }
    @Synchronized fun remove(path: String) { if (safe(path).delete()) removed.add(path) }
    private fun safe(path: String): File { val r = src.canonicalFile; val f = File(r, path).canonicalFile; require(f.path.startsWith(r.path + File.separator)) { "pad" }; return f }
    /** What goes into the repository: the AI's files with ours on top. */
    fun all(): Map<String, String> = files() + Template.files(this)

    @Synchronized fun note(t: String) { notes += System.currentTimeMillis() to t; while (notes.size > 60) notes.removeAt(0) }
    @Synchronized fun save() {
        updated = System.currentTimeMillis(); if (created == 0L) created = updated
        val o = obj("title" to title, "slug" to slug, "request" to request, "summary" to summary, "kind" to (kind?.id ?: ""), "mc" to mc, "step" to step.name, "resume" to resume.name, "status" to status, "error" to error, "plan" to JSONArray(plan.map { obj("path" to it.key, "for" to it.value) }), "removed" to JSONArray(removed.toList()), "notes" to JSONArray(notes.map { obj("at" to it.first, "text" to it.second) }),
            "repo" to repo, "branch" to branch, "head" to head, "target" to target, "runId" to runId, "runUrl" to runUrl, "version" to version, "round" to round, "log" to log, "wish" to wish, "imported" to imported, "result" to result, "resultVersion" to resultVersion, "created" to created, "updated" to updated)
        dir.mkdirs(); val t = File(dir, "project.json.new"); t.writeText(o.toString()); val f = File(dir, "project.json"); if (!t.renameTo(f)) { f.delete(); t.renameTo(f) }
    }
    companion object {
        fun load(dir: File): Project? = try { val o = JSONObject(File(dir, "project.json").readText()); Project(dir).apply { title = o.s("title"); slug = o.s("slug"); request = o.s("request"); summary = o.s("summary"); kind = Kind.of(o.s("kind")); mc = o.s("mc").ifEmpty { "1.21.4" }; step = Step.valueOf(o.s("step")); resume = Step.valueOf(o.s("resume")); status = o.s("status"); error = o.s("error"); o.getJSONArray("plan").list().forEach { plan[it.s("path")] = it.s("for") }; removed += o.getJSONArray("removed").strings(); o.getJSONArray("notes").list().forEach { notes += it.optLong("at") to it.s("text") }
            repo = o.s("repo"); branch = o.s("branch"); head = o.s("head"); target = o.s("target"); runId = o.optLong("runId"); runUrl = o.s("runUrl"); version = o.optInt("version"); round = o.optInt("round"); log = o.s("log"); wish = o.s("wish"); imported = o.optBoolean("imported"); result = o.s("result"); resultVersion = o.optInt("resultVersion"); created = o.optLong("created"); updated = o.optLong("updated") } } catch (e: Exception) { null }
        private val JAVA_WORDS = "abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized this throw throws transient try void volatile while true false null".split(' ').toSet()
        fun slug(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(36).trim('-').ifEmpty { "project" }
    }
}
