package nl.jarvis.app.logic

/** Decides per 100 ms of sound whether someone is still talking. Follows the noise in the room, so a fan does not keep the recording open. */
class SpeechGate {
    enum class Step { GO, END, NOTHING }
    var voiced = 0; private set; private var quiet = 0; private var n = 0; private var floor = 300.0; private var low = Double.MAX_VALUE
    fun push(rms: Double): Step {
        n++; if (n <= 3) { low = minOf(low, rms); if (n == 3) floor = low.coerceIn(40.0, 1500.0) }
        if (rms > floor * 2.2 + 150) { voiced++; quiet = 0 } else quiet++
        if (n > 3) floor = if (rms < floor) floor * 0.7 + rms * 0.3 else floor * 1.015
        return if (voiced >= 3 && quiet >= 9 || n >= 300) Step.END else if (voiced < 3 && n > 70) Step.NOTHING else Step.GO
    }
}

/** Which language a sentence is in; a sentence that could be both keeps the language of the one before it. */
object Tongue {
    private val EN = Regex("\\b(the|and|you|your|are|of|to|it|for|with|have|has|was|will|can|this|that|not|there|here|what|now|turned|set|done)\\b"); private val NL = Regex("\\b(de|het|een|en|je|jouw|van|dat|dit|ik|niet|voor|met|zijn|wordt|heb|heeft|kan|er|hier|nu|staat|aan|uit|op|om|naar|klaar)\\b")
    fun english(s: String, before: Boolean): Boolean { val t = s.lowercase(); val e = EN.findAll(t).count(); val n = NL.findAll(t).count(); return if (e == n) before else e > n }
    /** The recogniser guesses the language of short sentences. Anything but Dutch or English is heard again: a neighbour of Dutch as Dutch, the rest in the language of the app. */
    fun again(heard: String, app: String): String? = when (heard.trim('<', '|', '>')) { "nl", "en", "" -> null; "af", "de", "fy", "lb", "da", "no", "nn", "sv" -> "nl"; else -> app }
    /** Signs a voice can't read: emoji are left out, degrees are said in words. */
    fun spoken(s: String, en: Boolean) = s.replace(Regex("(?<=\\d) ?° ?C?\\b|(?<=\\d) ?°"), if (en) " degrees" else " graden").replace(Regex("[\\p{So}\\p{Cs}\\x{1F000}-\\x{1FAFF}\\x{2190}-\\x{21FF}\\x{FE0F}\\x{200D}]"), " ").replace(Regex("\\s+"), " ").trim()
}

/** A percentage as one of the few volume steps Android has. Anything above zero stays audible. */
object Loud { fun step(max: Int, percent: Int) = if (percent <= 0) 0 else Math.round(max * percent.coerceAtMost(100) / 100f).coerceIn(1, max) }
