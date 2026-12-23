package nl.jarvis.app.logic

/** Prepares what was said before for a model. */
object Turns {
    class Said(val role: String, val text: String, val failed: Boolean = false)
    /** Only whole question-and-answer pairs: many local models refuse two questions in a row or a conversation that starts with an answer. */
    fun pairs(all: List<Said>, max: Int): List<Said> { val out = ArrayList<Said>(); var q: Said? = null; for (m in all) { if (m.role == "user") q = m else { val u = q; if (u != null && !m.failed && m.text.isNotBlank()) { out.add(u); out.add(m) }; q = null } }; return out.takeLast(max * 2) }
    private val GHOST = Regex("^\\W*(ondertitel(ing|s|d).{0,60}|.{0,20}amara\\.org.{0,20}|bedankt voor het kijken|thank(s| you) for watching|tv gelderland.{0,12}|\\[?(muziek|music|stilte|silence|blank_audio)]?)\\W*$", RegexOption.IGNORE_CASE)
    /** Speech recognition tends to write these when it only heard noise. */
    fun heard(t: String) = if (GHOST.matches(t.trim())) "" else t.trim()
}
