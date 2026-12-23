package nl.jarvis.app.ui

import android.view.View
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.logic.*

private val WAKES = listOf("auto", "screen", "always")
fun Screen.wakeName(): String = when (app.prefs.wakeWhen) { "screen" -> t("Alleen met het scherm aan", "Only with the screen on"); "always" -> t("Altijd, kost de meeste batterij", "Always, uses the most battery"); else -> t("Slim", "Smart") }
/** Listening for the name is what costs most battery, so its hours are a choice. */
fun Screen.wakeWhen(done: () -> Unit) { val now = app.prefs.wakeWhen
    ui.choose(t("Wanneer luisteren naar “Jarvis”?", "When to listen for “Jarvis”?"), listOf(Triple(t("Slim", "Smart"), t("Scherm aan, aan de lader, en 10 minuten daarna", "Screen on, on the charger, and 10 minutes after"), now == "auto"), Triple(t("Alleen met het scherm aan", "Only with the screen on"), t("Spaart het meest", "Saves the most"), now == "screen"), Triple(t("Altijd", "Always"), t("Ook uren in je zak. Kost de meeste batterij", "Also for hours in your pocket. Uses the most battery"), now == "always"))) { app.prefs.wakeWhen = WAKES[it]; if (app.prefs.wake) app.keepAlive("wake", true); app.changed("wakewhen"); done() } }

/** How fast JARVIS answers, what it computes on, and whether it may use the internet. */
class SpeedScreen(m: MainActivity) : Screen(m) {
    override val title get() = t("Snelheid en offline", "Speed and offline"); private lateinit var box: LinearLayout; private var bad = ""
    override fun build(): View { box = ui.col(gap = 10); draw(); return ui.page(box).first }
    override fun event(what: String) { if (what in setOf("models", "ears", "battery", "pc")) draw() }
    private fun draw() {
        val p = app.prefs; val l = app.local; val have = l.installed(); val now = l.pick(PhoneBot.MAIN); val best = l.ranked().firstOrNull { it.recommended }?.model; val pace = p.bot("main").first; val ears = app.voice.ears
        val lack = listOfNotNull(if (!l.available) t("een model: dit type processor kan dat niet", "a model: this type of processor can't") else if (have.isEmpty()) t("een AI-model op de telefoon", "an AI model on the phone") else null)
        val v = ArrayList<View>()
        v += ui.section(t("Zonder internet", "Without internet"))
        v += ui.group(ui.switchItem(R.drawable.ic_lock, t("Alles op deze telefoon", "Everything on this phone"), t("Verstaan, denken en praten. Er gaat niets naar internet.", "Hearing, thinking and speaking. Nothing goes to the internet."), app.offline) { on -> p.route = if (on) "phone" else "auto"; app.changed("models"); draw() })
        v += if (lack.isEmpty()) ui.note(t("Klaar: ik kan alles zonder internet. Is er geen internet, dan ga ik hier vanzelf op over.", "Ready: I can do everything without internet. When there is no internet I switch to this by myself.")) else ui.note(t("Hiervoor mist nog: ", "Still missing: ") + lack.joinToString(", ") + ".", C.WARN)
        if (l.available && best != null && best.id !in have.map { it.id }) { val d = l.downloads[best.id]
            v += if (d != null && d.error.isEmpty()) ui.note(t("${best.name} ophalen: ", "Fetching ${best.name}: ") + if (d.total > 0) "${d.done * 100 / d.total}%" else "…") else ui.col(ui.note(d?.error ?: t("Beste keuze voor jouw telefoon: ${best.name}. ${best.nl}.", "Best choice for your phone: ${best.name}. ${best.en}."), if (d != null) C.WARN else C.MUTED), ui.button(t("Slimmere AI ophalen · ${best.mb} MB", "Fetch smarter AI · ${best.mb} MB"), icon = R.drawable.ic_download) { val go = { l.downloads.remove(best.id); l.download(best); draw() }; if (m.getSystemService(android.net.ConnectivityManager::class.java)!!.isActiveNetworkMetered) ui.confirm(t("Downloaden via mobiele data?", "Download over mobile data?"), "${best.name}: ${best.mb} MB", t("Downloaden", "Download"), f = go) else go() }, gap = 8) }
        if (!ears.best && ears.fits) v += ui.group(ui.item(R.drawable.ic_mic, t("Beter verstaan", "Better understanding"), if (ears.loading) t("Wordt opgehaald", "Being fetched") else t("Nog niet opgehaald. Tik om dat te doen.", "Not fetched yet. Tap to do so."), ui.arrow()) { m.open(VoiceScreen(m)) })
        v += ui.section(t("Hoe snel", "How fast"))
        val k = listOf(Prefer.FAST, Prefer.AUTO, Prefer.SMART); val names = listOf(t("Snelst", "Fastest"), t("Automatisch", "Automatic"), t("Slimst", "Smartest")); val subs = listOf(t("Antwoordt het eerst, maakt meer fouten", "Answers soonest, makes more mistakes"), t("Het slimste model dat nog vlot is", "The smartest model that is still quick"), t("Maakt de minste fouten, duurt langer", "Makes the fewest mistakes, takes longer"))
        v += ui.group(ui.item(R.drawable.ic_zap, t("Antwoorden", "Answers"), names.getOrElse(k.indexOf(pace)) { if (nl) pace.nl else pace.en } + (now?.let { " · ${it.name}" } ?: ""), ui.arrow()) { ui.choose(t("Hoe snel?", "How fast?"), names.mapIndexed { i, n -> Triple(n, subs[i], pace == k[i]) }) { p.setBot("main", k[it], ""); app.changed("models"); draw() } },
            ui.item(R.drawable.ic_cpu, t("Rekenen op", "Compute on"), when (p.engine) { "cpu" -> t("Processor (CPU)", "Processor (CPU)"); "gpu" -> t("Grafische chip (GPU)", "Graphics chip (GPU)"); else -> t("Automatisch", "Automatic") + (now?.let { when (p.engineOf(it.id)) { "gpu" -> t(" · GPU is hier sneller", " · GPU is faster here"); "cpu" -> t(" · CPU is hier sneller", " · CPU is faster here"); "broken" -> t(" · CPU, de GPU werkt niet met dit model", " · CPU, the GPU doesn't work with this model"); else -> "" } } ?: "") }, ui.arrow()) { engine() })
        if (now != null) v += ui.button(if (l.measuring) t("Bezig met meten, ongeveer een minuut", "Measuring, about a minute") else t("Meet wat het snelst is", "Measure what is fastest"), false, icon = R.drawable.ic_zap) { if (!l.measuring) { bad = ""; load({ l.benchmark(now) }, { bad = it; draw() }) { draw(); app.toast("%.0f ".format(it) + t("woorddelen per seconde", "tokens per second")) } } }
        if (now != null) p.bench[now.id]?.let { v += ui.note(t("${now.name}: gemeten ", "${now.name}: measured ") + "%.0f ".format(it) + t("woorddelen per seconde. Boven de 8 praat JARVIS zonder haperen.", "tokens per second. Above 8 JARVIS speaks without stalling.")) }
        if (bad.isNotEmpty()) v += ui.note(bad, C.WARN)
        v += ui.section(t("Batterij", "Battery")); v += ui.group(ui.item(R.drawable.ic_mic, t("Wanneer luisteren naar “Jarvis”", "When to listen for “Jarvis”"), if (p.wake) wakeName() else t("Luisteren staat uit", "Listening is off"), ui.arrow()) { wakeWhen { draw() } })
        v += ui.note(t("Onder 15% of met batterijbesparing stopt het luisteren vanzelf. Aan de lader luistert JARVIS altijd. AI op de telefoon kost ook batterij; de grenzen staan bij AI-modellen.", "Below 15% or with battery saver, listening stops by itself. On the charger JARVIS always listens. AI on the phone also uses battery; its limits are under AI models."))
        box.swap(*v.toTypedArray())
    }
    private fun engine() {
        val g = app.local.gpu; val k = listOf("auto", "gpu", "cpu")
        ui.choose(t("Rekenen op", "Compute on"), listOf(Triple(t("Automatisch", "Automatic"), if (g) t("Meet allebei en houdt de snelste", "Measures both and keeps the fastest") else t("Deze telefoon gebruikt de processor", "This phone uses the processor"), app.prefs.engine == "auto"), Triple(t("Grafische chip (GPU)", "Graphics chip (GPU)"), if (g) t("Alleen Snapdragon. Lukt het niet, dan neemt de CPU het over.", "Snapdragon only. If it fails, the CPU takes over.") else t("Kan niet op deze telefoon. Dit werkt alleen met een Snapdragon-chip.", "Not possible on this phone. This only works with a Snapdragon chip."), app.prefs.engine == "gpu"), Triple(t("Processor (CPU)", "Processor (CPU)"), t("Werkt op elke telefoon", "Works on every phone"), app.prefs.engine == "cpu"))) { i ->
            if (i == 1 && !g) return@choose app.toast(t("Je telefoon heeft hiervoor niet de juiste chip.", "Your phone doesn't have the right chip for this.")); app.prefs.engine = k[i]
            // Choosing the graphics chip by hand gives it another chance, also after it failed once.
            if (i == 1) app.local.pick(PhoneBot.MAIN)?.let { if (app.prefs.engineOf(it.id) == "broken") app.prefs.setEngine(it.id, "") }; app.io { app.local.stop() }; app.changed("models"); draw() }
    }
}
