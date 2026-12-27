package nl.jarvis.app.voice

import android.net.ConnectivityManager
import com.k2fsa.sherpa.onnx.*
import nl.jarvis.app.App
import nl.jarvis.app.ai.Download
import nl.jarvis.app.logic.Script
import nl.jarvis.app.logic.Tar
import nl.jarvis.app.logic.Tongue
import nl.jarvis.app.net.ApiError
import nl.jarvis.app.net.Http
import okhttp3.Request
import org.itadaki.bzip2.BZip2InputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * The speech recognition of JARVIS itself. It runs on the phone: no internet, no other app, and no sound leaves the phone.
 * Whisper base comes with the app. Parakeet understands Dutch far better and is faster, but is so big that it is fetched once.
 */
class Ears(private val app: App, private val habit: () -> String) {
    companion object {
        val available get() = Wake.available
        const val MB = 466; private const val SIZE = 488_140_948L; private const val SHA = "45894326b0394a80b928be7f80dad937e94275acd0ebbd8de356c95f4d539f9d"
        private const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2"
        private const val JOINER = "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"; private const val TABLE = 8859; private const val VERSION = "4"
        private val FILES = setOf("encoder.int8.onnx", "encoder.int8.weights", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")
    }
    private val dir = File(app.filesDir, "ears"); private val home = File(dir, "parakeet"); private val part = File(dir, "parakeet-2.part")
    val best get() = available && File(home, "ok").exists()
    /** Enough memory to hold the big model next to everything else. */
    val fits get() = available && app.local.ramMb >= 3600
    private var engine: OfflineRecognizer? = null; private var kind = ""; private var lang = ""
    private val rest = Runnable { app.io { drop() } }

    private fun threads() = if (Runtime.getRuntime().availableProcessors() >= 6) 4 else 2
    private fun small(l: String) = OfflineRecognizerConfig(featConfig = FeatureConfig(16000, 80, 0f), modelConfig = OfflineModelConfig(whisper = OfflineWhisperModelConfig(encoder = "stt/encoder.model", decoder = "stt/decoder.model", language = l, task = "transcribe"), tokens = "stt/tokens.txt", numThreads = threads()))
    private fun big() = OfflineRecognizerConfig(featConfig = FeatureConfig(16000, 80, 0f), modelConfig = OfflineModelConfig(transducer = OfflineTransducerModelConfig("$home/encoder.int8.onnx", "$home/decoder.int8.onnx", "$home/joiner.int8.onnx"), tokens = "$home/tokens.txt", numThreads = threads(), modelType = "nemo_transducer"))
    /** Leaves only the letters of Dutch and English. Also for a model that was fetched by an earlier version. */
    private fun close() {
        val ok = File(home, "ok"); if (!ok.exists() || ok.readText() == VERSION) return
        val f = File(home, "joiner.int8.onnx"); val b = f.readBytes(); val sum = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        if (sum == JOINER) { Script.close(b, TABLE, File(home, "tokens.txt").readText()); val n = File(home, "joiner.new"); n.writeBytes(b); if (!n.renameTo(f)) return }; ok.writeText(VERSION)
    }
    private fun engine(l: String): OfflineRecognizer {
        val k = if (best) "big" else "small"; engine?.let { if (kind == k) { if (k == "small" && lang != l) { it.setConfig(small(l)); lang = l }; return it }; engine = null; it.release() }
        if (k == "big") close(); return (if (k == "big") OfflineRecognizer(null, big()) else OfflineRecognizer(app.assets, small(l))).also { engine = it; kind = k; lang = l }
    }
    @Synchronized private fun drop() { engine?.release(); engine = null }
    /** The model takes a lot of memory, so it is let go after a while without a question. */
    private fun later() { app.main.removeCallbacks(rest); app.main.postDelayed(rest, if (app.local.ramMb >= 7000) 6 * 60_000L else 2 * 60_000L) }

    /** Loads the model while the user is still talking, so the answer starts sooner. */
    fun warm() { app.io { try { synchronized(this) { if (engine == null) engine("") } } catch (e: Throwable) { android.util.Log.e("JARVIS", "Eigen herkenning", e) }; later() } }
    /** @param want a language, or "auto" to hear by itself whether it is Dutch or English */
    @Synchronized fun hear(wav: ByteArray, want: String): String {
        app.main.removeCallbacks(rest)
        try {
            val s = FloatArray((wav.size - 44) / 2) { i -> ((wav[44 + 2 * i].toInt() and 255) or (wav[45 + 2 * i].toInt() shl 8)) / 32768f }
            fun run(l: String): OfflineRecognizerResult { val e = engine(l); val st = e.createStream(); try { st.acceptWaveform(s, 16000); e.decode(st); return e.getResult(st) } finally { st.release() } }
            if (best) return try { run("").text.let { if (Script.foreign(it)) "" else it } } catch (e: Throwable) { File(home, "ok").delete(); throw e }
            // Short sentences are too little for the small model to tell which of a hundred languages it hears.
            if (want != "auto") return run(want).text; if (s.size < 16000 * 6) return run(habit()).text
            val r = run(""); val again = Tongue.again(r.lang, app.prefs.lang); return if (again == null) r.text else run(again).text
        } finally { later() }
    }

    private var vad: Vad? = null
    /** Is there a voice in this recording at all? Music, a fan or a slammed door are not. When in doubt the answer is yes. */
    @Synchronized fun speech(wav: ByteArray): Boolean { if (!available) return true
        return try { val v = vad ?: Vad(app.assets, VadModelConfig(SileroVadModelConfig(model = "stt/vad.onnx", threshold = 0.45f, minSilenceDuration = 0.2f, minSpeechDuration = 0.15f, windowSize = 512), sampleRate = 16000, numThreads = 1)).also { vad = it }
            v.reset(); v.clear(); val n = (wav.size - 44) / 2; var i = 0; val b = FloatArray(512); while (i + 512 <= n) { for (k in 0 until 512) { val p = 44 + 2 * (i + k); b[k] = ((wav[p].toInt() and 255) or (wav[p + 1].toInt() shl 8)) / 32768f }; v.acceptWaveform(b); i += 512; if (v.isSpeechDetected() || !v.empty()) return true }; v.flush(); !v.empty()
        } catch (e: Throwable) { android.util.Log.e("JARVIS", "Spraakdetectie", e); true } }

    // ---- fetching the better model --------------------------------------------------------------------------------
    @Volatile var load: Download? = null; private set
    val loading get() = load?.error == ""
    private fun wifi(): Boolean { val c = app.getSystemService(ConnectivityManager::class.java)!!; return c.activeNetwork != null && !c.isActiveNetworkMetered }
    /** By itself only over wifi, with enough memory and storage, and not after the user removed or stopped it. On mobile data it asks first. */
    fun auto() { if (!best && !loading && app.prefs.earsAuto && app.voice.granted && available && fits && app.local.freeMb() > 2000) { if (!wifi()) { if (System.currentTimeMillis() - app.prefs.earsAsked > 86_400_000L) { app.prefs.earsAsked = System.currentTimeMillis(); app.changed("ears-ask") }; return }; if (!part.exists()) app.toast(if (app.nl) "JARVIS haalt via wifi betere spraakherkenning op ($MB MB)" else "JARVIS is fetching better speech recognition over wifi ($MB MB)"); fetch() } }
    fun cancel() { app.prefs.earsAuto = false; load?.stop = true }
    fun remove() { app.prefs.earsAuto = false; app.io { drop(); home.deleteRecursively(); part.delete(); app.changed("ears") } }
    @Synchronized fun fetch() {
        if (loading || best) return; val d = Download("ears"); d.total = SIZE; load = d; app.keepAlive("ears", true); app.changed("ears")
        app.io {
            val nl = app.nl
            try {
                dir.mkdirs(); File(dir, "parakeet.part").delete() /* of the package that was replaced */; val have = part.length().coerceAtMost(SIZE); d.done = have; if (app.local.freeMb() < (SIZE - have) / 1048576 + 1200) throw ApiError(0, if (nl) "Te weinig opslag vrij: nodig is ${(SIZE - have) / 1048576 + 1200} MB." else "Not enough free storage: ${(SIZE - have) / 1048576 + 1200} MB is needed.")
                if (have < SIZE) Http.base.newCall(Request.Builder().url(URL).apply { if (have > 0) header("Range", "bytes=$have-") }.build()).execute().use { x ->
                    if (x.code == 416) part.delete() /* what is here does not fit what is there: next time from the start */
                    if (!x.isSuccessful) throw ApiError(x.code, if (nl) "Ophalen mislukt (fout ${x.code})." else "Fetching failed (error ${x.code}).")
                    RandomAccessFile(part, "rw").use { f -> if (x.code == 206) f.seek(have) else { f.setLength(0); d.done = 0 }; val b = ByteArray(1 shl 17); val s = x.body!!.byteStream(); var tick = 0L; while (true) { if (d.stop) throw ApiError(0, "Gestopt."); val n = s.read(b); if (n < 0) break; f.write(b, 0, n); d.done += n; if (System.currentTimeMillis() - tick > 700) { tick = System.currentTimeMillis(); app.changed("ears") } } }
                }
                if (part.length() != SIZE) throw ApiError(0, if (nl) "Het ophalen is onderbroken. Het gaat straks verder waar het was." else "Fetching was interrupted. It continues later where it was."); d.step = "uitpakken"; app.changed("ears")
                val md = MessageDigest.getInstance("SHA-256"); part.inputStream().use { s -> val b = ByteArray(1 shl 18); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
                if (md.digest().joinToString("") { "%02x".format(it) } != SHA) { part.delete(); throw ApiError(0, if (nl) "Het controlegetal klopt niet. De download is verwijderd." else "The checksum is wrong. The download was removed.") }
                home.deleteRecursively(); home.mkdirs(); val got = HashSet<String>()
                BZip2InputStream(part.inputStream().buffered(1 shl 18), false).buffered(1 shl 18).use { s -> Tar.each(s) { n, _ -> if (d.stop) throw ApiError(0, "Gestopt."); if (n in FILES && got.add(n)) File(home, n).outputStream().buffered(1 shl 18) else null } }
                if (got != FILES) throw ApiError(0, if (nl) "Het pakket is niet compleet." else "The package is not complete."); File(home, "ok").writeText("3"); close(); part.delete(); load = null; app.prefs.earsSkip = 0
                app.toast(if (nl) "JARVIS verstaat je nu veel beter" else "JARVIS now understands you much better"); if (app.visible) warm()
            } catch (e: Exception) { if (!File(home, "ok").exists()) home.deleteRecursively(); d.error = if (e is ApiError) e.message!! else Http.fail(e, "GitHub").message!!; if (d.stop) { part.delete(); load = null } } finally { app.keepAlive("ears", false); app.changed("ears") }
        }
    }
}
