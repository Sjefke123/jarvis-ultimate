package nl.jarvis.app.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice as TtsVoice
import nl.jarvis.app.App
import nl.jarvis.app.device.Mine
import nl.jarvis.app.logic.Commands
import nl.jarvis.app.logic.Gain
import nl.jarvis.app.logic.Script
import nl.jarvis.app.logic.Turns
import nl.jarvis.app.ai.Provider
import nl.jarvis.app.ai.Turn
import nl.jarvis.app.logic.SentenceSplitter
import nl.jarvis.app.logic.SpeechGate
import nl.jarvis.app.logic.Tongue
import nl.jarvis.app.net.ApiError
import nl.jarvis.app.net.s
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sqrt

enum class Talk { IDLE, LISTENING, THINKING, SPEAKING }

/** One spoken conversation: listen, answer, read aloud. The microphone is only open while the state is LISTENING. */
class Voice(private val app: App) : TextToSpeech.OnInitListener {
    var state = Talk.IDLE; private set; var level = 0f; private set; var heard = ""; private set; var answer = ""; private set; var problem = ""; private set; var chat = ""
    /** Extra listener for the chat screen, so a spoken question also shows there. */
    var mirror: Turn? = null; var onHeard: ((String) -> Unit)? = null
    private var rec: SpeechRecognizer? = null; private var pcm: Recorder? = null; private var tts: TextToSpeech? = null; private var ttsOk = false; private var ttsKnown = false; private val own = OwnVoice(app) { r, ok, s -> if (r == round) { moved = SystemClock.elapsedRealtime(); /* its own voice failed: let the phone say it */ if (!ok && ttsOk && phone(s, english)) return@OwnVoice; if (!ok) mute = true; spoken++; check() } }; private var mute = false; private var waiting = ArrayList<String>(); private val split = SentenceSplitter(); private var queued = 0; private var spoken = 0; private var finished = false; private var round = 0; private var hands = false; private var silent = 0; private var focus: AudioFocusRequest? = null; private var english = false; private var tries = 0; private var ready = false; private var spoke = false; val ears = Ears(app) { habit() }
    private val stuck = Runnable { if (rec != null && state == Talk.LISTENING) { val t = heard; val r = ready; close(); if (r) got(t) else { skip(); other(if (app.nl) "De spraakherkenning van je telefoon reageert niet." else "Your phone's speech recognition doesn't respond.") } } }
    private val audio = app.getSystemService(AudioManager::class.java)!!

    fun prepare() { if (tts == null) { tts = TextToSpeech(app, this); app.main.postDelayed({ if (!ttsKnown) onInit(TextToSpeech.ERROR) }, 4000) } }
    override fun onInit(status: Int) {
        ttsKnown = true; ttsOk = status == TextToSpeech.SUCCESS; val t = tts
        if (ttsOk && t != null) { t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()); t.setOnUtteranceProgressListener(object : UtteranceProgressListener() { override fun onStart(id: String) {}; override fun onDone(id: String) = done(id); @Deprecated("oud") override fun onError(id: String) = done(id); override fun onStop(id: String, i: Boolean) {} }) }
        app.main.post { val w = waiting; waiting = ArrayList(); w.forEach(::say); if (w.isNotEmpty()) check() else if (state != Talk.IDLE) warm(); app.changed("voice") }
    }
    /** Loads the voice as soon as JARVIS starts listening for its name, so the first answer does not wait for it. */
    fun ready() { prepare(); app.io { val l = habit(); app.main.post { warm(l) } } }
    private fun warm(l: String = if (app.nl) "nl" else "en") { if (app.prefs.speak && ttsKnown && OwnVoice.available && (!ttsOk || mine)) own.warm(l) }
    /** The voice of JARVIS itself, unless the user chose one of the phone. */
    private val mine get() = app.offline || app.prefs.voice.isEmpty() || app.prefs.voice.startsWith(OwnVoice.PREFIX)
    private fun done(id: String) { app.main.post { if (id.startsWith("$round:")) { moved = SystemClock.elapsedRealtime(); spoken++; check() } } }
    /** The phone has a voice of its own; without one JARVIS uses the voice that comes with the app. */
    val phoneSpeech get() = ttsOk || !ttsKnown; val hasSpeech get() = ttsOk || OwnVoice.available; val hasRecognizer get() = SpeechRecognizer.isRecognitionAvailable(app)
    val canListen get() = hasRecognizer || canRecord
    private val canRecord get() = Ears.available || !app.offline && app.pc.online || !app.offline && app.brain.sources().isNotEmpty()
    /** The phone's own recognition is used first, unless it recently turned out not to work or the user chose the built-in one. */
    val phoneListens get() = hasRecognizer && !(app.offline && Ears.available) && when (app.prefs.ears) { "own" -> !canRecord; "phone" -> true; else -> !canRecord || !ears.best && (app.internet() || !Ears.available) && System.currentTimeMillis() > app.prefs.earsSkip }
    private fun skip() { if (app.prefs.ears == "auto") app.prefs.earsSkip = System.currentTimeMillis() + 7 * 86_400_000L }
    val granted get() = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun voices(): List<TtsVoice> = try { tts?.voices?.filter { it.locale.language in setOf("nl", "en") && !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }?.sortedWith(compareBy({ it.locale.language != app.prefs.lang }, { it.isNetworkConnectionRequired }, { it.name })) ?: emptyList() } catch (e: Exception) { emptyList() }

    /** A sentence that never ends would keep JARVIS deaf and silent; then it goes on without that sentence. */
    private var moved = 0L; private val hang: Runnable = object : Runnable { override fun run() {
        if (state == Talk.IDLE) return; app.main.postDelayed(this, 5000)
        if (state == Talk.SPEAKING && spoken < queued && SystemClock.elapsedRealtime() - moved > 45_000) { android.util.Log.w("JARVIS", "spreken bleef hangen"); moved = SystemClock.elapsedRealtime(); own.stop(); fresh(); spoken = queued; mute = true; check() }
    } }
    /** Connects to the phone's voice again after it stopped working. */
    private fun fresh() { try { tts?.shutdown() } catch (_: Exception) {}; tts = null; ttsOk = false; ttsKnown = false; prepare() }
    private var quietAt = 0L
    /** With the sound of the phone at zero nobody hears an answer. */
    private fun loudEnough() { if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 0 && app.prefs.volume > 0f || SystemClock.elapsedRealtime() - quietAt < 60_000 && quietAt > 0) return; quietAt = SystemClock.elapsedRealtime(); buzz(60); app.toast(if (app.nl) "Je hoort me niet: het mediavolume staat op 0. Zet het harder met de volumeknop." else "You can't hear me: the media volume is at 0. Turn it up with the volume button.") }
    /** While someone talks, the microphone also stays when the app leaves the screen. */
    private fun set(s: Talk) { val on = s != Talk.IDLE; if (on != ("talk" in app.reasons) && (!on || app.visible && granted)) app.keepAlive("talk", on); state = s; moved = SystemClock.elapsedRealtime(); app.main.removeCallbacks(hang); if (on) app.main.postDelayed(hang, 5000); if (s != Talk.LISTENING) level = 0f; app.changed("voice") }
    private fun lang() = when (app.prefs.sttLang) { "nl" -> "nl-NL"; "en" -> "en-US"; "de" -> "de-DE"; "fr" -> "fr-FR"; "es" -> "es-ES"; else -> if (habit() == "nl") "nl-NL" else "en-US" }
    /** The language someone really uses with JARVIS; the language of the app can be another one. */
    private fun habit(): String { val s = try { app.store.rows("SELECT content FROM messages WHERE role='user' ORDER BY created_at DESC LIMIT 12").joinToString(" ") { it.s("content") } } catch (e: Exception) { "" }; return if (Tongue.english(s, !app.nl)) "en" else "nl" }

    /** @param handsFree keep listening after each answer until nothing is said twice or stop is pressed */
    fun listen(handsFree: Boolean = app.prefs.handsfree) { own2 = false; listen(handsFree, false) }
    /** True while the user talks with the AI they teach themselves; JARVIS and its tools stay out of it. */
    private var own2 = false
    fun listenOwn() { own2 = true; listen(false, false) }
    private var again = false; private var usual = 0.0
    /** @param more listening on after an answer, without a tap: then sounds from the background have to be ignored */
    private fun listen(handsFree: Boolean, more: Boolean) {
        again = more
        hush(); hands = handsFree; problem = ""; heard = ""
        if (!granted) { problem = if (app.nl) "Geef JARVIS toestemming voor de microfoon." else "Allow JARVIS to use the microphone."; return set(Talk.IDLE) }
        prepare(); app.io { val l = habit(); app.main.post { warm(l) } }; app.brain.warm(); tries = 0
        /* outside the app only its own microphone keeps working */ if (phoneListens && (app.visible || !Ears.available)) system() else if (canRecord) record() else { problem = if (app.nl) "Deze telefoon heeft geen spraakherkenning. Koppel je computer of vul een online aanbieder in." else "This phone has no speech recognition. Link your computer or add an online provider."; set(Talk.IDLE) }
    }
    /** Its name was called: listen on with the microphone that is already open. Nothing opens on the screen, and a false alarm ends silently. */
    fun called(r: AudioRecord, said: List<ShortArray>) {
        if (state != Talk.IDLE || !granted || !canRecord) { try { r.stop() } catch (_: Exception) {}; r.release(); app.changed("voice"); return }
        own2 = false; app.changed("called"); buzz(30); /* at once: you know it heard you */ hush(); again = false; hands = app.prefs.handsfree; problem = ""; heard = ""; tries = 0; prepare(); app.io { val l = habit(); app.main.post { warm(l) } }; app.brain.warm(); record(r to said)
    }
    private fun buzz(ms: Long) { try { app.getSystemService(android.os.Vibrator::class.java)?.vibrate(android.os.VibrationEffect.createOneShot(ms, 90)) } catch (_: Exception) {} }
    /** The wake word lets go of the microphone when the state changes; starting before that gives "microphone in use". */
    private fun system() { focus(true); set(Talk.LISTENING); val me = round; var n = 0; fun go() { if (me != round || state != Talk.LISTENING) return; if (Wake.holds && n++ < 60) { app.main.postDelayed(::go, 50); return }; recognize() }; go() }
    private fun watch(ms: Long) { app.main.removeCallbacks(stuck); app.main.postDelayed(stuck, ms) }
    /** Without the phone's own recognition the computer, JARVIS itself or the online provider can still understand speech. */
    private fun other(m: String) { if (!canRecord) return fail(m); if (spoke) app.toast(if (app.nl) "Zeg het nog een keer" else "Please say that again"); record() }
    private fun recognize() {
        ready = false; spoke = false; val r = SpeechRecognizer.createSpeechRecognizer(app); rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(b: Bundle?) { if (rec === r) { ready = true; watch(15_000) } }; override fun onBeginningOfSpeech() { if (rec === r) { ready = true; spoke = true; watch(30_000) } }; override fun onBufferReceived(b: ByteArray?) {}; override fun onEvent(t: Int, b: Bundle?) {}; override fun onEndOfSpeech() { if (rec === r) watch(12_000) }
            override fun onRmsChanged(v: Float) { level = ((v + 2) / 12).coerceIn(0f, 1f); app.changed("level") }
            override fun onPartialResults(b: Bundle) { if (rec === r) b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { heard = it; watch(15_000); app.changed("voice"); quickly(r, it) } }
            override fun onResults(b: Bundle) { if (rec !== r) return; close(); got(Turns.heard(b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: "")) }
            override fun onError(e: Int) { if (rec !== r) return; close()
                // The microphone or the service was still busy: that is usually over after a moment.
                if (e in setOf(SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY, 11) && tries++ < (if (canRecord) 1 else 2)) { val me = round; focus(true); app.main.postDelayed({ if (me == round && state == Talk.LISTENING) recognize() }, 400); return }
                when (e) { SpeechRecognizer.ERROR_NO_MATCH -> if (spoke && !again) unclear() else got(""); SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> got(""); SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> other(if (app.nl) "Spraakherkenning heeft nu geen internet. Zet offline herkenning aan bij Instellingen, als je telefoon die heeft." else "Speech recognition has no internet now. Turn on offline recognition in Settings if your phone has it."); SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { skip(); other(if (app.nl) "De spraakherkenning van de telefoon mag de microfoon niet gebruiken." else "The phone's speech recognition may not use the microphone.") }; 12, 13 -> other(if (app.nl) "Deze taal is niet beschikbaar in de spraakherkenning van de telefoon." else "This language is not available in the phone's speech recognition."); else -> { if (e == SpeechRecognizer.ERROR_CLIENT || e == 10 || e == 11) skip(); other((if (app.nl) "Spraakherkenning mislukt" else "Speech recognition failed") + " ($e).") } } }
        })
        watch(if (canRecord) 7_000 else 20_000); try { r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang()).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 700L).putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, app.prefs.offlineSpeech).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)) } catch (e: Exception) { close(); skip(); other((if (app.nl) "Spraakherkenning mislukt" else "Speech recognition failed") + ": ${e.message}") }
    }
    /** A short command that is clearly finished is done right away, without waiting until Android decides that the sentence has ended. */
    private var early: Runnable? = null
    private fun quickly(r: SpeechRecognizer, t: String) {
        early?.let { app.main.removeCallbacks(it) }; early = null
        if (!Commands.finished(t)) return
        early = Runnable { if (rec === r && heard == t && state == Talk.LISTENING) { close(); got(t) } }.also { app.main.postDelayed(it, 450) }
    }
    private fun close() { early?.let { app.main.removeCallbacks(it) }; early = null; app.main.removeCallbacks(stuck); rec?.let { try { it.destroy() } catch (_: Exception) {} }; rec = null; pcm?.stop = true; pcm = null; focus(false) }
    private fun record(open: Pair<AudioRecord, List<ShortArray>>? = null) {
        if (Ears.available && (app.offline || app.prefs.ears == "own" || !app.pc.online)) ears.warm(); focus(true); val quick = Ears.available && (open != null || ears.best || app.offline || app.prefs.ears == "own" || !app.pc.online); var p: Recorder? = null; var guess: Pair<Int, java.util.concurrent.FutureTask<String>>? = null
        // In a short pause the recognition already starts. If nothing more is said the text is ready at once; a whole command is carried out right away.
        p = Recorder(app.nl, { v -> level = v; app.main.post { app.changed("level") } }, if (!quick) null else { w, n -> val f = java.util.concurrent.FutureTask { if (ears.speech(w)) Turns.heard(ears.hear(w, app.prefs.sttLang)) else "" }; guess = n to f; app.io { f.run(); val t = try { f.get() } catch (e: Exception) { "" }; if (t.isNotEmpty()) { if (open != null) { val c = Turns.called(t, !app.prefs.wakeShort); if (c == null) { app.main.post { if (pcm === p) { hands = false; close(); set(Talk.IDLE) } }; return@io }; if (c.isEmpty()) { p?.gate?.patient = true; buzz(45) } else { p?.gate?.patient = false; if (Commands.find(c) != null) p?.enough = n } } else if (Commands.find(t) != null) p?.enough = n; app.main.post { if (pcm === p && Turns.mine(t, p?.loud ?: 0.0, usual, again) && state == Talk.LISTENING) { heard = t; app.changed("voice") } } } } }, { if (!again && open == null) buzz(25) }, open); pcm = p; set(Talk.LISTENING)
        app.io { try { val wav = p.run(); if (pcm !== p) return@io; app.main.post { /* the answer to the question before is over */ answer = ""; heard = ""; set(Talk.THINKING) }; val t = if (wav == null) "" else guess?.takeIf { it.first == p.voiced }?.let { try { it.second.get() } catch (e: Exception) { null } } ?: if (open == null) understand(wav) else /* what was said near the phone does not leave it before its name was really heard */ if (ears.speech(wav)) ears.hear(wav, app.prefs.sttLang) else ""; val lost = wav != null && t.isBlank() && open == null && (!again || usual > 0 && p.loud >= usual * 0.6) && try { ears.speech(wav) } catch (e: Exception) { false }; app.main.post { if (pcm === p) { close(); if (lost) return@post unclear(); val s = if (open == null) Turns.heard(t) else { val c = Turns.called(t, !app.prefs.wakeShort); if (c == null) { hands = false; return@post set(Talk.IDLE) }; if (c.isEmpty()) return@post listen(hands); c }; if (Turns.mine(s, p.loud, usual, again)) { usual = if (usual <= 0 || !again) p.loud else usual * 0.7 + p.loud * 0.3; got(s) } else { heard = ""; got("") } } } } catch (e: Exception) { app.main.post { if (pcm === p) { close(); fail(e.message ?: if (app.nl) "Verstaan lukte niet." else "Speech recognition failed.") } } } }
    }
    /** The computer has the best recognition, then the one in the app, then the online provider. When one fails the next one gets the same recording. */
    private fun understand(wav: ByteArray): String {
        if (!ears.speech(wav)) return ""
        val l = app.prefs.sttLang; val own = app.prefs.ears == "own" || ears.best; val ways = ArrayList<() -> String>()
        if (app.pc.online && !own && !app.offline) ways.add { app.pc.transcribe(wav, l) }; if (Ears.available) ways.add { ears.hear(wav, l) }; if (app.pc.online && own && !app.offline) ways.add { app.pc.transcribe(wav, l) }
        if (!app.offline) for (s in app.brain.sources()) ways.add { app.brain.provider(s).transcribe(wav, l) }
        var bad: Throwable? = null; for (w in ways) try { val t = w(); if (Script.foreign(t)) continue; return t } catch (e: Throwable) { android.util.Log.e("JARVIS", "Verstaan", e); if (bad == null) bad = e }
        if (bad == null) return ""; throw ApiError(0, bad.message ?: if (app.nl) "Verstaan lukte niet." else "Speech recognition failed.")
    }
    /** Push-to-talk released: use what was said so far. */
    fun release() { rec?.stopListening(); pcm?.stop = true }

    /** Outside the app nobody sees a message, so it is said. */
    private fun fail(m: String) { if (!app.visible && app.prefs.speak && audio.mode == AudioManager.MODE_NORMAL) test(m) else { problem = m; set(Talk.IDLE) } }
    private var said = 0; private var misses = 0; private var expect = false
    /** Something was said, but it could not be understood: say so and keep listening. After three times JARVIS leaves it. */
    private fun unclear() {
        val go = misses++ < 2; val nl = app.nl; if (!go) misses = 0
        val s = if (!go) (if (nl) "Ik versta je nu niet goed. Roep me maar als je me nodig hebt." else "I can't hear you well right now. Call me when you need me.") else if (misses == 1) (if (nl) "Ik weet niet wat je bedoelt. Zeg het nog eens." else "I don't know what you mean. Please say it again.") else if (nl) "Ik snap het nog niet. Kun je het anders zeggen?" else "I still don't get it. Can you say it differently?"
        if (!app.prefs.speak) { app.toast(s); return if (go) listen(hands, false) else set(Talk.IDLE) }
        val h = hands; test(s); if (go && state != Talk.IDLE) { hands = h; expect = true }
    }
    private fun got(t: String) {
        if (t.isBlank()) { if (hands && silent++ < 1) return listen(true, true); silent = 0; misses = 0; if (!hands) problem = if (app.nl) "Ik heb niets gehoord." else "I didn't hear anything."; return set(Talk.IDLE) }
        silent = 0; misses = 0; heard = t; if (Regex("^(jarvis )?(stop|stil|annuleer|laat maar|cancel|never ?mind|dat was het)( maar)?[.!]?$", RegexOption.IGNORE_CASE).matches(t.trim())) { hands = false; return set(Talk.IDLE) }
        ask(t)
    }
    /** @param typed show the question as heard and stay silent */
    fun ask(t: String, typed: Boolean = false) {
        val aloud = app.prefs.speak && !typed; if (typed) { heard = t; hands = false }
        round++; english = !app.nl; val me = round; split.reset(); queued = 0; spoken = 0; finished = false; answer = ""; problem = ""; set(Talk.THINKING)
        if (own2) { answer = Mine.say(app, t); if (aloud) (split.push(answer) + split.end()).forEach(::say); finished = true; app.changed("voice"); return check() }
        onHeard?.invoke(t); val m = mirror
        app.io { app.brain.send(t, chat, emptyList(), true, object : Turn {
            fun ui(f: () -> Unit) = app.main.post { if (me == round) f() }
            override fun route(label: String, local: Boolean) { m?.route(label, local) }
            override fun delta(t: String) { m?.delta(t); ui { answer += t; if (aloud) split.push(t).forEach(::say); app.changed("voice") } }
            override fun reset() { m?.reset(); ui { answer = ""; split.reset(); tts?.stop(); own.stop(); queued = 0; spoken = 0 } }
            override fun step(title: String, state: Int) { m?.step(title, state) }
            override fun approval(d: JSONObject) { m?.approval(d); ui { if (aloud) say(if (app.nl) "Hiervoor heb ik je toestemming nodig: ${d.s("title")}." else "I need your permission for this: ${d.s("title")}.") } }
            override fun approvalDone(id: String) { m?.approvalDone(id) }
            override fun done(text: String, ok: Boolean, meta: JSONObject, chat: String) { m?.done(text, ok, meta, chat); ui { this@Voice.chat = chat; if (answer.isEmpty()) { answer = text; if (aloud) split.push(text).forEach(::say) }; if (aloud) split.end().forEach(::say); finished = true; check() } }
        }) }
    }
    private fun say(s: String) {
        val t = tts; if (t == null) { waiting.add(s); return prepare() }; if (!ttsKnown) { if (waiting.size < 50) waiting.add(s); return }
        val en = Tongue.english(s, english); english = en; val s = Tongue.spoken(s, en); if (s.none(Char::isLetterOrDigit)) return; loudEnough(); val loc = if (en) Locale.UK else Locale("nl", "NL")
        if (OwnVoice.available && (mine || !ttsOk || t.isLanguageAvailable(loc) < 0)) { queued++; focus(true); own.say(s, if (en) "en" else "nl", round); if (state != Talk.SPEAKING) set(Talk.SPEAKING); return }; if (!ttsOk) return
        queued++; focus(true); if (!phone(s, en)) { fresh(); if (OwnVoice.available) own.say(s, if (en) "en" else "nl", round) else { mute = true; spoken++ } }; if (state != Talk.SPEAKING) set(Talk.SPEAKING)
    }
    /** Says a sentence with the voice of the phone; false when that voice does not work. */
    private fun phone(s: String, en: Boolean): Boolean {
        val t = tts ?: return false; val loc = if (en) Locale.UK else Locale("nl", "NL")
        val v = app.prefs.voice.takeIf { it.isNotEmpty() }?.let { n -> t.voices?.firstOrNull { it.name == n && it.locale.language == loc.language } }; if (v != null) t.voice = v else if (t.setLanguage(loc) < 0) t.language = Locale.getDefault()
        t.setSpeechRate(app.prefs.speed); t.setPitch(app.prefs.pitch); return t.speak(s, TextToSpeech.QUEUE_ADD, Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, app.prefs.volume) }, "$round:${++said}") == TextToSpeech.SUCCESS
    }
    private fun check() {
        if (!finished || spoken < queued || waiting.isNotEmpty()) return; focus(false); if (mute) { mute = false; app.toast(if (app.nl) "Voorlezen lukte niet. Kies een andere stem bij Stem en spraak." else "Reading aloud didn't work. Choose another voice under Voice and speech.") }
        // A short pause, so JARVIS does not hear the end of its own sentence.
        val asks = expect || answer.trimEnd().endsWith("?"); expect = false; if ((hands || asks) && problem.isEmpty()) { val me = round; app.main.postDelayed({ if (me == round) listen(hands, !asks) }, 250) } else set(Talk.IDLE)
    }
    /** Reads a whole text aloud, sentence by sentence. */
    fun test(s: String) { hush(); hands = false; expect = false; answer = ""; problem = ""; english = !app.nl; round++; finished = true; queued = 0; spoken = 0; val sp = SentenceSplitter(); (sp.push(s) + sp.end()).forEach(::say); if (queued == 0 && waiting.isEmpty()) set(Talk.IDLE) }
    private fun hush() { round++; tts?.stop(); own.stop(); waiting.clear(); close() }
    /** Interrupts listening, thinking and speaking at once. */
    fun stop() { val busy = state == Talk.THINKING || (state == Talk.SPEAKING && !finished); hands = false; expect = false; hush(); if (busy) app.brain.stop(); problem = ""; set(Talk.IDLE) }
    private fun focus(on: Boolean) { if (on && focus == null) { focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).build()).setOnAudioFocusChangeListener({ c -> /* a phone call goes first */ if (c < 0 && state != Talk.IDLE && audio.mode in setOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL)) { hands = false; hush(); set(Talk.IDLE) } }, app.main).build(); audio.requestAudioFocus(focus!!) } else if (!on) { focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null } }
}

/** Records one sentence as WAV and stops by itself after a pause. */
class Recorder(private val nl: Boolean, private val onLevel: (Float) -> Unit, private val onPause: ((ByteArray, Int) -> Unit)? = null, /** The microphone is really on now. */ private val onOpen: (() -> Unit)? = null, /** A microphone that is already on, with what it heard just now. */ private val already: Pair<AudioRecord, List<ShortArray>>? = null) {
    val gate = SpeechGate()
    @Volatile var stop = false
    /** How much was said so far; a guess made in a pause only counts while this has not changed. */
    @Volatile var voiced = 0; private set
    /** How loud the voice was. */
    @Volatile var loud = 0.0; private set
    /** Set to the value of [voiced] when what was said is already a whole command: then there is no need to wait any longer. */
    @Volatile var enough = -1
    /** Opens the microphone once the wake word has let go of it. A failed start would otherwise look like silence. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun open(rate: Int): AudioRecord? {
        val until = System.currentTimeMillis() + 4000
        while (!stop) {
            if (!Wake.holds) { val r = try { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(16000, AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT))) } catch (e: IllegalArgumentException) { null }
                if (r != null) { try { if (r.state == AudioRecord.STATE_INITIALIZED) { r.startRecording(); if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) { onOpen?.invoke(); return r } } } catch (_: IllegalStateException) {}; r.release() } }
            if (System.currentTimeMillis() > until) return null; Thread.sleep(80)
        }
        return null
    }
    @android.annotation.SuppressLint("MissingPermission")
    fun run(): ByteArray? {
        val rate = 16000; val r = already?.first ?: open(rate) ?: if (stop) return null else throw ApiError(0, if (nl) "De microfoon is niet beschikbaar. Misschien gebruikt een andere app hem." else "The microphone is not available. Another app may be using it.")
        val all = ArrayList<ShortArray>(); already?.second?.forEach { s -> all.add(s); var e = 0.0; for (x in s) e += x.toDouble() * x; gate.push(sqrt(e / s.size)) }; val b = ShortArray(1600); var asked = 0; var shut = false; var none = false
        try { while (!stop) { val got = r.read(b, 0, b.size); if (got < 0 && all.isEmpty()) throw ApiError(0, if (nl) "De microfoon viel weg." else "The microphone was lost."); if (got <= 0) break; all.add(b.copyOf(got)); var e = 0.0; for (i in 0 until got) e += b[i].toDouble() * b[i]; val rms = sqrt(e / got); onLevel((rms / 4000).toFloat().coerceIn(0f, 1f)); when (gate.push(rms)) { SpeechGate.Step.END -> break; SpeechGate.Step.NOTHING -> { none = true; break }; else -> {} }; voiced = gate.voiced; loud = gate.loud; if (onPause != null && voiced >= 3 && gate.quiet == 4 && voiced != asked) { asked = voiced; onPause.invoke(wav(all, rate), voiced) }; if (enough == voiced && voiced > 0) break } } finally { shut = gate.voiced < 2 && silenced(r); try { r.stop() } catch (_: Exception) {}; r.release() }; if (shut) throw ApiError(0, if (nl) "Android houdt de microfoon dicht. Zet de microfoon aan in het snelmenu, of sluit de andere app die hem gebruikt." else "Android keeps the microphone closed. Turn on the microphone in quick settings, or close the other app that uses it.")
        return if (none || gate.voiced < 2) null else wav(all, rate)
    }
    private fun wav(all: List<ShortArray>, rate: Int): ByteArray {
        val size = all.sumOf { it.size } * 2; val o = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN); o.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(size); var peak = 0; for (s in all) for (x in s) peak = maxOf(peak, kotlin.math.abs(x.toInt())); val g = Gain.of(peak); for (s in all) for (x in s) o.putShort((x * g).toInt().coerceIn(-32768, 32767).toShort()); return o.array()
    }
}

/** Android gives this app silence instead of sound, because the microphone is switched off or another app goes first. */
internal fun silenced(r: AudioRecord): Boolean = android.os.Build.VERSION.SDK_INT >= 29 && try { r.activeRecordingConfiguration?.isClientSilenced == true } catch (_: Exception) { false }
