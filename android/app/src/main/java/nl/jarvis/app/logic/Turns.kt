package nl.jarvis.app.logic

/** Prepares what was said before for a model. */
object Turns {
    class Said(val role: String, val text: String, val failed: Boolean = false, val at: Long = 0)
    /** Only what belongs to this conversation: after a long silence a new subject starts, and what was misheard is left out. */
    fun recent(all: List<Said>, now: Long, gap: Long): List<Said> { var from = all.size; var next = now; while (from > 0 && next - all[from - 1].at <= gap) { from--; next = all[from].at }; return all.drop(from).map { if (Script.foreign(it.text)) Said(it.role, it.text, true, it.at) else it }.let { l -> l.filterIndexed { i, x -> !(x.role == "user" && x.failed) && !(x.role == "assistant" && l.getOrNull(i - 1)?.let { p -> p.role == "user" && p.failed } == true) } } }
    /** Only whole question-and-answer pairs: many local models refuse two questions in a row or a conversation that starts with an answer. */
    fun pairs(all: List<Said>, max: Int): List<Said> { val out = ArrayList<Said>(); var q: Said? = null; for (m in all) { if (m.role == "user") q = m else { val u = q; if (u != null && !m.failed && m.text.isNotBlank()) { out.add(u); out.add(m) }; q = null } }; return out.takeLast(max * 2) }
    private val GHOST = Regex("^\\W*(ondertitel(ing|s|d).{0,60}|.{0,20}amara\\.org.{0,20}|bedankt voor het kijken|thank(s| you) for watching|tv gelderland.{0,12}|\\[?(muziek|music|stilte|silence|blank_audio)]?)\\W*$", RegexOption.IGNORE_CASE)
    /** Speech recognition tends to write these when it only heard noise. */
    fun heard(t: String) = if (GHOST.matches(t.trim()) || FILL.matches(t.trim())) "" else t.trim()
    /** How recognisers write "Jarvis" when it is said by a Dutch voice. */
    private val NAME = Regex("^(?:jarvis|joues|jvis|jervis\\w*|yardis|(?:j|y|dj|dzj|ch)[aeoöu]+r?t?[vf]+[aieu]+(?:s|z|sch|sh|x|ce|st)|jarv\\w*|jarfis\\w*)$")
    private val PAIR = Regex("^(?:your fish|you're a fish|jouw vis|de ervist|(?:ja|jaar|je) vis|(?:j|y)[aou]+r?f+ is)$")
    private val HEY = setOf("hey", "hé", "he", "hee", "hi", "hoi", "ok", "oké", "hallo", "hello", "ey")
    /**
     * What was said to JARVIS after its name: empty when only the name was said, null when the name was not said at all.
     * @param hey the name only counts with "hey" before it
     */
    fun called(t: String, hey: Boolean = false): String? {
        val w = Regex("\\S+").findAll(t).toList(); fun word(i: Int) = w.getOrNull(i)?.value?.lowercase()?.filter { it.isLetter() } ?: ""
        for (i in 0 until minOf(w.size, 6)) { val n = if (NAME.matches(word(i))) 1 else if (PAIR.matches(word(i) + " " + word(i + 1))) 2 else continue; if (hey && (i == 0 || word(i - 1) !in HEY)) continue
            return heard(t.substring(w[i + n - 1].range.last + 1).trim(' ', ',', '.', '!', '?', '-', ';', ':').ifEmpty { "" }.let { r -> if (r.isEmpty()) "" else r + (Regex("[.?!]$").find(t.trim())?.value ?: "") }) }
        return null
    }
    private val FILL = Regex("^\\W*(?:(?:u+h*m*|e+h+m*|h+m+|m+h*m*|a+h+|o+h+|tja|yeah|uh-?huh|mm-?hmm)(?:\\W+|$))+$|^\\W*\\p{L}?\\W*$", RegexOption.IGNORE_CASE)
    /**
     * Was this meant for JARVIS? Right after a tap it is. When JARVIS keeps listening by itself, voices much further away than the user's, such as a television, are left alone.
     * @param loud how loud this was, [usual] how loud the user normally is; 0 when unknown
     */
    fun mine(t: String, loud: Double, usual: Double, again: Boolean): Boolean = t.isNotBlank() && (!again || loud <= 0 || usual <= 0 || loud >= usual * 0.45 || Regex("\\bjarvis\\b", RegexOption.IGNORE_CASE).containsMatchIn(t))
}
