package nl.jarvis.app.logic

import kotlin.random.Random

/**
 * “My own AI”: it starts knowing nothing. It knows the facts the user taught it, and it may use a trick
 * (adding, counting letters…) after five good examples. It is a game to learn how teaching works, not a language model.
 */
object MyAI {
    class Fact(val q: String, val a: String)
    class Trick(val id: String, val nl: String, val en: String, val cat: String, val level: Int, val shape: Regex)
    const val NEEDED = 5
    val TRICKS = listOf(
        Trick("plus", "Optellen", "Adding", "rekenen", 1, Regex("^Hoeveel is (\\d+) \\+ (\\d+)\\?$")),
        Trick("min", "Aftrekken", "Subtracting", "rekenen", 2, Regex("^Hoeveel is (\\d+) - (\\d+)\\?$")),
        Trick("keer", "Keersommen", "Multiplying", "rekenen", 3, Regex("^Hoeveel is (\\d+) x (\\d+)\\?$")),
        Trick("letters", "Letters tellen", "Counting letters", "woorden", 1, Regex("^Hoeveel letters heeft het woord “(\\p{L}+)”\\?$")),
        Trick("alfabet", "Alfabet", "Alphabet", "woorden", 3, Regex("^Welk woord komt eerst in het alfabet: ([\\p{L}, ]+)\\?$")),
        Trick("achterstevoren", "Achterstevoren", "Backwards", "woorden", 5, Regex("^Schrijf het woord “(\\p{L}+)” achterstevoren\\.$")),
        Trick("rij", "Getallenrijen", "Number rows", "logica", 1, Regex("^Welk getal komt hierna: ([\\d, ]+)\\?$")),
        Trick("leeftijd", "Wie is ouder", "Who is older", "logica", 1, Regex("^(\\p{L}+) is ouder dan (\\p{L}+)\\. (\\p{L}+) is ouder dan (\\p{L}+)\\. Wie is het (oudst|jongst)\\?$")))

    /** How far the AI has grown: every good example and every fact counts. */
    fun points(taught: Map<String, Int>, facts: Int) = TRICKS.sumOf { minOf(taught[it.id] ?: 0, NEEDED) } + minOf(facts, 100)
    class Stage(val from: Int, val nl: String, val en: String, val face: String)
    val STAGES = listOf(Stage(0, "Ei", "Egg", "( - . - )"), Stage(3, "Baby", "Baby", "( o . o )"), Stage(10, "Peuter", "Toddler", "( ^ . ^ )"), Stage(22, "Kind", "Child", "( ◕ ‿ ◕ )"), Stage(36, "Slimmerik", "Smart one", "( ⌐■_■ )"), Stage(55, "Genie", "Genius", "✦ ( ◉ ‿ ◉ ) ✦"))
    fun stage(points: Int) = STAGES.last { points >= it.from }

    fun trickOf(q: String): Trick? = TRICKS.firstOrNull { it.shape.matches(q) }
    /** A practice question for one trick. */
    fun example(t: Trick, r: Random): Arena.Question { repeat(200) { val q = Arena.make(t.cat, t.level, r); if (t.shape.matches(q.q)) return q }; return Arena.make(t.cat, t.level, r) }
    /** Four buttons: the right answer and three that look likely. */
    fun choices(q: Arena.Question, r: Random): List<String> {
        val out = linkedSetOf(q.a); val n = q.a.toLongOrNull()
        if (n != null) while (out.size < 4) out.add((n + listOf(-10, -3, -2, -1, 1, 2, 3, 10).random(r)).toString())
        else {
            val words = Regex("\\p{L}{3,}").findAll(q.q.substringAfter(':')).map { it.value }.filter { it != q.a }.toList()
            val extra = listOf("Sam", "Noor", "Daan", "Lina", "Finn", "Mila", "appel", "fiets", "wolk", "regen")
            for (w in words.shuffled(r) + (if (q.a.first().isUpperCase()) extra.take(6) else listOf(q.a.drop(1) + q.a.take(1), q.a.reversed()) + extra.drop(6)).shuffled(r)) if (out.size < 4) out.add(w)
        }
        return out.toList().shuffled(r)
    }

    private fun solve(t: Trick, m: MatchResult): String {
        val g = m.groupValues.drop(1); fun n(i: Int) = g[i].toLong()
        return when (t.id) {
            "plus" -> (n(0) + n(1)).toString(); "min" -> (n(0) - n(1)).toString(); "keer" -> (n(0) * n(1)).toString()
            "letters" -> g[0].length.toString(); "achterstevoren" -> g[0].reversed(); "alfabet" -> g[0].split(", ").min()
            "rij" -> { val x = g[0].split(", ").map { it.trim().toLong() }; val d = x.zipWithNext { a, b -> b - a }; if (d.distinct().size == 1) (x.last() + d[0]).toString() else (x.last() * (x[1] / x[0].coerceAtLeast(1))).toString() }
            else -> if (g[4] == "oudst") g[0] else g[3]
        }
    }
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\d]+")).filter { it.isNotEmpty() && it !in setOf("de", "het", "een", "is", "van", "the", "a", "of") }.toSet()
    /** What the own AI says, or null when it does not know it yet. */
    fun answer(q: String, facts: List<Fact>, taught: Map<String, Int>): String? {
        val w = words(q); if (w.isEmpty()) return null; val numbers = w.filter { it.all(Char::isDigit) }.toSet()
        val best = facts.map { f -> val v = words(f.q); f to if (v.filter { it.all(Char::isDigit) }.toSet() != numbers) 0.0 else (w intersect v).size.toDouble() / (w union v).size }.maxByOrNull { it.second }
        if (best != null && best.second >= 0.75) return best.first.a
        for (t in TRICKS) { if ((taught[t.id] ?: 0) < NEEDED) continue; val m = t.shape.find(q.trim()) ?: continue; return solve(t, m) }
        return null
    }
}
