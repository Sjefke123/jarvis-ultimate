package nl.jarvis.app.net

import nl.jarvis.app.logic.Pairing
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Signing in to a service in the browser, the way the MCP standard describes it (OAuth with PKCE). JARVIS never sees a password. */
object OAuth {
    const val BACK = "jarvis://oauth"
    private val http get() = Http.base.newBuilder().followRedirects(false).build()
    private fun safe(u: String) = u.toHttpUrlOrNull()?.takeIf { it.isHttps || Pairing.privateHost(it.host) } ?: throw ApiError(400, "Deze dienst geeft een onveilig adres op.")
    private fun random(n: Int) = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(n).also { SecureRandom().nextBytes(it) })
    private fun json(r: Request): JSONObject? = http.newCall(r).execute().use { x -> if (!x.isSuccessful) null else try { JSONObject(x.body!!.string()) } catch (e: org.json.JSONException) { null } }
    private fun get(u: String) = json(Request.Builder().url(safe(u)).header("Accept", "application/json").build())
    /** The well-known address belongs between the host and the path. */
    private fun known(base: String, name: String): List<String> { val u = safe(base); val root = "${u.scheme}://${u.host}${if (u.port == okhttp3.HttpUrl.defaultPort(u.scheme)) "" else ":${u.port}"}"; val path = u.encodedPath.trimEnd('/'); return listOf("$root/.well-known/$name$path", "$root/.well-known/$name").distinct() }

    /** What is needed to start: the page to open, and what to keep until the browser comes back. */
    fun begin(url: String, who: String): Pair<String, JSONObject> = try {
        val resource = known(url, "oauth-protected-resource").firstNotNullOfOrNull { get(it) }
        val issuer = resource?.optJSONArray("authorization_servers")?.optString(0)?.ifEmpty { null } ?: safe(url).let { "${it.scheme}://${it.host}" }
        val meta = (known(issuer, "oauth-authorization-server") + known(issuer, "openid-configuration")).firstNotNullOfOrNull { get(it) }?.takeIf { it.s("authorization_endpoint").isNotEmpty() && it.s("token_endpoint").isNotEmpty() }
            ?: throw ApiError(400, "Bij $who kun je niet met één tik inloggen. Gebruik een sleutel.")
        val register = meta.s("registration_endpoint").ifEmpty { throw ApiError(400, "$who laat JARVIS zich niet zelf aanmelden. Gebruik een sleutel.") }
        val client = json(Request.Builder().url(safe(register)).post(Http.body(obj("client_name" to "JARVIS", "redirect_uris" to JSONArray().put(BACK), "grant_types" to JSONArray().put("authorization_code").put("refresh_token"), "response_types" to JSONArray().put("code"), "token_endpoint_auth_method" to "none"))).build())
            ?: throw ApiError(400, "$who weigerde de aanmelding van JARVIS. Gebruik een sleutel.")
        val verifier = random(48); val state = random(18)
        val page = safe(meta.s("authorization_endpoint")).newBuilder().addQueryParameter("response_type", "code").addQueryParameter("client_id", client.s("client_id")).addQueryParameter("redirect_uri", BACK).addQueryParameter("state", state)
            .addQueryParameter("code_challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))).addQueryParameter("code_challenge_method", "S256").addQueryParameter("resource", url)
        resource?.optJSONArray("scopes_supported")?.strings()?.takeIf { it.isNotEmpty() }?.let { page.addQueryParameter("scope", it.joinToString(" ")) }
        page.build().toString() to obj("name" to who, "url" to url, "state" to state, "verifier" to verifier, "client" to client.s("client_id"), "secret" to client.s("client_secret"), "token" to meta.s("token_endpoint"))
    } catch (e: Exception) { throw Http.fail(e, who) }

    private fun tokens(keep: JSONObject, form: FormBody.Builder): JSONObject {
        form.add("client_id", keep.s("client")).add("resource", keep.s("url")); if (keep.s("secret").isNotEmpty()) form.add("client_secret", keep.s("secret"))
        val t = try { json(Request.Builder().url(safe(keep.s("token"))).header("Accept", "application/json").post(form.build()).build()) } catch (e: Exception) { throw Http.fail(e, keep.s("name")) }
        val access = t?.s("access_token")?.ifEmpty { null } ?: throw ApiError(401, "Inloggen bij ${keep.s("name")} is niet gelukt. Probeer het nog eens.")
        val life = t.optLong("expires_in"); return obj("access" to access, "refresh" to t.s("refresh_token").ifEmpty { keep.s("refresh") }, "until" to if (life > 0) System.currentTimeMillis() + life * 1000 else 0L, "client" to keep.s("client"), "secret" to keep.s("secret"), "token" to keep.s("token"), "url" to keep.s("url"), "name" to keep.s("name"))
    }
    fun finish(keep: JSONObject, code: String) = tokens(keep, FormBody.Builder().add("grant_type", "authorization_code").add("code", code).add("redirect_uri", BACK).add("code_verifier", keep.s("verifier")))
    fun refresh(keep: JSONObject) = tokens(keep, FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", keep.s("refresh")))
}
