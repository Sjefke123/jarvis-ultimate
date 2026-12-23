package nl.jarvis.app.voice

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.*
import nl.jarvis.app.App

/** Listens for "JARVIS" on the phone itself. The open microphone and the last two seconds are handed over, so a question in the same breath is heard whole. Audio is never stored or sent; it only runs after explicit consent. */
class Wake(private val app: App, private val hit: (AudioRecord, List<ShortArray>) -> Unit) {
    @Volatile private var run = false; @Volatile var paused = false; private var th: Thread? = null; @Volatile var error = ""; private set
    /** The microphone is in use by something else; this class tries again by itself. */
    val busy get() = run && error.isNotEmpty()
    fun start() { if (run) return; run = true; error = ""; th = Thread(::loop, "wake").apply { start() } }
    /** False after a failure; then a new one has to be made. */ val alive get() = run
    fun stop() { run = false; th?.interrupt(); th = null }
    /** Not listening right now to save battery; the microphone is off. */
    @Volatile var resting = false; private set
    private val bell = Object(); @Volatile private var offAt = 0L
    /** The screen, the charger or battery saver changed. */
    fun power(screen: Boolean?) { if (screen == true) offAt = 0L else if (screen == false) offAt = android.os.SystemClock.elapsedRealtime(); synchronized(bell) { bell.notifyAll() } }
    private fun allowed(): Boolean { val on = app.getSystemService(android.os.PowerManager::class.java)!!.isInteractive; if (on) offAt = 0L else if (offAt == 0L) offAt = android.os.SystemClock.elapsedRealtime(); return nl.jarvis.app.logic.WakeRule.listen(app.prefs.wakeWhen, on, if (on) 0L else android.os.SystemClock.elapsedRealtime() - offAt, app.battery()) }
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
            ks = spotter(app, app.prefs.wakeSense); var st = ks.createStream(); val buf = ShortArray(1600); val last = ArrayDeque<ShortArray>(); val gate = nl.jarvis.app.logic.Hush(); var asleep = false; var turn = 0; var muted = false
            while (run) {
                if (paused) { rec = drop(rec); Thread.sleep(100); continue }
                if (turn++ % 100 == 0 || resting) { val go = allowed(); if (go == resting) { resting = !go; app.changed("wake") }; if (!go) { rec = drop(rec); last.clear(); turn = 0; /* no work at all until something changes */ synchronized(bell) { if (run) bell.wait(15 * 60_000L) }; continue } }
                // In silence the sound is collected first and then looked at in one go, so the processor wakes up twice a second instead of ten times.
                if (asleep && rec != null && turn % 5 == 0) Thread.sleep(500)
                val r = try { rec ?: AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 64000).also { rec = it; if (it.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException(); it.startRecording(); if (it.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException(); holds = true; st.release(); st = ks.createStream(); if (error.isNotEmpty() && !muted) { error = ""; app.changed("wake") } } } catch (e: IllegalStateException) {
                    // Another app has the microphone, for example during a call: wait and try again instead of stopping for good.
                    rec = drop(rec); if (error.isEmpty()) { error = if (app.nl) "Microfoon is bezet, probeert het zo weer" else "Microphone is in use, trying again soon"; app.changed("wake") }; Thread.sleep(3000); continue }
                if (turn % 20 == 0) { val m = silenced(r); if (m != muted) { muted = m; error = if (!m) "" else if (app.nl) "Android houdt de microfoon dicht. Staat hij uit, of gebruikt een andere app hem?" else "Android keeps the microphone closed. Is it off, or in use by another app?"; app.changed("wake") }; if (m) { rec = drop(rec); Thread.sleep(3000); continue } }
                val n = r.read(buf, 0, buf.size); if (n < 0) { rec = drop(rec); Thread.sleep(500); continue }; if (n == 0) { Thread.sleep(50); continue }
                last.addLast(buf.copyOf(n)); if (last.size > 22) last.removeFirst()
                if (!gate.push(loud(buf, n))) { asleep = true; continue }
                // The start of a word is softer than the word: take the half second before it along.
                for (b in if (asleep) last.toList().takeLast(6) else listOf(last.last())) st.acceptWaveform(FloatArray(b.size) { b[it] / 32768f }, 16000); asleep = false; while (ks.isReady(st)) ks.decode(st)
                if (ks.getResult(st).keyword.isNotEmpty()) { ks.reset(st); paused = true; val a = rec; rec = null; holds = false; if (a != null) hit(a, last.toList()); last.clear() }
            }
            st.release()
        } catch (_: InterruptedException) {} catch (e: Throwable) { error = e.message ?: if (app.nl) "fout" else "error"; run = false; app.changed("wake") } finally { drop(rec); ks?.release() }
    }
    private fun loud(b: ShortArray, n: Int): Double { var s = 0L; for (i in 0 until n) { val v = b[i].toLong(); s += v * v }; return kotlin.math.sqrt(s.toDouble() / n) }
    private fun drop(r: AudioRecord?): AudioRecord? { try { r?.stop() } catch (_: Exception) {}; r?.release(); holds = false; return null }
}
