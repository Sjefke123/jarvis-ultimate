package nl.jarvis.app.device

import nl.jarvis.app.App
import nl.jarvis.app.ai.Local
import nl.jarvis.app.logic.Arena
import nl.jarvis.app.logic.PhoneModel
import nl.jarvis.app.net.*
import org.json.JSONArray

/** Lets a model that runs on this phone answer questions. Nothing is sent anywhere. */
class Trainer(private val app: App) {
    @Volatile var stop = false
    fun models(): List<PhoneModel> = if (app.local.available) app.local.installed() else emptyList()
    class Score(val right: Int, val total: Int, val seconds: Int)
    private fun ask(m: PhoneModel, q: Arena.Question, lessons: List<Arena.Question>): String {
        val msgs = JSONArray().put(obj("role" to "system", "content" to "Beantwoord de vraag. Geef alleen het antwoord, zonder uitleg."))
        for (e in Arena.examples(q, lessons)) msgs.put(obj("role" to "user", "content" to e.q)).put(obj("role" to "assistant", "content" to (if (e.how.isEmpty()) "" else e.how + " ") + "Antwoord: ${e.a}"))
        msgs.put(obj("role" to "user", "content" to q.q))
        return app.local.use { app.local.provider(m, app.local.limits()).chat(m.id, msgs, null, 120, 0.1, Local.NO_THINK) {} }.text
    }
    /** @param learn keep what went wrong as a lesson; [each] reports every question as it is answered */
    /** Who is in the ring: the own AI or a model on the phone. */
    class Fighter(val name: String, val model: PhoneModel?)
    fun fighters(): List<Fighter> = listOf(Fighter(Mine.name(app), null)) + models().map { Fighter(it.name, it) }
    fun run(f: Fighter, questions: List<Arena.Question>, learn: Boolean, each: (Int, Arena.Question, String, Boolean) -> Unit): Score {
        val lessons = Progress.lessons(app); val start = System.currentTimeMillis(); var right = 0; var done = 0
        for ((i, q) in questions.withIndex()) {
            if (stop) break
            val a = (f.model?.let { ask(it, q, lessons) } ?: Mine.answer(app, q.q) ?: "?").trim(); val ok = Arena.correct(q.a, a); done++
            if (ok) { right++; if (learn) Progress.add(app, "correct", xp = 2) } else if (learn && f.model != null) Progress.learn(app, q)
            each(i, q, a, ok)
        }
        return Score(right, done, ((System.currentTimeMillis() - start) / 1000).toInt())
    }
}
