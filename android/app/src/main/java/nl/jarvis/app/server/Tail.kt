package nl.jarvis.app.server

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import nl.jarvis.app.App
import nl.jarvis.app.net.*
import org.json.JSONObject

/** A device in the user's own Tailscale network. [own] is the computer that gave the list. */
class Peer(val name: String, val dns: String, val os: String, val ip: String, val online: Boolean, val seen: String, val own: Boolean, val exit: Boolean)

/** Reads the list of devices from the official `tailscale status --json` on a computer of the user. What Tailscale does not allow stays impossible. */
object Tail {
    const val APP = "com.tailscale.ipn"
    fun installed(app: App) = app.packageManager.getLaunchIntentForPackage(APP) != null
    /** A VPN runs on this phone; Android does not say which one. */
    fun vpn(app: App): Boolean { val c = app.getSystemService(ConnectivityManager::class.java)!!; return c.allNetworks.any { c.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true } }
    /** The phone itself has an address in the range of Tailscale. */
    fun connected(): Boolean = try { java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.any { a -> val b = a.address; b.size == 4 && b[0] == 100.toByte() && (b[1].toInt() and 255) in 64..127 } } catch (_: Exception) { false }
    fun parse(s: String): List<Peer> { val o = JSONObject(s); fun one(x: JSONObject, own: Boolean): Peer { val ips = x.optJSONArray("TailscaleIPs"); val dns = x.s("DNSName").trimEnd('.'); return Peer(dns.substringBefore('.').ifEmpty { x.s("HostName") }, dns, x.s("OS"), ips?.let { a -> (0 until a.length()).map { a.getString(it) }.let { l -> l.firstOrNull { '.' in it } ?: l.firstOrNull() } }.orEmpty(), x.optBoolean("Online") || own, x.s("LastSeen").take(10).takeIf { it > "1000" }.orEmpty(), own, x.optBoolean("ExitNode")) }
        val l = ArrayList<Peer>(); o.optJSONObject("Self")?.let { l += one(it, true) }; o.optJSONObject("Peer")?.let { p -> for (k in p.keys()) l += one(p.getJSONObject(k), false) }; return l.filter { it.ip.isNotEmpty() }.sortedWith(compareBy({ !it.online }, { it.name.lowercase() })) }
    /** Tries the user's computers one after the other until one has Tailscale. */
    fun devices(app: App): Pair<ServerInfo, List<Peer>> { var why = if (app.nl) "Voeg eerst één computer of server met Tailscale toe bij Servers. Daar haalt JARVIS de lijst op." else "First add one computer or server with Tailscale under Servers. JARVIS gets the list there."
        for (s in app.servers.list()) try { val x = app.servers.machine(s).let { m -> if (s.os == nl.jarvis.app.logic.Os.WINDOWS) m.exec("tailscale status --json", 20_000) else m.script("PATH=\$PATH:/usr/local/bin:/opt/homebrew/bin:/Applications/Tailscale.app/Contents/MacOS; command -v tailscale >/dev/null || { [ -x /Applications/Tailscale.app/Contents/MacOS/Tailscale ] && alias tailscale=/Applications/Tailscale.app/Contents/MacOS/Tailscale; }; tailscale status --json", 20_000) }
            if (x.out.trim().startsWith("{")) { val l = parse(x.out); if (l.isNotEmpty()) return s to l } else if (x.code != 127) why = "${s.name}: " + x.err.trim().take(200).ifEmpty { if (app.nl) "Tailscale antwoordt niet" else "Tailscale does not answer" } } catch (e: SshError) { why = "${s.name}: ${e.message}" }
        throw SshError(why, "tailscale") }
    /** Can this phone reach SSH there? The answer includes what Tailscale's own rules allow. */
    fun ssh(p: Peer) = Web.reachable(p.ip, 22, 3000)
    private val PORTS = listOf(80, 443, 3000, 3001, 5000, 5678, 8000, 8006, 8080, 8081, 8096, 8123, 8443, 8888, 9000, 9090, 9443, 11434, 19999)
    /** Websites that answer on this device, on the ports that home servers usually use. */
    fun sites(p: Peer): List<Web.Hit> { val out = java.util.Collections.synchronizedList(ArrayList<Pair<Int, Web.Hit>>()); PORTS.map { n -> Thread { if (Web.reachable(p.ip, n, 2500)) Web.probe(p.ip, n)?.let { out += n to it } }.apply { isDaemon = true; start() } }.forEach { it.join(12_000) }; return out.toList().sortedBy { it.first }.map { it.second } }
    fun diagnose(app: App): List<String> { fun t(a: String, b: String) = if (app.nl) a else b
        val on = connected(); return listOf(if (installed(app)) t("✓ De Tailscale-app staat op deze telefoon", "✓ The Tailscale app is on this phone") else t("✗ De Tailscale-app staat niet op deze telefoon", "✗ The Tailscale app is not on this phone"), if (on) t("✓ Deze telefoon zit in je Tailscale-netwerk", "✓ This phone is in your Tailscale network") else if (vpn(app)) t("✗ Er staat een andere VPN aan. Android laat er maar één tegelijk toe", "✗ Another VPN is on. Android allows only one at a time") else t("✗ Tailscale staat uit op deze telefoon. Open de app en zet hem aan", "✗ Tailscale is off on this phone. Open the app and turn it on")) + app.servers.list().map { s -> if (Web.reachable(s.host, s.port, 3000)) t("✓ ${s.name} is bereikbaar", "✓ ${s.name} is reachable") else t("✗ ${s.name} is niet bereikbaar op ${s.host}:${s.port}", "✗ ${s.name} is not reachable at ${s.host}:${s.port}") } }
}
