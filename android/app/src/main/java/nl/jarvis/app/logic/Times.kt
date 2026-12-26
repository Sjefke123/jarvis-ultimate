package nl.jarvis.app.logic

/** Clock times and durations the way people say them, in Dutch and English. Returns null when unsure, so the AI can look at it. */
object Times {
    private val words: Map<String, Int> = HashMap<String, Int>().apply {
        listOf("nul", "een", "twee", "drie", "vier", "vijf", "zes", "zeven", "acht", "negen", "tien", "elf", "twaalf", "dertien", "veertien", "vijftien", "zestien", "zeventien", "achttien", "negentien").forEachIndexed { i, w -> put(w, i) }
        listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen").forEachIndexed { i, w -> put(w, i) }
        val nl = listOf("een", "twee", "drie", "vier", "vijf", "zes", "zeven", "acht", "negen"); val en = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
        listOf("twintig" to 20, "dertig" to 30, "veertig" to 40, "vijftig" to 50, "zestig" to 60).forEach { (w, v) -> put(w, v); if (v < 60) nl.forEachIndexed { i, u -> put(u + (if (u.endsWith("e")) "ën" else "en") + w, v + i + 1) } }
        listOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60).forEach { (w, v) -> put(w, v); if (v < 60) en.forEachIndexed { i, u -> put("$w-$u", v + i + 1) } }
    }
    private val TENS = Regex("\\b(twenty|thirty|forty|fifty) (one|two|three|four|five|six|seven|eight|nine)\\b")
    private fun digits(t: String) = t.lowercase().replace('’', '\'').replace("één", "een").replace(TENS, "$1-$2").replace(Regex("[\\p{L}]+(?:-[\\p{L}]+)?")) { m -> words[m.value]?.toString() ?: m.value }
    /** Asking about an alarm or switching it off is not setting one. */
    private val OTHER = Regex("\\b(uit|uitzetten|weg|verwijder\\w*|annuleer\\w*|stop\\w*|wis|schrap|off|cancel|delete|remove|dismiss|snooze|welke|wanneer|hoe ?(?:laat|lang)|staat|staan|when|which|how long|niet|geen|not|don't)\\b")
    private val DAYS = Regex("\\b(maandag|dinsdag|woensdag|donderdag|vrijdag|zaterdag|zondag|weekend|elke|iedere|dagelijks|werkdag\\w*|doordeweeks\\w*|overmorgen|monday|tuesday|wednesday|thursday|friday|saturday|sunday|every|daily|weekdays?)\\b")

    /** Seconds of a timer: all parts are added up, so "1 uur en 30 minuten" is one and a half hours. */
    fun timer(text: String): Int? {
        val t = digits(text); if (!Regex("\\b(timer|kookwekker)\\b").containsMatchIn(t) || OTHER.containsMatchIn(t)) return null; var s = 0
        val rest = t.replace(Regex("\\b(?:anderhalf|anderhalve|1 and a half|1\\.5|1,5) (uur|minuut|minuten|hours?|minutes?)")) { s += if (it.groupValues[1][0] in "uh") 5400 else 90; " " }
            .replace(Regex("\\b(?:(?:1|a|an) )?(?:half|halve) (?:an? )?(uur|minuut|hour|minute)\\b")) { s += if (it.groupValues[1][0] in "uh") 1800 else 30; " " }
            .replace(Regex("\\b(?:(\\d+) )?(?:kwartier|quarters? of an hour)\\b")) { s += 900 * (it.groupValues[1].toIntOrNull() ?: 1); " " }
        for (m in Regex("(\\d+|\\ban?) ?(seconden|seconde|sec|minuten|minuut|min|uren|uur|seconds?|minutes?|hours?)\\b").findAll(rest)) s += (m.groupValues[1].toIntOrNull() ?: 1).coerceAtMost(86400) * when (m.groupValues[2][0]) { 's' -> 1; 'm' -> 60; else -> 3600 }
        return s.takeIf { it in 1..86400 }
    }
    /** Hour and minute of an alarm. Named days return null: an alarm app only knows the next time that hour comes. */
    fun alarm(text: String): Pair<Int, Int>? {
        val t = digits(text); if (!Regex("\\b(wekker|alarm|wakker|wake me)\\b").containsMatchIn(t) || OTHER.containsMatchIn(t) || DAYS.containsMatchIn(t)) return null
        val n = "(\\d{1,2})"; fun f(p: String) = Regex("\\b$p").find(t)?.groupValues?.drop(1)?.map { it.toIntOrNull() ?: 0 }
        var m = f("$n (?:minuten |min )?over half $n")?.let { (it[1] - 1) * 60 + 30 + it[0] } ?: f("$n (?:minuten |min )?voor half $n")?.let { (it[1] - 1) * 60 + 30 - it[0] }
            ?: f("half past $n")?.let { it[0] * 60 + 30 } ?: f("half $n")?.let { it[0] * 60 - 30 }
            ?: f("(?:kwart over|quarter past) $n")?.let { it[0] * 60 + 15 } ?: f("(?:kwart voor|quarter to) $n")?.let { it[0] * 60 - 15 }
            ?: f("$n (?:minuten |min |minutes )?(?:over|past) $n")?.let { it[1] * 60 + it[0] } ?: f("$n (?:minuten |min |minutes )?(?:voor|to) $n\\b(?! (?:minuten|personen))")?.let { it[1] * 60 - it[0] }
            ?: f("$n[:.](\\d{2})\\b")?.let { if (it[1] > 59) null else it[0] * 60 + it[1] } ?: f("$n uur (?:en )?(\\d{1,2})\\b")?.let { if (it[1] > 59) null else it[0] * 60 + it[1] }
            ?: Regex("\\b(?:om|op|voor|at|for|to) $n\\b(?! ?(?:min|sec|%))").find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { it * 60 } ?: f("$n ?(?:uur|o'clock|am|pm|a\\.m|p\\.m)\\b")?.let { it[0] * 60 } ?: return null
        if (m < 0) m += 720; val late = Regex("\\b(vanavond|avonds?|middags?|vanmiddag|tonight|evening|afternoon)\\b|\\d ?p\\.?m\\b").containsMatchIn(t); val early = Regex("\\b(nachts?|vannacht)\\b|\\d ?a\\.?m\\b").containsMatchIn(t)
        if (late && m < 720) m += 720 else if (early && m >= 720 && m < 780) m -= 720
        return if (m in 0..1439) m / 60 to m % 60 else null
    }
}

/** “5 minuten geleden”, in the language of the app and not that of the phone. */
object Ago {
    fun text(then: Long, now: Long, nl: Boolean): String {
        val s = (now - then).coerceAtLeast(0) / 1000
        fun of(n: Long, one: String, more: String, ene: String, enm: String) = if (nl) "$n ${if (n == 1L) one else more} geleden" else "$n ${if (n == 1L) ene else enm} ago"
        return when { s < 60 -> if (nl) "zojuist" else "just now"; s < 3600 -> of(s / 60, "minuut", "minuten", "minute", "minutes"); s < 86_400 -> of(s / 3600, "uur", "uur", "hour", "hours"); else -> of(s / 86_400, "dag", "dagen", "day", "days") }
    }
}
