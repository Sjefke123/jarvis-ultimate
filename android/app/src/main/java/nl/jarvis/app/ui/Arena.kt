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
    private fun model(): PhoneModel? = trainer.models().let { l -> l.firstOrNull { it.id == chosen } ?: l.maxByOrNull { it.quality } }

    private var page = "niveaus"
    override fun build(): View { head = ui.col(gap = 10); body = ui.col(gap = 10); top(); menu(); app.io { Progress.gifts(app) }; return ui.page(head, body).first }
    override fun hidden() { trainer.stop = true; round++ }
    /** Grows when a screen changes, so a running auto-trainer of the old screen stops. */
    private var round = 0
    private fun floor(l: Int) = if (l <= 1) 0 else Arena.need(l - 1)
    private fun level() = Arena.level(Progress.view(app).xp)
    private fun seed() = (System.nanoTime() % 1_000_000_000).toInt()
    private fun bar(pct: Int): View = android.widget.ProgressBar(m, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = pct.coerceIn(0, 100); progressTintList = android.content.res.ColorStateList.valueOf(C.ACCENT) }
    private fun top() {
        val v = Progress.view(app); val l = Arena.level(v.xp)
        head.swap(ui.card(ui.text(t("Niveau $l · ${Arena.rank(v.wins, true, l)}", "Level $l · ${Arena.rank(v.wins, false, l)}"), 20, C.BRIGHT, true), bar((v.xp - floor(l)) * 100 / (Arena.need(l) - floor(l))),
            ui.note(t("${v.xp} XP · nog ${Arena.need(l) - v.xp} tot niveau ${l + 1}", "${v.xp} XP · ${Arena.need(l) - v.xp} to level ${l + 1}")), gap = 6))
    }
    private fun tabs(): View {
        val all = listOf("niveaus" to t("Niveaus", "Levels"), "spelen" to t("Spelen", "Play"), "vechten" to t("Vechten", "Fight"))
        return ui.col(*all.chunked(2).map { pair -> ui.row(*pair.map { (id, name) -> ui.grow(ui.chip(name, page == id) { page = id; menu() }) }.toTypedArray(), gap = 8) }.toTypedArray(), gap = 8)
    }
    private fun menu() {
        busy = false; round++; top()
        val v = ArrayList<View>(); v += tabs()
        when (page) { "spelen" -> games(v); "vechten" -> fights(v); else -> levels(v) }
        body.swap(*v.toTypedArray())
    }

    // ---- levels and quests -------------------------------------------------------------------------------------------------
    private fun quests(daily: Boolean): View = ui.group(*Progress.view(app).quests.filter { it.first.daily == daily }.map { (q, n, done) -> ui.item(if (done) R.drawable.ic_check else R.drawable.ic_zap, t(q.nl, q.en), if (done) t("Gehaald", "Done") else "$n / ${q.goal} · +${q.xp} XP") }.toTypedArray())
    private fun levels(v: ArrayList<View>) {
        val l = level()
        v += ui.section(t("Quests van vandaag", "Today's quests")); v += quests(true)
        v += ui.section(t("Missies", "Missions")); v += quests(false)
        v += ui.section(t("Niveaus van je AI's", "Levels of your AIs"))
        val makers = Progress.makers(app)
        v += if (makers.isEmpty()) ui.note(t("Elke AI (op je telefoon of online) krijgt een niveau voor elke skill die hij maakt en die zijn tests haalt.", "Each AI (on your phone or online) gains a level for skills it makes that pass their tests.")) else ui.group(*makers.map { (ai, n) -> ui.item(R.drawable.ic_cpu, ai, t("Niveau ${Arena.level(n * 40)} · $n skills gemaakt", "Level ${Arena.level(n * 40)} · $n skills made")) }.toTypedArray())
        v += ui.button(t("Skillwinkel en skills maken", "Skill store and making skills"), icon = R.drawable.ic_puzzle) { m.open(SkillsScreen(m)) }
        v += ui.section(t("Wat je per niveau krijgt", "What each level gives"))
        v += ui.group(*Arena.STEPS.map { s -> ui.item(if (l >= s.level) R.drawable.ic_check else R.drawable.ic_lock, t("Niveau ${s.level}", "Level ${s.level}"), t(s.nl, s.en), tint = if (l >= s.level) C.ACCENT else C.MUTED) }.toTypedArray())
    }

    // ---- playing and training -------------------------------------------------------------------------------------------------
    private fun games(v: ArrayList<View>) {
        val top = Arena.hardest(level())
        v += ui.button(t("Speel zelf: 10 vragen", "Play yourself: 10 questions"), icon = R.drawable.ic_zap) { self(0, 0, Arena.set(seed(), minOf(this.level, top), 10, cats)) }
        v += ui.section(t("Instellingen van de vragen", "Question settings"))
        v += ui.col(*(Arena.CATS.map { c -> ui.switchItem(0, when (c) { "rekenen" -> t("Rekenen", "Maths"); "logica" -> t("Logica", "Logic"); else -> t("Woorden", "Words") }, "", c in cats) { on -> cats = if (on) cats + c else (cats - c).ifEmpty { listOf(c) } } }.toTypedArray()))
        v += ui.slider(t("Hoe moeilijk", "How hard"), 1, top, minOf(this.level, top), { n -> t("Moeilijkheid $n van 5", "Difficulty $n of 5") }) { this.level = it }
        v += ui.slider(t("Aantal vragen", "Number of questions"), 5, 50, count, { "$it" }) { count = it }
        v += ui.section(t("Echt model op je telefoon trainen", "Train a real model on your phone"))
        val m = model()
        if (m == null) { v += ui.note(t("Haal eerst een model op. Dan krijgt het van zijn fouten voorbeelden, en scoort het beter.", "Fetch a model first. It then gets examples of its mistakes and scores better.")); v += ui.button(t("Model ophalen", "Fetch a model"), false) { this.m.open(ModelsScreen(this.m)) } }
        else {
            v += ui.group(ui.item(R.drawable.ic_cpu, m.name, t("Tik om een ander te kiezen", "Tap to choose another")) { val all = trainer.models(); ui.choose(t("Welk model?", "Which model?"), all.map { Triple(it.name, "${it.mb} MB", it.id == m.id) }) { i -> chosen = all[i].id; menu() } }, ui.switchItem(R.drawable.ic_refresh, t("Auto: blijf trainen", "Auto: keep training"), t("Tot je stopt of de batterij laag is", "Until you stop or the battery is low"), auto) { auto = it })
            v += ui.button(t("Model trainen", "Train the model")) { train(Trainer.Fighter(m.name, m)) }
            v += ui.note(t("${Progress.lessons(app).size} lessen. Het modelbestand verandert niet; fouten worden voorbeelden.", "${Progress.lessons(app).size} lessons. The model file does not change; mistakes become examples."))
            if (Progress.lessons(app).isNotEmpty()) v += ui.button(t("Lessen wissen", "Clear lessons"), false, danger = true) { Progress.forget(app); menu() }
        }
    }
    /** The user answers the questions: points without any model. */
    private fun self(i: Int, right: Int, qs: List<Arena.Question>) {
        round++; top(); if (i >= qs.size) return result(t("$right van ${qs.size} goed", "$right of ${qs.size} right"), t("Elk goed antwoord geeft XP.", "Every right answer gives XP.")) { self(0, 0, Arena.set(seed(), minOf(this.level, Arena.hardest(level())), 10, cats)) }
        val q = qs[i]; val a = ui.field(t("Jouw antwoord", "Your answer"))
        body.swap(ui.note(t("Vraag ${i + 1} van ${qs.size}", "Question ${i + 1} of ${qs.size}")), ui.text(q.q, 20, C.TEXT, true), a,
            ui.button(t("Controleren", "Check")) {
                if (a.text.isBlank()) app.toast(t("Vul eerst een antwoord in.", "Enter an answer first.")) else {
                    val ok = Arena.correct(q.a, a.text.toString()); if (ok) Progress.add(app, "self"); top()
                    body.swap(ui.card(ui.text(if (ok) t("✓ Goed!", "✓ Right!") else t("✗ Het is ${q.a}", "✗ It is ${q.a}"), 20, if (ok) C.BRIGHT else C.WARN, true), ui.note(q.how), gap = 6), ui.button(t("Volgende", "Next")) { self(i + 1, right + if (ok) 1 else 0, qs) }, ui.button(t("Stoppen", "Stop"), false) { menu() })
                }
            }, ui.button(t("Stoppen", "Stop"), false) { menu() })
    }

    // ---- rounds and fights -------------------------------------------------------------------------------------------------
    /** Runs a round while the screen shows each question; [after] gets the score. */
    private fun play(f: Trainer.Fighter, qs: List<Arena.Question>, learn: Boolean, title: String, after: (Trainer.Score) -> Unit) {
        if (busy) return; busy = true; trainer.stop = false; val me = ++round
        val line = ui.text(t("Even wachten…", "One moment…"), 16, C.TEXT, true); val log = ui.col(gap = 8)
        body.swap(ui.text(title, 18, C.BRIGHT, true), line, ui.button(t("Stoppen", "Stop"), false) { trainer.stop = true }, log)
        load({ trainer.run(f, qs, learn) { i, q, got, ok -> app.main.post { line.text = t("Vraag ${i + 1} van ${qs.size}", "Question ${i + 1} of ${qs.size}"); log.addView(ui.card(ui.note(q.q), ui.text((if (ok) "✓ " else "✗ ") + got.take(80) + if (ok) "" else t("  (goed: ${q.a})", "  (right: ${q.a})"), 15, if (ok) C.BRIGHT else C.WARN), gap = 2), 0) } } },
            { busy = false; app.toast(it); menu() }) { s -> busy = false; if (me == round) after(s) }
    }
    private fun result(text: String, sub: String, again: () -> Unit) { top(); body.swap(ui.card(ui.text(text, 20, C.BRIGHT, true), ui.note(sub), gap = 6), ui.button(t("Nog een keer", "Again")) { again() }, ui.button(t("Terug", "Back"), false) { menu() }) }
    private fun train(f: Trainer.Fighter, rounds: Int = 1, right: Int = 0, total: Int = 0) {
        val qs = Arena.set(seed(), minOf(level, Arena.hardest(level())), count, cats)
        play(f, qs, true, t("Training, ronde $rounds", "Training, round $rounds")) { s ->
            val r = right + s.right; val n = total + s.total
            if (auto && !trainer.stop && app.battery().let { it.charging || it.level > 30 }) train(f, rounds + 1, r, n)
            else result(t("$r van $n goed", "$r of $n right"), t("${Progress.lessons(app).size} lessen onthouden.", "${Progress.lessons(app).size} lessons remembered.")) { train(f) }
        }
    }
    private fun finish(outcome: Int, text: String, again: () -> Unit) {
        Progress.add(app, "battles"); if (outcome > 0) Progress.add(app, "wins", xp = 50)
        result(when { outcome > 0 -> t("Gewonnen!", "You win!"); outcome < 0 -> t("Verloren", "You lose"); else -> t("Gelijk", "A draw") }, text, again)
    }
    private fun fighter(): Trainer.Fighter? = trainer.fighters().let { all -> all.firstOrNull { it.model.id == set("fighter", "") } ?: all.firstOrNull() }
    private fun fights(v: ArrayList<View>) {
        val now = level(); val f = fighter()
        if (f == null) { v += ui.note(t("Vechten gebeurt met een model op deze telefoon. Haal er eerst een op.", "Fighting uses a model on this phone. Fetch one first.")); v += ui.button(t("Model ophalen", "Fetch a model")) { m.open(ModelsScreen(m)) }; return }
        v += ui.group(ui.item(R.drawable.ic_brain, t("Vechter: ${f.name}", "Fighter: ${f.name}"), t("Tik om te kiezen", "Tap to choose")) { val all = trainer.fighters(); ui.choose(t("Wie vecht?", "Who fights?"), all.map { Triple(it.name, "${it.model.mb} MB", it.name == f.name) }) { i -> keep("fighter", all[i].model.id); menu() } })
        v += ui.section(t("Tegen een baas", "Against a boss"))
        for (b in Arena.BOSSES) v += if (now >= b.from) ui.button(t("${b.nl} (${b.right} van 10)", "${b.en} (${b.right} of 10)"), false) { boss(f, b) } else ui.note(t("🔒 ${b.nl}: vanaf niveau ${b.from}", "🔒 ${b.en}: from level ${b.from}"))
        v += ui.section(t("Tegen een vriend", "Against a friend"))
        v += ui.button(t("Maak mijn vechtkaart", "Make my fight card"), false, icon = R.drawable.ic_link) { share(f) }
        val paste = ui.field(t("Plak hier de kaart van een vriend", "Paste a friend's card here"), multi = true)
        v += paste; v += ui.button(t("Vecht tegen deze kaart", "Fight this card"), false) { val c = Arena.read(paste.text.toString()); if (c == null) app.toast(t("Dit is geen hele vechtkaart.", "This is not a whole fight card.")) else friend(f, c) }
        v += ui.note(t("Jij stuurt de kaart zelf. JARVIS maakt geen verbinding met anderen.", "You send the card yourself. JARVIS connects to nobody."))
    }
    private fun boss(f: Trainer.Fighter, b: Arena.Boss) {
        val name = t(b.nl, b.en)
        play(f, Arena.set(seed(), minOf(level, Arena.hardest(level())), 10, cats), false, t("Gevecht tegen de $name", "Fight against the $name")) { s ->
            if (s.total < 10) return@play menu(); finish(Arena.winner(s.right, 1, b.right, 1), t("${f.name} ${s.right}, $name ${b.right}. Te weinig? Train eerst.", "${f.name} ${s.right}, $name ${b.right}. Not enough? Train first.")) { boss(f, b) }
        }
    }
    private fun share(f: Trainer.Fighter) {
        val s0 = seed(); val lv = minOf(level, Arena.hardest(level())); val n = count; val c = cats; val qs = Arena.set(s0, lv, n, c)
        play(f, qs, false, t("Je vechtkaart wordt gemaakt", "Making your fight card")) { s ->
            if (s.total < qs.size) return@play menu()
            val card = Arena.write(Arena.Card(s0, lv, n, c, s.right, s.seconds, f.name))
            body.swap(ui.card(ui.text(t("${s.right} van ${s.total} goed", "${s.right} of ${s.total} right"), 20, C.BRIGHT, true), ui.note(t("Op de kaart staan alleen de score, de tijd, de instellingen en de naam van je vechter.", "The card only holds the score, the time, the settings and your fighter's name.")), gap = 6),
                ui.button(t("Kaart delen", "Share card"), icon = R.drawable.ic_send) { m.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, card), t("Delen", "Share"))) }, ui.button(t("Terug", "Back"), false) { menu() })
        }
    }
    private fun friend(f: Trainer.Fighter, c: Arena.Card) {
        val qs = Arena.set(c.seed, c.level, c.count, c.cats)
        play(f, qs, false, t("Gevecht tegen ${c.name}", "Fight against ${c.name}")) { s ->
            if (s.total < qs.size) return@play menu(); finish(Arena.winner(s.right, s.seconds, c.score, c.seconds), "${f.name}: ${s.right} (${s.seconds} s)\n${c.name}: ${c.score} (${c.seconds} s)") { friend(f, c) }
        }
    }
}
