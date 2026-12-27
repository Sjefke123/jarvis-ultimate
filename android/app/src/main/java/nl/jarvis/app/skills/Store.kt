package nl.jarvis.app.skills

import nl.jarvis.app.App
import nl.jarvis.app.git.GitHub
import nl.jarvis.app.logic.Shop
import nl.jarvis.app.net.*
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** One skill in the store. [bundle] is there when it came with the app; otherwise it is fetched and checked against [sha]. */
class Offer(val id: String, val name: String, val about: String, val version: String, val author: String, val group: String, val permissions: List<String>, val hosts: List<String>, val url: String, val sha: String, val bundle: JSONObject? = null)

/** The skill store: free skills from the public JARVIS repository. Reading needs no account; publishing goes with the user's own GitHub link and only after a yes. */
class Store(private val app: App) {
    private fun t(a: String, b: String) = if (app.nl) a else b
    @Volatile private var kept: Pair<Long, List<Offer>>? = null; @Volatile var offline = false; private set
    private fun get(url: String): ByteArray { val c = Http.base.newBuilder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build(); try { return c.newCall(Request.Builder().url(url).build()).execute().use { if (!it.isSuccessful) throw ApiError(it.code, t("De skillwinkel gaf fout ${it.code}.", "The skill store returned error ${it.code}.")); val b = it.body!!; if (b.contentLength() > MAX) throw ApiError(413, t("Deze skill is te groot.", "This skill is too big.")); b.bytes() } } catch (e: Exception) { throw Http.fail(e, t("De skillwinkel", "The skill store")) } }

    /** Everything this phone can use, newest version of each. Works without internet with what came along. */
    fun list(fresh: Boolean = false): List<Offer> {
        kept?.takeIf { !fresh && System.currentTimeMillis() - it.first < 10 * 60_000 }?.let { return it.second }
        val can = app.skills.prompts.getJSONArray("permissions").list().map { it.s("id") }.toSet(); val out = LinkedHashMap<String, Offer>(); offline = false
        for (b in app.skills.market()) { val m = b.getJSONObject("manifest"); out[m.s("id")] = Offer(m.s("id"), m.s("name"), m.s("description"), m.s("version"), m.s("author"), m.s("category"), m.optJSONArray("permissions")?.strings().orEmpty(), m.optJSONArray("hosts")?.strings().orEmpty(), "", "", b) }
        for (f in listOf("index.json", "community.json")) try {
            for (s in JSONObject(get(BASE + f).decodeToString()).getJSONArray("skills").list()) {
                val o = Offer(s.s("id"), s.s("name"), s.s("description"), s.s("version"), s.s("author"), s.s("category"), s.optJSONArray("permissions")?.strings().orEmpty(), s.optJSONArray("hosts")?.strings().orEmpty(), BASE + s.s("file"), s.s("sha256"))
                if (!ID.matches(o.id) || !FILE.matches(s.s("file")) || o.permissions.any { it !in can }) continue
                val had = out[o.id]; if (had == null || Shop.newer(o.version, had.version)) out[o.id] = o
            }
        } catch (e: ApiError) { if (e.status == 0) { offline = true; break } } catch (_: org.json.JSONException) {}
        return out.values.sortedBy { it.name.lowercase() }.also { if (!offline) kept = System.currentTimeMillis() to it }
    }
    /** The complete skill, exactly as the store promised it. */
    fun fetch(o: Offer): JSONObject {
        o.bundle?.let { return it }; val s = get(o.url).decodeToString(); if (Http.sha256(Shop.canon(s).toByteArray()) != o.sha) throw ApiError(409, t("Deze skill is niet hetzelfde als in de winkel staat. Ik installeer hem niet.", "This skill is not the same as in the store. I won't install it."))
        val j = try { JSONObject(s) } catch (e: org.json.JSONException) { throw ApiError(409, t("Deze skill is beschadigd.", "This skill is damaged.")) }; if (j.optJSONObject("manifest")?.s("id") != o.id) throw ApiError(409, t("Deze skill is beschadigd.", "This skill is damaged.")); return j
    }

    // ---- publishing ---------------------------------------------------------------------------------------------------
    /** What would become public. Throws when something private is in it, so nothing leaves the phone by mistake. */
    fun prepare(id: String): JSONObject {
        val x = JSONObject(app.skills.export(id)); val m = x.getJSONObject("manifest")
        // The question that led to this skill can be personal and is not needed by anyone else.
        val b = obj("manifest" to m, "code" to x.s("code"), "docs" to "# ${m.s("name")}\n\n${m.s("description")}\n", "tests" to (x.optJSONArray("tests") ?: JSONArray()))
        app.skills.problems(app.skills.inspect(b)).takeIf { it.isNotEmpty() }?.let { throw ApiError(400, it) }
        val l = Shop.leaks(b.toString().replace("\\/", "/").replace("\\\"", "\""), app.secrets.values() + listOf(app.prefs.userName), app.nl)
        if (l.isNotEmpty()) throw ApiError(409, t("Ik publiceer dit niet. In de skill staat ${l.joinToString(" en ")}. Laat dat eerst weghalen met Verbeteren.", "I won't publish this. The skill contains ${l.joinToString(" and ")}. Have that removed first with Improve."), "private")
        val r = app.skills.test(b); if ((b.optJSONArray("tests")?.length() ?: 0) == 0 || !r.optBoolean("ok")) throw ApiError(409, t("Alleen skills waarvan alle tests slagen mogen in de winkel.", "Only skills that pass all their tests may go into the store.")); return b
    }
    /** Puts [b] in the public store. Only called after the user saw it and said yes. */
    fun publish(b: JSONObject): String {
        val hub = nl.jarvis.app.make.Makes.of(app).hub() ?: throw ApiError(409, t("Koppel eerst GitHub.", "Link GitHub first."), "github"); val m = b.getJSONObject("manifest"); val id = m.s("id"); if (!ID.matches(id)) throw ApiError(400, "id")
        val repo = hub.find(REPO); if (repo?.canPush != true) throw ApiError(403, t("Met jouw GitHub-koppeling mag JARVIS niet in de skillwinkel schrijven. Kies Delen om de skill zelf te sturen.", "With your GitHub link JARVIS may not write to the skill store. Choose Share to send the skill yourself."), "rights")
        if (JSONObject(hub.file(REPO, "marketplace/index.json", repo.branch)).getJSONArray("skills").list().any { it.s("id") == id }) throw ApiError(409, t("In de winkel staat al een skill met deze naam. Laat hem met Verbeteren een andere naam geven.", "The store already has a skill with this name. Have it renamed with Improve."))
        val head = hub.head(REPO, repo.branch) ?: throw ApiError(404, t("De skillwinkel is niet gevonden.", "The skill store was not found.")); val canon = Shop.asScript(b.toString()); val sha = Http.sha256(canon.toByteArray()); val text = Shop.file(canon, sha); val file = "community/$id.json"
        val index = try { JSONObject(hub.file(REPO, "marketplace/community.json", head)) } catch (e: ApiError) { if (e.status != 404) throw e; obj("format" to "jarvis-marketplace/1", "name" to "Van gebruikers", "skills" to JSONArray()) }
        val old = index.getJSONArray("skills").list(); old.firstOrNull { it.s("id") == id }?.let { if (!Shop.newer(m.s("version"), it.s("version"))) throw ApiError(409, t("Versie ${it.s("version")} staat al in de winkel.", "Version ${it.s("version")} is already in the store.")) }
        val e = obj("id" to id, "name" to m.s("name"), "description" to m.s("description"), "category" to m.s("category"), "version" to m.s("version"), "author" to nl.jarvis.app.make.Makes.of(app).login.ifEmpty { "JARVIS" }, "icon" to m.s("icon"), "permissions" to (m.optJSONArray("permissions") ?: JSONArray()), "hosts" to (m.optJSONArray("hosts") ?: JSONArray()), "builtin" to false, "file" to file, "sha256" to sha)
        index.put("skills", JSONArray((old.filter { it.s("id") != id } + e).sortedBy { it.s("id") }))
        hub.commit(REPO, repo.branch, head, mapOf("marketplace/$file" to text, "marketplace/community.json" to index.toString(1) + "\n"), emptyList(), "Skill store: ${m.s("name")} ${m.s("version")} [skip ci]"); kept = null
        return t("${m.s("name")} staat in de skillwinkel. Na een paar minuten kan iedereen hem installeren.", "${m.s("name")} is in the skill store. Everyone can install it after a few minutes.")
    }
    companion object { const val REPO = "Sjefke123/jarvis-ultimate"; private const val BASE = "https://raw.githubusercontent.com/$REPO/main/marketplace/"; private const val MAX = 2_000_000L; private val ID = Regex("[a-z0-9][a-z0-9_-]{1,60}"); private val FILE = Regex("(?:bundles|community)/[a-z0-9_-]+\\.json") }
}
