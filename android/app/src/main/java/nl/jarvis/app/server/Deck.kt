package nl.jarvis.app.server

import android.content.Intent
import android.net.Uri
import nl.jarvis.app.App
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import org.json.JSONObject

/** Works together with the user's own ServerDeck app: opens it at the right place and takes over its servers and apps from a backup file or QR code. */
object Deck {
    private val NAMES = listOf("nl.serverhub.app", "nl.serverhub.app.debug")
    fun installed(app: App): String? = NAMES.firstOrNull { app.packageManager.getLaunchIntentForPackage(it) != null }
    fun version(app: App): String = installed(app)?.let { try { app.packageManager.getPackageInfo(it, 0).versionName } catch (_: Exception) { null } }.orEmpty()
    /** [route] is a page of ServerDeck, such as home, apps, ssh, files or diagnostics. */
    fun open(app: App, route: String = ""): Intent? { val p = installed(app) ?: return null; return app.packageManager.getLaunchIntentForPackage(p)?.apply { if (route.isNotEmpty()) putExtra("route", route); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP) } }
    /** Opens one app inside ServerDeck, where its sign-in is already remembered. */
    fun card(app: App, id: String): Intent? = installed(app)?.let { Intent(Intent.ACTION_VIEW, Uri.parse("serverhub://app/${Uri.encode(id)}")).setPackage(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    class Prof(val id: String, val name: String, val host: String, val port: Int, val user: String, val pins: List<HostPrint>, val login: Login?)
    class Pack(val servers: List<Prof>, val apps: List<JSONObject>)
    private fun print(type: String, f: String) = HostPrint(type, if (f.startsWith("SHA256:")) f.trimEnd('=') else "SHA256:" + f.trimEnd('='))
    /** Reads a backup or the text of a shared QR code. The password is only needed for a locked file and is not kept. */
    fun read(text: String, password: String?, nl: Boolean): Pack {
        fun t(a: String, b: String) = if (nl) a else b
        var s = text.trim()
        if (DeckFile.locked(s)) s = try { DeckFile.open(s, password ?: throw SshError(t("Dit bestand is op slot. Vul het wachtwoord in dat je in ServerDeck koos.", "This file is locked. Fill in the password you chose in ServerDeck."), "locked")) } catch (e: IllegalArgumentException) { throw SshError(if (e.message == "wachtwoord") t("Dit wachtwoord klopt niet.", "This password is not right.") else t("Dit bestand is beschadigd.", "This file is damaged."), if (e.message == "wachtwoord") "locked" else "file") }
        val o = try { JSONObject(s) } catch (_: org.json.JSONException) { throw SshError(t("Dit is geen bestand of code van ServerDeck.", "This is not a file or code from ServerDeck."), "file") }
        if (o.has("serverdeck")) return Pack(listOf(Prof("", o.s("name"), o.s("host"), o.optInt("port", 22), o.s("user"), o.optJSONArray("keys")?.let { k -> (0 until k.length()).mapNotNull { i -> k.getString(i).split(' ').takeIf { it.size == 2 }?.let { print(it[0], it[1]) } } }.orEmpty(), o.s("password").ifEmpty { null }?.let { Login(password = it) })), emptyList())
        if (!o.has("profiles")) throw SshError(t("Dit is geen bestand of code van ServerDeck.", "This is not a file or code from ServerDeck."), "file")
        val sec = o.optJSONObject("secrets") ?: JSONObject(); val known = o.optJSONArray("knownHosts")?.list().orEmpty()
        return Pack(o.getJSONArray("profiles").list().filter { it.s("sshHost").isNotEmpty() }.map { p -> val id = p.s("id"); val h = p.s("sshHost").trim(); val port = p.optInt("sshPort", 22); val key = p.s("sshKeyId").ifEmpty { null }?.let { sec.s("ssh_key:$it").ifEmpty { null }?.let { k -> Login(privateKey = k.trim() + "\n", passphrase = sec.s("ssh_kp:$it").ifEmpty { null }) } }
            Prof(id, p.s("name").ifEmpty { h }, h, port, p.s("sshUser"), known.filter { it.s("hostPort") == "$h:$port" }.map { print(it.s("type"), it.s("fingerprintSha256")) }, key ?: sec.s("ssh_pw:$id").ifEmpty { null }?.let { Login(password = it) }) }, o.optJSONArray("apps")?.list().orEmpty())
    }
    /** Connects the servers that are not on this phone yet and takes over the apps. Says per server what worked. */
    fun take(app: App, k: Pack): String {
        fun t(a: String, b: String) = if (app.nl) a else b
        val ids = HashMap<String, String>(); val out = ArrayList<String>()
        for (p in k.servers) {
            val old = app.servers.list().firstOrNull { it.host.equals(p.host, true) && it.port == p.port && it.user == p.user }; if (old != null) { ids[p.id] = old.id; out += t("${old.name}: stond al op deze telefoon", "${old.name}: already on this phone"); continue }
            if (p.login == null) { out += t("${p.name}: geen aanmeldgegevens in dit bestand. Voeg hem toe bij Servers (${p.user}@${p.host}).", "${p.name}: no sign-in data in this file. Add it under Servers (${p.user}@${p.host})."); continue }
            // The fingerprint that ServerDeck already trusted has to be the one the server shows now.
            try { val now = app.servers.probe(p.host, p.port, p.pins.firstOrNull()); if (p.pins.none { it.print == now.print }) { out += if (p.pins.isEmpty()) t("${p.name}: ServerDeck kent de vingerafdruk nog niet. Voeg hem toe bij Servers.", "${p.name}: ServerDeck doesn't know the fingerprint yet. Add it under Servers.") else t("${p.name}: LET OP, de vingerafdruk is anders dan in ServerDeck. Niet verbonden.", "${p.name}: WARNING, the fingerprint differs from ServerDeck. Not connected."); continue }
                val s = app.servers.save(null, p.name, p.host, p.port, p.user, now, p.login, null, false); ids[p.id] = s.id; out += t("${p.name}: verbonden", "${p.name}: connected") } catch (e: SshError) { out += "${p.name}: ${e.message}" } }
        val list = k.apps.filter { it.s("url").isNotEmpty() }.map { a -> AppLink("", ids[a.s("profileId")] ?: "", a.s("name"), Kind.deck(a.s("category")), a.s("description"), a.s("url"), a.optInt("port").takeIf { it > 0 } ?: Web.parts(a.s("url"))?.second ?: 0, "ServerDeck", a.s("container"), "", a.s("tunnel").takeIf { ids[a.s("profileId")] != null }.orEmpty(), favorite = a.optBoolean("favorite"), hidden = a.optBoolean("hidden"), deck = a.s("id")) }
        if (list.isNotEmpty()) { app.finder.adopt(list); out += t("${list.size} apps overgenomen", "${list.size} apps taken over") }; return out.joinToString("\n").ifEmpty { t("Er stond niets in dit bestand.", "This file was empty.") }
    }
}
