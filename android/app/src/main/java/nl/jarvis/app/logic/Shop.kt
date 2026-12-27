package nl.jarvis.app.logic

/** What may never be in a skill that everybody can read, and how a failure is told to someone who is no programmer. */
object Shop {
    private val I = RegexOption.IGNORE_CASE
    private val FORMS = listOf(
        Triple(Regex("ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-[A-Za-z0-9_-]{16,}|AIza[A-Za-z0-9_-]{30,}|xox[abprs]-[A-Za-z0-9-]{10,}|AKIA[A-Z0-9]{16}|gsk_[A-Za-z0-9]{20,}|eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{5,}|-----BEGIN [A-Z ]*PRIVATE KEY"), "een geheime sleutel", "a secret key"),
        Triple(Regex("(?:api[_-]?key|token|secret|passw(?:or)?d|wachtwoord)[\"']?\\s*[:=]\\s*[\"'][^\"'\\s]{8,}[\"']", I), "een wachtwoord of sleutel", "a password or key"),
        Triple(Regex("https?://[^/\\s:@\"']+:[^/\\s@\"']+@"), "een adres met wachtwoord", "an address with a password"),
        Triple(Regex("[A-Z0-9._%+-]+@(?!example\\.|voorbeeld\\.)[A-Z0-9.-]+\\.[A-Z]{2,}", I), "een e-mailadres", "an email address"),
        Triple(Regex("(?<![\\d.])(?:\\+31|0031|06)[ -]?(?:\\d[ -]?){8,9}(?![\\d.])"), "een telefoonnummer", "a phone number"),
        Triple(Regex("(?<![\\d.])(?:192\\.168|10\\.\\d{1,3}|172\\.(?:1[6-9]|2\\d|3[01])|100\\.(?:6[4-9]|[7-9]\\d|1[01]\\d|12[0-7]))\\.\\d{1,3}\\.\\d{1,3}(?![\\d.])"), "een adres uit je eigen netwerk", "an address in your own network"),
        Triple(Regex("[A-Z]{2}\\d{2} ?[A-Z]{4} ?\\d{4} ?\\d{4} ?\\d{2}"), "een rekeningnummer", "a bank account number"))
    /** What is private in [text]. [own] are the user's own secrets and names; they are only compared, never shown. */
    fun leaks(text: String, own: Collection<String>, nl: Boolean): List<String> = (FORMS.filter { it.first.containsMatchIn(text) }.map { if (nl) it.second else it.third } + if (own.any { it.length >= 6 && text.contains(it) }) listOf(if (nl) "een geheim van deze telefoon" else "a secret of this phone") else emptyList()).distinct()

    /**
     * The store's check number is over the skill as JavaScript writes it: {"manifest":…,"code":…,"docs":…,"tests":…}, as on the computer.
     * A store file is that text with a format and the check number in front.
     */
    fun canon(file: String): String { val i = file.indexOf("\"manifest\":"); return if (i < 0) "" else "{" + file.substring(i).trimEnd() }
    /** Android writes some characters differently than JavaScript does. */
    fun asScript(json: String) = json.replace("\\/", "/").replace("\\u2028", "\u2028").replace("\\u2029", "\u2029")
    fun file(canon: String, sha: String) = "{\"format\":\"jarvis-skill/1\",\"sha256\":\"$sha\"," + canon.substring(1)

    /** Newer than what is installed? */
    fun newer(there: String, here: String): Boolean { val a = there.split('.').map { it.toIntOrNull() ?: 0 }; val b = here.split('.').map { it.toIntOrNull() ?: 0 }; for (i in 0..2) { val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }; if (d != 0) return d > 0 }; return false }
    fun matches(q: String, vararg fields: String): Boolean { val f = fields.joinToString(" ").lowercase(); return q.lowercase().split(' ').filter { it.isNotEmpty() }.all { it in f } }

    /** One friendly sentence for why a skill could not be made. The technical text stays available behind it. */
    fun sorry(error: String, code: String, nl: Boolean): String = when {
        code == "impossible" -> if (nl) "Dit kan een telefoon helaas niet. $error" else "Unfortunately a phone can't do this. $error"
        code in setOf("offline", "timeout") -> if (nl) "De AI was even niet bereikbaar. Probeer het straks nog eens." else "The AI could not be reached for a moment. Try again later."
        code == "limit" || Regex("limiet|limit", I).containsMatchIn(error) -> if (nl) "De AI heeft het even te druk. Probeer het over een paar minuten nog eens." else "The AI is too busy for a moment. Try again in a few minutes."
        Regex("geen AI ingesteld|No AI is set up|weigert de API", I).containsMatchIn(error) -> error
        Regex("tests|bruikbare|JSON|model", I).containsMatchIn(error) -> if (nl) "Het is me nog niet gelukt. Zeg het eenvoudiger, of kies bij AI kiezen een sterkere AI." else "I have not managed it yet. Say it more simply, or choose a stronger AI under Choose AI."
        else -> if (nl) "Het is me nu niet gelukt. Je kunt het zo nog eens proberen." else "I did not manage it this time. You can try again."
    }
    private val NEVER = listOf(
        Regex("\\b(?:hack|kraak|inbreken|bespioneer|afluister|crack|spy on)", I) to ("Daar help ik niet bij." to "I don't help with that."),
        Regex("\\b(?:toekomst voorspel|lotto(?:getallen|nummers) (?:voorspel|van morgen)|gedachten lezen|teleporteer|read minds|predict the (?:future|lottery))", I) to ("Dat kan niemand." to "Nobody can do that."),
        Regex("^(?!.*(?:recept|timer|wekker|lijst|tijd|herinner|hoe|recipe|list|remind|how)).*\\b(?:koffie ?zet|zet (?:een |wat )?(?:koffie|thee)|make (?:me )?(?:a )?coffee|stofzuig|doe de (?:af)?was\\b|afwassen|ramen (?:lappen|wassen))", I) to ("Daar zijn handen voor nodig. Ik kan je er wel aan herinneren." to "That takes hands. I can remind you of it, though."))
    /** Null, or why no program can do [request]. */
    fun impossible(request: String, nl: Boolean): String? = NEVER.firstOrNull { it.first.containsMatchIn(request) }?.second?.let { if (nl) it.first else it.second }

    /** The code blocks of one answer in the order they came: language and content. */
    fun blocks(t: String): List<Pair<String, String>> = Regex("```([a-z]*)[^\\n]*\\n([\\s\\S]*?)```").findAll(t).map { it.groupValues[1] to it.groupValues[2].trim() }.toList()
}
