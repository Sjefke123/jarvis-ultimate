package nl.jarvis.app.make

import nl.jarvis.app.net.s
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/** Checks on what the AI writes, before anything leaves the phone. Every problem is a sentence that goes back to the AI. */
object Check {
    private val SECRET = Regex("gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,}|\\bsk-[A-Za-z0-9_-]{24,}|\\bAKIA[0-9A-Z]{16}\\b|\\bAIza[0-9A-Za-z_-]{35}|-----BEGIN [A-Z ]*PRIVATE KEY-----")
    fun secret(text: String, own: List<String> = emptyList()) = SECRET.containsMatchIn(text) || own.any { it.length > 7 && it in text }

    fun path(k: Kind, p: String, imported: Boolean = false): String? = when {
        !Regex("[A-Za-z0-9_][A-Za-z0-9_./-]{0,180}").matches(p) || p.split('/').any { it.isEmpty() || it.startsWith('.') } -> "$p: ongeldig pad"
        p in k.fixed && !imported || p.startsWith(".github") || p == Kind.CHECK -> "$p: dit bestand maakt JARVIS zelf"
        !imported && !k.may(p) -> "$p: dit soort bestand past niet in een ${k.nl}"
        else -> null
    }

    /** The first complete JSON object in an answer, also when there is text or a code fence around it. */
    fun json(t: String): JSONObject? { var i = t.indexOf('{'); while (i >= 0) { end(t, i)?.let { e -> try { return JSONObject(t.substring(i, e + 1)) } catch (_: JSONException) {} }; i = t.indexOf('{', i + 1) }; return null }
    private fun end(t: String, from: Int): Int? { var d = 0; var q = false; var i = from; while (i < t.length) { val c = t[i]; if (q) { if (c == '\\') i++ else if (c == '"') q = false } else when (c) { '"' -> q = true; '{' -> d++; '}' -> if (--d == 0) return i }; i++ }; return null }

    /** Code out of an answer. Second value: the answer stopped halfway and has to be continued. */
    fun code(t: String): Pair<String, Boolean> { val l = t.lines(); val a = l.indexOfFirst { it.trimStart().startsWith("```") }; if (a < 0) return t.trim() + "\n" to false; val b = l.indexOfLast { it.trim() == "```" }; return if (b > a) l.subList(a + 1, b).joinToString("\n") + "\n" to false else l.drop(a + 1).joinToString("\n") to true }
    /** Joins a continuation, also when the AI repeats the last lines or opens a new fence. */
    fun join(a: String, more: String): Pair<String, Boolean> { val l = more.lines(); val open = l.firstOrNull { it.isNotBlank() }?.trimStart()?.startsWith("```") == true; val rest = if (open) l.dropWhile { it.isBlank() }.drop(1) else l; val b = rest.indexOfLast { it.trim() == "```" }; val body = (if (b >= 0) rest.take(b) else rest).joinToString("\n"); var n = minOf(a.length, body.length, 2000); while (n > 7 && !a.endsWith(body.substring(0, n))) n--; return a + body.substring(if (n > 7) n else 0) to (b < 0) }

    fun file(p: Project, path: String, text: String, own: List<String> = emptyList()): String? {
        if (text.isBlank()) return "$path: leeg"; if (text.length > 200_000) return "$path: te groot"; if (secret(text, own)) return "$path: bevat een geheime sleutel; laat de gebruiker die later zelf invullen"
        if (Regex("(?m)^\\s*(//|#|/\\*|<!--)\\s*(\\.\\.\\.|…)|(//|#|/\\*|<!--)[^\\n]{0,30}(rest of (the )?(code|file)|existing code|rest van de code|bestaande code)", RegexOption.IGNORE_CASE).containsMatchIn(text)) return "$path: onvolledig; er staat een verwijzing in plaats van de code zelf"
        val name = path.substringAfterLast('/')
        return when (path.substringAfterLast('.')) {
            "json", "webmanifest" -> try { val t = JSONTokener(text); t.nextValue(); if (t.nextClean() != 0.toChar()) "$path: tekst na het einde van de JSON" else null } catch (e: JSONException) { "$path: ongeldige JSON (${e.message?.take(120)})" }
            "xml", "svg" -> if (Regex("<!(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE).containsMatchIn(text) && !path.endsWith(".svg")) "$path: geen DOCTYPE of ENTITY gebruiken" else if (path.endsWith(".svg")) null else try { DocumentBuilderFactory.newInstance().newDocumentBuilder().apply { setErrorHandler(null) }.parse(InputSource(StringReader(text.trimStart()))); null } catch (e: Exception) { "$path: ongeldige XML (${e.message?.take(160)})" }
            "java" -> java(path, name, text)
            "html" -> if (!Regex("<(html|body|!doctype)", RegexOption.IGNORE_CASE).containsMatchIn(text)) "$path: dit is geen HTML-pagina" else null
            "yml", "yaml" -> if (Regex("(?m)^ *\\t").containsMatchIn(text)) "$path: gebruik spaties in plaats van tabs" else null
            "py" -> if (Regex("(?m)^ *\\t").containsMatchIn(text) && Regex("(?m)^ {2,}\\S").containsMatchIn(text)) "$path: tabs en spaties door elkaar" else null
            else -> null
        }
    }
    private fun java(path: String, name: String, text: String): String? {
        val want = path.substringAfter("/java/", "").substringBeforeLast('/', "").replace('/', '.'); val bare = strip(text)
        if (want.isNotEmpty() && Regex("(?m)^\\s*package\\s+([\\w.]+)\\s*;").find(bare)?.groupValues?.get(1) != want) return "$path: de eerste regel moet 'package $want;' zijn"
        val cls = name.removeSuffix(".java"); if (cls != "package-info" && !Regex("\\b(class|interface|enum|record|@interface)\\s+${Regex.escape(cls)}\\b").containsMatchIn(bare)) return "$path: het type $cls ontbreekt"
        if (bare.count { it == '{' } != bare.count { it == '}' }) return "$path: de accolades kloppen niet; het bestand is waarschijnlijk niet compleet"; return null
    }
    /** Java without comments and the contents of strings. */
    private fun strip(t: String) = Regex("\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])+'|//[^\\n]*|/\\*[\\s\\S]*?\\*/").replace(t) { if (it.value[0] == '/') " " else "\"\"" }

    /** Things that only show when all files are there. The key is the file to repair. */
    fun whole(p: Project): List<Pair<String, String>> {
        val f = p.files(); val out = ArrayList<Pair<String, String>>(); val k = p.kind ?: return listOf("" to "soort ontbreekt"); if (p.imported) return out
        fun need(path: String, why: String = "ontbreekt") { if (path !in f) out += path to "$path: $why" }
        when (k) {
            Kind.ANDROID -> {
                val main = "app/src/main/java/${p.pkg.replace('.', '/')}/MainActivity.java"; need(main); val res = f.keys.filter { it.startsWith("app/src/main/res/") }.map { it.removePrefix("app/src/main/res/").removeSuffix(".xml") }.map { it.substringBefore('/').substringBefore('-') to it.substringAfter('/') }.toMutableSet().apply { add("drawable" to "ic_launcher") }
                for ((path, t) in f) if (path.startsWith("app/src/main/res/values")) Regex("<(string|color|style|dimen|bool|integer|string-array|plurals|array|attr)\\b[^>]*\\bname=\"([^\"]+)\"").findAll(t).forEach { m -> res += m.groupValues[1].let { if (it == "string-array") "array" else it } to m.groupValues[2].replace('.', '_') }; else if (path.startsWith("app/src/main/res/")) Regex("@\\+id/(\\w+)").findAll(t).forEach { res += "id" to it.groupValues[1] }
                for ((path, t) in f) if (path.endsWith(".java")) Regex("(?<![\\w.])R\\.(layout|drawable|menu|xml|anim|string|color|style|dimen|id|array|plurals)\\.(\\w+)").findAll(strip(t)).map { it.groupValues[1] to it.groupValues[2] }.distinct().filter { it !in res }.forEach { out += path to "$path: R.${it.first}.${it.second} bestaat niet; maak het bestand of de waarde, of gebruik het niet" } else if (path.endsWith(".xml")) Regex("\"@(layout|drawable|menu|xml|anim|string|color|style|dimen|array)/([\\w.]+)\"").findAll(t).map { it.groupValues[1] to it.groupValues[2].replace('.', '_') }.distinct().filter { it !in res }.forEach { out += path to "$path: @${it.first}/${it.second} bestaat niet; maak het of gebruik het niet" }
                f[Template.MANIFEST]?.let { t -> if (Regex("<manifest[^>]*\\bpackage\\s*=").containsMatchIn(t)) out += Template.MANIFEST to "${Template.MANIFEST}: laat het package-attribuut weg"; if ("android.intent.category.LAUNCHER" !in t || "MainActivity" !in t) out += Template.MANIFEST to "${Template.MANIFEST}: MainActivity met MAIN/LAUNCHER ontbreekt"
                    Regex("<(activity|service|receiver|provider)\\b[^>]*android:name=\"([^\"]+)\"").findAll(t).map { it.groupValues[2] }.forEach { n -> val c = (if (n.startsWith(".")) p.pkg + n else if ('.' in n) n else p.pkg + "." + n); if (c.startsWith(p.pkg) && "app/src/main/java/" + c.substringBefore('$').replace('.', '/') + ".java" !in f) out += Template.MANIFEST to "${Template.MANIFEST}: klasse $c bestaat niet" } }
            }
            Kind.PAPER -> { val y = "src/main/resources/plugin.yml"; need(y); f[y]?.let { t -> fun v(n: String) = Regex("(?m)^$n\\s*:\\s*['\"]?([^'\"#\\n]+)").find(t)?.groupValues?.get(1)?.trim() ?: ""
                for (n in listOf("name", "version", "main", "api-version")) if (v(n).isEmpty()) out += y to "$y: $n ontbreekt"; if (v("name").isNotEmpty() && !Regex("[A-Za-z0-9_.-]+").matches(v("name"))) out += y to "$y: name mag alleen letters, cijfers, _ . en - bevatten"; val c = "src/main/java/" + v("main").replace('.', '/') + ".java"; if (v("main").isNotEmpty()) { if (c !in f) out += y to "$y: hoofdklasse ${v("main")} heeft geen bestand $c" else if (!Regex("extends\\s+(org\\.bukkit\\.plugin\\.java\\.)?JavaPlugin").containsMatchIn(f[c]!!)) out += c to "$c: moet JavaPlugin uitbreiden" } } }
            Kind.WEB -> { need("site/index.html"); for ((path, t) in f) if (path.endsWith(".html")) Regex("<(script|img|link)\\b[^>]*?\\b(src|href)\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(t).map { it.groupValues[3] }.forEach { r -> if (Regex("^(https?:)?//", RegexOption.IGNORE_CASE).containsMatchIn(r)) out += path to "$path: gebruik geen extern bestand ($r)" else if (!Regex("^(data:|#|mailto:|tel:)").containsMatchIn(r)) { val c = r.substringBefore('?').substringBefore('#'); val to = resolve(path, c); if (c.isNotEmpty() && to !in f) out += path to "$path: $r bestaat niet" } } }
            Kind.NODE -> { need("package.json"); f["package.json"]?.let { t -> val s = try { JSONObject(t).optJSONObject("scripts") } catch (e: JSONException) { null }; if (s?.s("test").isNullOrEmpty() || s?.s("start").isNullOrEmpty()) out += "package.json" to "package.json: scripts.start en scripts.test zijn verplicht"; if (s != null && s.s("test").isNotEmpty() && "node" !in s.s("test")) out += "package.json" to "package.json: scripts.test moet node --test gebruiken" }; if (f.none { (n, t) -> Regex(".*\\.test\\.(js|mjs|cjs)").matches(n) && "node:test" in t }) out += "test/app.test.mjs" to "test/app.test.mjs: er is nog geen echt testbestand met node:test" }
            Kind.PYTHON -> { need("main.py"); if (f.none { (n, t) -> Regex("tests/test_\\w+\\.py").matches(n) && "unittest" in t && "def test" in t }) out += "tests/test_main.py" to "tests/test_main.py: er is nog geen echt testbestand met unittest"; if (f.keys.any { it.startsWith("tests/") } && "tests/__init__.py" !in f) p.put("tests/__init__.py", "# tests\n") }
        }
        return out
    }
    private fun resolve(from: String, ref: String): String { val s = ArrayList(if (ref.startsWith("/")) listOf("site") else from.split('/').dropLast(1)); for (e in ref.split('/')) when (e) { "", "." -> {}; ".." -> if (s.isNotEmpty()) s.removeAt(s.size - 1); else -> s += e }; if (ref.endsWith("/")) s += "index.html"; return s.joinToString("/") }
    /** What an app asks of the phone; shown before the user agrees. */
    fun permissions(p: Project): List<String> = Regex("<uses-permission[^>]*android:name=\"(?:android\\.permission\\.)?([\\w.]+)\"").findAll(p.files()[Template.MANIFEST] ?: "").map { it.groupValues[1] }.distinct().toList()
}

/** The part of a build log that explains what went wrong. */
object Log {
    private val ERR = Regex("\\berror\\b|\\berr!|FAILED|failed|Exception|Traceback|^not ok|went wrong|cannot find|Could not|AssertionError|ModuleNotFound|SyntaxError", RegexOption.IGNORE_CASE)
    fun pick(raw: String, max: Int): String {
        val l = raw.lineSequence().map { it.replace(Regex("^\\uFEFF?\\d{4}-\\d\\d-\\d\\dT[\\d:.]+Z ?"), "").replace(Regex("\\u001B\\[[0-9;]*[A-Za-z]"), "").trimEnd() }.filter { it.isNotBlank() && !it.startsWith("##[endgroup]") }.toList()
        val stop = l.indexOfFirst { it.startsWith("##[error]Process completed") }.let { if (it < 0) l.size else it }; val body = l.subList(0, stop); val keep = sortedSetOf<Int>()
        body.forEachIndexed { i, s -> if (ERR.containsMatchIn(s) && !s.startsWith("##[group]") && !s.contains("continue-on-error")) for (j in maxOf(0, i - 2)..minOf(body.size - 1, i + 6)) keep += j }; for (j in maxOf(0, body.size - 25) until body.size) keep += j
        val out = StringBuilder(); var last = -1; for (i in keep) { if (last >= 0 && i > last + 1) out.append("…\n"); out.append(body[i].take(400)).append('\n'); last = i }
        return if (out.length <= max) out.toString() else out.substring(0, max * 2 / 3) + "\n…\n" + out.substring(out.length - max / 3)
    }
}
