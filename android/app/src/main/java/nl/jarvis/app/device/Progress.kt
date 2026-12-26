package nl.jarvis.app.device

import nl.jarvis.app.App
import nl.jarvis.app.logic.Arena
import nl.jarvis.app.logic.MyAI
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
    fun lessons(app: App) = list(app, "arena.lessons"); fun own(app: App) = list(app, "arena.own")
    @Synchronized fun learn(app: App, q: Arena.Question) { keep(app, "arena.lessons", lessons(app).filter { it.q != q.q } + q) }
    @Synchronized fun addOwn(app: App, q: String, a: String) { keep(app, "arena.own", own(app).filter { it.q != q } + Arena.Question("eigen", q, a, "")); add(app, "own") }
    fun forget(app: App) { app.prefs.state("arena.lessons", "[]") }
}

/** The AI the user teaches: its name, facts and tricks. Stored on this phone only. */
object Mine {
    private fun load(app: App): org.json.JSONObject = try { org.json.JSONObject(app.prefs.state("myai").ifEmpty { "{}" }) } catch (e: Exception) { org.json.JSONObject() }
    private fun save(app: App, o: org.json.JSONObject) { app.prefs.state("myai", o.toString()); app.changed("arena") }
    fun name(app: App): String = load(app).optString("name").ifEmpty { if (app.nl) "Mijn AI" else "My AI" }
    fun rename(app: App, v: String) = save(app, load(app).put("name", v.trim().take(30)))
    fun facts(app: App): List<MyAI.Fact> { val a = load(app).optJSONArray("facts") ?: return emptyList(); return (0 until a.length()).map { a.getJSONObject(it).let { f -> MyAI.Fact(f.getString("q"), f.getString("a")) } } }
    private fun keep(app: App, l: List<MyAI.Fact>) = save(app, load(app).put("facts", org.json.JSONArray(l.takeLast(500).map { org.json.JSONObject().put("q", it.q).put("a", it.a) })))
    @Synchronized fun teach(app: App, q: String, a: String) = keep(app, facts(app).filter { !it.q.equals(q, true) } + MyAI.Fact(q, a))
    fun taught(app: App): Map<String, Int> { val t = load(app).optJSONObject("tricks") ?: return emptyMap(); return MyAI.TRICKS.associate { it.id to t.optInt(it.id) } }
    @Synchronized fun example(app: App, trick: String) { val o = load(app); val t = o.optJSONObject("tricks") ?: org.json.JSONObject(); t.put(trick, t.optInt(trick) + 1); save(app, o.put("tricks", t)) }
    fun game(app: App): nl.jarvis.app.logic.Tic {
        val t = nl.jarvis.app.logic.Tic(); try { val o = org.json.JSONObject(app.prefs.state("myai.tic").ifEmpty { "{}" }); t.games = o.optInt("games"); val m = o.optJSONObject("m"); if (m != null) for (k in m.keys()) { val a = m.getJSONArray(k); t.memory[k] = IntArray(9) { a.getInt(it) } } } catch (e: Exception) { }
        return t
    }
    fun keep(app: App, t: nl.jarvis.app.logic.Tic) { val m = org.json.JSONObject(); for ((k, v) in t.memory) m.put(k, org.json.JSONArray(v.toList())); app.prefs.state("myai.tic", org.json.JSONObject().put("games", t.games).put("m", m).toString()) }
    fun answer(app: App, q: String): String? = MyAI.answer(q, facts(app), taught(app))
    /** The own conversation, apart from JARVIS: (true when the user said it, what was said). */
    val talk = ArrayList<Pair<Boolean, String>>()
    fun say(app: App, q: String): String {
        val a = answer(app, q) ?: if (app.nl) "Hmm… dat weet ik nog niet. Leer je het me?" else "Hmm… I don't know that yet. Will you teach me?"
        synchronized(talk) { talk.add(true to q); talk.add(false to a); while (talk.size > 40) talk.removeAt(0) }; app.changed("arena"); return a
    }
    fun auto(app: App) = load(app).optBoolean("auto")
    fun setAuto(app: App, v: Boolean) = save(app, load(app).put("auto", v))
    /** What it did on its own last time. */
    fun log(app: App): String = load(app).optString("log")
    @Synchronized fun setLog(app: App, v: String) = save(app, load(app).put("log", v))
    fun reset(app: App) { app.prefs.state("myai.tic", ""); save(app, org.json.JSONObject().put("name", load(app).optString("name"))) }
}
