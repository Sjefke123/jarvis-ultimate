package nl.jarvis.app.ui

import android.Manifest
import android.app.Dialog
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import nl.jarvis.app.service.Bubble

private val ICONS = mapOf("base" to R.drawable.ic_timer, "apps" to R.drawable.ic_app, "settings" to R.drawable.ic_settings, "people" to R.drawable.ic_send, "calendar" to R.drawable.ic_alarm, "location" to R.drawable.ic_pin, "web" to R.drawable.ic_search, "files" to R.drawable.ic_folder, "skills" to R.drawable.ic_puzzle, "make" to R.drawable.ic_star, "auto" to R.drawable.ic_zap, "computers" to R.drawable.ic_terminal, "terminal" to R.drawable.ic_terminal, "system" to R.drawable.ic_settings, "screen" to R.drawable.ic_monitor, "servers" to R.drawable.ic_server, "phone" to R.drawable.ic_phone)

/** What JARVIS may control on this phone and on the linked computer. [next] is set during the first start. */
class GrantsScreen(m: MainActivity, private val next: (() -> Unit)? = null) : Screen(m) {
    override val title get() = t("Wat mag JARVIS", "What JARVIS may do"); override val bar = next == null; private lateinit var out: LinearLayout; private lateinit var pcs: LinearLayout; private var own = next == null
    override fun build(): View { out = ui.col(gap = 10); pcs = ui.col(gap = 10); draw(); if (next == null) pc(); return ui.page(out, pcs).first }
    override fun event(what: String) { if (what == "grants" || what == "visible") draw() }
    private fun word(l: Level) = when (l) { Level.OFF -> t("Uit", "Off"); Level.ASK -> t("Eerst vragen", "Ask first"); Level.ON -> t("Aan", "On") }
    private fun label(l: Level) = ui.text(word(l), 14, if (l == Level.ON) C.BRIGHT else C.MUTED, true)
    private fun pick(name: String, now: Level, canOn: Boolean = true, f: (Level) -> Unit) { val l = if (canOn) listOf(Level.ON, Level.ASK, Level.OFF) else listOf(Level.ASK, Level.OFF); ui.choose(name, l.map { Triple(word(it), when (it) { Level.ON -> t("Doen zonder te vragen", "Do it without asking"); Level.ASK -> t("Jij keurt het elke keer goed", "You approve every time"); Level.OFF -> t("JARVIS kan dit niet gebruiken", "JARVIS can't use this") }, it == now) }) { f(l[it]) } }

    private fun draw() { val g = app.grants
        if (!own) return out.swap(ui.space(26), ui.text(t("Wat mag JARVIS bedienen?", "What may JARVIS control?"), 25, C.TEXT, true), ui.text(t("Je kunt dit later altijd aanpassen bij Meer.", "You can always change this later under More."), 15, C.MUTED), ui.space(8),
            ui.group(ui.item(R.drawable.ic_zap, t("Alles bedienen", "Control everything"), t("Apps, instellingen, agenda, contacten, bestanden en computers", "Apps, settings, calendar, contacts, files and computers"), ui.arrow()) { g.all(Level.ON); app.prefs.bubble = true; rights { finish() } },
                ui.item(R.drawable.ic_shield, t("Alles, maar eerst vragen", "Everything, but ask first"), t("Jij keurt elke actie goed", "You approve every action"), ui.arrow()) { g.all(Level.ASK); finish() },
                ui.item(R.drawable.ic_settings, t("Zelf kiezen", "Choose myself"), t("Per onderdeel aan, vragen of uit", "On, ask or off for each part"), ui.arrow()) { own = true; g.all(Level.ASK); draw() },
                ui.item(R.drawable.ic_chat, t("Alleen praten", "Only talk"), t("JARVIS bedient niets", "JARVIS controls nothing"), ui.arrow()) { g.all(Level.OFF); finish() }), ui.note(t("Gevaarlijke opdrachten, berichten verzenden en publiceren vragen altijd om jouw tik.", "Dangerous commands, sending messages and publishing always need your tap.")))
        out.swap(*(if (next != null) arrayOf<View>(ui.space(20), ui.text(t("Zelf kiezen", "Choose myself"), 25, C.TEXT, true), ui.space(4)) else emptyArray()), ui.row(*listOf(Level.ON to t("Alles aan", "All on"), Level.ASK to t("Alles vragen", "Ask for all"), Level.OFF to t("Alles uit", "All off")).map { (l, n) -> ui.grow(ui.chip(n, Areas.all.all { g.level(it.id) == l }) { g.all(l) }) }.toTypedArray()),
            ui.section(t("Op deze telefoon", "On this phone")), ui.group(*Areas.all.map { a -> val l = g.level(a.id); ui.item(ICONS[a.id] ?: 0, t(a.nl, a.en), t(a.nlInfo, a.enInfo), label(l), if (l == Level.OFF) C.MUTED else C.ACCENT) { pick(t(a.nl, a.en), l) { g.set(a.id, it) } } }.toTypedArray()), ui.note(t("Gevaarlijke opdrachten, berichten verzenden en publiceren vragen altijd om jouw tik.", "Dangerous commands, sending messages and publishing always need your tap.")),
            *android(), *(next?.let { arrayOf<View>(ui.space(6), ui.button(t("Verder", "Continue")) { rights { finish() } }) } ?: emptyArray()))
    }
    private fun finish() { next!!() }

    // ---- what Android itself still has to allow ----
    private fun go(action: String, pkg: Boolean = true) = try { m.startActivity(Intent(action).apply { if (pkg) data = Uri.parse("package:${m.packageName}") }) } catch (_: Exception) { m.startActivity(Intent(action)) }
    private fun runtime() = listOfNotNull(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null, Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS.takeIf { app.grants.on("people") }, Manifest.permission.READ_CALENDAR.takeIf { app.grants.on("calendar") }, Manifest.permission.ACCESS_COARSE_LOCATION.takeIf { app.grants.on("location") }).filter { m.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
    private fun rights(then: () -> Unit) { val l = runtime(); if (l.isEmpty()) then() else m.askAll(l) { app.applyBackground(); then() } }
    private fun android(): Array<View> { val miss = runtime(); val nm = m.getSystemService(NotificationManager::class.java)!!
        val rows = listOfNotNull(if (miss.isNotEmpty()) ui.item(R.drawable.ic_mic, t("Microfoon, contacten, agenda en locatie", "Microphone, contacts, calendar and location"), t("Nog niet allemaal toegestaan", "Not all allowed yet"), ui.arrow(), C.WARN) { rights { draw() } } else null,
            if (!Bubble.allowed(m)) ui.item(R.drawable.ic_app, t("Boven andere apps", "Over other apps"), t("Voor de zwevende JARVIS en om apps te openen", "For the floating JARVIS and to open apps"), ui.arrow(), C.WARN) { go(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) } else null,
            if (app.grants.level("settings") != Level.OFF && !Settings.System.canWrite(m)) ui.item(R.drawable.ic_settings, t("Systeeminstellingen wijzigen", "Modify system settings"), t("Voor helderheid en schermtijd", "For brightness and screen timeout"), ui.arrow(), C.WARN) { go(Settings.ACTION_MANAGE_WRITE_SETTINGS) } else null,
            if (app.grants.level("settings") != Level.OFF && !nm.isNotificationPolicyAccessGranted) ui.item(R.drawable.ic_bell, t("Niet storen", "Do Not Disturb"), t("Voor stil en niet storen", "For silent and do not disturb"), ui.arrow(), C.WARN) { go(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS, false) } else null)
        return if (rows.isEmpty()) emptyArray() else arrayOf(ui.section(t("Moet je in Android zelf toestaan", "You still need to allow in Android")), ui.group(*rows.toTypedArray())) }

    // ---- the linked computer keeps its own rules; this shows and changes them there ----
    private fun pc() { if (!app.prefs.paired) return pcs.swap(ui.section(t("Op je computer", "On your computer")), ui.group(ui.item(R.drawable.ic_monitor, t("Koppel je computer", "Link your computer"), t("Daarna kies je hier wat JARVIS daar mag", "Then choose here what JARVIS may do there"), ui.arrow()) { m.open(PairScreen(m)) }))
        val head = ui.section(t("Op ", "On ") + app.pc.host); load({ app.pc.getObj("/api/control") }, { pcs.swap(head, ui.note(t("Je computer is nu niet bereikbaar, of draait nog een oudere JARVIS.", "Your computer can't be reached now, or runs an older JARVIS."), C.WARN)) }) { show(it) } }
    private fun put(area: String, l: Level) = load({ app.pc.call("PUT", "/api/control", obj("area" to area, "level" to l.key)) as org.json.JSONObject }) { show(it) }
    private fun show(d: org.json.JSONObject) { val l = d.getJSONArray("areas").list(); pcs.swap(ui.section(t("Op ", "On ") + app.pc.host), ui.row(*listOf(Level.ON to t("Alles aan", "All on"), Level.ASK to t("Alles vragen", "Ask for all"), Level.OFF to t("Alles uit", "All off")).map { (v, n) -> ui.grow(ui.chip(n, l.all { it.s("level") == v.key || v == Level.ON && !it.optBoolean("canOn") && it.s("level") == "ask" }) { put("*", v) }) }.toTypedArray()),
        ui.group(*l.map { a -> val v = Level.of(a.s("level")) ?: Level.ASK; val n = t(a.s("nl"), a.s("en")); ui.item(ICONS[a.s("id")] ?: 0, n, t(a.s("nlInfo"), a.s("enInfo")), label(v), if (v == Level.OFF) C.MUTED else C.ACCENT) { pick(n, v, a.optBoolean("canOn")) { put(a.s("id"), it) } } }.toTypedArray())) }
}
