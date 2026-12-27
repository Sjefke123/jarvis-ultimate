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
    /** The source uses two names for model files; image parts are smaller and skipped by taking the largest. */
    fun isModel(type: String, size: Long) = size > 5_000_000 && !type.contains("mmproj") && (type.contains("gguf") || type.contains("model.weight"))

    val catalog = listOf(
        PhoneModel("qwen3.5-0.8b", "Qwen3.5 0.8B", 533, 0.8, 36, "Heel snel, maar maakt veel fouten in het Nederlands", "Very fast, but makes many mistakes in Dutch", hub = "ai/qwen3.5:0.8b-q4_K_M"),
        PhoneModel("lfm2.5-1.2b", "LFM2.5 1.2B", 731, 1.2, 37, "Zeer snel, sterker in Engels dan Nederlands", "Very fast, stronger in English than Dutch", hf = "LiquidAI/LFM2.5-1.2B-Instruct-GGUF"),
        PhoneModel("qwen3.5-2b", "Qwen3.5 2B", 1281, 2.0, 50, "Beste keuze voor de meeste telefoons", "Best choice for most phones", hub = "ai/qwen3.5:2b-q4_K_M", code = true),
        PhoneModel("gemma4-e2b", "Gemma 4 E2B", 3107, 2.3, 64, "Beste Nederlands en verzint het minst, vanaf 6 GB werkgeheugen", "Best Dutch and makes up the least, from 6 GB of memory", hub = "ai/gemma4:e2b-q4_K_M"),
        PhoneModel("qwen3.5-4b", "Qwen3.5 4B", 2741, 4.0, 58, "Slimst op een telefoon, voor 8 GB of meer", "Smartest on a phone, for 8 GB or more", hub = "ai/qwen3.5:4b-q4_K_M", code = true),
        PhoneModel("qwen3-0.6b", "Qwen3 0.6B", 397, 0.6, 33, "Allersnelst en kleinst, voor simpele vragen", "Fastest and smallest, for simple questions", hub = "ai/qwen3:0.6b-q4_K_M"),
        PhoneModel("gemma3-1b", "Gemma 3 1B", 806, 1.0, 43, "Snel, maar verzint vaker iets", "Fast, but makes things up more often", hub = "ai/gemma3:1b-q4_K_M"),
        PhoneModel("qwen3-1.7b", "Qwen3 1.7B", 1107, 1.7, 46, "Klein model dat goed met opdrachten omgaat", "Small model that handles commands well", hub = "ai/qwen3:1.7b-q4_K_M", code = true),
        PhoneModel("smollm3-3b", "SmolLM3 3B", 1915, 3.0, 42, "Open model, sterk in Engels en andere Europese talen", "Open model, strong in English and other European languages", hub = "ai/smollm3:Q4_K_M"),
        PhoneModel("granite-4-h-micro", "Granite 4.0 H Micro 3B", 1943, 3.0, 41, "Zuinig met geheugen bij lange teksten", "Light on memory with long texts", hub = "ai/granite-4.0-h-micro:3B-Q4_K_M", code = true),
        PhoneModel("llama3.2-3b", "Llama 3.2 3B", 2019, 3.0, 43, "Bekend en stabiel model van Meta", "Well-known, stable model by Meta", hub = "ai/llama3.2:3B-Q4_K_M"),
        PhoneModel("ministral3-3b", "Ministral 3 3B", 2147, 3.0, 53, "Europees model van Mistral, vlot in Nederlands", "European model by Mistral, fluent in Dutch", hub = "ai/ministral3:3B-Q4_K_M"),
        PhoneModel("gemma3-4b", "Gemma 3 4B", 2490, 4.0, 54, "Goed Nederlands en prettig in gesprekken", "Good Dutch, pleasant in conversations", hub = "ai/gemma3:4b-q4_K_M"),
        PhoneModel("granite-4-h-tiny", "Granite 4.0 H Tiny 7B (1B actief)", 4231, 1.2, 44, "Snel door slim ontwerp, maar zwak in Nederlands", "Fast through clever design, for 8 GB or more", hub = "ai/granite-4.0-h-tiny:7B-Q4_K_M", code = true),
        PhoneModel("lfm2.5-8b-a1b", "LFM2.5 8B (1B actief)", 5156, 1.5, 45, "Veel kennis en toch snel, voor telefoons met 12 GB", "Lots of knowledge yet fast, for phones with 12 GB", hub = "ai/lfm2.5:8b-a1b-q4_K_M"),
        PhoneModel("fietje-2b", "Fietje 2 (Nederlands)", 1654, 2.7, 45, "Gemaakt voor Nederlands, klein genoeg voor de meeste telefoons", "Made for Dutch, small enough for most phones", hf = "BramVanroy/fietje-2-chat-gguf"),
        PhoneModel("geitje-7b", "GEITje 7B (Nederlands)", 4166, 7.3, 51, "Groot Nederlands model, voor 12 GB of meer. Niet voor verkoop gebruiken", "Large Dutch model, for 12 GB or more. Non-commercial", hf = "BramVanroy/GEITje-7B-ultra-GGUF"),
        PhoneModel("gemma3-270m", "Gemma 3 270M", 241, 0.27, 20, "Piepklein, alleen om te proberen", "Tiny, just to try", hf = "unsloth/gemma-3-270m-it-GGUF"),
        PhoneModel("llama3.2-1b", "Llama 3.2 1B", 770, 1.2, 40, "Klein model van Meta", "Small model by Meta", hf = "unsloth/Llama-3.2-1B-Instruct-GGUF"),
        PhoneModel("phi4-mini", "Phi-4 Mini 3.8B", 2376, 3.8, 48, "Sterk in rekenen en programmeren, zwakker in Nederlands", "Strong at maths and code, weaker in Dutch", hf = "unsloth/Phi-4-mini-instruct-GGUF", code = true),
        PhoneModel("qwen3.5-9b", "Qwen3.5 9B", 5417, 9.0, 66, "Alleen voor de sterkste telefoons, 12 GB of meer", "Only for the strongest phones, 12 GB or more", hf = "unsloth/Qwen3.5-9B-GGUF", code = true),
    )

    /** How freely a model may choose its words, as its maker advises. The rest keeps the careful settings of JARVIS. */
    fun sampling(id: String): Map<String, Any> = when { id.startsWith("lfm2") -> mapOf("temperature" to 0.1, "top_k" to 50); id.startsWith("ministral") -> mapOf("temperature" to 0.1); id.startsWith("gemma") -> mapOf("top_k" to 64, "top_p" to 0.95); else -> emptyMap() }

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
