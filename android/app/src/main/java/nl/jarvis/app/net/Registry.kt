package nl.jarvis.app.net

import nl.jarvis.app.logic.Auth
import nl.jarvis.app.logic.Plug
import nl.jarvis.app.logic.Proof
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** The public list of MCP servers (registry.modelcontextprotocol.io): thousands of connectors, made by others and not checked by JARVIS. */
object Registry {
    fun search(q: String): List<Plug> {
        val u = "https://registry.modelcontextprotocol.io/v0.1/servers".toHttpUrl().newBuilder().addQueryParameter("search", q).addQueryParameter("limit", "60").addQueryParameter("version", "latest").build()
        val body = try { Http.base.newBuilder().callTimeout(20, TimeUnit.SECONDS).build().newCall(Request.Builder().url(u).header("Accept", "application/json").build()).execute().use { if (!it.isSuccessful) throw ApiError(it.code, "De openbare lijst gaf fout ${it.code}."); it.body!!.string() } } catch (e: Exception) { throw Http.fail(e, "De openbare lijst") }
        return try { read(JSONObject(body)) } catch (e: org.json.JSONException) { throw ApiError(502, "De openbare lijst gaf een onverwacht antwoord.") }
    }
    /** Only servers with a fixed https address can be used from a phone; the rest runs as a program on a computer. */
    fun read(o: JSONObject): List<Plug> = o.getJSONArray("servers").list().mapNotNull { row ->
        val s = row.optJSONObject("server") ?: return@mapNotNull null
        val url = s.optJSONArray("remotes")?.list()?.firstOrNull { it.s("type") == "streamable-http" && it.s("url").startsWith("https://") && '{' !in it.s("url") }?.s("url") ?: return@mapNotNull null
        val name = s.s("title").ifEmpty { s.s("name").substringAfterLast('/') }.take(40); val about = s.s("description").take(200)
        Plug(name, url, Auth.ADDRESS, "Openbaar", s.s("name").substringBefore('/'), about, about, s.optJSONObject("repository")?.s("url")?.takeIf { it.startsWith("https://") } ?: "https://registry.modelcontextprotocol.io", Proof.REGISTRY)
    }.distinctBy { it.url }
}
