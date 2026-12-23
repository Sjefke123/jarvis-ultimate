package nl.jarvis.app.logic

/** What JARVIS picks up from what someone says: facts about them, and corrections of its own mistakes. */
object Know {
    private val I = RegexOption.IGNORE_CASE
    private val SECRET = Regex("wachtwoord|password|pincode|pin ?code|\\bcvc\\b|\\biban\\b|\\bbsn\\b|\\bsk-|\\bghp_|api.?key|\\d{8,}", I)
    private val ASKED = Regex("^(?:jarvis[, ]+)?(?:onthoud|vergeet niet|remember)(?: dat| that)?[: ,]+(.{4,400})$", setOf(I, RegexOption.DOT_MATCHES_ALL))
    private val STATED = Regex("^(?:(?:ja|nou|oh|hallo|hoi|hey)?[, ]*(?:jarvis)?[, ]*)((?:ik (?:hou van|haat|heet|woon in|kom uit|werk (?:bij|als|in)|studeer|drink (?:altijd|graag|geen)|eet (?:altijd|graag|geen)|speel|sport|vind .{2,60} (?:leuk|lekker|mooi|stom|vies|saai)|heb (?:een |twee |drie |\\d )(?:hond|kat|poes|broer|zus|kind|zoon|dochter|auto|fiets|motor|vriend)|ben (?:allergisch|vegetari|veganist|\\d+ jaar|fan van|geboren))|mijn (?:naam|verjaardag|favoriete|lievelings|hond|kat|broer|zus|moeder|vader|vriend|vriendin|man|vrouw|werk|auto|telefoon|computer)\\S* (?:\\S+ )?(?:is|heet|heten|zijn|was)|i (?:like|love|hate|live in|work (?:at|as|for)|am from|prefer|have (?:a|two|three) (?:dog|cat|brother|sister|kid|son|daughter|car))|my (?:name|birthday|favou?rite|dog|cat|brother|sister|mother|father|wife|husband|job|car) (?:\\S+ )?is)\\b.{1,160})$", I)
    private val NAME = Regex("^(?:ik heet|mijn naam is|noem me|noem mij|my name is|call me) ([\\p{L}][\\p{L}'-]{1,24})[.!]?$", I)
    private val ABOUT = Regex("\\b(?:over|van|about|of) (?:mij|me)\\b|\\bwie ben ik\\b|\\bwho am i\\b|\\b(?:ken|know) (?:je |jij |you )?(?:mij|me)\\b|\\bmijn (?:naam|verjaardag|favoriete|lievelings)|\\bhoe heet ik\\b|\\bmy (?:name|birthday|favou?rite)\\b", I)

    /** A lasting fact in what was said, or null. Questions and secrets are never kept. */
    fun fact(t: String): String? {
        val s = t.trim(); val m = ASKED.find(s)?.groupValues?.get(1) ?: (if (s.endsWith("?")) null else STATED.find(s)?.groupValues?.get(1)) ?: return null
        if (SECRET.containsMatchIn(m)) return null; return m.trim().replaceFirstChar { it.uppercase() }
    }
    fun name(t: String): String? = NAME.find(t.trim())?.groupValues?.get(1)?.replaceFirstChar { it.uppercase() }?.takeIf { it.lowercase() !in setOf("maar", "niet", "een", "geen", "back", "later", "when", "if") }
    /** Someone asks what JARVIS knows about them. */
    fun aboutMe(t: String) = ABOUT.containsMatchIn(t)

    private val FIX = Regex("^(?:(?:nee|neen|nee joh|fout|no|nope|wrong|niet goed|dat is (?:fout|niet goed|niet wat ik (?:zei|bedoel(?:de)?)))[,.! ]+(?:jarvis[, ]*)?(?:maar )?(?:ik (?:bedoel|bedoelde|zei|zeg)|i (?:meant|mean|said))|ik (?:bedoel|bedoelde)|i meant)(?: eigenlijk| dat| dus| to say| that)?[,:]? +[“\"']?(.{3,120}?)[”\"']?[.!]?$", I)
    /** "Nee, ik bedoel …" gives what was meant, or null. */
    fun meant(t: String): String? = FIX.find(t.trim())?.groupValues?.get(1)?.trim()?.takeIf { it.lowercase() !in setOf("het", "dit", "dat niet", "niet dat", "niks", "it", "that", "nothing") && !SECRET.containsMatchIn(it) }

    class Lesson(val said: String, val meant: String)
    fun write(l: Lesson) = "Als ik zeg “${l.said}”, bedoel ik “${l.meant}”"
    fun read(s: String): Lesson? = Regex("^Als ik zeg “(.+)”, bedoel ik “(.+)”$").find(s)?.let { Lesson(it.groupValues[1], it.groupValues[2]) }
    private fun plain(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\d ]"), "").replace(Regex("\\s+"), " ").trim()
    /** What was meant the last time nearly the same was said. Numbers have to be exactly the same. */
    fun learned(t: String, all: List<Lesson>): String? {
        val s = plain(t); if (s.length < 5) return null; fun digits(x: String) = x.filter(Char::isDigit)
        return all.map { it to plain(it.said) }.filter { (_, x) -> digits(x) == digits(s) }.map { (l, x) -> l to 1.0 - Mend.distance(s, x).toDouble() / maxOf(s.length, x.length) }.filter { it.second >= 0.88 }.maxByOrNull { it.second }?.first?.meant
    }
}
