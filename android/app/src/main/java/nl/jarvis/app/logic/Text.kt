package nl.jarvis.app.logic

/** Splits a growing answer into sentences, so speech can start before the answer is complete. */
class SentenceSplitter {
    private val buf = StringBuilder(); private var fence = false
    fun push(t: String): List<String> { buf.append(t); return drain(false) }
    fun end(): List<String> = drain(true)
    fun reset() { buf.setLength(0); fence = false }
    private fun drain(all: Boolean): List<String> {
        val out = mutableListOf<String>()
        while (true) {
            var cut = -1; var i = 0
            while (i < buf.length) {
                val c = buf[i]
                if (c == '\n') { cut = i + 1; break }
                if (c in ".!?" && i + 1 < buf.length && buf[i + 1].isWhitespace() && i >= 12 && !abbreviation(i)) { cut = i + 1; break }
                i++
            }
            if (cut < 0) { if (!all || buf.isEmpty()) break; cut = buf.length }
            val raw = buf.substring(0, cut); buf.delete(0, cut)
            if (raw.trimStart().startsWith("```")) { fence = !fence; continue }
            if (fence) continue
            speakable(raw).takeIf { it.any(Char::isLetterOrDigit) }?.let(out::add)
        }
        return out
    }
    private fun abbreviation(i: Int): Boolean {
        val w = buf.substring(0, i).takeLastWhile { !it.isWhitespace() }.lowercase()
        return w.length <= 1 || w in setOf("bijv", "bv", "dhr", "mevr", "dr", "nr", "ca", "enz", "o.a", "d.w.z", "i.v.m", "mr", "mrs", "e.g", "i.e") || w.all { it.isDigit() }
    }
    companion object {
        fun speakable(t: String): String = t.replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1").replace(Regex("https?://\\S+"), "").replace(Regex("^\\s*(#{1,6}|>|[-*+]|\\d+\\.)\\s+"), "").replace(Regex("[*_`~|]+"), "").replace(Regex("\\s+"), " ").trim()
    }
}

/** Removes the hidden reasoning some models put between think tags, also while streaming. */
class ThinkFilter {
    private var hidden = false; private var hold = ""
    fun push(t: String): String {
        var s = hold + t; hold = ""; val out = StringBuilder()
        while (s.isNotEmpty()) {
            val tag = if (hidden) "</think>" else "<think>"; val i = s.indexOf(tag)
            if (i >= 0) { if (!hidden) out.append(s, 0, i); hidden = !hidden; s = s.substring(i + tag.length); continue }
            val keep = (minOf(tag.length - 1, s.length) downTo 1).firstOrNull { tag.startsWith(s.substring(s.length - it)) } ?: 0
            if (!hidden) out.append(s, 0, s.length - keep); hold = s.substring(s.length - keep); break
        }
        return out.toString()
    }
    fun end(): String { val r = if (hidden) "" else hold; hold = ""; return r }
}

/** Simple commands the phone understands without any AI. */
sealed class PhoneCommand {
    data class Tool(val name: String, val args: Map<String, Any>) : PhoneCommand()
    data class Say(val text: String) : PhoneCommand()
}
object Commands {
    private val num = mapOf("een" to 1, "één" to 1, "twee" to 2, "drie" to 3, "vier" to 4, "vijf" to 5, "zes" to 6, "zeven" to 7, "acht" to 8, "negen" to 9, "tien" to 10, "vijftien" to 15, "twintig" to 20, "dertig" to 30, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30)
    fun strip(t: String) = t.trim().lowercase().replace(Regex("^(hey|hé|hee|hi|oké|ok)?[ ,]*jarvis[ ,!]*"), "").replace(Regex("^(kun|kan|wil|zou) (je|jij|u) "), "").replace(Regex("[ ,]*(alsjeblieft|graag|please|aub)\\b"), "").trim(' ', '.', '!', '?')
    fun match(text: String): PhoneCommand? {
        val t = strip(text); if (t.length > 90) return null
        if (Regex("\\b(zaklamp|flashlight|torch)\\b").containsMatchIn(t)) { if (Regex("\\b(uit|off)\\b").containsMatchIn(t)) return PhoneCommand.Tool("phone_flashlight", mapOf("on" to false)); if (Regex("\\b(aan|on|zaklamp)\\b").containsMatchIn(t)) return PhoneCommand.Tool("phone_flashlight", mapOf("on" to true)) }
        if (Regex("^(hoe ?veel|wat is|hoe vol is|how much|what is|what's)?.*\\b(batterij|accu|battery)\\b.*").matches(t) && t.split(' ').size <= 9 && !Regex("tip|bespa|langer|save").containsMatchIn(t)) return PhoneCommand.Tool("phone_battery", emptyMap())
        Regex("\\b(?:timer|kookwekker)\\b.*?(\\d+|[a-zé]+) (seconden?|minuten|minuut|min|uur|uren|seconds?|minutes?|hours?)\\b").find(t)?.let { seconds(it)?.let { s -> return PhoneCommand.Tool("phone_timer", mapOf("seconds" to s)) } }
        Regex("\\b(?:wekker|alarm)\\b.*?\\b(\\d{1,2})(?:[:.](\\d{2}))?(?: uur)?\\b").find(t)?.let { m -> val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].ifEmpty { "0" }.toInt(); if (h < 24 && mi < 60) return PhoneCommand.Tool("phone_alarm", mapOf("hour" to h, "minute" to mi)) }
        Regex("^(?:open|start) (?:de |het )?(?:app )?([\\p{L}\\d .&+-]{2,30}?)(?: app)?(?: op (?:mijn |de )?telefoon| on my phone)?$").find(t)?.let { m -> val n = m.groupValues[1]; if (!Regex("\\b(pc|computer|laptop|map|bestand|website|project)\\b").containsMatchIn(t)) return PhoneCommand.Tool("phone_open_app", mapOf("name" to n)) }
        return null
    }
    private fun seconds(m: MatchResult): Int? { val n = m.groupValues[1].toIntOrNull() ?: num[m.groupValues[1]] ?: return null; val u = m.groupValues[2]; val f = if (u.startsWith("s")) 1 else if (u.startsWith("m")) 60 else 3600; return (n * f).takeIf { it in 1..86400 } }
}
