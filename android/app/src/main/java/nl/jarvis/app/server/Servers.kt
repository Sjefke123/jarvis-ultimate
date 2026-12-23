package nl.jarvis.app.server

import android.content.Context
import nl.jarvis.app.App
import nl.jarvis.app.data.newId
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class ServerInfo(val id: String, val name: String, val host: String, val port: Int, val user: String, val pin: HostPrint?, val byKey: Boolean)
class Seen(val status: ServerStatus?, val error: String, val at: Long)

/** The servers this phone reaches by itself over SSH. Sign-in data is encrypted with the Android Keystore and never shown again. */
class Servers(private val app: App) {
    private val sp = app.getSharedPreferences("telservers", Context.MODE_PRIVATE); private val seen = ConcurrentHashMap<String, Seen>()
    @Synchronized fun list(): List<ServerInfo> = JSONArray(sp.getString("list", "[]")).list().map { ServerInfo(it.s("id"), it.s("name"), it.s("host"), it.optInt("port", 22), it.s("user"), HostPrint.of(it.s("pin")), it.optBoolean("key")) }
    private fun store(l: List<ServerInfo>) { sp.edit().putString("list", JSONArray(l.map { obj("id" to it.id, "name" to it.name, "host" to it.host, "port" to it.port, "user" to it.user, "pin" to it.pin?.toString(), "key" to it.byKey) }).toString()).apply(); app.changed("servers") }
    fun seen(id: String): Seen? = seen[id]
    /** By name, address or part of the name; empty only works with a single server. */
    fun find(q: String): ServerInfo { val l = list(); val n = q.trim().lowercase(); return l.firstOrNull { it.id == q || it.name.lowercase() == n || it.host.lowercase() == n } ?: (if (n.isEmpty() || n in setOf("server", "de server", "mijn server")) l.singleOrNull() else l.filter { n in it.name.lowercase() }.singleOrNull()) ?: throw SshError(if (l.isEmpty()) "Er staat nog geen server op deze telefoon. Voeg hem toe bij Servers." else "Welke server bedoel je? Bekend: ${l.joinToString(", ") { it.name }}.", "server") }

    private fun login(id: String): Login { val o = JSONObject(app.secrets["server:$id"] ?: throw SshError("De aanmeldgegevens van deze server zijn niet meer leesbaar. Vul ze opnieuw in.", "secret")); fun v(k: String) = o.s(k).ifEmpty { null }
        return Login(v("password"), v("privateKey"), v("passphrase"), v("sudo")) }
    fun hasSudo(id: String) = try { login(id).sudo != null } catch (e: SshError) { false }
    fun linux(s: ServerInfo) = Linux(s.name, Target(s.id, s.host, s.port, s.user, s.pin, login(s.id)))

    fun probe(host: String, port: Int, known: HostPrint? = null): HostPrint { valid(host, port, "root"); return Ssh.probe(host, port, known?.type) }
    private fun valid(host: String, port: Int, user: String) { if (!Linux.HOST.matches(host)) throw SshError("Vul een geldig adres in, zonder http://."); if (port !in 1..65535) throw SshError("Een poort is een getal van 1 tot 65535."); if (!Linux.USER.matches(user)) throw SshError("Vul een geldige gebruikersnaam in.") }
    /**
     * Tests the sign-in and only then stores the server. [new] null keeps the current sign-in data; [sudo] null keeps the current sudo password.
     * [install] puts a new key on the server with the password and forgets the password.
     */
    fun save(id: String?, name: String, host: String, port: Int, user: String, pin: HostPrint, new: Login?, sudo: String?, install: Boolean): ServerInfo {
        valid(host, port, user); val sid = id ?: newId("tsv"); val cur = if (new == null) login(id ?: throw SshError("Kies een sleutel of vul een wachtwoord in.")) else if (sudo == null && id != null) try { login(id) } catch (e: SshError) { null } else null; var l = new ?: cur!!; if (l.password.isNullOrEmpty() && l.privateKey.isNullOrEmpty()) throw SshError("Kies een sleutel of vul een wachtwoord in.")
        val pw = (sudo ?: cur?.sudo)?.ifEmpty { null }; l = Login(l.password, l.privateKey, l.passphrase, pw); val label = name.trim().take(60).ifEmpty { host }; val test = "test:$sid"
        fun check(x: Login): Linux = Linux(label, Target(test, host, port, user, pin, x)).also { if (!it.exec("uname -s", 15_000).out.contains("Linux")) throw SshError("Verbonden, maar dit is geen Linux-server.") }
        try { val s = check(l); if (install && l.password != null) { val (key, pub) = Ssh.newKey("jarvis-telefoon"); s.install(pub); Ssh.drop(test); l = Login(null, key, null, pw); check(l) } } finally { Ssh.drop(test) }
        app.secrets["server:$sid"] = obj("password" to l.password, "privateKey" to l.privateKey, "passphrase" to l.passphrase, "sudo" to l.sudo).toString(); Ssh.drop(sid); seen.remove(sid)
        val r = ServerInfo(sid, label, host, port, user, pin, l.privateKey != null); synchronized(this) { val all = list(); store(if (all.any { it.id == sid }) all.map { if (it.id == sid) r else it } else all + r) }; return r
    }
    @Synchronized fun remove(id: String) { store(list().filter { it.id != id }); app.secrets["server:$id"] = null; seen.remove(id); app.io { Ssh.drop(id) } }

    /** Fetches the state now. A failure is remembered too, so the list shows it. */
    fun refresh(s: ServerInfo): Seen { val r = try { Seen(linux(s).status(), "", System.currentTimeMillis()) } catch (e: SshError) { Seen(null, e.message!!, System.currentTimeMillis()) }; seen[s.id] = r; app.changed("servers.status"); return r }
    fun describe(q: String): String { val l = if (q.isBlank()) list().ifEmpty { listOf(find("")) } else listOf(find(q)); return l.joinToString("\n") { s -> val r = refresh(s); r.status?.let { StatusProbe.describe(s.name, it, app.nl) } ?: "${s.name}: ${r.error}" } }
}
