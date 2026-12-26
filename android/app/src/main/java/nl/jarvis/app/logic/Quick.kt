package nl.jarvis.app.logic

/** Small talk and sums the phone answers itself, at once: no internet, no model, no battery to speak of. */
object Quick {
    private val TALK = listOf(
        "(?:(?:hey|hé|hee|hi|ok|oké) )?jarvis" to "Ja? Zeg het maar.",
        "(?:hi|hoi|hey|hé|hee|hallo|yo)(?: daar)?" to "Hoi! Wat kan ik voor je doen?",
        "(?:hello|good day)(?: there)?" to "Hello! What can I do for you?",
        "goede ?morgen|goeiemorgen" to "Goedemorgen! Waarmee kan ik helpen?",
        "goede ?middag|goeiemiddag" to "Goedemiddag! Waarmee kan ik helpen?",
        "goede ?avond|goeienavond|goeieavond" to "Goedenavond! Waarmee kan ik helpen?",
        "good morning" to "Good morning! How can I help?",
        "good (?:afternoon|evening)" to "Good day! How can I help?",
        "goede ?nacht|welterusten|slaap lekker" to "Welterusten!",
        "(?:hoi,? |hey,? )?(?:hoe gaat het(?: met (?:je|jou))?|alles goed|hoe is het(?: ermee)?)" to "Prima, dank je. En met jou?",
        "how are you(?: doing)?" to "Very well, thank you. And you?",
        "(?:dank(?:je|jewel| je| je wel| u| u wel)?|bedankt|merci)" to "Graag gedaan.",
        "thanks?(?: you)?" to "You're welcome.",
        "doei|dag|tot ziens|tot straks|later" to "Tot ziens!",
        "bye|goodbye|see you" to "Goodbye!",
        "(?:wie|wat) ben (?:je|jij)" to "Ik ben JARVIS, je assistent op deze telefoon.",
        "who are you" to "I am JARVIS, your assistant on this phone.",
        "wat (?:kan|kun) (?:je|jij)(?: allemaal)?" to "Timers, wekkers, lampen, containers, apps openen en vragen beantwoorden. Zeg maar wat je nodig hebt.",
    ).map { (q, a) -> Regex("^(?:$q)$") to a }

    private val SUM = Regex("^(?:hoeveel is|wat is|what is|what's)? ?(-?\\d{1,9}(?:[.,]\\d{1,4})?) ?(\\+|-|x|\\*|/|:|plus|min|keer|maal|gedeeld door|times|minus|divided by) ?(-?\\d{1,9}(?:[.,]\\d{1,4})?)$")

    /** @param t a sentence that is already in small letters without name, please and punctuation at the end */
    fun answer(t: String): String? {
        TALK.firstOrNull { it.first.matches(t) }?.let { return it.second }
        val m = SUM.find(t) ?: return null; val (x, op, y) = m.destructured
        val a = x.replace(',', '.').toBigDecimal(); val b = y.replace(',', '.').toBigDecimal()
        val english = op in setOf("times", "minus", "divided by") || t.startsWith("what")
        val r = when (op) { "+", "plus" -> a + b; "-", "min", "minus" -> a - b; "x", "*", "keer", "maal", "times" -> a * b
            else -> if (b.signum() == 0) return if (english) "You can't divide by zero." else "Delen door nul kan niet." else a.divide(b, 6, java.math.RoundingMode.HALF_UP) }
        val out = r.stripTrailingZeros().toPlainString()
        return if (english) "That is $out." else "Dat is ${out.replace('.', ',')}."
    }
}
