package nl.jarvis.app.logic

/** Notices when a model talks nonsense: loose words that form no sentence, or the same thing over and over. That means the engine or the model is broken, not that the answer is wrong. */
object Sane {
    private val COMMON = ("de het een en van in is dat die op te aan met voor er niet je jij u ik we wij ze zij hij hem haar zijn was als ook of maar om dan bij naar uit door over nog wel geen kan kun kunt heb hebt heeft had hoe wat waar wie welke dit deze zo meer heel goed mijn jouw uw hun ons onze tot tussen hallo hoi dag graag gedaan dank bedankt ja nee weet zeg " +
        "wordt worden werd zal moet mag gaat maak doe the a an and to of in is it that for on you i with as at be this are was have has not or from by your my can will do what how who which we they he she but so if there their his her more hello hi yes no thanks good i'm it's don't ist und der das les est une").split(' ').toHashSet()
    private val CODE = Regex("```[\\s\\S]*?(?:```|$)|`[^`]*`|https?://\\S+|\\S+@\\S+"); private val WORD = Regex("[\\p{L}][\\p{L}'’]*")
    /** A capital in the middle of a word, as in "naMke" or "aboutSets"; names such as McDonald and YouTube are few. */
    private val MIXED = Regex("^\\p{Ll}+\\p{Lu}|^\\p{Lu}\\p{Ll}+\\p{Lu}\\p{Ll}")

    /** @param whole the answer is finished; an unfinished one is only judged when there is enough of it */
    fun garbage(answer: String, whole: Boolean = true): Boolean {
        if (answer.contains('\uFFFD') && answer.count { it == '\uFFFD' } > 2) return true
        val t = CODE.replace(answer, " "); if (loops(t)) return true
        val w = WORD.findAll(t).toList(); val n = w.size; if (n < 3 || !whole && n < 12) return false
        val common = w.count { it.value.lowercase() in COMMON }
        // A list of names or things has few small words, but it has commas, colons, digits or lines instead.
        val order = t.count { it in ",:;•|" || it == '\n' || it.isDigit() }
        val mixed = w.count { MIXED.containsMatchIn(it.value) }
        val caps = (1 until n).count { i -> w[i].value[0].isUpperCase() && w[i - 1].value[0].isLowerCase() && t.substring(w[i - 1].range.last + 1, w[i].range.first).isBlank() }
        if (n < 8) return common == 0 && order == 0 && w[0].value[0].isLowerCase() && caps + mixed > 0 && !t.trimEnd().endsWith('.')
        if (common * 100 < n * 4) return order * 8 < n
        return common * 100 < n * 14 && order * 8 < n && (caps + mixed) * 5 >= n
    }
    /** One word or a short group of words, repeated many times at the end. */
    private fun loops(t: String): Boolean {
        val w = t.lowercase().split(Regex("\\s+")).filter { x -> x.any { it.isLetterOrDigit() } }
        for (k in 1..6) { val times = if (k == 1) 8 else 6; if (w.size < k * times) continue; val end = w.takeLast(k * times); if (k == 1 && end[0].all { it.isDigit() }) continue; if (end.indices.all { end[it] == end[it % k] }) return true }
        return false
    }

    /** A question with an answer that every working model gives; used to test a graphics chip before anyone sees its answers. */
    const val ASK = "De kat van Anna heet Minoes. De hond van Peter heet Bobbie. Anna woont in Utrecht en Peter woont in Groningen. Hoe heet de kat van Anna? Antwoord in één korte zin."
    fun passed(answer: String) = answer.contains("Minoes", true) && !garbage(answer)
}
