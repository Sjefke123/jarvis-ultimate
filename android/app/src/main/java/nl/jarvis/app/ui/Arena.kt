package nl.jarvis.app.ui

import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.device.Mine
import nl.jarvis.app.device.Progress
import nl.jarvis.app.device.Trainer
import nl.jarvis.app.logic.Arena
import nl.jarvis.app.logic.MyAI
import nl.jarvis.app.logic.Tic
import nl.jarvis.app.voice.Talk
import nl.jarvis.app.service.TrainJob
import nl.jarvis.app.logic.PhoneModel

/** Levels and quests, the AI the user teaches, training and fights. */
class ArenaScreen(m: MainActivity, start: String = "niveaus") : Screen(m) {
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

    private var page = start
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
        val all = listOf("niveaus" to t("Niveaus", "Levels"), "ai" to t("Mijn AI", "My AI"), "spelen" to t("Spelen", "Play"), "vechten" to t("Vechten", "Fight"))
        return ui.col(*all.chunked(2).map { pair -> ui.row(*pair.map { (id, name) -> ui.grow(ui.chip(name, page == id) { page = id; menu() }) }.toTypedArray(), gap = 8) }.toTypedArray(), gap = 8)
    }
    private fun menu() {
        busy = false; talking = false; round++; top()
        val v = ArrayList<View>(); v += tabs()
        when (page) { "ai" -> myAi(v); "spelen" -> games(v); "vechten" -> fights(v); else -> levels(v) }
        body.swap(*v.toTypedArray())
    }

    // ---- levels and quests -------------------------------------------------------------------------------------------------
    private fun quests(daily: Boolean): View = ui.group(*Progress.view(app).quests.filter { it.first.daily == daily }.map { (q, n, done) -> ui.item(if (done) R.drawable.ic_check else R.drawable.ic_zap, t(q.nl, q.en), if (done) t("Gehaald", "Done") else "$n / ${q.goal} · +${q.xp} XP") }.toTypedArray())
    private fun levels(v: ArrayList<View>) {
        val l = level()
        v += ui.section(t("Quests van vandaag", "Today's quests")); v += quests(true)
        v += ui.section(t("Missies", "Missions")); v += quests(false)
        v += ui.section(t("Wat je per niveau krijgt", "What each level gives"))
        v += ui.group(*Arena.STEPS.map { s -> ui.item(if (l >= s.level) R.drawable.ic_check else R.drawable.ic_lock, t("Niveau ${s.level}", "Level ${s.level}"), t(s.nl, s.en), tint = if (l >= s.level) C.ACCENT else C.MUTED) }.toTypedArray())
    }

    // ---- my own AI ----------------------------------------------------------------------------------------------------------
    private var streak = 0
    private fun face(text: String, big: Int = 40): View = ui.text(text, big, C.BRIGHT, true).apply { gravity = android.view.Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER }
    /** A little hop, so the AI feels alive. */
    private fun hop(v: View) { v.translationY = 0f; v.animate().translationY(-ui.dp(14).toFloat()).scaleX(1.12f).scaleY(1.12f).setDuration(140).withEndAction { v.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(220).start() }.start() }
    private fun myAi(v: ArrayList<View>) {
        val name = Mine.name(app); val taught = Mine.taught(app); val facts = Mine.facts(app); val p = MyAI.points(taught, facts.size); val st = MyAI.stage(p); val next = MyAI.STAGES.firstOrNull { it.from > p }
        v += ui.section(t("Wie train je?", "Who are you training?"))
        v += ui.row(ui.grow(ui.chip(t("Mijn AI", "My AI"), target == "ai") { target = "ai"; menu() }), ui.grow(ui.chip(t("Model op telefoon", "Model on phone"), target == "model") { target = "model"; menu() }), gap = 8)
        if (target == "model") return modelTraining(v)
        val pet = face(st.face); pet.setOnClickListener { hop(pet) }
        v += ui.card(pet, face("$name · ${t(st.nl, st.en)}", 18), bar(if (next == null) 100 else (p - st.from) * 100 / (next.from - st.from)),
            ui.note(if (next == null) t("Helemaal volgroeid!", "Fully grown!") else t("Nog ${next.from - p} lessen tot ${next.nl}", "${next.from - p} more lessons to ${next.en}")), gap = 8)
        v += ui.note(t("Dit is jouw eigen AI. Hij staat los van de gewone JARVIS en weet alleen wat jij hem leert.", "This is your own AI. It is separate from the normal JARVIS and only knows what you teach it."))
        v += ui.button(t("⚡ Snelle les", "⚡ Quick lesson"), icon = R.drawable.ic_zap) { streak = 0; quick() }
        v += ui.button(t("Praat met $name", "Talk with $name"), false, icon = R.drawable.ic_chat) { chatWith() }
        v += ui.button(t("Speel boter, kaas en eieren", "Play noughts and crosses"), false, icon = R.drawable.ic_app) { tic() }
        v += ui.group(ui.switchItem(R.drawable.ic_refresh, t("Zelf trainen op de achtergrond", "Train by itself in the background"), t("Ongeveer elk kwartier één lesje en 200 potjes, ook als de app dicht is. Niet bij lage batterij. Geen XP.", "About every quarter hour one lesson and 200 games, also with the app closed. Not on low battery. No XP."), Mine.auto(app)) { on -> Mine.setAuto(app, on); TrainJob.plan(app); if (on) app.io { TrainJob.once(app); app.changed("arena") } })
        Mine.log(app).takeIf { it.isNotEmpty() }?.let { v += ui.note(it) }
        v += ui.section(t("Trucs", "Tricks"))
        v += ui.group(*MyAI.TRICKS.map { tr -> val n = taught[tr.id] ?: 0; val stars = "★".repeat(minOf(n, MyAI.NEEDED)) + "☆".repeat((MyAI.NEEDED - n).coerceAtLeast(0)); ui.item(if (n >= MyAI.NEEDED) R.drawable.ic_check else R.drawable.ic_zap, t(tr.nl, tr.en), if (n >= MyAI.NEEDED) t("$stars Kan hij", "$stars It can do this") else stars, ui.arrow()) { streak = 0; teach(tr) } }.toTypedArray())
        teacher(v)
        v += ui.section(t("Weetje leren", "Teach a fact"))
        val q = ui.field(t("Vraag, bijvoorbeeld: hoe heet mijn hond", "Question, for example: what is my dog called")); val a = ui.field(t("Antwoord", "Answer"))
        v += q; v += a; v += ui.button(t("Leer dit", "Teach this")) { if (q.text.isBlank() || a.text.isBlank()) app.toast(t("Vul allebei in.", "Fill in both.")) else { Mine.teach(app, q.text.toString().trim(), a.text.toString().trim()); Progress.add(app, "own"); app.toast(t("$name: ooh, dat onthoud ik!", "$name: ooh, I'll remember that!")); menu() } }
        v += ui.button(t("Naam veranderen", "Change name"), false) { val f = ui.field(t("Naam", "Name"), name); var d: android.app.Dialog? = null; d = ui.sheet(t("Hoe heet je AI?", "What is your AI called?"), f, ui.button(t("Opslaan", "Save")) { Mine.rename(app, f.text.toString()); d?.dismiss(); menu() }) }
        v += ui.button(t("Opnieuw beginnen", "Start over"), false, danger = true) { ui.confirm(t("Alles vergeten?", "Forget everything?"), t("Je AI vergeet alle trucs en weetjes.", "Your AI forgets all tricks and facts."), t("Vergeten", "Forget"), true) { Mine.reset(app); tic = null; synchronized(Mine.talk) { Mine.talk.clear() }; menu() } }
    }
    private var target get() = set("target", "ai"); set(v) = keep("target", v)
    private var teacherFrom get() = set("teacher", ""); set(v) = keep("teacher", v)
    /** Training a real model that runs on the phone; the same controls as under Play. */
    private fun modelTraining(v: ArrayList<View>) {
        val m = model()
        if (m == null) { v += ui.note(t("Haal eerst een model op. Online modellen kun je niet trainen; ze kunnen wel je leraar zijn.", "Fetch a model first. Online models can't be trained; they can be your teacher.")); v += ui.button(t("Model ophalen", "Fetch a model")) { this.m.open(ModelsScreen(this.m)) } }
        else {
            v += ui.group(ui.item(R.drawable.ic_cpu, m.name, t("Tik om een ander te kiezen", "Tap to choose another")) { val all = trainer.models(); ui.choose(t("Welk model?", "Which model?"), all.map { Triple(it.name, "${it.mb} MB", it.id == m.id) }) { i -> chosen = all[i].id; menu() } }, ui.switchItem(R.drawable.ic_refresh, t("Auto: blijf trainen", "Auto: keep training"), t("Tot je stopt of de batterij laag is", "Until you stop or the battery is low"), auto) { auto = it })
            v += ui.button(t("⚡ Model trainen", "⚡ Train the model"), icon = R.drawable.ic_zap) { train(Trainer.Fighter(m.name, m)) }
            v += ui.note(t("${Progress.lessons(app).size} lessen. Fouten worden voorbeelden; het modelbestand verandert niet.", "${Progress.lessons(app).size} lessons. Mistakes become examples; the model file does not change."))
        }
    }
    /** Its own conversation: nothing here goes to the normal JARVIS. */
    private fun chatWith() {
        round++; top(); val name = Mine.name(app); val st = MyAI.stage(MyAI.points(Mine.taught(app), Mine.facts(app).size))
        val field = ui.field(t("Zeg iets tegen $name", "Say something to $name"))
        fun send() { val q = field.text.toString().trim(); if (q.isEmpty()) return; Mine.say(app, q); chatWith() }
        val lines = synchronized(Mine.talk) { Mine.talk.takeLast(12) }
        val v = ArrayList<View>(); v += face(st.face, 30); v += face(name, 16)
        for ((me, text) in lines) v += if (me) ui.card(ui.note(t("Jij", "You")), ui.text(text, 16), gap = 2) else ui.card(ui.note(name), ui.text(text, 16, C.BRIGHT, true), gap = 2)
        v += field; v += ui.button(t("Verstuur", "Send")) { send() }
        v += ui.button(t("Praat met je stem", "Talk with your voice"), false, icon = R.drawable.ic_mic) { m.ask(android.Manifest.permission.RECORD_AUDIO) { ok -> if (ok) app.voice.listenOwn() } }
        v += ui.button(t("Terug", "Back"), false) { menu() }
        body.swap(*v.toTypedArray()); talking = true
    }
    private var talking = false
    override fun event(what: String) { if (what == "arena" && talking && app.voice.state != Talk.IDLE) chatWith() }
    /** Ten taps in a row, all tricks mixed; a row of right answers is celebrated. */
    private fun quick(i: Int = 0) {
        if (i >= 10) return result(t("Les klaar!", "Lesson done!"), t("Jouw AI is gegroeid.", "Your AI has grown.")) { streak = 0; quick() }
        val taught = Mine.taught(app); val open = MyAI.TRICKS.filter { (taught[it.id] ?: 0) < MyAI.NEEDED }.ifEmpty { MyAI.TRICKS }
        teach(open.take(3).random(), "", i)
    }
    /** A smarter AI thinks of questions; the user decides what is right before anything is learned. */
    private fun teacher(v: ArrayList<View>) {
        v += ui.section(t("Leraar", "Teacher")); v += ui.note(t("Een slimmere AI (online of op je telefoon) bedenkt vragen over een onderwerp. Jij keurt elke vraag goed of verbetert hem.", "A smarter AI (online or on your phone) thinks of questions about a subject. You approve or correct each one."))
        v += ui.row(*listOf("" to t("Automatisch", "Automatic"), "phone" to t("Telefoon", "Phone"), "online" to "Online").map { (id, name) -> ui.grow(ui.chip(name, teacherFrom == id) { teacherFrom = id; menu() }) }.toTypedArray(), gap = 8)
        val topic = ui.field(t("Onderwerp, bijvoorbeeld: dieren", "Subject, for example: animals")); v += topic
        v += ui.button(t("Maak 5 vragen", "Make 5 questions"), false, icon = R.drawable.ic_brain) {
            val about = topic.text.toString().trim(); if (about.isEmpty()) return@button app.toast(t("Vul een onderwerp in.", "Enter a subject.")); if (!app.brain.ready()) return@button app.toast(t("Er is nog geen AI ingesteld. Kies er een bij Meer, AI kiezen.", "No AI is set up. Choose one under More, Choose AI."))
            val me = ++round; body.swap(ui.text(t("De leraar denkt na…", "The teacher is thinking…"), 18, C.BRIGHT, true), ui.button(t("Stoppen", "Stop"), false) { menu() })
            load({ val o = app.brain.json("Je bent een leraar. Maak 5 korte vragen met een kort, zeker juist antwoord over het onderwerp. Schema: {\"vragen\":[{\"v\":\"vraag\",\"a\":\"antwoord\"}]}", "Onderwerp: $about. Taal: ${if (nl) "Nederlands" else "English"}.", 900, teacherFrom) { j -> if ((j.optJSONArray("vragen")?.length() ?: 0) == 0) "\"vragen\" ontbreekt." else null }
                val a = o.getJSONArray("vragen"); (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("v").trim() to it.optString("a").trim() }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() } },
                { app.toast(it); menu() }) { list -> if (me == round) review(list, 0, 0) }
        }
    }
    private fun review(list: List<Pair<String, String>>, i: Int, learned: Int) {
        if (i >= list.size) return result(t("${Mine.name(app)} leerde $learned dingen", "${Mine.name(app)} learned $learned things"), t("Vraag het hem maar.", "Go ahead and ask it.")) { menu() }
        val (q, a) = list[i]; val fix = ui.field(t("Antwoord", "Answer"), a)
        body.swap(ui.note(t("Vraag ${i + 1} van ${list.size} van de leraar", "Question ${i + 1} of ${list.size} from the teacher")), ui.text(q, 20, C.TEXT, true), ui.note(t("Klopt het antwoord? Zo niet, verbeter het.", "Is the answer right? If not, correct it.")), fix,
            ui.button(t("Klopt, leer dit", "Right, learn this")) { val x = fix.text.toString().trim(); if (x.isNotEmpty()) { Mine.teach(app, q, x); Progress.add(app, "self") }; review(list, i + 1, learned + if (x.isNotEmpty()) 1 else 0) },
            ui.button(t("Overslaan", "Skip"), false) { review(list, i + 1, learned) }, ui.button(t("Stoppen", "Stop"), false) { menu() })
    }

    // ---- a game the AI learns by playing --------------------------------------------------------------------------------
    private var tic: Tic? = null
    private fun tic(board: String = Tic.EMPTY, note: String = "") {
        round++; val g = tic ?: Mine.game(app).also { tic = it }; top(); val name = Mine.name(app); val over = Tic.winner(board)
        val grid = ui.col(*(0 until 3).map { y -> ui.row(*(0 until 3).map { x -> val i = y * 3 + x; val c = board[i]
            ui.grow(ui.button(if (c == '.') " " else if (c == 'X') "✕" else "◯", c == 'X') { if (over == null && c == '.') turn(board, i) }) }.toTypedArray(), gap = 8) }.toTypedArray(), gap = 8)
        body.swap(ui.text(t("Jij bent ◯, $name is ✕", "You are ◯, $name is ✕"), 16, C.TEXT, true), ui.note(t("Zo leert hij: na elk potje worden zijn goede zetten sterker en zijn foute zwakker. ${g.games} potjes gespeeld.", "How it learns: after each game its good moves get stronger and bad ones weaker. ${g.games} games played.")), grid,
            ui.text(note.ifEmpty { if (over == null) t("Jouw beurt.", "Your turn.") else "" }, 18, C.BRIGHT, true), ui.button(t("Nieuw potje", "New game")) { start() },
            ui.button(t("Auto-trainer: 500 potjes", "Auto trainer: 500 games"), false, icon = R.drawable.ic_refresh) { autoTic() }, ui.button(t("Klaar", "Done"), false) { menu() })
    }
    private fun start() { val g = tic ?: return; g.forget(); val r = kotlin.random.Random(System.nanoTime()); tic(if (r.nextBoolean()) Tic.put(Tic.EMPTY, g.move(Tic.EMPTY, r), 'X') else Tic.EMPTY) }
    private fun turn(board: String, i: Int) {
        val g = tic ?: return; val r = kotlin.random.Random(System.nanoTime()); var b = Tic.put(board, i, 'O')
        if (Tic.winner(b) == null) b = Tic.put(b, g.move(b, r), 'X')
        val w = Tic.winner(b) ?: return tic(b)
        g.learn(when (w) { 'X' -> 1; 'O' -> -1; else -> 0 }); Mine.keep(app, g); if (w == 'O') Progress.add(app, "self")
        tic(b, when (w) { 'O' -> t("Jij wint! ${Mine.name(app)} leert ervan.", "You win! ${Mine.name(app)} learns from it."); 'X' -> t("${Mine.name(app)} wint!", "${Mine.name(app)} wins!"); else -> t("Gelijk.", "A draw.") })
    }
    private fun autoTic() {
        val g = tic ?: return; round++; body.swap(ui.text(t("${Mine.name(app)} speelt 500 potjes…", "${Mine.name(app)} plays 500 games…"), 18, C.BRIGHT, true))
        val me = round
        load({ synchronized(g) { g.forget(); val r = kotlin.random.Random(System.nanoTime()); var won = 0; var lost = 0; for (n in 0 until 500) { val x = g.train(r, n % 2 == 0); if (n >= 400) { if (x == 1) won++; if (x == -1) lost++ } }; Mine.keep(app, g); won to lost } }) { (won, lost) -> if (me == round) tic(Tic.EMPTY, t("Laatste 100 potjes: $won gewonnen, $lost verloren.", "Last 100 games: $won won, $lost lost.")) }
    }

    /** One question, four buttons: the user is the teacher. [lesson] is set during a quick lesson of ten. */
    private fun teach(tr: MyAI.Trick, note: String = "", lesson: Int = -1) {
        round++; top(); val r = kotlin.random.Random(System.nanoTime()); val q = MyAI.example(tr, r); val n = Mine.taught(app)[tr.id] ?: 0
        val st = MyAI.stage(MyAI.points(Mine.taught(app), Mine.facts(app).size)); val knows = Mine.answer(app, q.q)
        val pet = face(st.face, 34); val v = ArrayList<View>()
        v += pet
        v += face(note.ifEmpty { if (knows != null) t("Die weet ik! $knows, toch?", "I know this! $knows, right?") else listOf(t("Hmm… geen idee.", "Hmm… no idea."), t("Leg eens uit?", "Can you show me?"), t("Ik ben benieuwd!", "I'm curious!")).random() }, 15)
        v += ui.note((if (lesson >= 0) t("Les ${lesson + 1}/10 · ", "Lesson ${lesson + 1}/10 · ") else "") + t("${tr.nl} ", "${tr.en} ") + "★".repeat(minOf(n, MyAI.NEEDED)) + "☆".repeat((MyAI.NEEDED - n).coerceAtLeast(0)) + if (streak >= 2) t("  🔥 $streak op rij", "  🔥 $streak in a row") else "")
        v += ui.text(q.q, 20, C.TEXT, true)
        for (c in MyAI.choices(q, r)) v += ui.button(c, false) {
            val right = c == q.a
            if (right) {
                streak++; Mine.example(app, tr.id); Progress.add(app, "self", xp = if (streak % 5 == 0) 10 else 0)
                if (streak % 5 == 0) app.toast(t("🔥 $streak op rij! +10 XP", "🔥 $streak in a row! +10 XP"))
                if (n + 1 == MyAI.NEEDED) return@button learned(tr, lesson)
            } else streak = 0
            val say = if (right) listOf(t("Ooh, nu snap ik het!", "Ooh, now I get it!"), t("Jaaa!", "Yesss!"), t("Onthouden!", "Got it!")).random() else t("Huh? Dat klopt niet. ${q.how}", "Huh? That's not right. ${q.how}")
            if (lesson >= 0) { if (right) quickNext(say, lesson + 1) else teach(tr, say, lesson) } else teach(tr, say)
        }
        if (lesson < 0 && n >= 2 && n < MyAI.NEEDED) v += ui.button(t("Auto-trainer: doe de rest", "Auto trainer: do the rest"), false, icon = R.drawable.ic_refresh) { auto(tr) }
        v += ui.button(t("Klaar", "Done"), false) { menu() }
        body.swap(*v.toTypedArray()); hop(pet)
    }
    private fun quickNext(say: String, i: Int) {
        if (i >= 10) return quick(10)
        val taught = Mine.taught(app); val open = MyAI.TRICKS.filter { (taught[it.id] ?: 0) < MyAI.NEEDED }.ifEmpty { MyAI.TRICKS }; teach(open.take(3).random(), say, i)
    }
    /** The party when a trick sticks. */
    private fun learned(tr: MyAI.Trick, lesson: Int) {
        round++; top(); val pet = face("\\( ★ ‿ ★ )/", 40)
        body.swap(pet, face(t("NIEUWE TRUC!", "NEW TRICK!"), 26), face(t("${Mine.name(app)} kan nu: ${tr.nl}", "${Mine.name(app)} can now do: ${tr.en}"), 17),
            ui.button(t("Verder", "Go on")) { if (lesson >= 0) quickNext("", lesson + 1) else menu() })
        pet.rotation = -12f; pet.animate().rotation(12f).setDuration(180).withEndAction { pet.animate().rotation(0f).setDuration(180).start(); hop(pet) }.start()
    }
    /** Shows one example after another until the trick sticks; no points, because the phone does the work. */
    private fun auto(tr: MyAI.Trick) {
        val me = ++round; val log = ui.col(gap = 8)
        body.swap(ui.text(t("Auto-trainer: ${tr.nl}", "Auto trainer: ${tr.en}"), 18, C.BRIGHT, true), log, ui.button(t("Stoppen", "Stop"), false) { menu() })
        fun step() {
            if (me != round) return
            if ((Mine.taught(app)[tr.id] ?: 0) >= MyAI.NEEDED) { log.addView(ui.text(t("${Mine.name(app)} kan het nu!", "${Mine.name(app)} can do it now!"), 16, C.BRIGHT, true), 0); return }
            val q = MyAI.example(tr, kotlin.random.Random(System.nanoTime())); Mine.example(app, tr.id); log.addView(ui.card(ui.note(q.q), ui.text(q.a, 16, C.TEXT, true), ui.note(q.how), gap = 2), 0); app.main.postDelayed(::step, 900)
        }
        step()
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
        val made = Arena.set(seed(), minOf(level, Arena.hardest(level())), count, cats); val qs = (Progress.own(app).shuffled().take(count / 2) + made).take(count)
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
    private fun fighter(): Trainer.Fighter = trainer.fighters().let { all -> all.firstOrNull { (it.model?.id ?: "ai") == set("fighter", "ai") } ?: all[0] }
    private fun fights(v: ArrayList<View>) {
        val f = fighter(); val now = level()
        v += ui.group(ui.item(R.drawable.ic_brain, t("Vechter: ${f.name}", "Fighter: ${f.name}"), t("Tik om te kiezen", "Tap to choose")) { val all = trainer.fighters(); ui.choose(t("Wie vecht?", "Who fights?"), all.map { Triple(it.name, it.model?.let { x -> "${x.mb} MB" } ?: t("Jouw eigen AI", "Your own AI"), it.name == f.name) }) { i -> keep("fighter", all[i].model?.id ?: "ai"); menu() } })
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
            if (s.total < 10) return@play menu(); finish(Arena.winner(s.right, 1, b.right, 1), t("${f.name} ${s.right}, $name ${b.right}. Te weinig? Leer hem meer.", "${f.name} ${s.right}, $name ${b.right}. Not enough? Teach it more.")) { boss(f, b) }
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
