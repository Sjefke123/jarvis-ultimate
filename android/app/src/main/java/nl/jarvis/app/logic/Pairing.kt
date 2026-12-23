package nl.jarvis.app.logic

import java.net.URI
import java.net.URLDecoder

data class PairInfo(val urls: List<String>, val code: String, val fp: String)

object Pairing {
    /** jarvis://pair?url=…&url=…&code=…&fp=… — several addresses are allowed (home network, Tailscale). */
    fun parse(link: String): PairInfo? {
        val t = link.trim(); if (!t.startsWith("jarvis://pair?", true)) return null
        val urls = mutableListOf<String>(); var code = ""; var fp = ""
        for (p in t.substringAfter('?').split('&')) {
            val k = p.substringBefore('='); val v = try { URLDecoder.decode(p.substringAfter('=', ""), "UTF-8") } catch (e: Exception) { return null }
            when (k) { "url" -> v.split(',').mapNotNull(::address).let(urls::addAll); "code" -> code = normalizeCode(v); "fp" -> fp = v.lowercase().replace(":", "") }
        }
        if (urls.isEmpty() || code.length < 6 || (fp.isNotEmpty() && !Regex("[0-9a-f]{64}").matches(fp))) return null
        return PairInfo(urls.distinct(), code, fp)
    }
    fun normalizeCode(c: String) = c.uppercase().filter { it.isLetterOrDigit() }

    /** Turns what someone types ("192.168.1.10", "mijn-pc:7700") into a base address. */
    fun address(input: String): String? {
        var s = input.trim().trimEnd('/'); if (s.isEmpty() || s.any(Char::isWhitespace)) return null
        if (!s.contains("://")) s = "https://$s"
        return try {
            val u = URI(s); val host = u.host ?: return null
            if (u.scheme != "https" && u.scheme != "http" || u.userInfo != null) return null
            val port = if (u.port > 0) u.port else if (u.scheme == "https" && s.count { it == ':' } == 1 && input.contains("://")) 443 else 7700
            "${u.scheme}://$host:$port"
        } catch (e: Exception) { null }
    }

    /** Plain HTTP is only acceptable where nobody can listen in: the phone itself or inside a Tailscale tunnel. */
    fun plainAllowed(host: String): Boolean {
        if (host == "localhost" || host == "::1" || host == "[::1]" || host.endsWith(".ts.net", true)) return true
        val p = host.split('.').map { it.toIntOrNull() ?: return false }; if (p.size != 4) return false
        return p[0] == 127 || (p[0] == 100 && p[1] in 64..127)
    }
    fun privateHost(host: String): Boolean {
        if (plainAllowed(host) || host.endsWith(".local", true) || (!host.contains('.') && !host.contains(':'))) return true
        val p = host.split('.').map { it.toIntOrNull() ?: return false }; if (p.size != 4) return false
        return p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31) || (p[0] == 169 && p[1] == 254)
    }
    fun prettyFp(fp: String) = fp.uppercase().chunked(4).joinToString(" ")
}
