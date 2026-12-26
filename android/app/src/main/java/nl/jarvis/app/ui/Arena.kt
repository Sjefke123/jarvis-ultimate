package nl.jarvis.app.ui

import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.device.Progress
import nl.jarvis.app.device.Trainer
import nl.jarvis.app.logic.Arena
import nl.jarvis.app.logic.PhoneModel

/** Levels and quests, training the model on this phone, and fights. */
class ArenaScreen(m: MainActivity) : Screen(m) {
    override val title get() = t("Arena en quests", "Arena and quests"); private lateinit var head: LinearLayout; private lateinit var body: LinearLayout
    private val trainer = Trainer(app); @Volatile private var busy = false
    private fun set(k: String, d: String) = app.prefs.state("arena.set.$k").ifEmpty { d }
    private fun keep(k: String, v: String) = app.prefs.state("arena.set.$k", v)
    private var level get() = set("level", "2").toInt(); set(v) = keep("level", v.toString())
    private var count get() = set("count", "10").toInt(); set(v) = keep("count", v.toString())
    private var auto get() = set("auto", "0") == "1"; set(v) = keep("auto", if (v) "1" else "0")
    private var cats get() = set("cats", Arena.CATS.joinToString(",")).split(',').filter { it.isNotEmpty() }; set(v) = keep("cats", v.joinToString(","))
    private var chosen get() = set("model", ""); set(v) = keep("model", v)
    private fun model(): PhoneModel? = trainer.models().let { l -> l.firstOrNull { it.id == chosen } ?: trainer.default() }

    override fun build(): View { head = ui.col(gap = 10); body = ui.col(gap = 10); top(); menu(); return ui.page(head, body).first }
    override fun hidden() { trainer.stop = true }
    private fun top() {
        val v = Progress.view(app); val l = Arena.level(v.xp)
        head.swap(ui.card(ui.text(t("Niveau $l · ${Arena.rank(v.wins, true)}", "Level $l · ${Arena.rank(v.wins, false)}"), 20, C.BRIGHT, true), ui.note(t("${v.xp} XP · nog ${Arena.need(l) - v.xp} tot niveau ${l + 1} · ${v.wins} gewonnen", "${v.xp} XP · ${Arena.need(l) - v.xp} to level ${l + 1} · ${v.wins} won")), gap = 4))
    }
    private fun quests(daily: Boolean): View = ui.group(*Progress.view(app).quests.filter { it.first.daily == daily }.map { (q, n, done) -> ui.item(if (done) R.drawable.ic_check else R.drawable.ic_zap, t(q.nl, q.en), if (done) t("Gehaald", "Done") else "$n / ${q.goal} · +${q.xp} XP") }.toTypedArray())

    private fun menu() {
        busy = false; top(); val m = model()
        val v = ArrayList<View>()
        v += ui.section(t("Quests van vandaag", "Today's quests")); v += quests(true); v += ui.section(t("Missies", "Missions")); v += quests(false)
        v += ui.section(t("Jouw model", "Your model"))
        if (m == null) { v += ui.note(t("Trainen en vechten gebeurt met een model op deze telefoon. Haal er eerst een op.", "Training and fighting use a model on this phone. Fetch one first.")); v += ui.button(t("Model ophalen", "Fetch a model")) { this.m.open(ModelsScreen(this.m)) } }
        else {
            val all = trainer.models()
            v += ui.group(ui.item(R.drawable.ic_cpu, m.name, if (all.size > 1) t("Tik om een ander te kiezen", "Tap to choose another") else t("Op deze telefoon", "On this phone")) { if (all.size > 1) ui.choose(t("Jouw model", "Your model"), all.map { Triple(it.name, "${it.mb} MB", it.id == m.id) }) { i -> chosen = all[i].id; menu() } })
        }
        v += ui.section(t("Instellingen van de vragen", "Question settings"))
        v += ui.col(*(Arena.CATS.map { c -> ui.switchItem(0, when (c) { "rekenen" -> t("Rekenen", "Maths"); "logica" -> t("Logica", "Logic"); else -> t("Woorden", "Words") }, "", c in cats) { on -> cats = if (on) cats + c else (cats - c).ifEmpty { listOf(c) } } }.toTypedArray()))
        v += ui.slider(t("Hoe moeilijk", "How hard"), 1, 5, level, { n -> t("Niveau $n van 5", "Level $n of 5") }) { level = it }
        v += ui.slider(t("Aantal vragen", "Number of questions"), 5, 50, count, { "$it" }) { count = it }
        if (m != null) {
            v += ui.group(ui.switchItem(R.drawable.ic_refresh, t("Auto: blijf trainen", "Auto: keep training"), t("Tot je op Stoppen tikt of de batterij laag is", "Until you tap Stop or the battery is low"), auto) { auto = it })
            v += ui.button(t("Trainen", "Train"), icon = R.drawable.ic_zap) { train(m) }
            v += ui.section(t("Vechten", "Fight"))
            v += ui.button(t("Tegen de Leerling (4 van 10)", "Against the Student (4 of 10)"), false) { boss(m, t("Leerling", "Student"), 4) }
            v += ui.button(t("Tegen de Meester (7 van 10)", "Against the Master (7 of 10)"), false) { boss(m, t("Meester", "Master"), 7) }
            v += ui.button(t("Tegen de Kampioen (9 van 10)", "Against the Champion (9 of 10)"), false) { boss(m, t("Kampioen", "Champion"), 9) }
            if (trainer.models().size > 1) v += ui.button(t("Mijn modellen tegen elkaar", "My models against each other"), false) { duel(m) }
            v += ui.button(t("Maak mijn vechtkaart", "Make my fight card"), false, icon = R.drawable.ic_link) { share(m) }
            val paste = ui.field(t("Plak hier de kaart van een vriend", "Paste a friend's card here"), multi = true)
            v += paste; v += ui.button(t("Vecht tegen deze kaart", "Fight this card"), false) { val c = Arena.read(paste.text.toString()); if (c == null) app.toast(t("Dit is geen hele vechtkaart.", "This is not a whole fight card.")) else friend(m, c) }
        }
        v += ui.section(t("Eigen vragen en lessen", "Your questions and lessons"))
        val q = ui.field(t("Jouw vraag", "Your question")); val a = ui.field(t("Het goede antwoord (kort)", "The right answer (short)"))
        v += q; v += a; v += ui.button(t("Vraag toevoegen", "Add question"), false) { if (q.text.isBlank() || a.text.isBlank()) app.toast(t("Vul de vraag en het antwoord in.", "Enter the question and the answer.")) else { Progress.addOwn(app, q.text.toString().trim(), a.text.toString().trim()); q.setText(""); a.setText(""); app.toast(t("Toegevoegd. Hij zit in de training.", "Added. It is part of the training.")); menu() } }
        v += ui.note(t("${Progress.own(app).size} eigen vragen · ${Progress.lessons(app).size} lessen. Trainen verandert het modelbestand niet: fouten worden voorbeelden die het model de volgende keer meekrijgt. Alles blijft op deze telefoon.", "${Progress.own(app).size} own questions · ${Progress.lessons(app).size} lessons. Training does not change the model file: mistakes become examples the model gets next time. Everything stays on this phone."))
        if (Progress.lessons(app).isNotEmpty()) v += ui.button(t("Lessen wissen", "Clear lessons"), false, danger = true) { ui.confirm(t("Lessen wissen?", "Clear lessons?"), t("Het model begint weer zonder voorbeelden.", "The model starts without examples again."), t("Wissen", "Clear"), true) { Progress.forget(app); menu() } }
        body.swap(*v.toTypedArray())
    }

    private fun questions(seed: Int, mine: Boolean): List<Arena.Question> {
        val made = Arena.set(seed, level, count, cats); return if (!mine) made else (Progress.own(app).shuffled().take(count / 2) + made).take(count)
    }
    /** Runs a round while the screen shows each question; [after] gets the score. */
    private fun play(m: PhoneModel, qs: List<Arena.Question>, learn: Boolean, title: String, after: (Trainer.Score) -> Unit) {
        if (busy) return; busy = true; trainer.stop = false
        val line = ui.text(t("Het model wordt gestart…", "Starting the model…"), 16, C.TEXT, true); val log = ui.col(gap = 8)
        body.swap(ui.text(title, 18, C.BRIGHT, true), line, ui.button(t("Stoppen", "Stop"), false) { trainer.stop = true; app.toast(t("Stopt na deze vraag.", "Stops after this question.")) }, log)
        load({ trainer.run(m, qs, learn) { i, q, got, ok -> app.main.post { line.text = t("Vraag ${i + 1} van ${qs.size}", "Question ${i + 1} of ${qs.size}"); log.addView(ui.card(ui.note(q.q), ui.text((if (ok) "✓ " else "✗ ") + got.take(80) + if (ok) "" else t("  (goed: ${q.a})", "  (right: ${q.a})"), 15, if (ok) C.BRIGHT else C.WARN), gap = 2), 0) } } },
            { busy = false; app.toast(it); menu() }) { s -> busy = false; after(s) }
    }
    private fun result(text: String, sub: String, again: () -> Unit) { top(); body.swap(ui.card(ui.text(text, 20, C.BRIGHT, true), ui.note(sub), gap = 6), ui.button(t("Nog een keer", "Again")) { again() }, ui.button(t("Terug", "Back"), false) { menu() }) }
    private fun train(m: PhoneModel, rounds: Int = 1, right: Int = 0, total: Int = 0) {
        play(m, questions((System.nanoTime() % 1_000_000_000).toInt(), true), true, t("Training, ronde $rounds", "Training, round $rounds")) { s ->
            val r = right + s.right; val n = total + s.total
            if (auto && !trainer.stop && app.battery().let { it.charging || it.level > 30 }) train(m, rounds + 1, r, n)
            else result(t("$r van $n goed", "$r of $n right"), t("${Progress.lessons(app).size} lessen onthouden voor de volgende keer.", "${Progress.lessons(app).size} lessons remembered for next time.")) { train(m) }
        }
    }
    private fun finish(outcome: Int, text: String, again: () -> Unit) {
        Progress.add(app, "battles"); if (outcome > 0) Progress.add(app, "wins", xp = 50)
        result(when { outcome > 0 -> t("Gewonnen!", "You win!"); outcome < 0 -> t("Verloren", "You lose"); else -> t("Gelijk", "A draw") }, text, again)
    }
    private fun boss(m: PhoneModel, name: String, of10: Int) {
        val n = 10; val want = of10; play(m, Arena.set((System.nanoTime() % 1_000_000_000).toInt(), level, n, cats), false, t("Gevecht tegen de $name", "Fight against the $name")) { s ->
            if (s.total < n) return@play menu(); finish(Arena.winner(s.right, 1, want, 1), t("Jij ${s.right}, $name $want. Te weinig? Train eerst.", "You ${s.right}, $name $want. Not enough? Train first.")) { boss(m, name, of10) }
        }
    }
    private fun duel(m: PhoneModel) {
        val others = trainer.models().filter { it.id != m.id }
        ui.choose(t("Tegen welk model?", "Against which model?"), others.map { Triple(it.name, "${it.mb} MB", false) }) { i ->
            val o = others[i]; val qs = Arena.set((System.nanoTime() % 1_000_000_000).toInt(), level, count, cats)
            play(m, qs, false, m.name) { a -> if (a.total < qs.size) return@play menu(); play(o, qs, false, o.name) { b -> if (b.total < qs.size) menu() else finish(Arena.winner(a.right, a.seconds, b.right, b.seconds), "${m.name}: ${a.right} (${a.seconds} s)\n${o.name}: ${b.right} (${b.seconds} s)") { duel(m) } } }
        }
    }
    private fun share(m: PhoneModel) {
        val seed = (System.nanoTime() % 1_000_000_000).toInt(); val qs = Arena.set(seed, level, count, cats)
        play(m, qs, false, t("Je vechtkaart wordt gemaakt", "Making your fight card")) { s ->
            if (s.total < qs.size) return@play menu()
            val card = Arena.write(Arena.Card(seed, level, count, cats, s.right, s.seconds, app.prefs.userName.ifEmpty { m.name }))
            body.swap(ui.card(ui.text(t("${s.right} van ${s.total} goed", "${s.right} of ${s.total} right"), 20, C.BRIGHT, true), ui.note(t("Stuur deze kaart zelf naar een vriend. Daarin staan alleen de score, de tijd, de instellingen en je naam.", "Send this card to a friend yourself. It only holds the score, the time, the settings and your name.")), gap = 6),
                ui.button(t("Kaart delen", "Share card"), icon = R.drawable.ic_send) { this.m.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, card), t("Delen", "Share"))) }, ui.button(t("Terug", "Back"), false) { menu() })
        }
    }
    private fun friend(m: PhoneModel, c: Arena.Card) {
        val qs = Arena.set(c.seed, c.level, c.count, c.cats)
        play(m, qs, false, t("Gevecht tegen ${c.name}", "Fight against ${c.name}")) { s ->
            if (s.total < qs.size) return@play menu(); finish(Arena.winner(s.right, s.seconds, c.score, c.seconds), t("Jij: ${s.right} (${s.seconds} s)\n${c.name}: ${c.score} (${c.seconds} s)", "You: ${s.right} (${s.seconds} s)\n${c.name}: ${c.score} (${c.seconds} s)")) { friend(m, c) }
        }
    }
}
