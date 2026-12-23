package nl.jarvis.app.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.*
import nl.jarvis.app.App
import nl.jarvis.app.logic.Butler
import java.io.File
import java.util.concurrent.Executors

/** The voice that comes with JARVIS: Dutch and English, made on the phone itself, without internet or another app. */
class OwnVoice(private val app: App, /** the round, whether it was heard, and the sentence */ private val done: (Int, Boolean, String) -> Unit) {
    companion object { const val PREFIX = "jarvis:"; val available get() = Wake.available }
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "voice") }; private val player = Executors.newSingleThreadExecutor { Thread(it, "voice-out") }; @Volatile private var turn = 0; @Volatile private var track: AudioTrack? = null; private val engines = java.util.concurrent.ConcurrentHashMap<String, OfflineTts>()
    @Volatile var error = ""; private set

    /** The pronunciation data has to be real files; the voice itself is read straight from the app. */
    private fun data(): String {
        File(app.filesDir, "espeak-1").deleteRecursively(); val dir = File(app.filesDir, "espeak-2"); if (File(dir, "ok").exists()) return dir.path; dir.deleteRecursively()
        fun copy(from: String, to: File) { val l = app.assets.list(from) ?: emptyArray(); if (l.isEmpty()) { to.parentFile!!.mkdirs(); app.assets.open(from).use { i -> to.outputStream().use { i.copyTo(it) } } } else l.forEach { copy("$from/$it", File(to, it)) } }
        copy("tts/espeak", dir); File(dir, "ok").writeText("1"); return dir.path
    }
    private fun engine(l: String): OfflineTts { engines[l]?.let { return it }; if (app.local.ramMb < 3600) { engines.values.forEach { it.release() }; engines.clear() }; return OfflineTts(app.assets, OfflineTtsConfig(model = OfflineTtsModelConfig(vits = OfflineTtsVitsModelConfig(model = "tts/$l/voice.onnx", tokens = "tts/$l/tokens.txt", dataDir = data()), numThreads = if (Runtime.getRuntime().availableProcessors() >= 6) 4 else 2))).also { engines[l] = it } }

    /** Loads the voice ahead of time, so the first answer starts sooner. */
    fun warm(l: String) { if (!engines.containsKey(l)) worker.execute { try { engine(l) } catch (e: Throwable) { android.util.Log.e("JARVIS", "Eigen stem", e) } } }
    /** The next sentence is made while this one plays, so there is no gap between them. */
    fun say(text: String, l: String, round: Int) {
        val me = turn; fun end(ok: Boolean) = app.main.post { if (me == turn) done(round, ok, text) }
        worker.execute {
            if (me != turn) return@execute
            try {
                val style = app.prefs.voice.isEmpty(); val a = engine(l).generate(text, 0, (app.prefs.speed * if (style) Butler.SPEED else 1f).coerceIn(0.5f, 2f)); val sound = if (style) Butler.shape(a.samples, a.sampleRate) else a.samples; error = if (a.samples.isEmpty()) "geen geluid" else ""
                player.execute { var ok = false; try { if (me == turn && a.samples.isNotEmpty()) { play(sound, a.sampleRate, me); ok = true } } catch (e: Throwable) { error = e.message ?: e.javaClass.simpleName; android.util.Log.e("JARVIS", "Afspelen", e) }; end(ok) }
            } catch (e: Throwable) { error = e.message ?: e.javaClass.simpleName; android.util.Log.e("JARVIS", "Eigen stem", e); player.execute { end(false) } }
        }
    }
    private fun play(s: FloatArray, rate: Int, me: Int) {
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT); val t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())/* half a second, in whole samples of two bytes: Android refuses an odd size */.setBufferSizeInBytes(maxOf(min, rate) / 2 * 2).build()
        track = t; try {
            t.setVolume(app.prefs.volume); if (app.prefs.pitch != 1f) try { t.playbackParams = t.playbackParams.setPitch(app.prefs.pitch) } catch (_: Exception) {}
            // A short silence at the end keeps the last sound from being cut off.
            val pcm = ShortArray(s.size + rate / 8) { i -> if (i < s.size) (s[i].coerceIn(-1f, 1f) * 32767).toInt().toShort() else 0 }; t.play(); var i = 0
            while (i < pcm.size && me == turn) { val n = t.write(pcm, i, minOf(2048, pcm.size - i)); if (n <= 0) break; i += n }
            // stop() plays what is left, but resets the position: so work out beforehand how long that takes.
            if (me == turn) { val left = (pcm.size - t.playbackHeadPosition).coerceAtLeast(0) * 1000L / rate; t.stop(); val end = System.currentTimeMillis() + left; while (me == turn && System.currentTimeMillis() < end) Thread.sleep(10) }
        } finally { track = null; try { t.release() } catch (_: Exception) {} }
    }
    fun stop() { turn++; try { track?.pause(); track?.flush() } catch (_: Exception) {} }
}
