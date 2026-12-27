package nl.jarvis.app.net

import nl.jarvis.app.logic.Pairing
import nl.jarvis.app.logic.Plugs
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** One conversation with an MCP server (Streamable HTTP). The key only goes to the address the user chose. */
class Mcp(private val url: String, private val key: String?, private val who: String) {
    class Tool(val name: String, val description: String, val schema: JSONObject, val readOnly: Boolean)
    private var session = ""; private var version = VERSION; private var n = 0
    private val http = Http.base.newBuilder().readTimeout(60, TimeUnit.SECONDS).callTimeout(90, TimeUnit.SECONDS).followRedirects(false).build()

    private fun post(body: JSONObject): Pair<String, String> {
        val u = url.toHttpUrlOrNull() ?: throw ApiError(400, "Dit adres klopt niet.")
        if (!u.isHttps && !Pairing.privateHost(u.host)) throw ApiError(400, "Gebruik een https-adres voor $who; de sleutel zou anders leesbaar over internet gaan.")
        val r = Request.Builder().url(u).header("Accept", "application/json, text/event-stream").post(Http.body(body))
        if (!key.isNullOrEmpty()) r.header("Authorization", "Bearer $key"); if (session.isNotEmpty()) r.header("Mcp-Session-Id", session).header("MCP-Protocol-Version", version)
        try { return http.newCall(r.build()).execute().use { x ->
            if (x.code == 401 || x.code == 403) throw ApiError(x.code, "$who weigert de sleutel, of er is een sleutel nodig.")
            if (!x.isSuccessful) throw ApiError(x.code, "$who gaf fout ${x.code}.")
            x.header("mcp-session-id")?.let { session = it }
            val src = x.body!!.source(); src.request(MAX + 1L); if (src.buffer.size > MAX) throw ApiError(413, "Het antwoord van $who is te groot.")
            (x.header("content-type") ?: "") to src.buffer.readUtf8() } } catch (e: Exception) { throw Http.fail(e, who) }
    }
    private fun ask(method: String, params: JSONObject): JSONObject {
        val id = ++n; val (type, body) = post(obj("jsonrpc" to "2.0", "id" to id, "method" to method, "params" to params))
        for (m in Plugs.messages(type, body)) { val o = try { JSONObject(m) } catch (e: org.json.JSONException) { continue }; if (o.optInt("id") != id) continue
            o.optJSONObject("error")?.let { throw ApiError(502, "$who: ${it.s("message").take(200)}") }; return o.optJSONObject("result") ?: JSONObject() }
        throw ApiError(502, "Op dit adres antwoordt geen plugin.")
    }
    fun connect() {
        val r = ask("initialize", obj("protocolVersion" to VERSION, "capabilities" to JSONObject(), "clientInfo" to obj("name" to "JARVIS", "version" to "1")))
        version = r.s("protocolVersion").ifEmpty { VERSION }; post(obj("jsonrpc" to "2.0", "method" to "notifications/initialized"))
    }
    fun tools(): List<Tool> {
        val out = ArrayList<Tool>(); var cursor = ""
        for (page in 0..4) { val r = ask("tools/list", if (cursor.isEmpty()) JSONObject() else obj("cursor" to cursor))
            for (t in r.optJSONArray("tools")?.list().orEmpty()) out += Tool(t.s("name"), t.s("description"), t.optJSONObject("inputSchema") ?: obj("type" to "object", "properties" to JSONObject()), t.optJSONObject("annotations")?.optBoolean("readOnlyHint") == true)
            cursor = r.s("nextCursor"); if (cursor.isEmpty()) break }
        return out
    }
    fun call(tool: String, args: JSONObject): String {
        val r = ask("tools/call", obj("name" to tool, "arguments" to args))
        val text = (r.optJSONArray("content") ?: JSONArray()).list().mapNotNull { it.s("text").ifEmpty { null } }.joinToString("\n").ifEmpty { r.optJSONObject("structuredContent")?.toString() ?: "Klaar." }.take(8000)
        if (r.optBoolean("isError")) throw ApiError(502, "$who: ${text.take(300)}"); return text
    }
    private companion object { const val VERSION = "2025-06-18"; const val MAX = 2_000_000L }
}
