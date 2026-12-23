package nl.jarvis.app.server

import android.content.Context
import nl.jarvis.app.App
import nl.jarvis.app.data.newId
import nl.jarvis.app.device.Asks
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class ServerInfo(val id: String, val name: String, val host: String, val port: Int, val user: String, val pin: HostPrint?, val byKey: Boolean, val os: Os = Os.LINUX, val computer: Boolean = false, /** The user allowed root. */ val full: Boolean = false, /** Signs in with all rights: root, or an administrator on Windows. */ val admin: Boolean = user == "root") { fun with(full: Boolean) = ServerInfo(id, name, host, port, user, pin, byKey, os, computer, full, admin) }
class Seen(val status: ServerStatus?, val error: String, val at: Long)

/** The servers this phone reaches by itself over SSH. Sign-in data is encrypted with the Android Keystore and never shown again. */
class Servers(private val app: App) {
    val access = Access(app)
    private val sp = app.getSharedPreferences("telservers", Context.MODE_PRIVATE); private val seen = ConcurrentHashMap<String, Seen>()
    @Synchronized fun list(): List<ServerInfo> = JSONArray(sp.getString("list", "[]")).list().map { ServerInfo(it.s("id"), it.s("name"), it.s("host"), it.optInt("port", 22), it.s("user"), HostPrint.of(it.s("pin")), it.optBoolean("key"), Os.of(it.s("os")), it.optBoolean("computer"), it.optBoolean("full"), it.optBoolean("admin", it.s("user") == "root")) }
    private fun store(l: List<ServerInfo>) { sp.edit().putString("list", JSONArray(l.map { obj("id" to it.id, "name" to it.name, "host" to it.host, "port" to it.port, "user" to it.user, "pin" to it.pin?.toString(), "key" to it.byKey, "os" to it.os.name, "computer" to it.computer, "full" to it.full, "admin" to it.admin) }).toString()).apply(); app.changed("servers") }
    fun seen(id: String): Seen? = seen[id]
    /** By name, address or part of the name; empty only works with a single server. */
    fun find(q: String): ServerInfo { val l = list(); val n = q.trim().lowercase(); return l.firstOrNull { it.id == q || it.name.lowercase() == n || it.host.lowercase() == n } ?: (if (n.isEmpty() || n in setOf("server", "de server", "mijn server", "computer", "de computer", "mijn computer", "pc", "mijn pc", "laptop")) l.singleOrNull() ?: l.filter { it.computer == Regex("computer|pc|laptop").containsMatchIn(n) }.singleOrNull()?.takeIf { n.isNotEmpty() } else l.filter { n in it.name.lowercase() }.singleOrNull()) ?: throw SshError(if (l.isEmpty()) "Er staat nog geen computer of server op deze telefoon. Voeg hem toe bij Servers." else "Welke computer of server bedoel je? Bekend: ${l.joinToString(", ") { it.name }}.", "server") }

    private fun login(id: String): Login { val o = JSONObject(app.secrets["server:$id"] ?: throw SshError("De aanmeldgegevens van deze server zijn niet meer leesbaar. Vul ze opnieuw in.", "secret")); fun v(k: String) = o.s(k).ifEmpty { null }
        return Login(v("password"), v("privateKey"), v("passphrase"), v("sudo")) }
    fun hasSudo(id: String) = try { login(id).sudo != null } catch (e: SshError) { false }
    fun target(s: ServerInfo): Target { access.open(); return Target(s.id, s.host, s.port, s.user, s.pin, login(s.id)) }
    fun machine(s: ServerInfo): Machine { access.open(); return Machine(s.name, Target(s.id, s.host, s.port, s.user, s.pin, login(s.id)), s.os) }
    /** Turning it on only works after root was really reached. */
    fun full(id: String, on: Boolean): String { val s = list().first { it.id == id }; val r = if (on) machine(s).testRoot() else ""; synchronized(this) { store(list().map { if (it.id == id) it.with(on) else it }) }; access.forget(id); access.note(s.name, if (on) "Volledige toegang aangezet" else "Volledige toegang uitgezet", false, "gebruiker", 1); return r }
    /** Everything off at once: root, open connections, given permissions and new connections, until the user turns access on again. */
    fun stopAll() { access.paused = true; Asks.denyAll(); access.forget(""); synchronized(this) { store(list().map { it.with(false) }) }; app.io { Ssh.dropAll() }; access.note("*", "Alle toegang uitgezet", false, "gebruiker", 1); app.changed("servers") }

    fun probe(host: String, port: Int, known: HostPrint? = null): HostPrint { access.open(); valid(host, port, "root"); return Ssh.probe(host, port, known?.type) }
    private fun valid(host: String, port: Int, user: String) { if (!Machine.HOST.matches(host)) throw SshError("Vul een geldig adres in, zonder http://."); if (port !in 1..65535) throw SshError("Een poort is een getal van 1 tot 65535."); if (!Machine.USER.matches(user)) throw SshError("Vul een geldige gebruikersnaam in.") }
    /**
     * Tests the sign-in and only then stores the server. [new] null keeps the current sign-in data; [sudo] null keeps the current sudo password.
     * [install] puts a new key on the server with the password and forgets the password.
     */
    fun save(id: String?, name: String, host: String, port: Int, user: String, pin: HostPrint, new: Login?, sudo: String?, install: Boolean, computer: Boolean = false): ServerInfo {
        access.open()
        valid(host, port, user); val sid = id ?: newId("tsv"); val cur = if (new == null) login(id ?: throw SshError("Kies een sleutel of vul een wachtwoord in.")) else if (sudo == null && id != null) try { login(id) } catch (e: SshError) { null } else null; var l = new ?: cur!!; if (l.password.isNullOrEmpty() && l.privateKey.isNullOrEmpty()) throw SshError("Kies een sleutel of vul een wachtwoord in.")
        val pw = (sudo ?: cur?.sudo)?.ifEmpty { null }; l = Login(l.password, l.privateKey, l.passphrase, pw); val label = name.trim().take(60).ifEmpty { host }; val test = "test:$sid"
        var os = Os.LINUX; var admin = false
        fun check(x: Login): Machine { val t = Target(test, host, port, user, pin, x); os = Machine.detect(t); return Machine(label, t, os) }
        try { val s = check(l); if (install && l.password != null) { val (key, pub) = Ssh.newKey("jarvis-telefoon"); s.install(pub); Ssh.drop(test); l = Login(null, key, null, pw); check(l) }; admin = if (os == Os.WINDOWS) try { check(l).testRoot(); true } catch (e: SshError) { false } else user == "root" } finally { Ssh.drop(test) }
        app.secrets["server:$sid"] = obj("password" to l.password, "privateKey" to l.privateKey, "passphrase" to l.passphrase, "sudo" to l.sudo).toString(); Ssh.drop(sid); seen.remove(sid)
        val r = ServerInfo(sid, label, host, port, user, pin, l.privateKey != null, os, computer, list().firstOrNull { it.id == sid }?.let { it.full && it.host == host && it.port == port && it.user == user && it.pin == pin } == true, admin); synchronized(this) { val all = list(); store(if (all.any { it.id == sid }) all.map { if (it.id == sid) r else it } else all + r) }; return r
    }
    @Synchronized fun remove(id: String) { store(list().filter { it.id != id }); app.secrets["server:$id"] = null; seen.remove(id); app.io { Ssh.closeTunnels(id); Ssh.drop(id); app.finder.clean() } }

    /** Fetches the state now. A failure is remembered too, so the list shows it. */
    fun refresh(s: ServerInfo): Seen { val r = try { Seen(machine(s).status(), "", System.currentTimeMillis()) } catch (e: SshError) { Seen(null, e.message!!, System.currentTimeMillis()) }; seen[s.id] = r; app.watch.keep(s.id, r); app.changed("servers.status"); return r }
    fun describe(q: String): String { val l = if (q.isBlank()) list().ifEmpty { listOf(find("")) } else listOf(find(q)); return l.joinToString("\n") { s -> val r = refresh(s); r.status?.let { StatusProbe.describe(s.name, it, app.nl) } ?: "${s.name}: ${r.error}" } }
}
