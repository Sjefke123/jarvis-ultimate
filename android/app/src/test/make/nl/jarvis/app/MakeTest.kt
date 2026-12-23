package nl.jarvis.app

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import nl.jarvis.app.git.GitHub
import nl.jarvis.app.make.*
import nl.jarvis.app.net.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

const val TOKEN = "github_pat_TESTTESTTESTTESTTESTTEST"

/** Behaves like the parts of api.github.com that JARVIS uses, with real blobs, trees and commits in memory. Logs and artifacts live on a second server, as on GitHub. */
class FakeGitHub {
    class R(val name: String, var about: String, val private: Boolean, var ready: Int) { val refs = HashMap<String, String>() }
    val repos = LinkedHashMap<String, R>(); val trees = HashMap<String, Map<String, String>>(); val commits = LinkedHashMap<String, Pair<String, String?>>(); val messages = HashMap<String, String>(); val runs = ArrayList<Triple<Long, String, String>>(); val calls = ArrayList<String>(); val leaked = ArrayList<String>()
    /** Outcome per run; the default is success. */ var outcomes = ArrayDeque<String>(); var log = ""; var artifact = ByteArray(0); var noSteps = false; var down = 0; var polls = 0; private var n = 0
    val api: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); val store: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val base get() = "http://127.0.0.1:${api.address.port}"; private val blob get() = "http://127.0.0.1:${store.address.port}"
    fun id(p: String) = p + "%07d".format(++n)
    fun seed(name: String, files: Map<String, String>, about: String = "") { val t = id("t"); trees[t] = files; val c = id("c"); commits[c] = t to null; repos["ik/$name"] = R(name, about, true, 0).also { it.refs["main"] = c } }
    fun at(full: String, branch: String) = trees[commits[repos[full]!!.refs[branch]!!]!!.first]!!
    init {
        store.createContext("/") { x -> if (x.requestHeaders.containsKey("Authorization")) leaked += x.requestURI.path; val b = if (x.requestURI.path == "/log") log.toByteArray() else artifact; x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }; store.start()
        api.createContext("/") { x -> try { handle(x) } catch (e: Exception) { e.printStackTrace(); send(x, 500, obj("message" to "kapot")) } }; api.start()
    }
    fun stop() { api.stop(0); store.stop(0) }
    private fun send(x: HttpExchange, code: Int, o: Any?, vararg h: Pair<String, String>) { val b = (o ?: "").toString().toByteArray(); for ((k, v) in h) x.responseHeaders.add(k, v); x.sendResponseHeaders(code, if (b.isEmpty()) -1 else b.size.toLong()); if (b.isNotEmpty()) x.responseBody.use { it.write(b) } else x.close() }
    private fun json(full: String, r: R) = obj("full_name" to full, "private" to r.private, "default_branch" to "main", "html_url" to "https://github.com/$full", "description" to r.about, "pushed_at" to "2026-01-01", "permissions" to obj("push" to true))
    @Synchronized private fun handle(x: HttpExchange) {
        val m = x.requestMethod; val p = x.requestURI.path; val q = x.requestURI.query ?: ""; val body = x.requestBody.readBytes().toString(Charsets.UTF_8); calls += "$m $p"
        if (down > 0) { down--; return send(x, 502, "") }
        if (x.requestHeaders.getFirst("Authorization") != "Bearer $TOKEN") return send(x, 401, obj("message" to "Bad credentials"))
        if (p == "/user") return send(x, 200, obj("login" to "ik"), "github-authentication-token-expiration" to "2027-03-01 10:00:00 UTC")
        if (p == "/user/repos" && m == "GET") return send(x, 200, JSONArray(repos.map { json(it.key, it.value) }))
        if (p == "/user/repos") { val o = JSONObject(body); val name = o.getString("name"); if ("ik/$name" in repos) return send(x, 422, obj("message" to "Repository creation failed.", "errors" to JSONArray().put(obj("message" to "name already exists on this account")))); assertTrue(o.getBoolean("private")); seed(name, mapOf("README.md" to "# $name"), o.getString("description")); repos["ik/$name"]!!.ready = 2; return send(x, 201, json("ik/$name", repos["ik/$name"]!!)) }
        val parts = p.removePrefix("/repos/").split('/'); val full = parts.take(2).joinToString("/"); val r = repos[full] ?: return send(x, 404, obj("message" to "Not Found")); val rest = parts.drop(2).joinToString("/")
        when {
            rest == "" -> send(x, 200, json(full, r))
            rest.startsWith("git/ref/heads/") -> { if (r.ready-- > 0) return send(x, 409, obj("message" to "Git Repository is empty.")); r.refs[rest.removePrefix("git/ref/heads/")]?.let { send(x, 200, obj("object" to obj("sha" to it))) } ?: send(x, 404, obj("message" to "Not Found")) }
            rest == "git/refs" -> { val o = JSONObject(body); r.refs[o.getString("ref").removePrefix("refs/heads/")] = o.getString("sha"); send(x, 201, o) }
            rest.startsWith("git/refs/heads/") -> { val o = JSONObject(body); val b = rest.removePrefix("git/refs/heads/"); val sha = o.getString("sha"); if (o.getBoolean("force") || commits[sha]!!.second != r.refs[b]) return send(x, 422, obj("message" to "Update is not a fast forward")); r.refs[b] = sha; runs += Triple(1000L + runs.size, sha, outcomes.removeFirstOrNull() ?: "success"); polls = 0; send(x, 200, o) }
            rest.startsWith("git/commits/") -> send(x, 200, obj("tree" to obj("sha" to commits[rest.removePrefix("git/commits/")]!!.first)))
            rest == "git/commits" -> { val o = JSONObject(body); val c = id("c"); commits[c] = o.getString("tree") to o.getJSONArray("parents").getString(0); messages[c] = o.getString("message"); send(x, 201, obj("sha" to c)) }
            rest == "git/trees" -> { val o = JSONObject(body); val t = LinkedHashMap(trees[o.getString("base_tree")]!!); for (e in o.getJSONArray("tree").list()) if (e.has("sha") && e.isNull("sha")) t.remove(e.getString("path")) ?: return send(x, 422, obj("message" to "GitRPC::BadObjectState")) else t[e.getString("path")] = e.getString("content"); val i = id("t"); trees[i] = t; send(x, 201, obj("sha" to i)) }
            rest.startsWith("git/trees/") -> send(x, 200, obj("tree" to JSONArray(trees[commits[rest.removePrefix("git/trees/")]!!.first]!!.map { obj("path" to it.key, "type" to "blob", "mode" to "100644", "size" to it.value.length) })))
            rest.startsWith("contents/") -> send(x, 200, trees[commits[q.removePrefix("ref=")]!!.first]!![rest.removePrefix("contents/")])
            rest == "actions/runs" -> { val sha = Regex("head_sha=(\\w+)").find(q)!!.groupValues[1]; send(x, 200, obj("workflow_runs" to JSONArray((if (++polls < 2) emptyList() else runs.filter { it.second == sha }).map { run(it) } + listOf(obj("id" to 1, "path" to ".github/workflows/ander.yml", "head_sha" to sha, "status" to "completed", "conclusion" to "success"))))) }
            rest.endsWith("/jobs") -> send(x, 200, obj("jobs" to JSONArray().put(obj("id" to 7, "name" to "build", "conclusion" to "failure", "steps" to if (noSteps) JSONArray() else JSONArray().put(obj("name" to "Testen", "status" to "completed", "conclusion" to "failure"))))))
            rest.endsWith("/logs") -> send(x, 302, null, "Location" to "$blob/log")
            rest.endsWith("/artifacts") -> send(x, 200, obj("artifacts" to JSONArray().put(obj("id" to 5, "name" to Template.RESULT, "size_in_bytes" to artifact.size, "expired" to false))))
            rest == "actions/artifacts/5/zip" -> send(x, 302, null, "Location" to "$blob/zip")
            rest.startsWith("actions/runs/") -> send(x, 200, run(runs.first { it.first == parts.last().toLong() }))
            else -> send(x, 404, obj("message" to "Not Found: $rest"))
        }
    }
    private fun run(r: Triple<Long, String, String>) = (++polls >= 5).let { ok -> obj("id" to r.first, "path" to Kind.FLOW, "head_sha" to r.second, "status" to if (ok) "completed" else "in_progress", "conclusion" to if (ok) r.third else null, "html_url" to "https://github.com/run/${r.first}") }
}

class MakeTest {
    private lateinit var hub: FakeGitHub; private lateinit var root: File; private val asked = ArrayList<String>(); private val signed = ArrayList<String>()
    @Before fun up() { hub = FakeGitHub(); root = Files.createTempDirectory("maak").toFile() }
    @After fun down() { hub.stop(); root.deleteRecursively() }

    private fun zip(vararg f: Pair<String, String>) = ByteArrayOutputStream().also { b -> ZipOutputStream(b).use { z -> for ((n, c) in f) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } } }.toByteArray()
    private fun maker(taken: Set<String> = emptySet(), token: String? = TOKEN, chars: Int = 60_000, ai: (String) -> String) = Maker(true, { object : Ai { override val chars = chars; override fun ask(system: String, user: String, code: Boolean): String { asked += user; assertTrue("vraag te lang: ${user.length}", user.length <= chars + 1500); return ai(user) } } }, { token?.let { GitHub(it, hub.base) } }, { listOf(TOKEN) }, {}, { _, f -> signed += f.name }, { taken }, {})
    private fun project(req: String, kind: Kind? = null, id: String = "prj_1") = Project(File(root, id)).apply { request = req; this.kind = kind; save() }

    private val good = mapOf("package.json" to "{\"name\":\"teller\",\"version\":\"1.0.0\",\"type\":\"module\",\"scripts\":{\"start\":\"node main.js\",\"test\":\"node --test\"}}", "main.js" to "export const add = (a, b) => a + b;", "test/app.test.mjs" to "import test from 'node:test';\nimport assert from 'node:assert';\nimport { add } from '../main.js';\ntest('telt', () => assert.equal(add(1, 2), 3));")
    private fun fence(s: String) = "Hier is het:\n```js\n$s\n```\nSucces!"
    private fun path(u: String) = Regex("volledige bestand (\\S+)\\.").find(u)?.groupValues?.get(1)
    /** An AI that does what is asked, after one wrong plan. */
    private fun node(u: String): String = when { "Welk soort" in u -> "{\"kind\":\"node\"}"; "Verzin een korte naam" in u -> "Prima: {\"name\":\"Mijn Teller\",\"summary\":\"Telt getallen op.\"}"; "Welke bestanden zijn nodig" in u -> if ("afgekeurd" in u) "```json\n{\"files\":[{\"path\":\"package.json\",\"for\":\"pakket\"},{\"path\":\"main.js\",\"for\":\"add\"},{\"path\":\"test/app.test.mjs\",\"for\":\"test\"}]}\n```" else "{\"files\":[{\"path\":\"../../etc/passwd\",\"for\":\"x\"}]}"
        "Welke bestanden moeten worden aangepast" in u -> "{\"reason\":\"optellen was fout\",\"files\":[{\"path\":\"main.js\",\"for\":\"herstel add\"}],\"remove\":[]}"; else -> fence(good[path(u)]!!) }

    @Test fun makesNodeProjectFromSentenceToDownload() {
        val p = project("Een programma dat telt"); val m = maker(ai = ::node); m.run(p)
        assertEquals(p.error, Step.REVIEW, p.step); assertEquals(Kind.NODE, p.kind); assertEquals("mijn-teller", p.slug); assertTrue("niets naar GitHub zonder ja", hub.calls.isEmpty()); assertEquals(good.keys, p.files().keys)
        hub.artifact = zip("main.js" to "x"); m.publish(p, ""); m.run(p)
        assertEquals(p.error, Step.DONE, p.step); assertEquals("ik/mijn-teller", p.repo); assertTrue(hub.repos["ik/mijn-teller"]!!.private); assertEquals("mijn-teller-1.zip", p.result); assertTrue(p.resultFile!!.length() > 0)
        val f = hub.at("ik/mijn-teller", "main"); assertEquals(Template.workflow(Kind.NODE), f[Kind.FLOW]); assertTrue(f.containsKey("README.md")); assertEquals(1, hub.runs.size); assertTrue("token lekt naar opslag", hub.leaked.isEmpty())
        val again = Project.load(p.dir)!!; assertEquals(Step.DONE, again.step); assertEquals(p.repo, again.repo); assertFalse(File(p.dir, "project.json").readText().contains(TOKEN))
    }
    @Test fun repairsFromLogAndStopsAfterFour() {
        val p = project("telt", Kind.NODE); val m = maker(ai = ::node); m.run(p); hub.artifact = zip("main.js" to "x"); hub.outcomes = ArrayDeque(listOf("failure", "failure")); hub.log = "2026-01-01T00:00:00.0000000Z ##[group]Run npm test\n2026-01-01T00:00:01.0000000Z \u001B[31mnot ok 1 - telt\u001B[0m\n2026-01-01T00:00:01.0000000Z   AssertionError: 4 !== 3 in main.js $TOKEN\n2026-01-01T00:00:02.0000000Z ##[error]Process completed with exit code 1.\n2026-01-01T00:00:03.0000000Z Post job cleanup error\n"
        m.publish(p, ""); m.run(p); assertEquals(p.error, Step.DONE, p.step); assertEquals(2, p.round); assertEquals(3, hub.runs.size); assertEquals(3, p.version)
        val q = asked.first { "De build is mislukt." in it }; assertTrue("not ok 1 - telt" in q); assertFalse("token in vraag aan AI", asked.any { TOKEN in it }); assertFalse("Post job" in q); assertFalse("\u001B" in q)
        hub.outcomes = ArrayDeque(List(5) { "failure" }); val x = project("telt nog eens", Kind.NODE, "prj_2"); val m2 = maker(ai = ::node); m2.run(x); m2.publish(x, ""); m2.run(x)
        assertEquals(Step.FAILED, x.step); assertEquals("", x.result); assertEquals(3 + 5, hub.runs.size); assertTrue(x.error, "4 herstelpogingen" in x.error); assertEquals("bestaande naam blijft met rust", "ik/mijn-teller-2", x.repo)
        m2.again(x); m2.run(x); assertEquals(x.error, Step.DONE, x.step)
    }
    @Test fun neverTouchesExistingWork() {
        val had = mapOf("package.json" to good["package.json"]!!, "main.js" to "oud", "geheim.bin" to "blijft", "weg.js" to "1", ".github/workflows/eigen.yml" to "on: push"); hub.seed("bestaand", had); hub.artifact = zip("a" to "b")
        val p = project("", id = "prj_3"); val m = maker(ai = { u -> if ("Welke bestanden moeten" in u) "{\"reason\":\"r\",\"files\":[{\"path\":\"main.js\",\"for\":\"x\"}],\"remove\":[\"weg.js\"]}" else fence("export const nieuw = 1;") })
        m.load(p, "ik/bestaand"); assertEquals(Kind.NODE, p.kind); assertTrue(p.imported); m.ask(p, "maak het nieuw"); m.run(p); assertEquals(p.error, Step.REVIEW, p.step); m.publish(p, "ik/bestaand"); m.run(p); assertEquals(p.error, Step.DONE, p.step)
        assertEquals("hoofdbranch ongewijzigd", had, hub.at("ik/bestaand", "main")); assertTrue(p.branch.startsWith("jarvis/")); val n = hub.at("ik/bestaand", p.branch); assertEquals("export const nieuw = 1;\n", n["main.js"]); assertEquals("blijft", n["geheim.bin"]); assertFalse("weg.js" in n); assertEquals("on: push", n[".github/workflows/eigen.yml"]); assertFalse(n.containsKey("README.md"))
    }
    @Test fun changedOutsideGoesToNewBranch() {
        val p = project("telt", Kind.NODE); val m = maker(ai = ::node); m.run(p); hub.artifact = zip("a" to "b"); m.publish(p, ""); m.run(p); val c = hub.id("c"); hub.commits[c] = hub.commits[p.head]!!.first to p.head; hub.repos[p.repo]!!.refs["main"] = c
        m.ask(p, "kleiner"); m.run(p); assertEquals(Step.REVIEW, p.step); m.publish(p, ""); m.run(p); assertEquals(p.error, Step.DONE, p.step); assertTrue(p.branch.startsWith("jarvis/")); assertEquals(c, hub.repos[p.repo]!!.refs["main"])
    }
    @Test fun honestAboutProblems() {
        val p = project("telt", Kind.NODE); val m = maker(ai = ::node); m.run(p); hub.outcomes = ArrayDeque(listOf("failure")); hub.noSteps = true; m.publish(p, ""); m.run(p); assertEquals(Step.FAILED, p.step); assertTrue(p.error, "bouwminuten" in p.error)
        hub.noSteps = false; hub.outcomes = ArrayDeque(listOf("cancelled")); assertEquals(Step.PUSH, p.resume); m.again(p); m.run(p); assertTrue(p.error, "gestopt" in p.error)
        val q = project("telt", Kind.NODE, "prj_4"); maker(token = null, ai = ::node).run { run(q); publish(q, ""); run(q) }; assertEquals(Step.FAILED, q.step); assertTrue("Koppel eerst" in q.error)
        val z = project("telt", Kind.NODE, "prj_5"); maker(ai = { "ik weet het niet" }).run(z); assertEquals(Step.FAILED, z.step); assertTrue(z.files().isEmpty())
        try { GitHub("github_pat_fout", hub.base).user(); fail() } catch (e: ApiError) { assertEquals(401, e.status); assertFalse("github_pat_fout" in e.message!!) }
    }
    @Test fun survivesOutageAndRestart() {
        val p = project("telt", Kind.NODE); val m = maker(ai = ::node); m.run(p); hub.artifact = zip("a" to "b"); hub.down = 5; m.publish(p, ""); val again = Project.load(p.dir)!!; assertEquals(Step.PUSH, again.step); maker(ai = ::node).run(again); assertEquals(again.error, Step.DONE, again.step)
        val half = project("telt", Kind.NODE, "prj_6"); var n = 0; val b = maker(ai = { u -> if (path(u) != null && ++n == 2) throw ApiError(0, "Online is niet bereikbaar.", "offline"); node(u) }); b.run(half); assertEquals(Step.FAILED, half.step); assertEquals(1, half.files().size); val r = Project.load(half.dir)!!; b.again(r); b.run(r); assertEquals(r.error, Step.REVIEW, r.step); assertEquals(3, r.files().size)
    }
    @Test fun joinsAnswersThatWereCutOff() {
        val long = (1..60).joinToString("\n") { "export const v$it = $it;" }; val p = project("telt", Kind.NODE); var cut = 0
        maker(chars = 9000, ai = { u -> if ("halverwege" in u) { cut++; "```js\n" + long.substring(long.indexOf("export const v29 ")) + "\n```" } else if (path(u) == "main.js") "```js\n" + long.substring(0, long.indexOf("export const v31 ") + 5) else node(u) }).run(p)
        assertEquals(p.error, Step.REVIEW, p.step); assertEquals(1, cut); assertEquals(long + "\n", p.files()["main.js"])
    }
    @Test fun checksPathsAndContents() {
        for (bad in listOf("../x.js", "/etc/x.js", ".github/workflows/a.js", "a/../b.js", "a//b.js", ".env", "x.sh", "README.md", "a b.js")) assertNotNull(bad, Check.path(Kind.NODE, bad)); assertNull(Check.path(Kind.NODE, "src/a.js")); assertNotNull(Check.path(Kind.ANDROID, "app/build.gradle.kts")); assertNotNull(Check.path(Kind.PAPER, "build.gradle.kts")); assertNotNull(Check.path(Kind.NODE, ".github/workflows/x.yml", true)); assertNotNull(Check.path(Kind.WEB, "tools/check-site.mjs", true))
        val p = project("x", Kind.ANDROID).apply { slug = "zak-lamp" }; val d = "app/src/main/java/nl/jarvis/made/zaklamp"; assertNotNull(Check.file(p, "$d/A.java", "package fout; class A {}")); assertNotNull(Check.file(p, "$d/A.java", "package nl.jarvis.made.zaklamp; class A {")); assertNull(Check.file(p, "$d/A.java", "package nl.jarvis.made.zaklamp;\nclass A { String s = \"}\"; char c = '{'; /* } */ }"))
        assertNotNull(Check.file(p, "a.json", "{\"a\":")); assertNotNull(Check.file(p, "a.xml", "<a><b></a>")); assertNotNull(Check.file(p, "a.xml", "<!DOCTYPE a><a/>")); assertNotNull(Check.file(p, "a.js", "const k = '$TOKEN';", listOf(TOKEN))); assertNotNull(Check.file(p, "a.js", "const k='sk-abcdefghijklmnopqrstuvwxyz123';")); assertNotNull(Check.file(p, "a.js", "f();\n// ... rest of the code"))
        p.put("$d/MainActivity.java", "package nl.jarvis.made.zaklamp;\nimport android.app.Activity;\npublic class MainActivity extends Activity { int a = R.layout.main; int b = android.R.id.content; int c = R.id.knop; }"); assertEquals(2, Check.whole(p).size); p.put("app/src/main/res/layout/main.xml", "<Button xmlns:android=\"http://schemas.android.com/apk/res/android\" android:id=\"@+id/knop\" android:text=\"@string/weg\"/>"); assertEquals(listOf("app/src/main/res/layout/main.xml"), Check.whole(p).map { it.first })
        try { p.put("../../x", "a"); fail() } catch (_: IllegalArgumentException) {}
        val w = project("x", Kind.WEB, "w"); w.put("site/index.html", "<html><script src=\"https://cdn/x.js\"></script><link href=\"css/a.css\"><a href=\"#x\"></a></html>"); assertEquals(2, Check.whole(w).size)
        val m = project("x", Kind.PAPER, "m").apply { slug = "hallo" }; m.put("src/main/resources/plugin.yml", "name: Hallo\nversion: '1'\nmain: nl.jarvis.made.hallo.Hallo\napi-version: '1.21'\n"); assertEquals(1, Check.whole(m).size); m.put("src/main/java/nl/jarvis/made/hallo/Hallo.java", "package nl.jarvis.made.hallo; public class Hallo extends org.bukkit.plugin.java.JavaPlugin {}"); assertTrue(Check.whole(m).isEmpty())
        assertEquals("nl.jarvis.made.aswitch", project("x", null, "s").apply { slug = "switch" }.pkg); assertEquals(Kind.PAPER, Kind.guess("maak een plugin voor minecraft")); assertEquals(17, Kind.java("1.20.4")); assertEquals(21, Kind.java("1.21.4")); assertEquals("1.20.6", Kind.mc("voor 1.20.6 graag"))
    }
    @Test fun androidResultIsSignedAndTakenSafely() {
        val main = "package nl.jarvis.made.lamp2;\npublic class MainActivity extends android.app.Activity {}"; hub.artifact = zip("../../app-release-unsigned.apk" to "apk-inhoud")
        val p = project("Android-app met lamp"); val m = maker(taken = setOf("lamp"), ai = { u -> when { "Verzin" in u -> "{\"name\":\"Lamp\",\"summary\":\"Licht\"}"; "Welke bestanden" in u -> "{\"files\":[{\"path\":\"app/src/main/java/nl/jarvis/made/lamp2/MainActivity.java\",\"for\":\"alles\"}]}"; else -> "```java\n$main\n```" } }); p.kind = Kind.guess(p.request); m.run(p); assertEquals(p.error, Step.REVIEW, p.step); m.publish(p, ""); m.run(p); assertEquals(p.error, Step.DONE, p.step)
        assertEquals(listOf("lamp-2-1.apk"), signed); assertEquals("apk-inhoud", p.resultFile!!.readText()); assertTrue("versionCode = 1;" in hub.at(p.repo, "main")["app/build.gradle.kts"]!!)
    }
}

/** Writes example projects with all fixed files, so that the build scripts can be tried for real. */
object Samples { @JvmStatic fun main(a: Array<String>) { val out = File(a[0]); val src = File(a[1]); for (k in Kind.entries) { val p = Project(File(out, "p-" + k.id)).apply { kind = k; title = "Test ${k.nl}"; slug = "proef"; summary = "Proefproject."; version = 1 }; val d = File(src, k.id); d.walkTopDown().filter { it.isFile }.forEach { p.put(it.relativeTo(d).path, it.readText()) }; val bad = Check.whole(p) + p.files().mapNotNull { (n, t) -> (Check.path(k, n) ?: Check.file(p, n, t))?.let { n to it } }; check(bad.isEmpty()) { "$k: $bad" }; for ((n, t) in p.all()) File(out, "${k.id}/$n").apply { parentFile.mkdirs(); writeText(t) } }
    if (a.size > 2) { val ks = java.security.KeyStore.getInstance("PKCS12").apply { File(a[4]).inputStream().use { load(it, a[5].toCharArray()) } }; ApkSign.sign(File(a[2]), File(a[3]), ks.getKey("t", a[5].toCharArray()) as java.security.PrivateKey, ks.getCertificate("t") as java.security.cert.X509Certificate) } } }
