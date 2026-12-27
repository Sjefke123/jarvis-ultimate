package nl.jarvis.app.skills

import nl.jarvis.app.device.Progress
import android.util.AtomicFile
import nl.jarvis.app.App
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import nl.jarvis.app.service.Notes
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Skills that live and run on this phone, with the same format as on the computer. */
class Skills(private val app: App) {
    val store = Store(app); val sandbox = Sandbox(app); private val dir = File(app.filesDir, "skills").apply { mkdirs() }; private val all = ConcurrentHashMap<String, JSONObject>(); @Volatile private var ready = false
    val prompts by lazy { JSONObject(app.assets.open("skills/prompts.json").bufferedReader().readText()) }
    private val bundled by lazy { JSONArray(app.assets.open("skills/bundled.json").bufferedReader().readText()).list() }
    private fun save(o: JSONObject) { val f = AtomicFile(File(dir, "${id(o)}.json")); val s = f.startWrite(); try { s.write(o.toString().toByteArray()); f.finishWrite(s) } catch (e: Exception) { f.failWrite(s); throw e } }
    fun id(o: JSONObject): String = man(o).s("id"); fun man(o: JSONObject): JSONObject = o.getJSONObject("bundle").getJSONObject("manifest")
    @Synchronized private fun load() {
        if (ready) return
        for (f in dir.listFiles() ?: emptyArray()) if (f.name.endsWith(".json")) try { val o = JSONObject(AtomicFile(f).readFully().decodeToString()); all[id(o)] = o } catch (e: Exception) { android.util.Log.w("JARVIS", "Skill ${f.name} is beschadigd") }
        val gone = app.prefs.state("skills.gone").split(',')
        for (b in bundled) if (b.optBoolean("builtin")) { val m = b.getJSONObject("manifest"); val i = m.s("id"); val had = all[i]; if (i in gone || had != null && (had.s("source") != "ingebouwd" || man(had).s("version") == m.s("version"))) continue; put(b, "ingebouwd", had) }
        ready = true
    }
    private fun put(b: JSONObject, source: String, had: JSONObject?): JSONObject {
        val clean = obj("manifest" to b.getJSONObject("manifest"), "code" to b.s("code"), "docs" to b.s("docs"), "tests" to (b.optJSONArray("tests") ?: JSONArray())); val old = JSONArray(); if (had != null) { old.put(had.getJSONObject("bundle")); (had.optJSONArray("old") ?: JSONArray()).list().take(9).forEach { old.put(it) } }
        return obj("bundle" to clean, "source" to source, "on" to (had?.optBoolean("on", true) ?: true), "old" to old, "kv" to (had?.optJSONObject("kv") ?: JSONObject()), "settings" to (had?.optJSONObject("settings") ?: JSONObject()), "at" to System.currentTimeMillis()).also { all[id(it)] = it; save(it) }
    }
    fun list(): List<JSONObject> { load(); return all.values.sortedBy { man(it).s("name").lowercase() } }
    operator fun get(i: String): JSONObject? { load(); return all[i] }
    /** Bundled skills that are not installed yet; a small marketplace that needs no computer. */
    fun market(): List<JSONObject> { load(); return bundled.filter { it.getJSONObject("manifest").s("id").let { i -> !all.containsKey(i) } } }
    fun perm(p: String): String = prompts.getJSONArray("permissions").list().firstOrNull { it.s("id") == p }?.s(if (app.nl) "nl" else "en") ?: p

    /** Everything that must be right before a skill may be installed. */
    fun inspect(b: JSONObject): JSONObject = sandbox.check("T.check($b)") as JSONObject
    fun test(b: JSONObject): JSONObject = sandbox.test(b, ctx(b.getJSONObject("manifest"), null))
    fun problems(r: JSONObject): String { val p = r.getJSONArray("problems").strings(); if (p.isNotEmpty()) return "De skill is niet geldig: ${p.joinToString("; ")}"; val c = r.getJSONArray("computer").strings(); if (c.isNotEmpty()) return "Deze skill heeft de computer nodig (${c.joinToString(", ")})."; val s = r.getJSONObject("scan"); return if (s.s("verdict") == "gevaarlijk") "Geweigerd door de veiligheidscontrole: " + s.getJSONArray("findings").list().filter { it.s("level") == "gevaar" }.joinToString(" ") { it.s("text") } else "" }
    /** Checks and tests once more, so nothing gets in that was changed after approval. */
    fun install(b: JSONObject, source: String): JSONObject {
        load(); problems(inspect(b)).takeIf { it.isNotEmpty() }?.let { throw ApiError(400, it) }; val t = test(b); if ((b.optJSONArray("tests")?.length() ?: 0) > 0 && !t.optBoolean("ok")) throw ApiError(400, "De skill slaagt niet voor zijn tests: ${t.getJSONArray("results").list().firstOrNull { !it.optBoolean("ok") }?.s("error")}")
        val o = synchronized(this) { put(b, source, all[b.getJSONObject("manifest").s("id")]) }; o.put("test", t); save(o); app.prefs.state("skills.gone", app.prefs.state("skills.gone").split(',').filter { it.isNotEmpty() && it != id(o) }.joinToString(",")); app.changed("skills"); return o
    }
    fun enable(i: String, on: Boolean) { val o = this[i] ?: return; synchronized(o) { o.put("on", on); save(o) }; app.changed("skills") }
    fun remove(i: String) { val o = all.remove(i) ?: return; File(dir, "$i.json").delete(); (man(o).optJSONArray("secrets") ?: JSONArray()).list().forEach { app.secrets["skill:$i:${it.s("name")}"] = null }; app.prefs.state("skills.gone", (app.prefs.state("skills.gone").split(',').filter { it.isNotEmpty() } + i).distinct().joinToString(",")); app.changed("skills") }
    fun rollback(i: String) { val o = this[i] ?: return; val old = o.getJSONArray("old").list(); if (old.isEmpty()) throw ApiError(404, "Er is geen eerdere versie."); synchronized(o) { o.put("bundle", old[0]).put("old", JSONArray(old.drop(1))); o.remove("test"); save(o) }; app.changed("skills") }
    fun export(i: String): String = JSONObject((this[i] ?: throw ApiError(404, "Deze skill bestaat niet.")).getJSONObject("bundle").toString()).put("format", "jarvis-skill/1").toString(2)
    fun configure(i: String, settings: JSONObject, secrets: Map<String, String>) { val o = this[i] ?: return; synchronized(o) { o.put("settings", settings); save(o) }; for ((k, v) in secrets) if (v.isNotEmpty()) app.secrets["skill:$i:$k"] = v; app.changed("skills") }

    // ---- running ------------------------------------------------------------------------------------------------------
    fun triggers(): List<Trigger> = list().filter { it.optBoolean("on") }.flatMap { o -> val acts = man(o).getJSONObject("actions"); acts.keys().asSequence().flatMap { n -> val a = acts.getJSONObject(n); val ps = a.optJSONObject("params") ?: JSONObject(); val num = ps.keys().asSequence().filter { k -> ps.optJSONObject(k)?.s("type") in setOf("number", "integer") }.toSet(); (a.optJSONArray("triggers") ?: JSONArray()).strings().map { Trigger(id(o), n, it, num) } }.toList() }
    fun match(text: String): TriggerHit? = Triggers.match(Commands.strip(text), triggers()) ?: Triggers.match(text, triggers())
    /** One line per action, for the model. */
    fun catalog(): String = list().filter { it.optBoolean("on") }.joinToString("\n") { o -> val a = man(o).getJSONObject("actions"); a.keys().asSequence().joinToString("\n") { n -> val x = a.getJSONObject(n); "${id(o)}.$n(${x.optJSONObject("params")?.keys()?.asSequence()?.joinToString(", ") ?: ""}): ${x.s("description").take(90)}" } }
    private fun ctx(m: JSONObject, o: JSONObject?): JSONObject { val set = JSONObject(); (m.optJSONArray("settings") ?: JSONArray()).list().forEach { s -> val n = s.s("name"); set.put(n, o?.optJSONObject("settings")?.opt(n) ?: s.opt("default") ?: JSONObject.NULL) }; return obj("lang" to app.prefs.lang, "timezone" to TimeZone.getDefault().id, "settings" to set) }
    fun run(i: String, action: String, raw: JSONObject, depth: Int = 0): Any? {
        val o = this[i] ?: throw ApiError(404, "De skill $i bestaat niet op deze telefoon."); if (!o.optBoolean("on")) throw ApiError(409, "De skill ${man(o).s("name")} staat uit."); val b = o.getJSONObject("bundle"); val m = man(o)
        val c = sandbox.check("T.args({ manifest: $m }, ${JSONObject.quote(action)}, $raw)") as JSONObject; c.getJSONArray("problems").strings().takeIf { it.isNotEmpty() }?.let { throw ApiError(400, it.joinToString("; ")) }
        val t = System.currentTimeMillis(); var err = ""; try { return sandbox.run(b.s("code"), action, c.getJSONObject("args"), ctx(m, o)) { n, a -> broker(o, m, n, a, depth) }.also { if (depth == 0) Progress.add(app, "skillrun") } } catch (e: Exception) { err = e.message ?: "Mislukt"; throw e } finally { synchronized(o) { o.put("calls", o.optInt("calls") + 1).put("last", t); if (err.isEmpty()) o.remove("error") else o.put("fails", o.optInt("fails") + 1).put("error", err); if (all.containsKey(i)) save(o) } }
    }
    fun say(v: Any?): String = when (v) { null -> if (app.nl) "Klaar." else "Done."; is JSONObject -> v.s("tekst").ifEmpty { v.s("text") }.ifEmpty { v.toString(2) }; is JSONArray -> v.toString(2); else -> v.toString() }

    /** Every call out of the sandbox lands here: first the manifest the user approved, then the real work. */
    private fun broker(o: JSONObject, m: JSONObject, name: String, a: JSONArray, depth: Int): Any? {
        val perms = m.getJSONArray("permissions").strings(); fun need(p: String) { if (p !in perms) throw ApiError(403, "De skill heeft de permissie $p niet aangevraagd.") }; val sid = m.s("id"); val kv = o.getJSONObject("kv"); fun arg(n: Int) = if (a.isNull(n)) "" else a.optString(n)
        return when (name) {
            "http" -> http(m, a.getJSONObject(0), perms)
            "ai.ask" -> { need("ai.use"); val q = a.optJSONObject(1) ?: JSONObject(); if (q.optBoolean("json")) app.brain.json(q.s("system").ifEmpty { "Voer de opdracht uit." }, arg(0), 1500) { null } else app.brain.ask(q.s("system"), arg(0), q.optInt("maxTokens", 800).coerceIn(50, 3000)) }
            "memory.search" -> { need("memory.read"); JSONArray(app.store.recall(arg(0), 8)) }; "memory.save" -> { need("memory.write"); app.store.saveMemory(arg(0).take(1000)).also { app.changed("memory") } }
            "notify" -> { need("notify"); if (!Notes.show(app, arg(0), arg(1))) throw ApiError(403, "Meldingen staan uit voor JARVIS op deze telefoon."); true }
            "system.status" -> { need("system.info"); app.tools.info() }
            "store.get" -> kv.opt(arg(0)); "store.keys" -> JSONArray(kv.keys().asSequence().toList()); "store.delete" -> synchronized(o) { kv.remove(arg(0)); save(o); true }
            "store.set" -> synchronized(o) { val k = arg(0); if (k.isEmpty() || k.length > 200) throw ApiError(400, "Ongeldige sleutel."); val v = a.opt(1) ?: JSONObject.NULL; if (kv.toString().length + v.toString().length > 1_000_000) throw ApiError(400, "De opslag van deze skill is vol (1 MB)."); kv.put(k, v); save(o); true }
            "sleep" -> { Thread.sleep(a.optLong(0).coerceIn(0, 10_000)); true }; "log" -> true
            "tool" -> { val p = app.tools.skillPermission(arg(0)) ?: throw ApiError(404, "De telefoonfunctie ${arg(0)} bestaat niet voor skills."); need(p); app.tools.run(arg(0), a.optJSONObject(1) ?: JSONObject(), nl.jarvis.app.device.By.AI) }
            "skill" -> { need("skill.run"); if (depth >= 3) throw ApiError(0, "Skills roepen elkaar te diep aan."); run(arg(0), arg(1), a.optJSONObject(2) ?: JSONObject(), depth + 1) }
            else -> throw ApiError(404, "Dit kan alleen op de computer: $name")
        }
    }
    private fun fits(h: String, p: String) = h == p.lowercase() || p.startsWith("*.") && (h.endsWith(p.drop(1).lowercase()) || h == p.drop(2).lowercase())
    private fun http(m: JSONObject, q: JSONObject, perms: List<String>): JSONObject {
        val hosts = m.getJSONArray("hosts").strings(); val local = "net.local" in perms; val public = "net.fetch" in perms; val secrets = (m.optJSONArray("secrets") ?: JSONArray()).list()
        fun fill(s: String, h: String) = Regex("\\{\\{secret:(\\w+)\\}\\}").replace(s) { x -> val n = x.groupValues[1]; val d = secrets.firstOrNull { it.s("name") == n } ?: throw ApiError(0, "Geheim $n is niet opgegeven."); if (d.getJSONArray("hosts").strings().none { fits(h, it) }) throw ApiError(0, "Geheim $n mag niet naar $h."); app.secrets["skill:${m.s("id")}:$n"] ?: throw ApiError(0, "Vul eerst “${d.s("label")}” in bij deze skill.") }
        // The addresses are checked at the moment of connecting, so a name can't switch to the home network afterwards.
        val dns = object : Dns { override fun lookup(hostname: String): List<InetAddress> { val l = Dns.SYSTEM.lookup(hostname); val priv = l.any { inside(it) }; if (priv && !local) throw java.net.UnknownHostException("$hostname ligt in je eigen netwerk; daarvoor heeft de skill geen toestemming."); if (!priv && !public) throw java.net.UnknownHostException("De skill mag niet naar internet."); return l } }
        val cl = Http.base.newBuilder().dns(dns).followRedirects(false).followSslRedirects(false).callTimeout(q.optLong("timeoutMs", 20_000).coerceIn(1000, 60_000), TimeUnit.MILLISECONDS).build()
        var u: HttpUrl = q.getString("url").toHttpUrlOrNull() ?: throw ApiError(0, "Ongeldig webadres."); var method = q.s("method").ifEmpty { "GET" }.uppercase(); var body: String? = if (q.isNull("body")) null else q.getString("body")
        for (hop in 0..5) {
            val h = u.host; if (hosts.none { fits(h, it) }) throw ApiError(0, "Geen netwerktoegang tot $h: die host staat niet in het manifest."); if (Regex("^[\\d.]+$|:").containsMatchIn(h)) dns.lookup(h)
            val url = fill(u.toString().replace("%7B%7B", "{{").replace("%7D%7D", "}}"), h).toHttpUrlOrNull() ?: throw ApiError(0, "Ongeldig webadres."); val r = Request.Builder().url(url).header("User-Agent", "JARVIS"); var type: String? = null
            q.optJSONObject("headers")?.let { x -> for (k in x.keys()) { val v = fill(x.getString(k), h); if (k.equals("content-type", true)) type = v; r.header(k, v) } }
            r.method(method, if (method in setOf("GET", "HEAD")) null else fill(body ?: "", h).toByteArray().toRequestBody(type?.toMediaTypeOrNull()))
            try { cl.newCall(r.build()).execute().use { x ->
                val to = x.header("Location"); if (x.code in 300..399 && to != null) { u = u.resolve(to) ?: throw ApiError(0, "Ongeldige doorverwijzing."); if (x.code in setOf(301, 302, 303) && method != "GET") { method = "GET"; body = null }; return@use null }
                val s = x.body!!.source(); s.request(400_001); if (s.buffer.size > 400_000) throw ApiError(0, "Het antwoord van $h is te groot voor een skill op de telefoon."); return obj("status" to x.code, "headers" to JSONObject().apply { for ((k, v) in x.headers) put(k.lowercase(), v) }, "text" to s.buffer.clone().readString(x.body!!.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)) } } catch (e: ApiError) { throw e } catch (e: java.net.UnknownHostException) { throw ApiError(0, e.message?.takeIf { it.contains("skill") } ?: "$h is niet bereikbaar.") } catch (e: Exception) { throw Http.fail(e, h) }
        }
        throw ApiError(0, "Te veel doorverwijzingen.")
    }
    private fun inside(a: InetAddress): Boolean { val b = a.address; return a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress || b.size == 4 && (b[0].toInt() and 255) == 100 && (b[1].toInt() and 192) == 64 || b.size == 16 && (b[0].toInt() and 254) == 252 }
}
