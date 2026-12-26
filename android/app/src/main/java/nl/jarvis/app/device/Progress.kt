package nl.jarvis.app.device

import nl.jarvis.app.App
import nl.jarvis.app.logic.Arena
import org.json.JSONObject

/** Points, quests and lessons, stored only on this phone. */
object Progress {
    private fun day() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    private fun load(app: App): JSONObject {
        val o = try { JSONObject(app.prefs.state("arena").ifEmpty { "{}" }) } catch (e: Exception) { JSONObject() }
        for (k in listOf("total", "today", "done")) if (o.optJSONObject(k) == null) o.put(k, JSONObject())
        if (o.optString("day") != day()) { o.put("day", day()).put("today", JSONObject()); val d = o.getJSONObject("done"); for (q in Arena.QUESTS) if (q.daily) d.remove(q.id) }
        return o
    }
    private fun save(app: App, o: JSONObject) { app.prefs.state("arena", o.toString()); app.changed("arena") }
    /** Counts something that really happened and pays out the quests it completes. */
    @Synchronized fun add(app: App, metric: String, n: Int = 1, xp: Int = 0) {
        val o = load(app); for (k in listOf("total", "today")) { val m = o.getJSONObject(k); m.put(metric, m.optInt(metric) + n) }
        var points = o.optInt("xp") + xp + Arena.reward(metric, o.getJSONObject("today").optInt(metric)); val done = o.getJSONObject("done")
        for (q in Arena.QUESTS) if (q.metric == metric && !done.has(q.id) && count(o, q) >= q.goal) { done.put(q.id, true); points += q.xp; app.toast((if (app.nl) "Quest gehaald: " else "Quest done: ") + (if (app.nl) q.nl else q.en) + " +${q.xp} XP") }
        val up = Arena.level(points) > Arena.level(o.optInt("xp")); o.put("xp", points); save(app, o); if (up) app.toast(if (app.nl) "Niveau ${Arena.level(points)}!" else "Level ${Arena.level(points)}!"); if (up) app.io { gifts(app) }
    }
    /** Puts the present skills of the reached levels in, once; a skill the user removed stays away. */
    @Synchronized fun gifts(app: App) {
        val level = Arena.level(load(app).optInt("xp")); val had = app.prefs.state("arena.gifts").split(',').filter { it.isNotEmpty() }.toMutableSet()
        for ((from, id) in Arena.GIFTS) {
            if (level < from || id in had || app.skills[id] != null) continue
            val bundle = app.skills.market().firstOrNull { it.getJSONObject("manifest").getString("id") == id } ?: continue
            try { app.skills.install(JSONObject(bundle.toString()), "beloning"); had += id; app.prefs.state("arena.gifts", had.joinToString(",")); app.toast((if (app.nl) "Cadeau: skill " else "Present: skill ") + bundle.getJSONObject("manifest").getString("name")) } catch (e: Exception) { android.util.Log.w("JARVIS", "Cadeau-skill $id", e) }
        }
    }
    private fun count(o: JSONObject, q: Arena.Quest) = o.getJSONObject(if (q.daily) "today" else "total").optInt(q.metric)
    class View(val xp: Int, val wins: Int, val quests: List<Triple<Arena.Quest, Int, Boolean>>)
    @Synchronized fun view(app: App): View { val o = load(app); return View(o.optInt("xp"), o.getJSONObject("total").optInt("wins"), Arena.QUESTS.map { q -> Triple(q, minOf(count(o, q), q.goal), o.getJSONObject("done").has(q.id)) }) }

    private fun list(app: App, key: String): List<Arena.Question> = try { val a = org.json.JSONArray(app.prefs.state(key).ifEmpty { "[]" }); (0 until a.length()).map { a.getJSONObject(it).let { x -> Arena.Question(x.getString("c"), x.getString("q"), x.getString("a"), x.optString("h")) } } } catch (e: Exception) { emptyList() }
    private fun keep(app: App, key: String, l: List<Arena.Question>) = app.prefs.state(key, org.json.JSONArray(l.takeLast(200).map { JSONObject().put("c", it.cat).put("q", it.q).put("a", it.a).put("h", it.how) }).toString())
    fun lessons(app: App) = list(app, "arena.lessons")
    @Synchronized fun learn(app: App, q: Arena.Question) { keep(app, "arena.lessons", lessons(app).filter { it.q != q.q } + q) }
    fun forget(app: App) { app.prefs.state("arena.lessons", "[]") }
    /** Skills made per AI: name to number. */
    fun makers(app: App): List<Pair<String, Int>> = try { val o = JSONObject(app.prefs.state("arena.makers").ifEmpty { "{}" }); o.keys().asSequence().map { it to o.getInt(it) }.toList().sortedByDescending { it.second } } catch (e: Exception) { emptyList() }
    @Synchronized fun made(app: App, ai: String) { if (ai.isEmpty()) return; val o = JSONObject(app.prefs.state("arena.makers").ifEmpty { "{}" }); o.put(ai, o.optInt(ai) + 1); app.prefs.state("arena.makers", o.toString()) }
}
