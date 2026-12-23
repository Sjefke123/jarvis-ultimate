package nl.jarvis.app.server

import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException

/** Finds out whether an address really is a website, with the same rules as ServerDeck. Every step has a hard time limit and certificate checks always stay on. */
object Web {
    /** [login] when the page asks for a password. */
    class Hit(val url: String, val title: String, val login: Boolean)
    private val TAGS = Regex("</?(html|head|body|title|script|div|meta)\\b", RegexOption.IGNORE_CASE); private val PASSWORD = Regex("<input[^>]+type\\s*=\\s*[\"']?password", RegexOption.IGNORE_CASE)
    fun name(host: String) = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
    fun parts(url: String): Pair<String, Int>? = try { val u = URI(url); (u.host ?: throw IllegalArgumentException()).removeSurrounding("[", "]") to (if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80) } catch (_: Exception) { null }
    fun reachable(host: String, port: Int, ms: Int = 2500) = try { Socket().use { it.connect(InetSocketAddress(host, port), ms) }; true } catch (_: Exception) { false }
    private fun badCertificate(e: Throwable) = generateSequence(e) { it.cause }.take(8).any { it is CertificateException || it is CertPathValidatorException }
    private fun open(u: String, ms: Int) = (URL(u).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply { instanceFollowRedirects = false; connectTimeout = ms; readTimeout = ms; setRequestProperty("User-Agent", "Mozilla/5.0 (JARVIS)"); setRequestProperty("Accept", "text/html,*/*;q=0.8") }

    /** Does this address answer now? A question to sign in or a certificate of its own counts as an answer. */
    fun answers(url: String, ms: Int = 4000): Boolean { val c = try { open(url, ms) } catch (_: Exception) { return false }; return try { c.responseCode in 100..499 && c.responseCode != 404 } catch (e: Exception) { badCertificate(e) } finally { c.disconnect() } }

    /** Tries http and https at the same time; http wins when both answer, as it opens without a warning. */
    fun probe(host: String, port: Int, ms: Long = 5000): Hit? { var s: Hit? = null; val t = Thread { s = one("https", host, port, ms) }.apply { isDaemon = true; start() }; val h = one("http", host, port, ms); if (h != null) return h; t.join(ms + 500); return s }
    fun site(domain: String, https: Boolean, ms: Long = 6000): Hit? = (if (https) one("https", domain, 443, ms) else null) ?: one("http", domain, 80, ms) ?: if (https) null else one("https", domain, 443, ms)

    private fun one(scheme: String, host: String, port: Int, ms: Long): Hit? {
        val url = "$scheme://${name(host)}" + if (scheme == "https" && port == 443 || scheme == "http" && port == 80) "" else ":$port"; val end = System.nanoTime() + ms * 1_000_000; var at = url; var moved = false
        repeat(5) {
            val left = (end - System.nanoTime()) / 1_000_000; if (left <= 0) return if (moved) Hit(url, "", false) else null
            val c = try { open(at, minOf(3500, left.toInt().coerceAtLeast(300))) } catch (_: Exception) { return if (moved) Hit(url, "", false) else null }
            try {
                val code = c.responseCode; val type = c.contentType.orEmpty(); if (code == -1) return null
                // A redirect is a website already, also when its target, such as a domain name, can't be found from here.
                if (code in 300..399) { moved = true; val next = c.getHeaderField("Location")?.let { try { URI(at).resolve(it.trim()).toString() } catch (_: Exception) { null } }; if (next == null || !next.startsWith("http")) return Hit(url, "", false); at = next; return@repeat }
                val body = read(c, end); if (code == 400 && scheme == "http" && !moved && body.contains("https", true)) return null
                val web = type.contains("html", true) || type.contains("json", true) || code == 200 && type.startsWith("text/plain", true) || TAGS.containsMatchIn(body) || code == 401 || code == 403 || moved
                return if (web) Hit(url, nl.jarvis.app.logic.AppScan.title(body), code == 401 || PASSWORD.containsMatchIn(body)) else null
            } catch (e: Exception) { if (moved) return Hit(url, "", false); return if (scheme == "https" && badCertificate(e)) Hit(url, "", false) else null } finally { c.disconnect() }
        }
        return if (moved) Hit(url, "", false) else null
    }
    private fun read(c: HttpURLConnection, end: Long): String { val s = (if (c.responseCode >= 400) c.errorStream else c.inputStream) ?: return ""; val o = java.io.ByteArrayOutputStream(); val b = ByteArray(8192); try { while (o.size() < 131_072 && System.nanoTime() < end) { val n = s.read(b); if (n < 0) break; o.write(b, 0, n) } } catch (_: Exception) {}; return o.toString("UTF-8") }

    /** Step by step in plain language: name, connection, answer. */
    fun diagnose(url: String, nl: Boolean): List<String> {
        fun t(a: String, b: String) = if (nl) a else b
        val (host, port) = parts(url) ?: return listOf(t("✗ Dit is geen geldig adres: $url", "✗ This is not a valid address: $url")); val out = ArrayList<String>()
        val ip = try { InetAddress.getByName(host).let { if (it is Inet6Address) "[${it.hostAddress}]" else it.hostAddress } } catch (_: UnknownHostException) { return listOf(t("✗ De naam “$host” is niet te vinden. Klopt het adres, en staat Tailscale aan?", "✗ The name “$host” could not be found. Is the address right, and is Tailscale on?")) }; out += t("✓ Adres gevonden: $ip", "✓ Address found: $ip")
        try { Socket().use { it.connect(InetSocketAddress(host, port), 4000) }; out += t("✓ Poort $port neemt verbindingen aan", "✓ Port $port accepts connections") }
        catch (_: SocketTimeoutException) { return out + t("✗ Geen antwoord op poort $port. Een firewall houdt het tegen, of de server staat uit.", "✗ No answer on port $port. A firewall blocks it, or the server is off.") }
        catch (_: ConnectException) { return out + t("✗ Poort $port weigert de verbinding. De app draait waarschijnlijk niet.", "✗ Port $port refuses the connection. The app is probably not running.") }
        catch (e: Exception) { return out + t("✗ Verbinden lukt niet: ${e.message}", "✗ Can't connect: ${e.message}") }
        val h = probe(host, port, 8000); out += if (h == null) t("✗ De poort is open, maar er kwam binnen 8 seconden geen webpagina. De app start misschien nog, of is geen website.", "✗ The port is open, but no web page came within 8 seconds. The app may be starting, or is not a website.") else t("✓ Er antwoordt een webpagina op ${h.url}", "✓ A web page answers at ${h.url}")
        return out
    }
}
