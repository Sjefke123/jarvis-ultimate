package nl.jarvis.app.ai

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import nl.jarvis.app.App
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

class Download(val id: String) { @Volatile var done = 0L; @Volatile var total = 0L; @Volatile var error = ""; @Volatile var stop = false; @Volatile var step = "zoeken" }

/** Runs a GGUF model on the phone with the bundled llama.cpp server, reachable only from this app. */
class Local(private val app: App) {
    private val dir = File(app.filesDir, "modellen").apply { mkdirs() }; private val bin = File(app.applicationInfo.nativeLibraryDir, "libllama-server-bin.so")
    val downloads = ConcurrentHashMap<String, Download>()
    val cores = Runtime.getRuntime().availableProcessors(); val ramMb: Int by lazy { val i = ActivityManager.MemoryInfo(); (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(i); (i.totalMem / 1048576).toInt() }
    val available get() = bin.canExecute()
    private var proc: Process? = null; @Volatile private var port = 0; private var key = ""; @Volatile var running = ""; private set; private var usedCtx = 0; private var usedThreads = 0; @Volatile private var busy = 0; @Volatile private var lastUse = 0L; private val log = ArrayDeque<String>()

    fun file(id: String) = File(dir, "$id.gguf")
    fun installed(): List<PhoneModel> = (dir.listFiles() ?: emptyArray()).filter { it.name.endsWith(".gguf") }.map { f -> val id = f.name.removeSuffix(".gguf"); Models.catalog.firstOrNull { it.id == id } ?: (f.length() / 1048576).toInt().let { mb -> PhoneModel(id, id.removePrefix("eigen-").replace('-', ' '), mb, (mb / 640.0).coerceAtLeast(0.1), (30 + mb / 100).coerceAtMost(55), "Zelf toegevoegd", "Added by you", custom = true) } }
    fun freeMb() = StatFs(dir.path).availableBytes / 1048576
    fun power(): Power = if (!app.prefs.localOn) Power.OFF else BatteryPolicy.decide(app.battery(), app.prefs.rules)
    fun limits() = BatteryPolicy.limits(power(), cores, ramMb)
    fun ranked(): List<Ranked> = Models.rank(Models.catalog + installed().filter { it.custom }, app.prefs.bench, cores, ramMb, (ramMb * 0.55).toInt())
    fun pick(bot: PhoneBot): PhoneModel? { if (!available) return null; val (pr, m) = app.prefs.bot(bot.id); if (pr == Prefer.ONLINE) return null; return Models.pick(installed(), app.prefs.bench, cores, ramMb, limits(), power(), pr, bot == PhoneBot.CODING, m) }

    // ---- downloading ----------------------------------------------------------------------------------------------
    private class Remote(val url: String, val size: Long, val sha: String, val auth: String?)
    private fun json(url: String, auth: String? = null, accept: String? = null): JSONTokened = Http.base.newCall(Request.Builder().url(url).apply { auth?.let { header("Authorization", it) }; accept?.let { header("Accept", it) } }.build()).execute().use { if (!it.isSuccessful) throw ApiError(it.code, "De modellenbron gaf fout ${it.code}."); JSONTokened(it.body!!.string()) }
    private class JSONTokened(val t: String) { fun o() = JSONObject(t); fun a() = JSONArray(t) }
    private fun resolve(m: PhoneModel): Remote {
        m.hub?.let { ref -> val repo = ref.substringBefore(':'); val tag = ref.substringAfter(':'); val tok = "Bearer " + json("https://auth.docker.io/token?service=registry.docker.io&scope=repository:$repo:pull").o().getString("token")
            val l = json("https://registry-1.docker.io/v2/$repo/manifests/$tag", tok, "application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json").o().getJSONArray("layers").list().filter { Models.isModel(it.s("mediaType"), it.optLong("size")) }.maxByOrNull { it.getLong("size") } ?: throw ApiError(0, if (app.nl) "Dit model is bij de bron niet gevonden." else "This model was not found at the source.")
            val dg = l.getString("digest"); return Remote("https://registry-1.docker.io/v2/$repo/blobs/$dg", l.getLong("size"), dg.removePrefix("sha256:"), tok) }
        val f = json("https://huggingface.co/api/models/${m.hf}/tree/main?recursive=1").a().list().firstOrNull { it.s("path").endsWith("Q4_K_M.gguf", true) } ?: throw ApiError(0, "Dit model is bij de bron niet gevonden.")
        return Remote("https://huggingface.co/${m.hf}/resolve/main/${f.s("path")}", f.getLong("size"), f.optJSONObject("lfs")?.s("oid") ?: "", null)
    }
    fun download(m: PhoneModel) {
        if (downloads[m.id]?.error == "") return; val d = Download(m.id); downloads[m.id] = d; app.changed("models"); app.keepAlive("model", true)
        app.io {
            val part = File(dir, "${m.id}.part")
            try {
                val r = resolve(m); d.total = r.size; val have = if (part.exists()) part.length().coerceAtMost(r.size) else 0; if (freeMb() < (r.size - have) / 1048576 + 500) throw ApiError(0, "Te weinig opslag vrij: nodig is ${(r.size - have) / 1048576 + 500} MB.")
                d.step = "downloaden"; d.done = have
                if (have < r.size) Http.base.newBuilder().followSslRedirects(false).build().newCall(Request.Builder().url(r.url).apply { r.auth?.let { header("Authorization", it) }; if (have > 0) header("Range", "bytes=$have-") }.build()).execute().use { x ->
                    if (!x.isSuccessful) throw ApiError(x.code, "Downloaden mislukt (fout ${x.code})."); val append = x.code == 206; RandomAccessFile(part, "rw").use { f -> if (append) f.seek(have) else { f.setLength(0); d.done = 0 }; val b = ByteArray(1 shl 17); val s = x.body!!.byteStream(); var tick = 0L; while (true) { if (d.stop) throw ApiError(0, "Gestopt."); val n = s.read(b); if (n < 0) break; f.write(b, 0, n); d.done += n; if (System.currentTimeMillis() - tick > 400) { tick = System.currentTimeMillis(); app.changed("models") } } }
                }
                d.step = "controleren"; app.changed("models"); if (part.length() != r.size) throw ApiError(0, "De download is niet compleet. Probeer opnieuw; hij gaat verder waar hij was.")
                if (r.sha.isNotEmpty()) { val md = MessageDigest.getInstance("SHA-256"); part.inputStream().use { s -> val b = ByteArray(1 shl 18); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }; if (md.digest().joinToString("") { "%02x".format(it) } != r.sha) { part.delete(); throw ApiError(0, "Het controlegetal klopt niet. De download is verwijderd.") } }
                if (!part.renameTo(file(m.id))) throw ApiError(0, "Het model kon niet worden opgeslagen."); downloads.remove(m.id); app.toast(if (app.nl) "${m.name} staat klaar" else "${m.name} is ready"); if (power() != Power.OFF && !app.prefs.bench.containsKey(m.id)) try { benchmark(m) } catch (_: Exception) {}
            } catch (e: Exception) { d.error = if (e is ApiError) e.message!! else Http.fail(e, "De modellenbron").message!!; if (d.stop) { downloads.remove(m.id) } } finally { app.changed("models"); if (downloads.values.none { it.error == "" }) app.keepAlive("model", false) }
        }
    }
    fun import(uri: Uri): PhoneModel {
        val name = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "model.gguf"; val id = "eigen-" + name.removeSuffix(".gguf").lowercase().replace(Regex("[^a-z0-9.]+"), "-").trim('-').take(50); val part = File(dir, "$id.part")
        app.contentResolver.openInputStream(uri)!!.use { s -> val head = ByteArray(4); if (s.read(head) != 4 || String(head) != "GGUF") throw ApiError(0, "Dit is geen GGUF-model."); part.outputStream().use { o -> o.write(head); s.copyTo(o, 1 shl 18) } }
        part.renameTo(file(id)); app.changed("models"); return installed().first { it.id == id }
    }
    fun remove(id: String) { if (running == id) stop(); file(id).delete(); File(dir, "$id.part").delete(); downloads.remove(id); app.changed("models") }

    // ---- engine -----------------------------------------------------------------------------------------------------
    /** Starts the model when needed and returns a provider that talks to it. */
    @Synchronized fun provider(m: PhoneModel, l: Limits): Provider {
        if (running == m.id && proc?.isAlive == true && usedCtx >= minOf(l.ctx, 2048) && usedThreads == l.threads) return make()
        stop(); if (!available) throw ApiError(0, "Lokale AI werkt niet op dit type processor (${android.os.Build.SUPPORTED_ABIS.first()}).")
        val info = ActivityManager.MemoryInfo().also { (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }; if (info.availMem / 1048576 < m.mb * 0.7) throw ApiError(0, "Er is nu te weinig werkgeheugen vrij voor ${m.name}. Sluit een paar apps of kies een kleiner model.")
        port = ServerSocket(0).use { it.localPort }; key = newKey(); usedCtx = l.ctx; usedThreads = l.threads; log.clear()
        val p = ProcessBuilder(bin.path, "-m", file(m.id).path, "--host", "127.0.0.1", "--port", "$port", "-c", "${l.ctx}", "-t", "${l.threads}", "--parallel", "1", "--jinja", "--no-ui", "--offline", "--cache-reuse", "256").directory(app.filesDir).redirectErrorStream(true)
        p.environment()["LD_LIBRARY_PATH"] = app.applicationInfo.nativeLibraryDir; p.environment()["LLAMA_API_KEY"] = key; p.environment()["HOME"] = app.filesDir.path; p.environment()["TMPDIR"] = app.cacheDir.path
        val pr = p.start(); proc = pr; running = m.id; Thread { try { pr.inputStream.bufferedReader().forEachLine { synchronized(log) { log.addLast(it); while (log.size > 60) log.removeFirst() } } } catch (_: Exception) {} }.apply { isDaemon = true }.start(); app.changed("models")
        val end = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < end) {
            if (!pr.isAlive) { val why = synchronized(log) { log.lastOrNull { Regex("error|fail|unsupported", RegexOption.IGNORE_CASE).containsMatchIn(it) } ?: log.lastOrNull() ?: "" }; running = ""; proc = null; app.changed("models"); throw ApiError(0, "${m.name} kon niet starten. ${why.take(160)}") }
            try { Http.base.newCall(Request.Builder().url("http://127.0.0.1:$port/health").build()).execute().use { if (it.code == 200) { lastUse = System.currentTimeMillis(); watch(); return make() } } } catch (_: Exception) {}
            Thread.sleep(250)
        }
        stop(); throw ApiError(0, "${m.name} startte niet op tijd.")
    }
    private fun make() = Provider(if (app.nl) "Dit toestel" else "This phone", "http://127.0.0.1:$port/v1", key, true)
    private fun newKey() = ByteArray(24).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private fun watch() { app.main.removeCallbacks(reap); app.main.postDelayed(reap, 15_000) }
    /** Frees memory after a pause, and stops at once when the battery policy no longer allows local AI. */
    private val reap: Runnable = Runnable { if (running.isEmpty()) return@Runnable; val l = limits(); if ((busy == 0 && System.currentTimeMillis() - lastUse > l.idleSeconds * 1000L) || l.threads == 0) stop() else watch() }
    @Synchronized fun stop() { proc?.destroy(); proc = null; if (running.isNotEmpty()) { running = ""; app.changed("models") } }
    fun <T> use(f: () -> T): T { busy++; try { return f() } finally { busy--; lastUse = System.currentTimeMillis() } }

    /** Measures real speed on this phone; the list is ordered by it afterwards. */
    fun benchmark(m: PhoneModel): Double = use {
        val l = BatteryPolicy.limits(Power.FULL, cores, ramMb).copy(ctx = 2048); val r = provider(m, l).chat(m.id, JSONArray().put(obj("role" to "user", "content" to "Schrijf een kort verhaal over een vuurtoren.")), null, 96, 0.3, NO_THINK) {}
        val tps = if (r.tps > 0) r.tps else throw ApiError(0, "Meten mislukt."); app.prefs.setBench(m.id, Math.round(tps * 10) / 10.0); app.changed("models"); tps
    }
    companion object { val NO_THINK: JSONObject = obj("chat_template_kwargs" to obj("enable_thinking" to false)) }
}
