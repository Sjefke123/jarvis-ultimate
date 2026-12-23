package nl.jarvis.app.net

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.X509TrustManager

/** A problem with a message that can be shown to the user. */
class ApiError(val status: Int, message: String, val code: String = "") : Exception(message)

object Http {
    val JSON = "application/json; charset=utf-8".toMediaType()
    val base: OkHttpClient = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).followSslRedirects(false).build()
    fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Accepts exactly one certificate: the one whose fingerprint was in the pairing code. */
    class Pin(private val fp: String) : X509TrustManager {
        var seen = ""
        override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = throw CertificateException("niet gebruikt")
        override fun checkServerTrusted(c: Array<X509Certificate>, a: String) { seen = sha256(c[0].encoded); c[0].checkValidity(); if (!MessageDigest.isEqual(seen.toByteArray(), fp.toByteArray())) throw CertificateException("Het certificaat van de computer is anders dan bij het koppelen.") }
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    /** With an empty fingerprint the normal certificate authorities apply. */
    fun pinned(fp: String): OkHttpClient { if (fp.isEmpty()) return base; val tm = Pin(fp); val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }; return base.newBuilder().sslSocketFactory(ctx.socketFactory, tm).hostnameVerifier { _, _ -> true }.build() }

    fun fail(e: Exception, who: String): ApiError = when {
        e is ApiError -> e
        e is SSLHandshakeException || e is SSLPeerUnverifiedException -> ApiError(0, "De beveiligde verbinding met $who klopt niet. ${generateSequence<Throwable>(e) { it.cause }.last().message ?: ""}".trim(), "tls")
        e is java.net.SocketTimeoutException -> ApiError(0, "$who reageert niet op tijd.", "timeout")
        e.message == "Canceled" || e.message == "Socket closed" -> ApiError(0, "Gestopt.", "stopped")
        else -> ApiError(0, "$who is niet bereikbaar.", "offline")
    }
    fun body(o: Any?): RequestBody = (o?.toString() ?: "{}").toRequestBody(JSON)
}
fun JSONArray.list(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
fun JSONArray.strings(): List<String> = (0 until length()).map { optString(it) }
fun obj(vararg p: Pair<String, Any?>) = JSONObject().apply { for ((k, v) in p) put(k, v ?: JSONObject.NULL) }
/** Text of a field; empty for missing and null. */
fun JSONObject.s(k: String): String = if (isNull(k)) "" else optString(k)
