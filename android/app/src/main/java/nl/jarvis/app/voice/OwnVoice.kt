package nl.jarvis.app.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.*
import nl.jarvis.app.App
import java.io.File
import java.util.concurrent.Executors

/** The voice that comes with JARVIS: Dutch and English, made on the phone itself, without internet or another app. */
class OwnVoice(private val app: App, private val done: (Int, Boolean) -> Unit) {
    companion object { const val PREFIX = "jarvis:"; val available get() = Wake.available }
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "voice") }; @Volatile private var turn = 0; @Volatile private var track: AudioTrack? = null; private var engine: OfflineTts? = null; private var lang = ""
    @Volatile var error = ""; private set

    /** The pronunciation data has to be real files; the voice itself is read straight from the app. */
    private fun data(): String {
        val dir = File(app.filesDir, "espeak-1"); if (File(dir, "ok").exists()) return dir.path; dir.deleteRecursively()
        fun copy(from: String, to: File) { val l = app.assets.list(from) ?: emptyArray(); if (l.isEmpty()) { to.parentFile!!.mkdirs(); app.assets.open(from).use { i -> to.outputStream().use { i.copyTo(it) } } } else l.forEach { copy("$from/$it", File(to, it)) } }
        copy("tts/espeak", dir); File(dir, "ok").writeText("1"); return dir.path
    }
    private fun engine(l: String): OfflineTts { engine?.let { if (lang == l) return it; engine = null; it.release() }; return OfflineTts(app.assets, OfflineTtsConfig(model = OfflineTtsModelConfig(vits = OfflineTtsVitsModelConfig(model = "tts/$l/voice.onnx", tokens = "tts/$l/tokens.txt", dataDir = data()), numThreads = 2))).also { engine = it; lang = l } }

    fun say(text: String, l: String, round: Int) {
        val me = turn; worker.execute {
            var ok = false
            try { if (me == turn) { val a = engine(l).generate(text, 0, app.prefs.speed.coerceIn(0.5f, 2f)); if (me == turn && a.samples.isNotEmpty()) { play(a.samples, a.sampleRate, me); ok = true } }; error = "" } catch (e: Throwable) { error = e.message ?: e.javaClass.simpleName; android.util.Log.e("JARVIS", "Eigen stem", e) }
            app.main.post { if (me == turn) done(round, ok) }
        }
    }
    private fun play(s: FloatArray, rate: Int, me: Int) {
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT); val t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(maxOf(min, rate / 2)).build()
        track = t; try {
            t.setVolume(app.prefs.volume); if (app.prefs.pitch != 1f) try { t.playbackParams = t.playbackParams.setPitch(app.prefs.pitch) } catch (_: Exception) {}
            // A short silence at the end keeps the last sound from being cut off.
            val pcm = ShortArray(s.size + rate / 8) { i -> if (i < s.size) (s[i].coerceIn(-1f, 1f) * 32767).toInt().toShort() else 0 }; t.play(); var i = 0
            while (i < pcm.size && me == turn) { val n = t.write(pcm, i, minOf(2048, pcm.size - i)); if (n <= 0) break; i += n }
            if (me == turn) { t.stop(); val end = System.currentTimeMillis() + 1500; while (me == turn && t.playbackHeadPosition < pcm.size && System.currentTimeMillis() < end) Thread.sleep(20) }
        } finally { track = null; try { t.release() } catch (_: Exception) {} }
    }
    fun stop() { turn++; try { track?.pause(); track?.flush() } catch (_: Exception) {} }
}
