package nl.jarvis.app.logic

/** How short JARVIS answers. "Caveman": no filler words. "Ponytail": the simplest thing that works. */
object Style {
    fun short(nl: Boolean) = if (nl) " Antwoord zo kort mogelijk, in hooguit twee korte zinnen: geen inleiding, geen herhaling van de vraag, geen afsluiting. Bij een klus: eerst de simpelste oplossing die werkt, zonder extra's. Vraagt de gebruiker om uitleg, dan mag het langer."
        else " Answer as briefly as possible, two short sentences at most: no introduction, no repeating the question, no closing remark. For a task: the simplest solution that works first, nothing extra. Longer is fine when the user asks for an explanation."
    /** "caveman aan", "ponytail uit", "antwoord kort": true or false, or null when this is about something else. */
    fun command(t: String): Boolean? {
        Regex("^(?:(?:zet|doe|turn) )?(?:caveman|holbewoner|cave man|pony ?tail|pony ?late)(?:[ -]?(?:modus|mode|gedrag|stand))?(?: (aan|on|uit|off))?$").find(t)?.let { return it.groupValues[1] !in setOf("uit", "off") }
        if (Regex("^(?:antwoord|praat|wees|answer|be) (?:kort(?:er)?|briefly|brief|short(?:er)?)$").matches(t)) return true
        if (Regex("^(?:antwoord|praat|answer) (?:weer )?(?:uitgebreid(?:er)?|lang(?:er)?|normaal|longer|normally)$").matches(t)) return false
        return null
    }
}
