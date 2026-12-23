package nl.jarvis.app.logic

/** Decides whether a question is about what the user sees. Without such a question JARVIS never looks. */
object Look {
    enum class Ask { NONE, /** "What does this mean?" */ THIS, /** Names the screen itself. */ SCREEN }
    private val screen = Regex("\\b(?:skerm|scherm|screen|scherem|scherrem|schrem|beeldscherm)(?:pje)?\\b")
    private val asks = Regex("\\b(?:wat|waar|wie|welke|hoe|hoeveel|waarom|klopt|staat|zie|ziet|zien|kijk|kijken|bekijk|lees|leg|vertaal|vat|help|what|where|who|which|how|why|look|see|read|explain|translate|summari[sz]e)\\b")
    /** Changes a setting, so it is not a question about what is shown. */
    private val change = Regex("\\b(?:zet|maak|doe|helder(?:heid|der)?|donkerder|feller|rotatie|draai(?:en)?|uit na|time-?out|brightness|brighter|dimmer|turn|set|rotate|schermtijd|vergrendel|lock)\\b")
    private val sees = Regex("^(?:kijk (?:eens |even )?(?:mee|hier(?:naar)?)|wat zie (?:ik|je)(?: (?:hier|nu|nou))*|zie je (?:dit|wat ik zie)|what (?:do i see|am i looking at|do you see)(?: here| now)?|look at this)$")
    private val this_ = Regex("^(?:wat (?:is|betekent|staat|zegt|doet) (?:dit|hier|er hier)(?: (?:hier|nou|nu|allemaal|precies|eigenlijk))*|(?:lees|leg|vertaal|vat) (?:me |mij )?(?:dit|deze (?:tekst|pagina|mail|app|melding))(?: (?:eens|even|voor|uit|samen|voor mij|aan mij|naar het nederlands|in het nederlands|naar het engels|in het engels))*|(?:klopt|mag|is) dit(?: (?:goed|echt|nep|veilig|wel|oplichting|waar))*|wat moet ik hier(?: nu)? (?:doen|invullen|kiezen)|help (?:me|mij) hier(?:mee)?|what (?:is|does) (?:this|it say here)(?: mean)?|(?:read|explain|translate|summari[sz]e) (?:this|this page)(?: (?:to me|for me|aloud))*|is this (?:real|safe|a scam|true)|what should i do here)$")
    fun ask(q: String): Ask {
        val t = q.lowercase().replace(Regex("[?!.,;:“”\"]+"), " ").replace(Regex("^\\s*(?:(?:hey|hé|he|ok|oké)\\s+)?jarvis\\b"), " ").replace(Regex("\\b(?:alsjeblieft|please)\\b"), " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty() || t.length > 300) return Ask.NONE
        if (sees.matches(t)) return Ask.SCREEN
        if (screen.containsMatchIn(t) && asks.containsMatchIn(t) && !change.containsMatchIn(t) && !Regex("\\b(?:kapot|kopen|kost|gebarsten|barst|broken|buy|cracked)\\b").containsMatchIn(t)) return Ask.SCREEN
        return if (this_.matches(t)) Ask.THIS else Ask.NONE
    }
    /** Only a picture helps when someone asks about one. */
    fun picture(q: String) = Regex("\\b(?:foto|foto's|plaatje|afbeelding|kleur|filmpje|video|photo|picture|image|colou?r)\\b").containsMatchIn(q.lowercase())
    /** Passwords, codes and bank details are nobody's business, also when asked. */
    fun closed(pkg: String) = Regex("proton\\.(?:android\\.)?pass|bitwarden|onepassword|agilebits|keepass|lastpass|dashlane|nordpass|authenticator|authy|2fas|(?:^|[._])(?:bank|bunq|ing|rabobank|abnamro|snsbank|asnbank|triodos|knab|revolut|n26|paypal|digid)(?:[._]|$)|bankieren|banking|mobielbankieren", RegexOption.IGNORE_CASE).containsMatchIn(pkg)
    /** What a person would read, without doubles, cut at a whole line. */
    fun tidy(lines: List<String>, max: Int): String { val seen = HashSet<String>(); val b = StringBuilder(); for (l in lines) { val x = l.replace(Regex("\\s+"), " ").trim(); if (x.length < 2 || !seen.add(x)) continue; if (b.length + x.length > max) { if (b.isEmpty()) b.append(x.take(max)); break }; b.append(x).append('\n') }; return b.toString().trim() }
}
