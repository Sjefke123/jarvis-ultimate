package nl.jarvis.app.logic

import kotlin.math.max

/** A model that runs on the phone itself. Files are looked up at the source when a download starts. */
data class PhoneModel(val id: String, val name: String, val mb: Int, val active: Double, val quality: Int, val nl: String, val en: String, val hub: String? = null, val hf: String? = null, val code: Boolean = false, val custom: Boolean = false)

data class Ranked(val model: PhoneModel, val fits: Boolean, val tps: Double, val measured: Boolean, val recommended: Boolean)

enum class Prefer(val key: String, val nl: String, val en: String) {
    AUTO("auto", "Automatisch", "Automatic"), FAST("snel", "Snelste", "Fastest"), SMART("slim", "Slimste", "Smartest"), LOCAL("lokaal", "Op dit toestel", "On this phone"), ONLINE("online", "Online", "Online");
    companion object { fun of(k: String?) = entries.firstOrNull { it.key == k } ?: AUTO }
}

object Models {
    val catalog = listOf(
        PhoneModel("qwen3.5-0.8b", "Qwen3.5 0.8B", 533, 0.8, 40, "Heel snel, voor korte vragen en opdrachten", "Very fast, for short questions and commands", hub = "ai/qwen3.5:0.8b-q4_K_M"),
        PhoneModel("lfm2.5-1.2b", "LFM2.5 1.2B", 731, 1.2, 42, "Zeer snel, sterker in Engels dan Nederlands", "Very fast, stronger in English than Dutch", hf = "LiquidAI/LFM2.5-1.2B-Instruct-GGUF"),
        PhoneModel("qwen3.5-2b", "Qwen3.5 2B", 1281, 2.0, 50, "Beste keuze voor de meeste telefoons", "Best choice for most phones", hub = "ai/qwen3.5:2b-q4_K_M", code = true),
        PhoneModel("gemma4-e2b", "Gemma 4 E2B", 3107, 2.3, 57, "Goed Nederlands, voor 8 GB werkgeheugen", "Good Dutch, for 8 GB of memory", hub = "ai/gemma4:e2b-q4_K_M"),
        PhoneModel("qwen3.5-4b", "Qwen3.5 4B", 2741, 4.0, 58, "Slimst op een telefoon, voor 8 GB of meer", "Smartest on a phone, for 8 GB or more", hub = "ai/qwen3.5:4b-q4_K_M", code = true),
    )

    /** Rough estimate until a benchmark has been done: memory bandwidth limits speed. */
    fun estimate(m: PhoneModel, cores: Int, ramMb: Int): Double {
        val gbs = when { ramMb >= 11000 && cores >= 8 -> 34.0; ramMb >= 7000 && cores >= 8 -> 24.0; ramMb >= 5000 -> 15.0; else -> 9.0 }
        return max(0.5, gbs / (m.active * 0.62 + 0.15) * 0.55)
    }

    /** Fastest first; models that do not fit go to the bottom. */
    fun rank(models: List<PhoneModel>, bench: Map<String, Double>, cores: Int, ramMb: Int, maxModelMb: Int): List<Ranked> {
        val rows = models.map { m -> val b = bench[m.id]; Ranked(m, m.mb <= maxModelMb, b ?: estimate(m, cores, ramMb), b != null, false) }
        val best = rows.filter { it.fits && it.tps >= 7 }.maxByOrNull { it.model.quality } ?: rows.filter { it.fits }.maxByOrNull { it.tps }
        return rows.map { it.copy(recommended = it.model.id == best?.model?.id) }.sortedWith(compareByDescending<Ranked> { it.fits }.thenByDescending { it.tps })
    }

    /** Chooses an installed model for a job, or null if nothing fits the current power state. */
    fun pick(installed: List<PhoneModel>, bench: Map<String, Double>, cores: Int, ramMb: Int, limits: Limits, power: Power, prefer: Prefer, code: Boolean, fixed: String = ""): PhoneModel? {
        if (power == Power.OFF) return null
        val ok = rank(installed, bench, cores, ramMb, limits.maxModelMb).filter { it.fits }
        if (ok.isEmpty()) return null
        ok.firstOrNull { it.model.id == fixed }?.let { return it.model }
        if (prefer == Prefer.SMART) return ok.maxByOrNull { it.model.quality }!!.model
        if (prefer == Prefer.FAST || power == Power.SAVER) return ok.first().model
        // Automatic: the best model that still answers at a pleasant speed.
        val floor = if (power == Power.FULL) 7.0 else 11.0
        return (ok.filter { it.tps >= floor }.maxByOrNull { it.model.quality + if (code && it.model.code) 6 else 0 } ?: ok.first()).model
    }
}

/** Bots that also work without the computer. */
enum class PhoneBot(val id: String, val nl: String, val en: String, val prompt: String) {
    MAIN("main", "JARVIS", "JARVIS", "Help met alledaagse vragen en opdrachten."),
    CODING("coding", "Programmeren", "Coding", "Je bent een ervaren programmeur. Geef volledige, werkende code."),
    RESEARCH("research", "Uitzoeken", "Research", "Werk grondig en stap voor stap. Zeg eerlijk wat je niet zeker weet."),
    LEARNING("learning", "Leren en geheugen", "Learning and memory", "Haal blijvende voorkeuren en feiten uit gesprekken.");
    companion object {
        private val code = Regex("```|\\b(code|script|programmeer|functie|function|python|kotlin|javascript|java|sql|regex|html|css|bug|compile|class)\\b", RegexOption.IGNORE_CASE)
        private val research = Regex("\\b(onderzoek|vergelijk|zoek uit|analyseer|voor- en nadelen|leg uitgebreid|research|compare|analy[sz]e|in depth)\\b", RegexOption.IGNORE_CASE)
        fun pick(text: String): PhoneBot = when { code.containsMatchIn(text) -> CODING; research.containsMatchIn(text) -> RESEARCH; else -> MAIN }
    }
}
