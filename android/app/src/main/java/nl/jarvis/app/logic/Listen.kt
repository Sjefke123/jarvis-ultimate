package nl.jarvis.app.logic

/** Decides per 100 ms of sound whether someone is still talking. Follows the noise in the room, so a fan does not keep the recording open. */
class SpeechGate {
    enum class Step { GO, END, NOTHING }
    /** Only the name was said so far: wait longer for the question. */ var patient = false; var voiced = 0; private set; var quiet = 0; private set; private var n = 0; private var sum = 0.0; val loud get() = if (voiced == 0) 0.0 else sum / voiced; private var floor = 300.0; private var low = Double.MAX_VALUE
    fun push(rms: Double): Step {
        n++; if (n <= 3) { low = minOf(low, rms); if (n == 3) floor = low.coerceIn(40.0, 1500.0) }
        if (rms > floor * 1.7 + 90) { voiced++; sum += rms; quiet = 0 } else quiet++
        if (n > 3) floor = if (rms < floor) floor * 0.7 + rms * 0.3 else floor * 1.015
        return if (voiced >= 3 && quiet >= (if (patient) 55 else 8) || n >= 300) Step.END else if (voiced < 3 && n > 70) Step.NOTHING else Step.GO
    }
}

/** Makes a soft or distant voice louder before it is recognised. The loudest sound ends up near full, but noise is never blown up more than eight times. */
object Gain {
    fun of(peak: Int): Float = if (peak <= 0) 1f else (29000f / peak).coerceIn(1f, 8f)
}
/** Says per 100 ms whether listening for the name is worth the work. In a silent room nothing is computed, which saves most of the battery. */
/** When the microphone may listen for the name. Quiet hours in a pocket cost the most battery and bring nothing. */
object WakeRule {
    const val AFTER = 10 * 60_000L
    fun listen(mode: String, screenOn: Boolean, offFor: Long, b: BatteryState): Boolean = when { b.charging -> true; b.level <= 5 -> false; mode == "always" -> true; /* the screen uses far more than listening does */ b.powerSave || b.level <= 15 -> screenOn; mode == "screen" -> screenOn; else -> screenOn || offFor < AFTER }
}
class Hush { private var floor = 200.0; private var awake = 15; private var n = 0
    fun push(rms: Double): Boolean {
        if (rms > floor * 1.4 + 45) awake = 15 else if (awake > 0) awake--
        n++; floor = if (rms < floor) floor * 0.6 + rms * 0.4 else minOf(floor * 1.01 + 0.2, 4000.0); return awake > 0 }
}

/** Which language a sentence is in; a sentence that could be both keeps the language of the one before it. */
object Tongue {
    private val EN = Regex("\\b(the|and|you|your|are|of|to|it|for|with|have|has|was|will|can|this|that|not|there|here|what|now|turned|set|done)\\b"); private val NL = Regex("\\b(de|het|een|en|je|jouw|van|dat|dit|ik|niet|voor|met|zijn|wordt|heb|heeft|kan|er|hier|nu|staat|aan|uit|op|om|naar|klaar)\\b")
    fun english(s: String, before: Boolean): Boolean { val t = s.lowercase(); val e = EN.findAll(t).count(); val n = NL.findAll(t).count(); return if (e == n) before else e > n }
    private val DUTCH = Regex("\\b(wat|hoe|wie|waar|waarom|wanneer|doe|zet|maak|mijn|jij|hij|ook|geen|graag|laat|gaat|moet|moeten|wil|vertel|open|zoek|weer|fout|alles|niks|goed)\\b"); private val ENGLISH = Regex("\\b(how|who|why|when|where|please|my|me|do|does|don't|open|tell|show|make|set|turn|find|i)\\b")
    /** Words that no English sentence has; one of them is enough, as in "hoeveel mensen op aarde". */
    private val SURELY = Regex("\\b(hoeveel|waarom|wanneer|welke|mensen|aarde|vertel|waar|hoe|wie|wat|jij|mijn|niet|geen|graag|ook|heet|weet|kun|kunt)\\b")
    /** The language of a typed or spoken sentence when it is beyond doubt, otherwise null. */
    fun sure(s: String): String? { val t = s.lowercase(); val n = NL.findAll(t).count() + DUTCH.findAll(t).count(); val e = EN.findAll(t).count() + ENGLISH.findAll(t).count(); return if (n >= e + 2 || e == 0 && SURELY.containsMatchIn(t)) "nl" else if (e >= n + 3) "en" else null }
    /** The recogniser guesses the language of short sentences. Anything but Dutch or English is heard again: a neighbour of Dutch as Dutch, the rest in the language of the app. */
    fun again(heard: String, app: String): String? = when (heard.trim('<', '|', '>')) { "nl", "en", "" -> null; "af", "de", "fy", "lb", "da", "no", "nn", "sv" -> "nl"; else -> app }
    /** Signs a voice can't read: emoji are left out, degrees are said in words. */
    fun spoken(s: String, en: Boolean) = s.replace(Regex("(?<=\\d) ?° ?C?\\b|(?<=\\d) ?°"), if (en) " degrees" else " graden").replace(Regex("[\\p{So}\\p{Cs}\\x{1F000}-\\x{1FAFF}\\x{2190}-\\x{21FF}\\x{FE0F}\\x{200D}]"), " ").replace(Regex("\\s+"), " ").trim()
}

/** A percentage as one of the few volume steps Android has. Anything above zero stays audible. */
object Loud { fun step(max: Int, percent: Int) = if (percent <= 0) 0 else Math.round(max * percent.coerceAtMost(100) / 100f).coerceIn(1, max) }
