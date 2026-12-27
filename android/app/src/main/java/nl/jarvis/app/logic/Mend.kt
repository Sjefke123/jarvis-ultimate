package nl.jarvis.app.logic

/** Repairs words that were misspelled or misheard, so that a command still works without an AI. The repaired text is only used to recognise a command; the AI always gets what was really said. */
object Mend {
    private val WORDS = listOf("zaklamp", "timer", "wekker", "minuut", "minuten", "seconden", "volume", "geluid", "batterij", "helderheid", "zachter", "harder", "volgende", "vorige", "nummer", "liedje", "muziek", "pauzeer", "procent", "morgen", "kwartier", "flashlight", "battery", "alarm", "minutes", "seconds", "percent", "music", "previous", "louder", "quieter")
    /** Real words that only look like one of the above. */
    private val KEEP = setOf("wakker", "timmer", "geleid", "nummers", "harden", "minute", "second", "wakkere")
    private val SOUNDS = listOf(
        "zak ?lamp(?:en|je)?|zaklam|zakla[mn]pe|zak van (?:de )?lamp" to "zaklamp", "teamer|taimer|tymer|tijmer|timmer|tamer" to "timer", "weker|wekkert|wecker" to "wekker", "(?:jouw|jou|joe|you|jo|jauw) ?(?:tube|tupe|toep|tjoeb|tub|tuub)" to "youtube", "jou te (?:bezoek|zoek)" to "youtube zoek", "youtub|yutube|youtobe|youtoube|utube|yotube|youtibe" to "youtube", "zoke|zoeke|soek|zeok|zoel" to "zoek", "spotifi|spottify|spotfy|sportify" to "spotify", "zaklap|zaklmap|zalklamp" to "zaklamp", "zak ?kamp|zakamp" to "zaklamp", "stoppen(?= (?:heb|had) (?:ik|je) (?:vandaag |al )?(?:gelopen|gezet))" to "stappen", "wh?at'?s? ?(?:app|sap|ep)|wats ?app?" to "whatsapp",
        "(?:who|hoo|hu|ho|hoo?e) (?:laat|late)" to "hoe laat", "hoe laat is it" to "hoe laat is het", "zte|zett|zt|set|zit|zed" to "zet", "ana|aaan|aam|ann" to "aan", "uti|uuit|iut" to "uit", "opne|oepn|oppen|ope" to "open", "volum|vollume|foluume|folume|volumen" to "volume", "minuutjes?|minutten|minute" to "minuten", "battery|baterij|batery|batterijen|baterei|batterei" to "batterij", "een beetje|n beetje|beetje" to "een beetje",
    ).map { (a, b) -> Regex("(?<![\\p{L}])(?:$a)(?![\\p{L}])") to b }

    /** How many letters have to change; two swapped letters count as one mistake. */
    fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
        for (i in 1..a.length) for (j in 1..b.length) { d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1); if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1) }
        return d[a.length][b.length]
    }
    /** Spelling as it sounds, with letters that are often mixed up made equal: b and d, ei and ij, au and ou, g and ch. */
    private fun spoken(s: String) = s.replace("sch", "s").replace("ch", "g").replace("ij", "y").replace("ei", "y").replace("ey", "y").replace("au", "ou").replace("dt", "t").replace('b', 'd').replace('p', 'd').replace('t', 'd').replace('v', 'f').replace('w', 'f').replace('z', 's').replace('c', 'k').replace('q', 'k').replace("ks", "x").replace(Regex("(.)\\1+"), "$1")
    private val HEARD by lazy { WORDS.groupBy(::spoken).filter { it.value.size == 1 }.mapValues { it.value[0] } }
    fun text(t: String): String {
        var s = t.lowercase().replace(Regex("\\s+"), " "); for ((r, w) in SOUNDS) s = r.replace(s, w)
        return Regex("\\p{L}+").replace(s) { m -> val w = m.value; if (w.length < 5 || w in WORDS || w in KEEP) w else WORDS.filter { it[0] == w[0] && distance(it, w) <= if (it.length >= 7) 2 else 1 }.minByOrNull { distance(it, w) } ?: HEARD[spoken(w)] ?: w }
    }
    /** Roughly how a name sounds, so that "jouw tube" and "YouTube" are the same. */
    private fun sound(s: String) = s.lowercase().replace("jouw", "you").replace("joe", "you").replace("ph", "f").replace("ck", "k").replace('c', 'k').replace('z', 's').replace('v', 'f').replace("ij", "y").replace("ie", "i").replace("ee", "i").replace(Regex("[^\\p{L}\\d]"), "").replace(Regex("(.)\\1+"), "$1")
    /** The name that is clearly the closest, or null when nothing or more than one thing comes close. */
    fun best(q: String, names: List<String>): Int? {
        val s = sound(q); if (s.length < 4) return null
        val l = names.mapIndexed { i, n -> val x = sound(n); i to if (x.isEmpty()) 0.0 else 1.0 - distance(s, x).toDouble() / maxOf(s.length, x.length) }.sortedByDescending { it.second }
        val a = l.firstOrNull() ?: return null; val b = l.getOrNull(1)?.second ?: 0.0; return if (a.second >= 0.7 && (a.second == 1.0 || a.second - b >= 0.1)) a.first else null
    }
}
