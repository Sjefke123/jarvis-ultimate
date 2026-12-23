package nl.jarvis.app.ui

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import nl.jarvis.app.server.*
import org.json.JSONArray
import org.json.JSONObject

private fun json(s: ServerStatus) = obj("cpu" to s.cpu, "ram" to s.ram, "disk" to s.disk)

/** Servers this phone reaches by itself and, when linked, the ones the computer watches. */
class ServersScreen(m: MainActivity) : Screen(m) {
    override val title = "Servers"; private lateinit var mine: LinearLayout; private lateinit var pcs: LinearLayout
    override fun build(): View { mine = ui.col(gap = 10); pcs = ui.col(gap = 10); local(); return ui.page(mine, pcs).first }
    override fun actions() = listOf(ui.iconButton(R.drawable.ic_plus, t("Computer of server toevoegen", "Add computer or server")) { m.open(ServerEdit(m, null)) }, ui.iconButton(R.drawable.ic_refresh, t("Vernieuwen", "Refresh"), C.MUTED) { fetch(); check(true) })
    override fun shown() { fetch(); check(false) }
    override fun event(what: String) { if (what == "event:server.status" || what == "pc") fetch(); if (what == "servers" || what == "servers.status") local() }
    /** Looks at a server again when what is known is over a minute old. */
    private fun check(now: Boolean) { for (s in app.servers.list()) if (now || System.currentTimeMillis() - (app.servers.seen(s.id)?.at ?: 0) > 60_000) app.io { app.servers.refresh(s) } }
    private fun local() {
        val l = app.servers.list(); if (l.isEmpty()) return mine.swap(ui.empty(R.drawable.ic_server, t("Bestuur computers en servers vanaf je telefoon", "Control computers and servers from your phone"), t("JARVIS verbindt zelf via SSH, zonder computer. Aanmeldgegevens blijven versleuteld op deze telefoon.", "JARVIS connects over SSH by itself, without a computer. Sign-in data stays encrypted on this phone."), ui.button(t("Computer of server toevoegen", "Add computer or server"), icon = R.drawable.ic_plus) { m.open(ServerEdit(m, null)) }, *(if (app.prefs.paired) emptyArray() else arrayOf(ui.button(t("Computer koppelen", "Link computer"), false, icon = R.drawable.ic_link) { m.open(PairScreen(m)) }))))
        mine.removeAllViews(); if (app.servers.access.paused) add(mine, pausedCard(m)); mine.addView(ui.section(t("Op deze telefoon", "On this phone"))); for (s in l) add(mine, card(s)); add(mine, accessCard(m))
    }
    private fun add(to: LinearLayout, v: View) = to.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(10) })
    private fun card(s: ServerInfo): View { val x = app.servers.seen(s.id); val bad = x?.error?.isNotEmpty() == true; val p = x?.status?.let { StatusProbe.problems(it, nl) }.orEmpty()
        return ui.card(ui.row(ui.icon(if (s.computer) R.drawable.ic_monitor else R.drawable.ic_server, if (bad) C.BAD else if (p.isNotEmpty()) C.WARN else C.ACCENT), ui.grow(ui.col(ui.text(s.name, 16, C.TEXT, true, 1), ui.note(if (bad) x!!.error else if (p.isNotEmpty()) p.joinToString("; ") else x?.status?.os ?: t("Status ophalen…", "Getting status…"), if (bad) C.BAD else if (p.isNotEmpty()) C.WARN else C.MUTED), gap = 3)), ui.arrow()), *(x?.status?.let { arrayOf<View>(meters(m, json(it))) } ?: emptyArray()), gap = 14) { m.open(PhoneServer(m, s.id)) } }

    private fun fetch() {
        if (!app.prefs.paired) return pcs.removeAllViews()
        app.store.cache("servers")?.let { if (pcs.childCount == 0) draw(JSONArray(it).list(), true) }
        load({ (app.pc.get("/api/servers") as JSONArray).also { app.store.cache("servers", it.toString()) }.list() }, { e -> if (pcs.childCount == 0) pcs.swap(ui.section("Via ${app.pc.host}"), ui.note(e)) }) { draw(it, false) }
    }
    private fun draw(l: List<JSONObject>, old: Boolean) { pcs.removeAllViews(); if (l.isEmpty()) return; pcs.addView(ui.section("Via ${app.pc.host}")); if (old || !app.pc.online) pcs.addView(ui.note(t("Laatst bekende stand", "Last known state"), C.WARN)); for (s in l) add(pcs, pc(s)) }
    private fun pc(s: JSONObject): View { val st = s.optJSONObject("status"); val err = s.s("last_error"); val bad = err.isNotEmpty(); return ui.card(ui.row(ui.icon(R.drawable.ic_server, if (bad) C.BAD else C.ACCENT), ui.grow(ui.col(ui.text(s.s("name"), 16, C.TEXT, true, 1), ui.note(if (bad) err else st?.s("os")?.ifEmpty { null } ?: s.s("host"), if (bad) C.BAD else C.MUTED), gap = 3)), ui.arrow()), *(if (st != null && !bad) arrayOf<View>(meters(m, st)) else emptyArray()), gap = 14) { m.open(ServerScreen(m, s)) } }
}

/** One server on this phone: state, services, Docker, logs and commands. */
class PhoneServer(m: MainActivity, private val id: String) : Screen(m) {
    private val s get() = app.servers.list().firstOrNull { it.id == id }; override val title = s?.name ?: "Server"; private lateinit var top: LinearLayout; private lateinit var out: LinearLayout; private var cur = "services"; private var tabs: () -> Unit = {}
    override fun build(): View {
        top = ui.col(gap = 10); out = ui.col(gap = 10); head(); val row = LinearLayout(m); fun draw() { row.removeAllViews(); listOf("services" to t("Diensten", "Services"), "docker" to "Docker", "logs" to t("Logboek", "Logs"), "control" to t("Besturen", "Control"), "run" to t("Opdracht", "Command")).forEach { (k, n) -> row.addView(ui.chip(n, k == cur) { cur = k; draw(); fetch() }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = ui.dp(8) }) } }
        tabs = ::draw; draw(); fetch(); return ui.page(top, android.widget.HorizontalScrollView(m).apply { isHorizontalScrollBarEnabled = false; addView(row) }, out).first
    }
    override fun actions() = listOf(ui.iconButton(R.drawable.ic_settings, t("Verbinding wijzigen", "Edit connection"), C.MUTED) { m.open(ServerEdit(m, id)) }, ui.iconButton(R.drawable.ic_refresh, t("Vernieuwen", "Refresh"), C.MUTED) { status(); if (cur !in setOf("run", "control")) fetch() })
    override fun shown() { if (s == null) app.main.post { m.back() } else { status(); if (cur == "control") fetch() } }
    override fun event(what: String) { if (what == "servers.status" && s != null) head() }
    private fun status() { val x = s ?: return; app.io { app.servers.refresh(x) } }
    private fun head() {
        val x = app.servers.seen(id) ?: return top.swap(ui.note(t("Status ophalen…", "Getting status…"))); val st = x.status ?: return top.swap(ui.card(ui.text(x.error, 15, C.BAD), ui.button(t("Opnieuw proberen", "Try again"), false, icon = R.drawable.ic_refresh) { status(); fetch() }))
        fun gb(b: Long) = "%.1f GB".format(b / 1e9)
        val p = StatusProbe.problems(st, nl)
        val info = listOf(t("Draait ", "Up ") + StatusProbe.span(st.uptimeSec, nl) + " · ${st.os}", t("Geheugen ", "Memory ") + "${gb(st.ramUsed)} / ${gb(st.ramTotal)} · ${st.cpus} ${if (st.cpus == 1) t("kern", "core") else t("kernen", "cores")}" + (st.temp?.let { " · $it °C" } ?: "")) + st.disks.map { "${it.mount}  ${gb(it.used)} / ${gb(it.total)} (${it.percent.toInt()}%)" } + listOfNotNull(st.docker?.let { "Docker: ${it.running}/${it.total} ${t("actief", "running")}" }, if (st.reboot) t("Een herstart is nodig na updates", "A restart is needed after updates") else null)
        top.swap(ui.card(meters(m, json(st)), ui.note(info.joinToString("\n")), *(if (p.isEmpty()) emptyArray() else arrayOf<View>(ui.note(p.joinToString("\n") { w -> w.replaceFirstChar { it.uppercase() } }, C.WARN))), gap = 12))
    }
    private fun <T> get(w: String, f: (Machine) -> T, ok: (T) -> Unit) { val x = s ?: return; out.swap(ui.note(t("Ophalen…", "Loading…"))); load({ f(app.servers.machine(x)) }, { if (w == cur) out.swap(ui.card(ui.text(it, 14, C.MUTED))) }) { if (w == cur) ok(it) } }
    private fun fetch() { when (cur) { "services" -> get(cur, { it.services() }) { units(it, false) }; "docker" -> get(cur, { it.containers() }) { units(it, true) }; "logs" -> logs("", ""); "control" -> s?.let { out.swap(controls(m, it, ::fetch)) }; else -> command() } }
    private fun units(l: List<Service>, docker: Boolean) { if (l.isEmpty()) return out.swap(ui.note(if (docker) t("Geen Docker-containers gevonden.", "No Docker containers found.") else t("Geen diensten gevonden.", "No services found.")))
        out.swap(ui.group(*l.sortedBy { if (Regex("fail|unhealthy|restarting", RegexOption.IGNORE_CASE).containsMatchIn(it.state)) 0 else if (it.up) 1 else 2 }.take(150).map { x -> val bad = Regex("fail|unhealthy|restarting", RegexOption.IGNORE_CASE).containsMatchIn(x.state); ui.item(0, x.name, listOf(x.state, x.text).filter { it.isNotEmpty() }.joinToString(" · "), View(m).apply { background = ui.box(if (bad) C.BAD else if (x.up) C.ACCENT else 0xFF52625B.toInt(), 5, null); layoutParams = LinearLayout.LayoutParams(ui.dp(9), ui.dp(9)) }) { act(x, docker) } }.toTypedArray())) }
    private fun act(x: Service, docker: Boolean) = ui.choose(x.name, listOf(Triple(t("Logboek bekijken", "View logs"), "", false), Triple(t("Opnieuw starten", "Restart"), "", false))) { i -> if (i == 0) logs(if (docker) "" else x.name, if (docker) x.name else "") else { val srv = s ?: return@choose
        ui.confirm(t("Opnieuw starten: ", "Restart: ") + x.name + "?", t("Dit gebeurt op ${srv.name}. Wat van deze dienst afhangt is even niet bereikbaar.", "This happens on ${srv.name}. What depends on this service will be unavailable for a moment."), t("Opnieuw starten", "Restart"), true) { val w = ui.sheet(t("Bezig…", "Working…"), ui.text(x.name, 14, C.MUTED)); load({ app.servers.access.restart(srv, x.name, docker, true) }, { w.dismiss(); ui.sheet(t("Dat lukte niet", "That didn't work"), ui.text(it, 15)) }) { w.dismiss(); app.toast(it); fetch() } } } }
    private fun mono(s: String) = ui.card(android.widget.HorizontalScrollView(m).apply { isHorizontalScrollBarEnabled = false; addView(ui.text(s.takeLast(14000), 12).apply { typeface = Ui.MONO; setTextIsSelectable(true) }) })
    private var errors = false
    private fun logs(unit: String, box: String) { if (cur != "logs") { cur = "logs"; tabs() }; get("logs", { it.logs(unit, box, 150, errors && box.isEmpty()) }) { out.swap(*(if (box.isEmpty()) arrayOf<View>(ui.row(ui.chip(t("Alleen fouten", "Errors only"), errors) { errors = !errors; logs(unit, box) }, ui.grow(ui.note(unit.ifEmpty { t("Hele server", "Whole server") })))) else arrayOf<View>(ui.note(box))), mono(it)) } }
    private fun command() {
        val x = s ?: return; val e = ui.field(t("Opdracht, bijvoorbeeld df -h", "Command, for example df -h")); var root = false; val res = ui.col(gap = 10)
        val go = ui.button(t("Bekijken en uitvoeren", "Review and run"), icon = R.drawable.ic_terminal) { val c = e.text.toString().trim(); if (c.isEmpty()) return@button; val v = app.servers.access.judge(x, c); if (v.need == Need.NEVER) { ui.sheet(t("JARVIS voert dit niet uit", "JARVIS won't run this"), ui.text(t("Deze opdracht ${v.why}.", "Reason: ${v.why}."), 15)); return@button }; val r = root
            ui.confirm(t("Uitvoeren op ${x.name}?", "Run on ${x.name}?"), c + "\n\n" + t("Dit ${v.why}", "This ${v.reason(false)}") + (if (r || x.admin) t(", als beheerder.", ", as administrator.") else "."), t("Uitvoeren", "Run"), v.need == Need.ALWAYS || r) { res.swap(ui.note(t("Bezig…", "Working…"))); load({ app.servers.access.run(x, c, r, true) }, { res.swap(ui.card(ui.text(it, 14, C.BAD).apply { setTextIsSelectable(true) })) }) { res.swap(mono(it)) } } }
        out.swap(e, *(if (x.admin || !x.full) (if (x.full) emptyArray() else arrayOf<View>(ui.note(t("Met root of sudo? Zet eerst Volledige toegang aan bij Besturen.", "With root or sudo? First turn on Full access under Control.")))) else arrayOf<View>(ui.group(ui.switchItem(R.drawable.ic_shield, t("Als root", "As root"), t("Met sudo", "With sudo"), false) { root = it }))), ui.space(10), go, ui.space(10), res)
    }
}

/** Adding or changing a server. Nothing is stored before the fingerprint is confirmed and signing in works. */
class ServerEdit(m: MainActivity, private val id: String?) : Screen(m) {
    private val old = id?.let { i -> app.servers.list().firstOrNull { it.id == i } }; override val title = if (old == null) t("Computer of server toevoegen", "Add computer or server") else t("Verbinding wijzigen", "Edit connection")
    private var how = if (old == null) "new" else "keep"; private lateinit var box: LinearLayout; private lateinit var name: android.widget.EditText; private lateinit var host: android.widget.EditText; private lateinit var port: android.widget.EditText; private lateinit var user: android.widget.EditText; private lateinit var sudo: android.widget.EditText; private lateinit var pw: android.widget.EditText; private lateinit var key: android.widget.EditText; private lateinit var pass: android.widget.EditText; private var computer = old?.computer ?: true; private var pair: Pair<String, String>? = null
    override fun build(): View {
        name = ui.field(t("Naam, bijvoorbeeld Thuisserver", "Name, for example Home server"), old?.name ?: ""); host = ui.field(t("Adres of IP, ook van Tailscale", "Address or IP, also from Tailscale"), old?.host ?: "", url = true); port = ui.field(t("Poort", "Port"), (old?.port ?: 22).toString()).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER }; user = ui.field(t("Gebruiker", "User"), old?.user ?: "", url = true); sudo = ui.field(if (old != null && app.servers.hasSudo(old.id)) t("Opgeslagen; vul in om te wijzigen", "Stored; fill in to change") else t("Sudo-wachtwoord (mag leeg)", "Sudo password (optional)"), secret = true)
        pw = ui.field(t("Wachtwoord", "Password"), secret = true); key = ui.field("-----BEGIN OPENSSH PRIVATE KEY-----", multi = true).apply { inputType = inputType or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }; pass = ui.field(t("Wachtwoord van de sleutel (mag leeg)", "Key passphrase (optional)"), secret = true); box = ui.col(gap = 10); draw()
        return ui.page(ui.group(ui.item(R.drawable.ic_monitor, t("SSH aanzetten op je computer", "Turn on SSH on your computer"), t("Uitleg voor Windows, Mac en Linux", "Instructions for Windows, Mac and Linux"), ui.arrow()) { m.open(SshHelp(m)) }, ui.switchItem(R.drawable.ic_server, t("Dit is een server", "This is a server"), t("Uit voor een gewone computer", "Off for a regular computer"), !computer) { computer = !it }), name, host, ui.row(ui.grow(user), port.apply { layoutParams = LinearLayout.LayoutParams(ui.dp(96), WRAP_CONTENT) }, gap = 10), ui.section(t("Aanmelden met", "Sign in with")), box, ui.section(t("Beheerdersrechten", "Administrator rights")), sudo, ui.note(t("Voor Linux en Mac: nodig om diensten te herstarten en voor volledige toegang. Meestal is dit je gewone wachtwoord. Aanmelden als root met een wachtwoord raden we af.", "For Linux and Mac: needed to restart services and for full access. Usually this is your normal password. We advise against signing in as root with a password.")), ui.space(6), ui.button(t("Verbinden en opslaan", "Connect and save"), icon = R.drawable.ic_link) { connect() }, *(if (old == null) emptyArray() else arrayOf<View>(ui.button(t("Server verwijderen", "Remove server"), false, true, R.drawable.ic_trash) { ui.confirm(t("${old.name} verwijderen?", "Remove ${old.name}?"), t("De server zelf verandert niet. De aanmeldgegevens verdwijnen van deze telefoon.", "The server itself doesn't change. The sign-in data is removed from this phone."), t("Verwijderen", "Remove"), true) { app.servers.remove(old.id); m.back() } }))).first
    }
    private fun draw() {
        val opts = (if (old != null) listOf(Triple("keep", t("Zoals nu", "As now"), t("De opgeslagen gegevens blijven", "The stored data stays"))) else emptyList()) + listOf(Triple("new", t("Wachtwoord, één keer", "Password, once"), t("JARVIS zet een eigen sleutel op de server en bewaart het wachtwoord niet", "JARVIS puts its own key on the server and doesn't store the password")), Triple("password", t("Wachtwoord", "Password"), t("Versleuteld bewaard op deze telefoon", "Stored encrypted on this phone")), Triple("own", t("Sleutel van JARVIS", "JARVIS key"), t("Je zet de publieke sleutel zelf op de server", "You put the public key on the server yourself")), Triple("key", t("Bestaande sleutel", "Existing key"), t("Plak hem of kies een bestand", "Paste it or choose a file")))
        val x = opts.first { it.first == how }; val v = ArrayList<View>(); v += ui.group(ui.item(R.drawable.ic_lock, x.second, x.third, ui.arrow()) { ui.choose(t("Aanmelden met", "Sign in with"), opts.map { Triple(it.second, it.third, it.first == how) }) { how = opts[it].first; draw() } })
        when (how) { "new", "password" -> v += pw; "key" -> { v += key; v += ui.button(t("Bestand kiezen", "Choose file"), false, icon = R.drawable.ic_folder) { m.file("*/*") { u -> load({ m.contentResolver.openInputStream(u)!!.use { val b = ByteArray(65536); var n = 0; while (n < b.size) { val r = it.read(b, n, b.size - n); if (r < 0) break; n += r }; String(b, 0, n) } }) { key.setText(it) } } }; v += pass }
            "own" -> { val p = pair; if (p == null) { v += ui.note(t("Sleutel wordt gemaakt…", "Making a key…")); load({ Ssh.newKey("jarvis-telefoon") }) { pair = it; if (how == "own") draw() } } else { v += ui.note(t("Voer dit uit op de server, als de gebruiker waarmee je aanmeldt:", "Run this on the server, as the user you sign in with:")); v += ui.card(ui.text(Machine.installCommand(p.second), 12).apply { typeface = Ui.MONO; setTextIsSelectable(true) }); v += ui.button(t("Kopiëren", "Copy"), false, icon = R.drawable.ic_copy) { m.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText("JARVIS", Machine.installCommand(p.second))); app.toast(t("Gekopieerd", "Copied")) } } } }
        for (y in v) (y.parent as? android.view.ViewGroup)?.removeView(y); box.removeAllViews(); v.forEachIndexed { i, y -> box.addView(y, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (i > 0) topMargin = ui.dp(10) }) }
    }
    private fun fail(w: Dialog, s: String) { w.dismiss(); ui.sheet(t("Verbinden lukt niet", "Can't connect"), ui.text(s, 15).apply { setTextIsSelectable(true) }) }
    private fun connect() {
        val h = host.text.toString().trim(); val p = port.text.toString().toIntOrNull() ?: 0; val u = user.text.toString().trim(); val n = name.text.toString(); val sd = sudo.text.toString().ifEmpty { if (old == null) "" else null }; val k = key.text.toString().trim() + "\n"; val ps = pass.text.toString().ifEmpty { null }; val word = pw.text.toString()
        if ((how == "new" || how == "password") && word.isEmpty()) return app.toast(t("Vul het wachtwoord in.", "Fill in the password.")); if (how == "key" && k.isBlank()) return app.toast(t("Plak een sleutel of kies een bestand.", "Paste a key or choose a file.")); val login = when (how) { "keep" -> null; "key" -> Login(privateKey = k, passphrase = ps); "own" -> Login(privateKey = (pair ?: return).first); else -> Login(password = word) }
        val w = ui.sheet(t("Verbinden…", "Connecting…"), ui.text("$h:$p", 14, C.MUTED)); load({ if (how == "key") Ssh.publicOf(k, ps); app.servers.probe(h, p, old?.pin) }, { fail(w, it) }) { pin ->
            fun save() { load({ app.servers.save(id, n, h, p, u, pin, login, sd, how == "new", computer) }, { fail(w, it) }) { r -> w.dismiss(); app.toast(r.name + t(" is verbonden", " is connected")); m.back(); app.io { app.servers.refresh(r) } } }
            val same = old != null && old.host == h && old.port == p && old.pin == pin; if (same) { save(); return@load }
            val changed = old != null && old.host == h && old.port == p && old.pin != null; var yes = false
            ui.sheet(if (changed) t("De vingerafdruk is veranderd", "The fingerprint has changed") else t("Klopt deze vingerafdruk?", "Is this fingerprint right?"), ui.card(ui.text(pin.print, 14, C.BRIGHT).apply { typeface = Ui.MONO; setTextIsSelectable(true) }, ui.note(pin.type)), *(if (changed) arrayOf<View>(ui.note(t("Dit hoort alleen bij een opnieuw geïnstalleerde server. Anders kan iemand de verbinding onderscheppen.", "This is only normal for a reinstalled server. Otherwise someone may be intercepting the connection."), C.BAD)) else emptyArray()), ui.note(t("Vergelijk hem op de server met: ", "Compare it on the server with: ") + "ssh-keygen -lf /etc/ssh/ssh_host_${when { pin.type.contains("ed25519") -> "ed25519"; pin.type.contains("ecdsa") -> "ecdsa"; else -> "rsa" }}_key.pub" + t(" (Windows: C:\\ProgramData\\ssh\\…)", " (Windows: C:\\ProgramData\\ssh\\…)")).apply { setTextIsSelectable(true) }).let { d -> val c = (d.findViewById<android.view.ViewGroup>(android.R.id.content)!!.getChildAt(0) as android.widget.ScrollView).getChildAt(0) as LinearLayout
                for (b in listOf(ui.button(t("Klopt, ga door", "It's right, continue"), true, changed) { yes = true; d.dismiss(); save() }, ui.button(t("Annuleren", "Cancel"), false) { d.dismiss() })) c.addView(b, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(10) }); d.setOnDismissListener { if (!yes) w.dismiss() } }
        }
    }
}
