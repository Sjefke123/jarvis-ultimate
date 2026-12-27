package nl.jarvis.app

import nl.jarvis.app.logic.Arena
import org.junit.Assert.*
import org.junit.Test

class ArenaTest {
    private fun ids(l: List<Arena.Quest>) = l.map { it.id }.toSet()
    @Test fun dailyQuestPaysOncePerDay() {
        val b = Arena.Book(); assertTrue(b.add("2026-12-27", listOf("chat")).isEmpty()); b.add("2026-12-27", listOf("chat")); assertEquals(setOf("d_chat"), ids(b.add("2026-12-27", listOf("chat")))); assertEquals(3 * 5 + 30, b.xp)
        assertTrue(b.add("2026-12-27", listOf("chat")).isEmpty()); b.add("2026-12-28", listOf("chat"), 2); assertEquals("nieuwe dag, opnieuw", setOf("d_chat"), ids(b.add("2026-12-28", listOf("chat"))))
    }
    @Test fun lookingOnANewDayClearsOnlyTheDay() {
        val b = Arena.Book(500, "2026-12-26", 2, hashMapOf("chat" to 9, "wins" to 1), hashMapOf("chat" to 9), hashSetOf("d_chat", "m_first")); b.open("2026-12-27")
        assertEquals(setOf("m_first"), b.done); assertEquals(0, b.count(Arena.QUESTS.first { it.id == "d_chat" })); assertEquals(500, b.xp); assertEquals("2026-12-26", b.day)
    }
    @Test fun streaks() {
        val b = Arena.Book(); b.add("2026-12-30", listOf("chat")); b.add("2026-12-31", listOf("chat")); assertEquals(setOf("m_streak3"), ids(b.add("2027-01-01", listOf("chat")))); assertEquals(3, b.row("2027-01-02")); assertEquals(0, b.row("2027-01-03"))
        b.add("2027-01-05", listOf("chat")); assertEquals(1, b.streak); assertEquals("de beste telt", 3, b.total["streak"]); b.add("2027-01-04", listOf("chat")); assertEquals("klok terug", 1, b.streak); assertFalse(Arena.follows("", "2027-01-04"))
    }
    @Test fun oldProgressStillWorks() {
        // From 1.0.6: no streak, and a mission that was full but never paid.
        val b = Arena.Book(120, "2026-12-26", 0, hashMapOf("correct" to 100), hashMapOf(), hashSetOf()); val q = b.add("2026-12-27", listOf("home")); assertEquals(setOf("m_home", "m_hundred"), ids(q)); assertEquals(2, b.streak); assertEquals(120 + 8 + 80 + 300, b.xp)
    }
    @Test fun everyQuestExceptHomeWorksWithoutAModel() {
        val b = Arena.Book(); for (d in 1..7) { val day = "2026-12-%02d".format(d); b.add(day, listOf("self", "correct"), 20); b.add(day, listOf("chat"), 3); b.add(day, listOf("battles"), 4); b.add(day, listOf("wins"), 4); b.add(day, listOf("skillrun"), 2); b.add(day, listOf("skill")) }
        assertEquals(setOf("m_home"), ids(Arena.QUESTS.filter { it.id !in b.done }))
    }
    @Test fun repeatingStopsPaying() {
        val b = Arena.Book(); b.add("2026-12-27", listOf("correct", "train"), 1000); assertEquals(100 * 2 + 50 + 300, b.xp)
        val w = (1..20).sumOf { Arena.reward("wins", it) }; assertEquals(250, w)
    }
    @Test fun everyBossCanBeBeaten() { for (x in Arena.BOSSES) { assertTrue(x.nl, Arena.beats(x, 10)); assertFalse(Arena.beats(x, x.right - 1)) } }
    @Test fun makersGetLevelsAndAnOrder() {
        fun m(n: String, g: Int, f: Int) = Arena.Maker(n, g, f)
        assertEquals(1, m("a", 0, 5).level); assertEquals(2, m("a", 3, 1).level); assertTrue(m("a", 3, 8).level < m("a", 3, 0).level); assertTrue(m("a", 0, 3).weak); assertFalse(m("a", 0, 1).weak); assertEquals(75, m("a", 3, 1).percent)
        assertEquals(listOf("goed", "nieuw", "slecht"), Arena.order(listOf("slecht", "nieuw", "goed"), listOf(m("goed", 4, 1), m("slecht", 1, 6), m("weg", 9, 0)))); assertEquals("gelijk blijft zo", listOf("b", "a"), Arena.order(listOf("b", "a"), emptyList()))
    }
}
