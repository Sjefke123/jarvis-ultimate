package nl.jarvis.app.git

import nl.jarvis.app.net.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.concurrent.TimeUnit

class Repo(val full: String, val private: Boolean, val branch: String, val url: String, val about: String, val pushed: String, val canPush: Boolean)
class Run(val id: Long, val status: String, val conclusion: String, val url: String, val sha: String)
class Job(val id: Long, val name: String, val conclusion: String, val steps: List<Pair<String, String>>)
class Artifact(val id: Long, val name: String, val size: Long, val expired: Boolean)

/** The part of GitHub that JARVIS needs. The token is only ever sent to [base]; it never appears in a message or a log. */
class GitHub(token: String, private val base: String = SITE, private val nl: Boolean = true) {
    private val token = token.trim(); private val http: OkHttpClient = Http.base.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    private fun t(a: String, b: String) = if (nl) a else b
    private fun req(path: String) = Request.Builder().url(base + path).header("Authorization", "Bearer $token").header("Accept", "application/vnd.github+json").header("X-GitHub-Api-Version", "2022-11-28").header("User-Agent", "JARVIS-Android")
    private fun <T> send(r: Request, use: (okhttp3.Response) -> T): T = try { http.newCall(r).execute().use { if (!it.isSuccessful) throw explain(it); use(it) } } catch (e: org.json.JSONException) { throw ApiError(0, t("GitHub gaf een onverwacht antwoord.", "GitHub gave an unexpected answer.")) } catch (e: Exception) { throw Http.fail(e, "GitHub") }
    private fun text(path: String, method: String = "GET", body: Any? = null): String = send(req(path).method(method, if (method == "GET") null else Http.body(body)).build()) { it.body?.string() ?: "" }
    private fun obj(path: String, method: String = "GET", body: Any? = null) = parse(text(path, method, body)) as? JSONObject ?: throw ApiError(0, t("GitHub gaf een onverwacht antwoord.", "GitHub gave an unexpected answer."))
    private fun parse(s: String): Any? = try { JSONTokener(s).nextValue() } catch (e: org.json.JSONException) { null }

    private fun explain(r: okhttp3.Response): ApiError {
        val o = parse(r.body?.string() ?: "") as? JSONObject; val m = ((o?.s("message") ?: "") + " " + o?.optJSONArray("errors")?.list()?.joinToString(" ") { it.s("message") }.orEmpty()).trim().replace(token, "***").take(240); val need = r.header("x-accepted-github-permissions") ?: ""
        return when {
            r.code == 401 -> ApiError(401, t("GitHub kent deze token niet (meer). Maak een nieuwe en koppel opnieuw.", "GitHub does not know this token (any more). Make a new one and link again."), "token")
            r.code == 429 || r.code == 403 && (r.header("x-ratelimit-remaining") == "0" || r.header("retry-after") != null) -> ApiError(429, t("GitHub vraagt om even te wachten (limiet bereikt).", "GitHub asks to wait a moment (limit reached)."), "limit")
            r.code == 403 -> ApiError(403, t("De token mist een recht${if (need.isNotEmpty()) ": ${need.replace("=", " → ")}" else ""}. Pas de token op GitHub aan of maak een nieuwe.", "The token lacks a permission${if (need.isNotEmpty()) ": ${need.replace("=", " → ")}" else ""}. Change the token on GitHub or make a new one."), "rights")
            r.code == 404 -> ApiError(404, t("GitHub vindt dit niet, of de token mag er niet bij.", "GitHub can't find this, or the token has no access to it."), "missing")
            r.code == 410 -> ApiError(410, t("Dit is op GitHub al verlopen.", "This has already expired on GitHub."), "gone")
            else -> ApiError(r.code, t("GitHub gaf fout ", "GitHub gave error ") + r.code + if (m.isNotEmpty()) ": $m" else ".")
        }
    }

    // ---- account and repositories ---------------------------------------------------------------------------------------
    /** Login name and the expiry date of the token (empty when it does not expire). */
    fun user(): Pair<String, String> = send(req("/user").build()) { JSONObject(it.body!!.string()).s("login") to (it.header("github-authentication-token-expiration") ?: "").take(10) }
    fun repos(): List<Repo> { val out = ArrayList<Repo>(); for (p in 1..5) { val l = JSONArray(text("/user/repos?per_page=100&sort=pushed&affiliation=owner,collaborator&page=$p")).list(); out += l.map(::repo); if (l.size < 100) break }; return out }
    private fun repo(o: JSONObject) = Repo(o.s("full_name"), o.optBoolean("private"), o.s("default_branch").ifEmpty { "main" }, o.s("html_url"), o.s("description"), o.s("pushed_at"), o.optJSONObject("permissions")?.optBoolean("push") ?: false)
    fun find(full: String): Repo? = try { repo(obj("/repos/${name(full)}")) } catch (e: ApiError) { if (e.status == 404) null else throw e }
    /** Always private. Null when the account already has a repository with this name. */
    fun create(name: String, about: String): Repo? = try { repo(obj("/user/repos", "POST", obj("name" to name, "description" to about.take(300), "private" to true, "auto_init" to true, "has_wiki" to false, "has_projects" to false))).also { if (!it.private) throw ApiError(0, t("GitHub maakte de repo niet privé. Er is niets in gezet.", "GitHub did not make the repository private. Nothing was put in it.")) } } catch (e: ApiError) { if (e.status == 422) null else throw e }

    // ---- code -------------------------------------------------------------------------------------------------------------
    fun head(full: String, branch: String): String? = try { obj("/repos/${name(full)}/git/ref/heads/${ref(branch)}").getJSONObject("object").s("sha") } catch (e: ApiError) { if (e.status == 404 || e.status == 409) null else throw e }
    fun branch(full: String, branch: String, sha: String) { obj("/repos/${name(full)}/git/refs", "POST", obj("ref" to "refs/heads/${ref(branch)}", "sha" to sha)) }
    /** One commit on top of [parent]. Never forced: when someone else was first, GitHub refuses. */
    fun commit(full: String, branch: String, parent: String, files: Map<String, String>, removed: Collection<String>, message: String): String {
        val r = "/repos/${name(full)}/git"; val top = obj("$r/commits/$parent").getJSONObject("tree").s("sha"); val there = if (removed.isEmpty()) emptySet() else tree(full, parent).map { it.first }.toSet()
        val list = JSONArray(); for ((p, c) in files) list.put(obj("path" to p, "mode" to "100644", "type" to "blob", "content" to c)); for (p in removed) if (p in there && p !in files) list.put(obj("path" to p, "mode" to "100644", "type" to "blob", "sha" to null))
        val tree = obj("$r/trees", "POST", obj("base_tree" to top, "tree" to list)).s("sha"); val sha = obj("$r/commits", "POST", obj("message" to message, "tree" to tree, "parents" to JSONArray().put(parent))).s("sha")
        obj("$r/refs/heads/${ref(branch)}", "PATCH", obj("sha" to sha, "force" to false)); return sha
    }
    /** Path and size of every file at a commit. */
    fun tree(full: String, sha: String): List<Pair<String, Long>> = (obj("/repos/${name(full)}/git/trees/$sha?recursive=1").optJSONArray("tree") ?: JSONArray()).list().filter { it.s("type") == "blob" && it.s("mode") != "120000" }.map { it.s("path") to it.optLong("size") }
    fun file(full: String, path: String, ref: String): String = send(req("/repos/${name(full)}/contents/" + path.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") } + "?ref=" + ref).header("Accept", "application/vnd.github.raw+json").build()) { it.body!!.string() }

    // ---- builds -----------------------------------------------------------------------------------------------------------
    /** The run of our own workflow for exactly this commit. */
    fun run(full: String, sha: String, workflow: String): Run? = (obj("/repos/${name(full)}/actions/runs?head_sha=$sha&per_page=30").optJSONArray("workflow_runs") ?: JSONArray()).list().filter { it.s("path").substringBefore('@') == workflow && it.s("head_sha") == sha }.maxByOrNull { it.optLong("id") }?.let(::run)
    fun run(full: String, id: Long): Run = run(obj("/repos/${name(full)}/actions/runs/$id"))
    private fun run(o: JSONObject) = Run(o.getLong("id"), o.s("status"), o.s("conclusion"), o.s("html_url"), o.s("head_sha"))
    fun jobs(full: String, run: Long): List<Job> = (obj("/repos/${name(full)}/actions/runs/$run/jobs?per_page=50").optJSONArray("jobs") ?: JSONArray()).list().map { j -> Job(j.getLong("id"), j.s("name"), j.s("conclusion"), (j.optJSONArray("steps") ?: JSONArray()).list().map { it.s("name") to it.s("conclusion").ifEmpty { it.s("status") } }) }
    /** The last part of a job log; GitHub redirects to its own storage, where the token is not sent along. */
    fun log(full: String, job: Long, max: Int = 400_000): String = send(req("/repos/${name(full)}/actions/jobs/$job/logs").build()) { r -> val rd = r.body!!.charStream(); val b = StringBuilder(); val c = CharArray(16384); while (true) { val n = rd.read(c); if (n < 0) break; b.append(c, 0, n); if (b.length > max * 2) b.delete(0, b.length - max) }; b.takeLast(max).toString().replace(token, "***") }
    fun cancel(full: String, run: Long) { text("/repos/${name(full)}/actions/runs/$run/cancel", "POST", JSONObject()) }
    fun artifacts(full: String, run: Long): List<Artifact> = (obj("/repos/${name(full)}/actions/runs/$run/artifacts?per_page=50").optJSONArray("artifacts") ?: JSONArray()).list().map { Artifact(it.getLong("id"), it.s("name"), it.optLong("size_in_bytes"), it.optBoolean("expired")) }
    fun download(full: String, artifact: Long, to: File, max: Long = 400L shl 20, progress: (Long) -> Unit = {}) { send(req("/repos/${name(full)}/actions/artifacts/$artifact/zip").build()) { r -> to.outputStream().use { o -> val s = r.body!!.byteStream(); val b = ByteArray(1 shl 16); var n = 0L; while (true) { val k = s.read(b); if (k < 0) break; n += k; if (n > max) throw ApiError(0, t("Het resultaat is te groot voor de telefoon.", "The result is too big for the phone.")); o.write(b, 0, k); progress(n) } } } }

    private fun name(f: String) = f.also { require(FULL.matches(it)) { "repo" } }
    private fun ref(b: String) = b.also { if (!Regex("[A-Za-z0-9._/-]{1,200}").matches(it) || ".." in it) throw ApiError(0, t("De branch “$it” heeft tekens die JARVIS niet ondersteunt.", "Branch “$it” has characters that JARVIS does not support.")) }
    companion object {
        const val SITE = "https://api.github.com"; private val FULL = Regex("[A-Za-z0-9-]{1,40}/[A-Za-z0-9._-]{1,100}")
        fun looksRight(token: String) = Regex("(github_pat_|ghp_)[A-Za-z0-9_]{20,250}").matches(token.trim())
        /** GitHub's own page with the right permissions already filled in. */
        const val NEW_TOKEN = "https://github.com/settings/personal-access-tokens/new?name=JARVIS&description=JARVIS%20op%20mijn%20telefoon&expires_in=90&administration=write&contents=write&workflows=write&actions=write"
        const val TOKENS = "https://github.com/settings/personal-access-tokens"
    }
}
