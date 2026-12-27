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
    fun pick(bot: PhoneBot): PhoneModel? { if (!available) return null; val (pr, m) = app.prefs.bot(bot.id); if (pr == Prefer.ONLINE) return null; return Models.pick(installed().filter { it.id !in nonsense }, app.prefs.bench, cores, ramMb, limits(), power(), pr, bot == PhoneBot.CODING, m) }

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
    // ---- graphics chip --------------------------------------------------------------------------------------------
    private val gbin = File(app.applicationInfo.nativeLibraryDir, "libglama-server-bin.so")
    /** The engine for the graphics chip is made for Snapdragon phones (Adreno). Others compute on the processor. */
    val gpu: Boolean by lazy { gbin.canExecute() && listOf("/vendor/lib64/libOpenCL.so", "/system/vendor/lib64/libOpenCL.so").any { File(it).exists() } && (File("/dev/kgsl-3d0").exists() || android.os.Build.HARDWARE.equals("qcom", true) || android.os.Build.VERSION.SDK_INT >= 31 && android.os.Build.SOC_MANUFACTURER.let { it.equals("QTI", true) || it.equals("Qualcomm", true) }) }
    @Volatile private var force: Boolean? = null; @Volatile var onGpu = false; private set; @Volatile var measuring = false; private set
    private fun wantsGpu(id: String) = force ?: (gpu && app.prefs.engineOf(id).let { e -> e != "broken" && when (app.prefs.engine) { "gpu" -> true; "cpu" -> false; else -> e == "gpu" } })
    /** The graphics chip gave up while answering: from now on this model uses the processor. */
    @Synchronized fun fellBack(): Boolean { if (!onGpu || proc?.isAlive == true) return false; app.prefs.setEngine(running, "broken"); stop(); return true }
    /** Models that talked nonsense on the processor too; not used again until the app starts anew. */
    private val nonsense = ConcurrentHashMap.newKeySet<String>()
    /** The running model gave nonsense. True when it is worth asking again: on the processor, or with another model on this phone. */
    @Synchronized fun distrust(bot: PhoneBot): Boolean {
        val id = running; if (id.isEmpty()) return false
        if (onGpu) { app.prefs.setEngine(id, "broken"); trust(id, ""); stop(); return true }
        nonsense += id; stop(); return pick(bot) != null
    }
    /** What the graphics chip was tested with; after an update of the engine it is tested again. "1" as it is, "2" without joined steps. */
    private fun trusted(id: String) = app.prefs.state("gpu.ok.$ENGINE.$id")
    private fun trust(id: String, v: String) = app.prefs.state("gpu.ok.$ENGINE.$id", v)
    /** Finds out once, by itself, whether the graphics chip or the processor is faster. */
    fun tune() { if (measuring || busy > 0 || !available || !gpu || app.prefs.engine != "auto" || power() != Power.FULL || !app.battery().charging /* measuring makes answers slow, so only on the charger */ || app.voice.state != nl.jarvis.app.voice.Talk.IDLE || app.brain.active) return; val m = pick(PhoneBot.MAIN) ?: return; if (app.prefs.engineOf(m.id).isEmpty()) try { benchmark(m) } catch (e: Exception) { android.util.Log.w("JARVIS", "meten: ${e.message}") } }
    /** The chosen model, or a smaller one when there is too little free memory right now. */
    fun ready(bot: PhoneBot, l: Limits): Pair<PhoneModel, Provider>? {
        val first = pick(bot) ?: return null; var bad: ApiError? = null
        for (m in listOf(first) + installed().filter { it.mb < first.mb && it.id !in nonsense }.sortedByDescending { it.quality }) try { return m to provider(m, l) } catch (e: ApiError) { bad = bad ?: e; if (e.code != "memory") throw e }
        throw bad!!
    }
    fun remove(id: String) { if (running == id) stop(); file(id).delete(); File(dir, "$id.part").delete(); downloads.remove(id); app.changed("models") }

    // ---- engine -----------------------------------------------------------------------------------------------------
    /** Starts the model when needed and returns a provider that talks to it. */
    fun provider(m: PhoneModel, l: Limits): Provider { gate.lock(); try { return prepare(m, l) } finally { gate.unlock() } }
    @Synchronized private fun prepare(m: PhoneModel, l: Limits): Provider {
        lastUse = System.currentTimeMillis() // or the sleep timer stops the engine just before the question arrives
        val g = wantsGpu(m.id); if (running == m.id && proc?.isAlive == true && usedCtx >= minOf(l.ctx, 2048) && usedThreads == l.threads && onGpu == g) return make()
        if (g) try { return graphics(m, l) } catch (e: ApiError) { if (e.code == "memory" || e.code == "stopped") throw e; app.prefs.setEngine(m.id, "broken"); if (force == true) throw e }
        return start(m, l, false)
    }
    /** Some graphics chips compute fast but wrong, and then a model talks nonsense. So each model has to answer one easy question first. */
    private fun graphics(m: PhoneModel, l: Limits): Provider {
        val known = trusted(m.id); if (known.isNotEmpty()) return start(m, l, true, known == "2")
        for (safe in listOf(false, true)) {
            val p = start(m, l, true, safe)
            val a = try { p.chat(m.id, JSONArray().put(obj("role" to "system", "content" to Persona.phone(true, PhoneBot.MAIN.prompt, "", false, false))).put(obj("role" to "user", "content" to Sane.ASK)), null, 40, 0.0, settings(m.id)) {}.text } catch (e: ApiError) { "" }
            if (Sane.passed(a)) { trust(m.id, if (safe) "2" else "1"); return p }
        }
        stop(); throw ApiError(0, if (app.nl) "De grafische chip rekent niet goed met ${m.name}. Ik gebruik de processor." else "The graphics chip does not compute ${m.name} correctly. I use the processor.", "nonsense")
    }
    private fun start(m: PhoneModel, l: Limits, g: Boolean, safe: Boolean = false): Provider {
        stop(); if (!available) throw ApiError(0, "Lokale AI werkt niet op dit type processor (${android.os.Build.SUPPORTED_ABIS.first()}).")
        val info = ActivityManager.MemoryInfo().also { (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }; if (info.availMem / 1048576 < m.mb * 0.7) throw ApiError(0, "Er is nu te weinig werkgeheugen vrij voor ${m.name}. Sluit een paar apps of kies een kleiner model.", "memory")
        port = ServerSocket(0).use { it.localPort }; key = newKey(); usedCtx = l.ctx; usedThreads = l.threads; onGpu = g; log.clear()
        val p = ProcessBuilder(*(if (g) arrayOf(gbin.path, "-ngl", "99", "--device", "GPUOpenCL") else arrayOf(bin.path)), "-m", file(m.id).path, "--host", "127.0.0.1", "--port", "$port", "-c", "${l.ctx}", "-t", "${l.threads}", "--parallel", "1", "--jinja", "--no-ui", "--offline", "--cache-ram", "256", "--swa-full").directory(app.filesDir).redirectErrorStream(true)
        p.environment()["LD_LIBRARY_PATH"] = app.applicationInfo.nativeLibraryDir + if (g) ":/vendor/lib64:/system/vendor/lib64" else ""; p.environment()["LLAMA_API_KEY"] = key; p.environment()["HOME"] = app.filesDir.path; p.environment()["TMPDIR"] = app.cacheDir.path; if (safe) p.environment()["GGML_OPENCL_DISABLE_FUSION"] = "1" // advised by llama.cpp when the output looks wrong
        val pr = p.start(); proc = pr; running = m.id; Thread { try { pr.inputStream.bufferedReader().forEachLine { synchronized(log) { log.addLast(it); while (log.size > 60) log.removeFirst() } } } catch (_: Exception) {} }.apply { isDaemon = true }.start(); app.changed("models")
        val end = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < end) {
            if (app.brain.halting) { stop(); throw ApiError(0, "Gestopt.", "stopped") }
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
    /** One thing at a time uses the engine: nothing may restart it while it is writing an answer. */
    private val gate = java.util.concurrent.locks.ReentrantLock()
    fun <T> use(f: () -> T): T { gate.lock(); busy++; try { return f() } finally { busy--; lastUse = System.currentTimeMillis(); gate.unlock() } }

    /** Measures real speed on this phone; the list is ordered by it afterwards. With a graphics chip both are tried and the fastest stays. */
    fun benchmark(m: PhoneModel): Double = use {
        measuring = true; app.changed("models"); try {
            val text = "Een vuurtoren staat aan de kust en wijst schepen de weg. De wachter klimt elke avond naar boven, kijkt over het water en steekt de lamp aan. ".repeat(10)
            fun run(g: Boolean): Reply { if (app.brain.active) throw ApiError(0, if (app.nl) "Meten gestopt: eerst je vraag." else "Measuring stopped: your question goes first.", "stopped"); force = g; val l = BatteryPolicy.limits(Power.FULL, cores, ramMb).copy(ctx = 2048); return provider(m, l).chat(m.id, JSONArray().put(obj("role" to "user", "content" to "$text\nSchrijf hier een kort verhaal over.")), null, 64, 0.3, settings(m.id)) {} }
            // A normal answer: a few hundred words are read, about sixty are written.
            fun seconds(r: Reply) = 300 / r.read.coerceAtLeast(0.1) + 60 / r.tps.coerceAtLeast(0.1)
            val c = run(false); var best = c; if (gpu && app.prefs.engine != "cpu") { val g = try { run(true) } catch (e: ApiError) { null }; if (g != null && g.tps > 0 && !Sane.garbage(g.text, false)) { val win = seconds(g) < seconds(c); app.prefs.setEngine(m.id, if (win) "gpu" else "cpu"); if (win || app.prefs.engine == "gpu") best = g } else app.prefs.setEngine(m.id, "broken") }
            if (best.tps <= 0) throw ApiError(0, if (app.nl) "Meten mislukt." else "Measuring failed."); app.prefs.setBench(m.id, Math.round(best.tps * 10) / 10.0); best.tps
        } finally { force = null; measuring = false; app.changed("models") }
    }
    companion object { /** Which llama.cpp is inside; see build-apk.sh. */ private const val ENGINE = "b13642"; val NO_THINK: JSONObject = obj("chat_template_kwargs" to obj("enable_thinking" to false), "repeat_penalty" to 1.05, "top_p" to 0.9)
        /** No hidden thinking, and how freely this model may choose its words. */
        fun settings(id: String): JSONObject = JSONObject(NO_THINK.toString()).apply { for ((k, v) in Models.sampling(id)) put(k, v) } }
}
