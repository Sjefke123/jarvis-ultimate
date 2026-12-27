package nl.jarvis.app.logic

import kotlin.random.Random

/** Questions with one checkable answer, lessons from mistakes, battles, levels and quests. */
object Arena {
    class Question(val cat: String, val q: String, val a: String, val how: String)
    val CATS = listOf("rekenen", "logica", "woorden")
    private val WORDS = listOf("appel", "fiets", "kasteel", "regen", "vlinder", "raket", "tafel", "wolk", "draak", "sleutel", "molen", "banaan", "lantaarn", "schip", "tijger")
    private val GROUPS = listOf(listOf("appel", "peer", "banaan", "kers"), listOf("hond", "kat", "paard", "koe"), listOf("rood", "blauw", "groen", "geel"), listOf("fiets", "auto", "trein", "bus"), listOf("tafel", "stoel", "kast", "bed"))
    private val NAMES = listOf("Sam", "Noor", "Daan", "Lina", "Finn", "Mila")

    fun make(cat: String, level: Int, r: Random): Question {
        val l = level.coerceIn(1, 5); fun n(a: Int, b: Int) = r.nextInt(a, b + 1)
        fun q(text: String, a: Any, how: String) = Question(cat, text, a.toString(), how)
        return when (cat) {
            "logica" -> when (if (l <= 2) n(0, 1) else n(0, 2)) {
                0 -> { val s = n(1, 9 * l); val d = n(2, 2 + l * 2); val row = List(4) { s + it * d }; q("Welk getal komt hierna: ${row.joinToString(", ")}?", s + 4 * d, "Er komt steeds $d bij, dus ${row[3]} + $d = ${s + 4 * d}.") }
                1 -> { val p = NAMES.shuffled(r).take(3); val big = r.nextBoolean(); q("${p[0]} is ouder dan ${p[1]}. ${p[1]} is ouder dan ${p[2]}. Wie is het ${if (big) "oudst" else "jongst"}?", if (big) p[0] else p[2], "De volgorde van oud naar jong is ${p.joinToString(", ")}.") }
                else -> { val s = n(1, 4); val f = if (l < 5) 2 else 3; val row = List(4) { s * Math.pow(f.toDouble(), it.toDouble()).toInt() }; q("Welk getal komt hierna: ${row.joinToString(", ")}?", row[3] * f, "Elk getal is keer $f, dus ${row[3]} x $f = ${row[3] * f}.") }
            }
            "woorden" -> when (if (l <= 1) n(0, 1) else if (l <= 3) n(0, 2) else n(1, 3)) {
                0 -> { val w = WORDS.random(r); q("Hoeveel letters heeft het woord “$w”?", w.length, "Tel de letters: ${w.toList().joinToString("-")}. Dat zijn er ${w.length}.") }
                1 -> { val g = GROUPS.shuffled(r); val odd = g[1].random(r); val list = (g[0].shuffled(r).take(3) + odd).shuffled(r); q("Welk woord hoort er niet bij: ${list.joinToString(", ")}?", odd, "De andere drie horen bij elkaar, “$odd” niet.") }
                2 -> { val list = WORDS.shuffled(r).take(2 + l); q("Welk woord komt eerst in het alfabet: ${list.joinToString(", ")}?", list.min(), "Kijk naar de eerste letters. “${list.min()}” komt eerst.") }
                else -> { val w = WORDS.random(r); q("Schrijf het woord “$w” achterstevoren.", w.reversed(), "Van achter naar voor: ${w.reversed().toList().joinToString("-")}.") }
            }
            else -> when (l) {
                1 -> { val a = n(2, 15); val b = n(2, 15); q("Hoeveel is $a + $b?", a + b, "$a + $b = ${a + b}.") }
                2 -> { val a = n(30, 99); val b = n(11, 29); q("Hoeveel is $a - $b?", a - b, "$a - ${b - b % 10} = ${a - (b - b % 10)}, en dan nog ${b % 10} eraf is ${a - b}.") }
                3 -> { val a = n(3, 12); val b = n(3, 12); q("Hoeveel is $a x $b?", a * b, "$a keer $b is ${a * b}.") }
                4 -> { val a = n(6, 25); val b = n(3, 9); val c = n(10, 99); q("Hoeveel is $a x $b + $c?", a * b + c, "Eerst $a x $b = ${a * b}, dan + $c = ${a * b + c}.") }
                else -> { val p = listOf(10, 20, 25, 50, 75).random(r); val base = n(2, 40) * 20; val plus = n(5, 60); q("Hoeveel is $p procent van $base, en daar $plus bij?", base * p / 100 + plus, "$p procent van $base is ${base * p / 100}. Plus $plus is ${base * p / 100 + plus}.") }
            }
        }
    }
    /** The same seed gives the same questions on every phone, so two fighters get the same test. */
    fun set(seed: Int, level: Int, count: Int, cats: List<String>): List<Question> { val r = Random(seed); val c = cats.filter { it in CATS }.ifEmpty { CATS }; return List(count.coerceIn(1, 100)) { make(c[it % c.size], level, r) } }

    /** Is the answer of the model right? For a number the last number counts, otherwise the reply must be (almost) only the answer. */
    fun correct(want: String, got: String): Boolean {
        val g = got.trim().lowercase(); val w = want.trim().lowercase()
        if (w.toLongOrNull() != null) return Regex("-?\\d[\\d.]*").findAll(g).lastOrNull()?.value?.trimEnd('.')?.replace(".", "")?.toLongOrNull() == w.toLong()
        val words = g.split(Regex("[^\\p{L}\\d]+")).filter { it.isNotEmpty() }
        return words.size <= 8 && words.lastOrNull() == w || words.firstOrNull() == w && words.size <= 4
    }

    /** What the model gets to see: examples of the same kind it got wrong before, never the question itself. */
    fun examples(q: Question, lessons: List<Question>, max: Int = 4): List<Question> = lessons.filter { it.cat == q.cat && it.q != q.q }.takeLast(max)

    // ---- levels, ranks and quests ----------------------------------------------------------------------------------------
    fun level(xp: Int): Int { var l = 1; while (xp >= need(l)) l++; return l }
    /** Total points needed to leave level [l]. */
    fun need(l: Int) = 50 * l * (l + 1)
    fun rank(wins: Int, nl: Boolean, level: Int = 1) = when { level >= 10 -> "JARVIS Ultimate"; wins >= 50 -> if (nl) "Kampioen" else "Champion"; wins >= 25 -> if (nl) "Leider" else "Leader"; wins >= 10 -> if (nl) "Meester" else "Master"; wins >= 3 -> if (nl) "Vechter" else "Fighter"; else -> if (nl) "Beginner" else "Rookie" }
    /** Points for one real thing; [today] is how often it already happened today, so repeating the same trick stops paying. */
    fun reward(metric: String, today: Int): Int = when (metric) { "chat" -> if (today <= 20) 5 else 0; "skillrun", "home" -> if (today <= 10) 8 else 0; "skill" -> if (today <= 3) 40 else 0; "self" -> if (today <= 50) 4 else 0; "train" -> if (today <= 100) 2 else 0; "wins" -> if (today <= 5) 50 else 0; else -> 0 }

    /** What each level opens. */
    class Step(val level: Int, val nl: String, val en: String)
    val STEPS = listOf(Step(1, "Vragen tot niveau 2, de Leerling", "Questions up to level 2, the Student"), Step(2, "Moeilijkheid 3 en de skill Cryptokoers", "Difficulty 3 and the skill Crypto price"), Step(3, "De Meester en de skill Postcode zoeken", "The Master and the skill Postcode search"), Step(4, "Moeilijkheid 4", "Difficulty 4"), Step(5, "De Kampioen en de skill GitHub-releases", "The Champion and the skill GitHub releases"), Step(6, "Moeilijkheid 5", "Difficulty 5"), Step(7, "De skill Minecraft-server", "The skill Minecraft server"), Step(8, "De Eindbaas: 10 van 10", "The Final Boss: 10 of 10"), Step(10, "De titel JARVIS Ultimate", "The title JARVIS Ultimate"))
    /** Special skills that come as a present at a level. */
    val GIFTS = mapOf(2 to "crypto-koers", 3 to "postcode", 5 to "github-release", 7 to "minecraft-status")
    fun hardest(level: Int) = when { level >= 6 -> 5; level >= 4 -> 4; level >= 2 -> 3; else -> 2 }
    class Boss(val nl: String, val en: String, val right: Int, val from: Int)
    val BOSSES = listOf(Boss("Leerling", "Student", 4, 1), Boss("Meester", "Master", 7, 3), Boss("Kampioen", "Champion", 9, 5), Boss("Eindbaas", "Final Boss", 10, 8))
    /** The boss asks for a number of right answers; reaching it is enough, or the Final Boss (10 of 10) could never be beaten. */
    fun beats(b: Boss, right: Int) = right >= b.right

    class Quest(val id: String, val nl: String, val en: String, val metric: String, val goal: Int, val xp: Int, val daily: Boolean)
    val QUESTS = listOf(
        Quest("d_chat", "Praat 3 keer met JARVIS", "Talk to JARVIS 3 times", "chat", 3, 30, true),
        Quest("d_train", "Geef 10 goede antwoorden, zelf of met je model", "Give 10 right answers, yourself or with your model", "correct", 10, 50, true),
        Quest("d_battle", "Vecht 1 keer, zelf of met je model", "Fight once, yourself or with your model", "battles", 1, 40, true),
        Quest("m_first", "Win je eerste gevecht", "Win your first battle", "wins", 1, 100, false),
        Quest("m_skill", "Laat JARVIS een skill maken", "Have JARVIS make a skill", "skill", 1, 150, false),
        Quest("m_use", "Gebruik 10 keer een skill", "Use a skill 10 times", "skillrun", 10, 100, false),
        Quest("m_streak3", "Gebruik JARVIS 3 dagen op rij", "Use JARVIS 3 days in a row", "streak", 3, 100, false),
        Quest("m_streak7", "Gebruik JARVIS 7 dagen op rij", "Use JARVIS 7 days in a row", "streak", 7, 250, false),
        Quest("m_home", "Bedien een lamp of schakelaar thuis (met Home Assistant)", "Control a light or switch at home (with Home Assistant)", "home", 1, 80, false),
        Quest("m_hundred", "100 goede antwoorden", "100 right answers", "correct", 100, 300, false),
        Quest("m_leader", "Word Leider: win 25 gevechten", "Become Leader: win 25 battles", "wins", 25, 500, false))

    /** All counters of one phone. [day] is the last day something happened, as yyyy-MM-dd. */
    class Book(var xp: Int = 0, var day: String = "", var streak: Int = 0, val total: MutableMap<String, Int> = HashMap(), val today: MutableMap<String, Int> = HashMap(), val done: MutableSet<String> = HashSet()) {
        /** A new day clears the daily quests. Only looking does not make a streak longer. */
        fun open(now: String) { if (day != now) { today.clear(); done.removeAll(QUESTS.filter { it.daily }.map { it.id }.toSet()) } }
        /** Counts what happened and pays out. Returns the quests that this completes, also ones that were already full but never paid. */
        fun add(now: String, metrics: List<String>, n: Int = 1, extra: Int = 0): List<Quest> {
            open(now); if (day != now) { streak = if (follows(day, now)) maxOf(streak, 1) + 1 else 1; day = now } else if (streak == 0) streak = 1
            total["streak"] = maxOf(total["streak"] ?: 0, streak); xp += extra
            for (m in metrics) for (i in 1..n) { total[m] = (total[m] ?: 0) + 1; today[m] = (today[m] ?: 0) + 1; xp += reward(m, today[m]!!) }
            return QUESTS.filter { it.id !in done && count(it) >= it.goal }.onEach { done += it.id; xp += it.xp }
        }
        fun count(q: Quest) = (if (q.daily) today else total)[q.metric] ?: 0
        /** Days in a row until now; a missed day ends it. */
        fun row(now: String) = if (day == now || follows(day, now)) maxOf(streak, if (day.isEmpty()) 0 else 1) else 0
    }
    fun follows(a: String, b: String) = try { java.time.LocalDate.parse(a).plusDays(1) == java.time.LocalDate.parse(b) } catch (e: Exception) { false }

    // ---- the AIs that make skills ------------------------------------------------------------------------------------------
    /** An AI that made skills: [good] passed their tests, [bad] did not. */
    class Maker(val name: String, val good: Int, val bad: Int) {
        /** Forty points for a skill that works, ten off for one that failed. */
        val points get() = maxOf(0, good * 40 - bad * 10)
        val level get() = level(points)
        val percent get() = if (good + bad == 0) 0 else good * 100 / (good + bad)
        /** How likely the next one works; an AI that never tried gets an even chance. */
        val trust get() = (good + 1.0) / (good + bad + 2) + minOf(level - 1, 10) * 0.02
        val weak get() = good + bad >= 3 && percent < 34
        fun title(nl: Boolean) = when { weak -> if (nl) "Te zwak voor skills" else "Too weak for skills"; level >= 7 -> if (nl) "Meester" else "Master"; level >= 4 -> if (nl) "Vakman" else "Expert"; level >= 2 -> if (nl) "Maker" else "Maker"; else -> if (nl) "Leerling" else "Student" }
    }
    /** The AIs in [names], best maker first. Equal ones keep the order they came in; none is left out. */
    fun order(names: List<String>, makers: List<Maker>): List<String> { val m = makers.associateBy { it.name }; return names.sortedByDescending { (m[it] ?: Maker(it, 0, 0)).trust } }

    // ---- fight cards ------------------------------------------------------------------------------------------------------
    /** A result that one person can send to another by hand; the other phone does the same test and compares. */
    class Card(val seed: Int, val level: Int, val count: Int, val cats: List<String>, val score: Int, val seconds: Int, val name: String)
    private fun sum(s: String) = s.fold(7) { h, c -> h * 31 + c.code }.toUInt().toString(36)
    fun write(c: Card): String { val body = listOf(c.seed, c.level, c.count, c.cats.joinToString("+"), c.score, c.seconds, c.name.replace(Regex("[|\\r\\n]"), " ").take(30)).joinToString("|"); return "JARVIS-KAART:" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("$body|${sum(body)}".toByteArray()) }
    /** Null for anything that is not a whole, unchanged card. */
    fun read(text: String): Card? = try {
        val code = Regex("JARVIS-KAART:([A-Za-z0-9_-]{8,400})").find(text)?.groupValues?.get(1)!!
        val p = String(java.util.Base64.getUrlDecoder().decode(code)).split('|'); val body = p.dropLast(1).joinToString("|")
        if (p.size != 8 || sum(body) != p[7]) null else Card(p[0].toInt(), p[1].toInt().coerceIn(1, 5), p[2].toInt().coerceIn(1, 50), p[3].split('+').filter { it in CATS }, p[4].toInt(), p[5].toInt(), p[6]).takeIf { it.score in 0..it.count }
    } catch (e: Exception) { null }
    /** 1 when mine wins, -1 when the other wins, 0 for a draw. More right answers wins; with the same number the fastest. */
    fun winner(mine: Int, mySeconds: Int, other: Int, otherSeconds: Int): Int = when { mine != other -> if (mine > other) 1 else -1; otherSeconds <= 0 || mySeconds == otherSeconds -> 0; else -> if (mySeconds < otherSeconds) 1 else -1 }
}
