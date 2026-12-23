package nl.jarvis.app.ui

import android.app.Dialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.auto.*
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun Screen.moment(at: Long): String = SimpleDateFormat("EEE d MMM HH:mm", Locale(if (nl) "nl" else "en")).format(Date(at))

class AutoScreen(m: MainActivity) : Screen(m) {
    override val title = t("Automatiseringen", "Automations"); private lateinit var out: LinearLayout
    override fun build(): View { out = ui.col(gap = 10); draw(); return ui.page(out).first }
    override fun actions() = listOf(ui.iconButton(R.drawable.ic_plus, t("Nieuwe automatisering", "New automation")) { m.open(AutoEdit(m, null)) })
    override fun event(what: String) { if (what == "auto") draw() }
    override fun shown() = draw()
    private fun draw() = load({ app.auto.list().map { it to app.auto.log(it.id, 1).firstOrNull() } }) { l ->
        if (l.isEmpty()) return@load out.swap(ui.empty(R.drawable.ic_timer, t("Laat JARVIS vaste taken doen", "Let JARVIS do recurring tasks"), t("Bijvoorbeeld elke werkdag om 7:30 vragen wat je moet weten, of elk uur je servers controleren. Dit werkt op de telefoon zelf.", "For example ask what you need to know every weekday at 7:30, or check your servers every hour. This works on the phone itself."), ui.button(t("Nieuwe automatisering", "New automation"), icon = R.drawable.ic_plus) { m.open(AutoEdit(m, null)) }))
        val exact = if (!app.auto.exact && l.any { it.first.trigger.timed }) arrayOf<View>(ui.group(ui.item(R.drawable.ic_alarm, t("Precies op tijd uitvoeren", "Run exactly on time"), t("Zonder deze toestemming kan Android een taak tot een uur later starten. Tik om toe te staan.", "Without this permission Android may start a task up to an hour late. Tap to allow."), ui.arrow(), C.WARN) { try { m.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${m.packageName}"))) } catch (e: Exception) { app.toast(t("Zet dit aan bij de app-instellingen van Android.", "Turn this on in Android's app settings.")) } }), ui.space(10)) else emptyArray()
        out.swap(*exact, ui.group(*l.map { (r, e) -> ui.item(Actions.get(r.action)?.icon ?: R.drawable.ic_timer, r.name, r.trigger.text(nl) + "\n" + (if (app.auto.running(r.id)) t("Bezig…", "Running…") else if (!r.enabled) t("Uit", "Off") else if (e == null) t("Nog niet uitgevoerd", "Not run yet") else (when (e.result) { 1 -> t("Gelukt ", "Worked "); 0 -> t("Mislukt ", "Failed "); else -> t("Overgeslagen ", "Skipped ") } + moment(e.at))), ui.toggle(r.enabled, r.name) { on -> app.io { app.auto.enable(r.id, on) } }, if (!r.enabled) C.MUTED else if (e?.result == 0) C.BAD else C.ACCENT) { m.open(AutoDetail(m, r.id)) } }.toTypedArray()))
    }
}

/** One automation with its log. */
class AutoDetail(m: MainActivity, private val id: String) : Screen(m) {
    override val title = app.auto.get(id)?.name ?: t("Automatisering", "Automation"); private lateinit var out: LinearLayout
    override fun build(): View { out = ui.col(gap = 10); return ui.page(out).first }
    override fun shown() = draw(); override fun event(what: String) { if (what == "auto") draw() }
    private fun draw() { val r = app.auto.get(id) ?: return app.main.post { if (m.isOpen(this)) m.back() }.let {}; val a = Actions.get(r.action); val busy = app.auto.running(id); val log = app.auto.log(id)
        out.swap(ui.group(ui.item(R.drawable.ic_timer, r.trigger.text(nl), if (r.enabled && r.nextAt > 0) t("Volgende keer ", "Next time ") + moment(r.nextAt) else if (!r.enabled) t("Staat uit", "Turned off") else ""), ui.item(a?.icon ?: 0, a?.title(nl) ?: r.action, a?.summary(app, r.args) ?: "")), ui.space(10),
            ui.button(if (busy) t("Bezig…", "Running…") else t("Nu uitvoeren", "Run now"), icon = R.drawable.ic_zap) { if (!app.auto.running(id)) app.io { app.auto.run(id, t("handmatig", "by hand")) } }, ui.space(10), ui.row(ui.grow(ui.button(t("Wijzigen", "Edit"), false, icon = R.drawable.ic_settings) { m.open(AutoEdit(m, id)) }), ui.grow(ui.button(t("Verwijderen", "Remove"), false, true, R.drawable.ic_trash) { ui.confirm(t("${r.name} verwijderen?", "Remove ${r.name}?"), t("Ook het logboek verdwijnt.", "The log is removed too."), t("Verwijderen", "Remove"), true) { app.io { app.auto.remove(id) } } }), gap = 10),
            ui.section(t("Logboek", "Log")), if (log.isEmpty()) ui.note(t("Nog niet uitgevoerd.", "Not run yet.")) else ui.group(*log.map { e -> ui.item(if (e.result == 1) R.drawable.ic_check else if (e.result == 0) R.drawable.ic_x else R.drawable.ic_next, moment(e.at) + " · " + e.why, e.text.take(300), null, if (e.result == 1) C.ACCENT else if (e.result == 0) C.BAD else C.MUTED) { ui.sheet(moment(e.at), ui.text(e.text, 14).apply { setTextIsSelectable(true) }, ui.note("${e.why} · ${"%.1f".format(e.ms / 1000.0)} s")) } }.toTypedArray())) }
}

class AutoEdit(m: MainActivity, private val id: String?) : Screen(m) {
    private val old = id?.let { app.auto.get(it) }; override val title = if (old == null) t("Nieuwe automatisering", "New automation") else t("Automatisering wijzigen", "Edit automation")
    private var trig: Moment = old?.trigger ?: Moment.Daily(8, 0); private var action = old?.action ?: "notify"; private val args = JSONObject(old?.args?.toString() ?: "{}"); private lateinit var name: android.widget.EditText; private lateinit var whenBox: LinearLayout; private lateinit var doBox: LinearLayout; private val reads = LinkedHashMap<String, () -> String>()
    override fun build(): View { name = ui.field(t("Naam (mag leeg)", "Name (optional)"), old?.name ?: ""); whenBox = ui.col(); doBox = ui.col(); moment(); what(); return ui.page(name, ui.section(t("Wanneer", "When")), whenBox, ui.section(t("Wat JARVIS doet", "What JARVIS does")), doBox, ui.space(6), ui.button(t("Opslaan", "Save"), icon = R.drawable.ic_check) { save() }).first }
    private fun put(box: LinearLayout, v: List<View>) { box.removeAllViews(); v.forEachIndexed { i, x -> box.addView(x, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (i > 0) topMargin = ui.dp(10) }) } }
    private fun chips(l: List<Pair<String, Boolean>>, f: (Int) -> Unit) = android.widget.HorizontalScrollView(m).apply { isHorizontalScrollBarEnabled = false; addView(LinearLayout(m).apply { l.forEachIndexed { i, (n, on) -> addView(ui.chip(n, on) { f(i) }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = ui.dp(8) }) } }) }
    private fun moment() {
        val x = trig; val kinds = listOf<Pair<String, () -> Moment>>(t("Op een vaste tijd", "At a set time") to { Moment.Daily(8, 0) }, t("Steeds opnieuw", "Again and again") to { Moment.Every(60) }, t("Opladen begint", "Charging starts") to { Moment.Charging(true) }, t("Opladen stopt", "Charging stops") to { Moment.Charging(false) }, t("Batterij is laag", "Battery is low") to { Moment.BatteryLow(20) }, t("Wifi verbindt", "Wi-Fi connects") to { Moment.Wifi(true) }, t("Wifi valt weg", "Wi-Fi disconnects") to { Moment.Wifi(false) })
        val cur = when (x) { is Moment.Daily -> 0; is Moment.Every -> 1; is Moment.Charging -> if (x.on) 2 else 3; is Moment.BatteryLow -> 4; is Moment.Wifi -> if (x.on) 5 else 6 }; val v = ArrayList<View>()
        v += ui.group(ui.item(R.drawable.ic_timer, kinds[cur].first, x.text(nl), ui.arrow()) { ui.choose(t("Wanneer", "When"), kinds.mapIndexed { i, k -> Triple(k.first, "", i == cur) }) { i -> if (i != cur) { trig = kinds[i].second(); moment() } } })
        when (x) {
            is Moment.Daily -> { v += ui.button("%d:%02d".format(x.hour, x.minute), false, icon = R.drawable.ic_alarm) { TimePickerDialog(m, { _, h, mi -> trig = Moment.Daily(h, mi, x.days); moment() }, x.hour, x.minute, true).show() }; v += chips(listOf(t("Elke dag", "Every day") to (x.days.size == 7), t("Werkdagen", "Weekdays") to (x.days == Moment.WORK), t("Weekend", "Weekend") to (x.days == setOf(6, 7)))) { trig = Moment.Daily(x.hour, x.minute, listOf((1..7).toSet(), Moment.WORK, setOf(6, 7))[it]); moment() }; v += chips((if (nl) Moment.NL else Moment.EN).mapIndexed { i, n -> n to (i + 1 in x.days) }) { i -> val d = if (i + 1 in x.days) x.days - (i + 1) else x.days + (i + 1); if (d.isNotEmpty()) { trig = Moment.Daily(x.hour, x.minute, d); moment() } } }
            is Moment.Every -> { val o = listOf(15, 30, 60, 120, 240, 480, 720, 1440); v += chips(o.map { Moment.Every(it).text(nl) to (it == x.minutes) }) { trig = Moment.Every(o[it]); moment() } }
            is Moment.BatteryLow -> { val o = listOf(10, 15, 20, 30, 40, 50); v += chips(o.map { "$it%" to (it == x.percent) }) { trig = Moment.BatteryLow(o[it]); moment() } }
            else -> v += ui.note(t("Android meldt dit soms pas na een kwartier als JARVIS gesloten is.", "Android sometimes reports this only after fifteen minutes when JARVIS is closed.")) }
        put(whenBox, v)
    }
    private fun keep() { for ((k, f) in reads) args.put(k, f()) }
    private fun what() {
        reads.clear(); val a = Actions.get(action) ?: Actions.all.first().also { action = it.id }; val v = ArrayList<View>(); v += ui.group(ui.item(a.icon, a.title(nl), "", ui.arrow()) { ui.choose(t("Wat JARVIS doet", "What JARVIS does"), Actions.all.map { Triple(it.title(nl), "", it.id == action) }) { i -> val n = Actions.all[i].id; if (n != action) { action = n; for (k in args.keys().asSequence().toList()) args.remove(k); what() } } })
        for (f in a.fields(app, args)) { val lb = f.label + if (f.optional && f.kind != Field.Kind.BOOL) t(" (mag leeg)", " (optional)") else ""; when (f.kind) {
            Field.Kind.BOOL -> v += ui.group(ui.switchItem(0, lb, "", args.s(f.key) == "true") { args.put(f.key, it) })
            Field.Kind.CHOICE -> v += ui.group(ui.item(0, lb, f.options.firstOrNull { it.first == args.s(f.key) }?.second ?: t("Kies…", "Choose…"), ui.arrow()) { ui.choose(f.label, f.options.map { Triple(it.second, "", it.first == args.s(f.key)) }) { i -> keep(); args.put(f.key, f.options[i].first); what() } })
            else -> { val e = ui.field(lb, args.s(f.key), multi = f.kind == Field.Kind.LONG); if (f.kind == Field.Kind.NUMBER) e.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED; reads[f.key] = { e.text.toString().trim() }; v += ui.col(ui.note(lb), e, gap = 6) } } }
        put(doBox, v)
    }
    private fun save() { keep(); val a = JSONObject(args.toString()); val n = name.text.toString(); val go = { load({ app.auto.save(id, n, trig, action, a) }) { m.back(); app.toast(it.name + t(" is opgeslagen", " is saved")) } }; m.askNotify { ok -> if (!ok) app.toast(t("Zonder meldingen zie je de uitkomst alleen in het logboek.", "Without notifications you only see the outcome in the log.")); go() } }
}
