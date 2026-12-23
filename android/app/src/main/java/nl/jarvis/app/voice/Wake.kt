package nl.jarvis.app.voice

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.*
import nl.jarvis.app.App

/** Listens for "Hey JARVIS" on the phone itself. Audio is never stored or sent; it only runs after explicit consent. */
class Wake(private val app: App, private val hit: () -> Unit) {
    @Volatile private var run = false; @Volatile var paused = false; private var th: Thread? = null; @Volatile var error = ""; private set
    /** The microphone is in use by something else; this class tries again by itself. */
    val busy get() = run && error.isNotEmpty()
    fun start() { if (run) return; run = true; error = ""; th = Thread(::loop, "wake").apply { start() } }
    fun stop() { run = false; th?.interrupt(); th = null }
    companion object {
        /** True while this class holds the microphone, so that speech recognition can wait for it. */
        @Volatile var holds = false; private set
        val available: Boolean by lazy { try { System.loadLibrary("sherpa-onnx-jni"); true } catch (e: Throwable) { false } }
        fun spotter(app: App, sense: Float): KeywordSpotter { val d = "kws"; return KeywordSpotter(app.assets, KeywordSpotterConfig(featConfig = FeatureConfig(16000, 80, 0f), modelConfig = OnlineModelConfig(transducer = OnlineTransducerModelConfig("$d/encoder.onnx", "$d/decoder.onnx", "$d/joiner.onnx"), tokens = "$d/tokens.txt", numThreads = 1, modelType = "zipformer2"), maxActivePaths = 4, keywordsFile = "$d/keywords.txt", keywordsScore = 1.0f + sense * 1.5f, keywordsThreshold = 0.35f - sense * 0.25f, numTrailingBlanks = 1)) }
    }
    @android.annotation.SuppressLint("MissingPermission")
    private fun loop() {
        var ks: KeywordSpotter? = null; var rec: AudioRecord? = null
        try {
            ks = spotter(app, app.prefs.wakeSense); var st = ks.createStream(); val buf = ShortArray(1600)
            while (run) {
                if (paused) { rec = drop(rec); Thread.sleep(100); continue }
                val r = try { rec ?: AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 12800).also { rec = it; if (it.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException(); it.startRecording(); if (it.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException(); holds = true; st.release(); st = ks.createStream(); if (error.isNotEmpty()) { error = ""; app.changed("wake") } } } catch (e: IllegalStateException) {
                    // Another app has the microphone, for example during a call: wait and try again instead of stopping for good.
                    rec = drop(rec); if (error.isEmpty()) { error = if (app.nl) "Microfoon is bezet, probeert het zo weer" else "Microphone is in use, trying again soon"; app.changed("wake") }; Thread.sleep(3000); continue }
                val n = r.read(buf, 0, buf.size); if (n < 0) { rec = drop(rec); Thread.sleep(500); continue }; if (n == 0) { Thread.sleep(50); continue }
                st.acceptWaveform(FloatArray(n) { buf[it] / 32768f }, 16000); while (ks.isReady(st)) ks.decode(st)
                if (ks.getResult(st).keyword.isNotEmpty()) { ks.reset(st); paused = true; app.main.post(hit) }
            }
            st.release()
        } catch (_: InterruptedException) {} catch (e: Throwable) { error = e.message ?: if (app.nl) "fout" else "error"; run = false; app.changed("wake") } finally { drop(rec); ks?.release() }
    }
    private fun drop(r: AudioRecord?): AudioRecord? { try { r?.stop() } catch (_: Exception) {}; r?.release(); holds = false; return null }
}
