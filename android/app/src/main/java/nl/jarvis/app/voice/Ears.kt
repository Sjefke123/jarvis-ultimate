package nl.jarvis.app.voice

import com.k2fsa.sherpa.onnx.*
import nl.jarvis.app.App
import nl.jarvis.app.logic.Tongue

/** The speech recognition that comes with JARVIS (Whisper). It runs on the phone itself: no internet, no other app, and no sound leaves the phone. */
class Ears(private val app: App) {
    companion object { val available get() = Wake.available }
    private var engine: OfflineRecognizer? = null; private var lang = ""
    private val rest = Runnable { app.io { drop() } }

    private fun config(l: String) = OfflineRecognizerConfig(featConfig = FeatureConfig(16000, 80, 0f), modelConfig = OfflineModelConfig(whisper = OfflineWhisperModelConfig(encoder = "stt/encoder.model", decoder = "stt/decoder.model", language = l, task = "transcribe"), tokens = "stt/tokens.txt", numThreads = if (Runtime.getRuntime().availableProcessors() >= 6) 4 else 2))
    private fun engine(l: String): OfflineRecognizer { val e = engine; if (e == null) return OfflineRecognizer(app.assets, config(l)).also { engine = it; lang = l }; if (lang != l) { e.setConfig(config(l)); lang = l }; return e }
    @Synchronized private fun drop() { engine?.release(); engine = null }
    /** The model takes a few hundred MB of memory, so it is let go after some minutes without a question. */
    private fun later() { app.main.removeCallbacks(rest); app.main.postDelayed(rest, 4 * 60_000L) }

    /** Loads the model while the user is still talking, so the answer starts sooner. */
    fun warm() { app.io { try { synchronized(this) { if (engine == null) engine("") } } catch (e: Throwable) { android.util.Log.e("JARVIS", "Eigen herkenning", e) }; later() } }
    /** @param want a language, or "auto" to hear by itself whether it is Dutch or English */
    @Synchronized fun hear(wav: ByteArray, want: String): String {
        app.main.removeCallbacks(rest)
        try {
            val s = FloatArray((wav.size - 44) / 2) { i -> ((wav[44 + 2 * i].toInt() and 255) or (wav[45 + 2 * i].toInt() shl 8)) / 32768f }
            fun run(l: String): OfflineRecognizerResult { val e = engine(l); val st = e.createStream(); try { st.acceptWaveform(s, 16000); e.decode(st); return e.getResult(st) } finally { st.release() } }
            if (want != "auto") return run(want).text
            val r = run(""); val again = Tongue.again(r.lang, app.prefs.lang); return if (again == null) r.text else run(again).text
        } finally { later() }
    }
}
