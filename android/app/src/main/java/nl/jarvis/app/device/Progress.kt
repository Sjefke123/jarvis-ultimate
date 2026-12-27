package nl.jarvis.app.device

import nl.jarvis.app.App
import nl.jarvis.app.logic.Arena
import org.json.JSONObject

/** Points, quests and lessons, stored only on this phone. */
object Progress {
    private fun day() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    private fun load(app: App): Arena.Book {
        val o = try { JSONObject(app.prefs.state("arena").ifEmpty { "{}" }) } catch (e: Exception) { JSONObject() }
        fun ints(k: String): MutableMap<String, Int> { val m = o.optJSONObject(k) ?: return HashMap(); return m.keys().asSequence().associateWith { m.optInt(it) }.toMutableMap() }
        return Arena.Book(o.optInt("xp"), o.optString("day"), o.optInt("streak"), ints("total"), ints("today"), o.optJSONObject("done")?.keys()?.asSequence()?.toMutableSet() ?: HashSet())
    }
    private fun save(app: App, b: Arena.Book) {
        app.prefs.state("arena", JSONObject().put("xp", b.xp).put("day", b.day).put("streak", b.streak).put("total", JSONObject(b.total as Map<*, *>)).put("today", JSONObject(b.today as Map<*, *>)).put("done", JSONObject().apply { b.done.forEach { put(it, true) } }).toString()); app.changed("arena")
    }
    /** Counts something that really happened and pays out the quests it completes. [also] is a second counter for the same thing. */
    @Synchronized fun add(app: App, metric: String, n: Int = 1, xp: Int = 0, also: String = "") {
        val b = load(app); val was = Arena.level(b.xp); val won = b.add(day(), listOf(metric, also).filter { it.isNotEmpty() }, n, xp); save(app, b); val now = Arena.level(b.xp)
        // One message for everything together, so they don't queue up on the screen.
        val say = won.map { q -> (if (app.nl) "Quest gehaald: ${q.nl}" else "Quest done: ${q.en}") + " +${q.xp} XP" } + if (now > was) listOf(if (app.nl) "Je bent nu niveau $now!" else "You are now level $now!") else emptyList()
        if (say.isNotEmpty()) app.toast(say.joinToString("\n")); if (now > was) app.io { gifts(app) }
    }
    private val giving = Any()
    /** Puts the present skills of the reached levels in, once; a skill the user removed stays away. */
    fun gifts(app: App) = synchronized(giving) { // not the lock of the counters: installing takes seconds
        val level = Arena.level(load(app).xp); val had = app.prefs.state("arena.gifts").split(',').filter { it.isNotEmpty() }.toMutableSet()
        for ((from, id) in Arena.GIFTS) {
            if (level < from || id in had) continue
            // The user already had it. Remember that, or it would come back after being removed.
            if (app.skills[id] != null) { had += id; app.prefs.state("arena.gifts", had.joinToString(",")); continue }
            val bundle = app.skills.market().firstOrNull { it.getJSONObject("manifest").getString("id") == id } ?: continue
            try { app.skills.install(JSONObject(bundle.toString()), "beloning"); had += id; app.prefs.state("arena.gifts", had.joinToString(",")); app.toast((if (app.nl) "Cadeau: skill " else "Present: skill ") + bundle.getJSONObject("manifest").getString("name")) } catch (e: Exception) { android.util.Log.w("JARVIS", "Cadeau-skill $id", e) }
        }
    }
    class View(val xp: Int, val wins: Int, val streak: Int, val quests: List<Triple<Arena.Quest, Int, Boolean>>)
    @Synchronized fun view(app: App): View { val b = load(app); val now = day(); val row = b.row(now); b.open(now); return View(b.xp, b.total["wins"] ?: 0, row, Arena.QUESTS.map { q -> Triple(q, minOf(b.count(q), q.goal), q.id in b.done) }) }

    private fun list(app: App, key: String): List<Arena.Question> = try { val a = org.json.JSONArray(app.prefs.state(key).ifEmpty { "[]" }); (0 until a.length()).map { a.getJSONObject(it).let { x -> Arena.Question(x.getString("c"), x.getString("q"), x.getString("a"), x.optString("h")) } } } catch (e: Exception) { emptyList() }
    private fun keep(app: App, key: String, l: List<Arena.Question>) = app.prefs.state(key, org.json.JSONArray(l.takeLast(200).map { JSONObject().put("c", it.cat).put("q", it.q).put("a", it.a).put("h", it.how) }).toString())
    fun lessons(app: App) = list(app, "arena.lessons")
    @Synchronized fun learn(app: App, q: Arena.Question) { keep(app, "arena.lessons", lessons(app).filter { it.q != q.q } + q) }
    fun forget(app: App) { app.prefs.state("arena.lessons", "[]") }
    private fun tally(app: App, key: String) = try { JSONObject(app.prefs.state(key).ifEmpty { "{}" }) } catch (e: Exception) { JSONObject() }
    /** What each AI made, best first. The good ones are kept as before; the failed ones have a list of their own. */
    @Synchronized fun makers(app: App): List<Arena.Maker> { val g = tally(app, "arena.makers"); val b = tally(app, "arena.makers.bad"); return (g.keys().asSequence() + b.keys().asSequence()).distinct().map { Arena.Maker(it, g.optInt(it), b.optInt(it)) }.toList().sortedWith(compareByDescending<Arena.Maker> { it.level }.thenByDescending { it.trust }) }
    @Synchronized private fun count(app: App, key: String, ai: String) { if (ai.isEmpty()) return; val o = tally(app, key); o.put(ai, o.optInt(ai) + 1); app.prefs.state(key, o.toString()); app.changed("arena") }
    /** This AI made a skill that passed its tests. */
    fun made(app: App, ai: String) = count(app, "arena.makers", ai)
    /** This AI made a skill that kept failing its tests. Not for a lost connection or a stop by the user. */
    fun failed(app: App, ai: String) = count(app, "arena.makers.bad", ai)
    /** The names of the AIs that may be used, in the order to try them for making a skill. */
    fun makerOrder(app: App, names: List<String>): List<String> = Arena.order(names, makers(app))
    fun bestMaker(app: App, names: List<String>): String? = makerOrder(app, names).firstOrNull()
}
