package nl.jarvis.app.logic

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** JARVIS hears and speaks Dutch and English. Other alphabets only appear when something was misheard. */
object Script {
    private const val EXTRA = "éèëêïíîìöóòôüúûùáàâäçñßÉÈËÊÏÍÖÓÜÚÁÀÄÇ€’‘“”–—…°£²½▁"
    private val ASKED = Regex("vertaal|vertaling|translat|russisch|russian|oekra[iï]e?ns|ukrain|grieks|greek|arabisch|arabic|chinees|chinese|japans|japanese|koreaans|korean|hebreeuws|hebrew|cyrillisch|alfabet|alphabet|hoe zeg je", RegexOption.IGNORE_CASE)
    private fun latin(c: Int) = Character.UnicodeScript.of(c).let { it == Character.UnicodeScript.LATIN || it == Character.UnicodeScript.COMMON || it == Character.UnicodeScript.INHERITED || it == Character.UnicodeScript.UNKNOWN }
    /** Is there a letter of another alphabet in this text? */
    fun foreign(t: String) = t.codePoints().anyMatch { Character.isLetter(it) && !latin(it) }
    /** An answer may only be in another alphabet when the question was about that. */
    fun allowed(question: String) = foreign(question) || ASKED.containsMatchIn(question)

    /** Can this piece of a word occur in Dutch or English? */
    fun token(t: String) = t.all { it.code < 128 || it in EXTRA }
    /**
     * The better recognition knows 25 languages and cannot be told which one is spoken, so Dutch sometimes came out in Russian.
     * This makes it impossible to choose a piece of a word that does not occur in Dutch or English.
     * @param at where the table with one number per piece starts in the file @return the number of pieces that were closed
     */
    fun close(model: ByteArray, at: Int, tokens: String): Int {
        val b = ByteBuffer.wrap(model).order(ByteOrder.LITTLE_ENDIAN); var n = 0
        for (l in tokens.lineSequence()) { val i = l.lastIndexOf(' '); if (i < 0) continue; val id = l.substring(i + 1).toIntOrNull() ?: continue; if (!token(l.substring(0, i))) { b.putFloat(at + 4 * id, -1000f); n++ } }
        return n
    }
}
