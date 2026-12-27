package nl.jarvis.app.net

import android.os.Build
import android.os.Handler
import android.os.Looper
import nl.jarvis.app.App
import nl.jarvis.app.logic.PairInfo
import nl.jarvis.app.logic.Pairing
import nl.jarvis.app.logic.SseParser
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.TimeUnit

/** The paired computer: REST calls, streaming answers and the live channel. */
class Pc(private val app: App) {
    private val p get() = app.prefs
    @Volatile private var client = Http.pinned(p.pcFp)
    @Volatile var online = false; private set
    @Volatile var status: JSONObject? = null; private set
    private var ws: WebSocket? = null; private var ready = false; private var wanted = false; private var delay = 2000L; private val main = Handler(Looper.getMainLooper())
    val host: String get() = p.pcName.ifEmpty { "Je computer" }

    private fun guard(url: String) { val u = url.toHttpUrl(); if (!u.isHttps && !Pairing.plainAllowed(u.host)) throw ApiError(0, "Een onversleutelde verbinding naar ${u.host} is niet toegestaan.", "plain") }
    private fun request(path: String, base: String = p.pcUrl): Request.Builder { guard(base); return Request.Builder().url(base + path).apply { app.secrets["token"]?.let { header("Authorization", "Bearer $it") } } }
    private fun read(r: Response): Any = r.use { val t = it.body?.string() ?: ""; val v = try { JSONTokener(t).nextValue() } catch (e: Exception) { t }; if (!it.isSuccessful) { if (it.code == 401) setOnline(false); throw ApiError(it.code, (v as? JSONObject)?.s("error")?.ifEmpty { null } ?: "Fout ${it.code}", (v as? JSONObject)?.s("code") ?: "") }; v ?: "" }

    /** Blocking; call from a background thread. */
    fun call(method: String, path: String, body: Any? = null, timeoutS: Long = 60): Any {
        if (!p.paired) throw ApiError(0, "Er is nog geen computer gekoppeld.", "unpaired")
        val c = if (timeoutS == 60L) client else client.newBuilder().readTimeout(timeoutS, TimeUnit.SECONDS).build()
        try { val r = read(c.newCall(request(path).method(method, if (method == "GET") null else if (method == "DELETE" && body == null) null else Http.body(body)).build()).execute()); setOnline(true); return r } catch (e: Exception) { val x = Http.fail(e, host); if (x.status == 0 && x.code != "stopped") setOnline(false); throw x }
    }
    fun get(path: String) = call("GET", path)
    fun getObj(path: String) = get(path) as JSONObject
    fun getList(path: String): List<JSONObject> = (get(path) as JSONArray).list()
    fun post(path: String, body: Any? = null, timeoutS: Long = 60) = call("POST", path, body, timeoutS)
    fun tool(name: String, vararg args: Pair<String, Any?>): Any? { val r = post("/api/tools/$name", obj("args" to obj(*args)), 300) as JSONObject; if (!r.optBoolean("ok")) throw ApiError(400, r.s("error").ifEmpty { "Mislukt" }); return r.opt("value") }

    private fun setOnline(v: Boolean) { if (online != v) { online = v; app.changed("pc") } }

    fun hello(url: String, fp: String): JSONObject = try { guard(url); read(Http.pinned(fp).newCall(Request.Builder().url("$url/api/hello").build()).execute()) as JSONObject } catch (e: Exception) { throw Http.fail(e, url.substringAfter("//")) }

    /** Reads the certificate fingerprint for manual pairing, to compare by eye with the computer. */
    fun peekFingerprint(url: String): String { if (!url.startsWith("https")) return ""; val pin = Http.Pin("-"); val ctx = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(pin), null) }; try { Http.base.newBuilder().sslSocketFactory(ctx.socketFactory, pin).hostnameVerifier { _, _ -> true }.build().newCall(Request.Builder().url("$url/api/hello").build()).execute().close() } catch (e: Exception) { if (pin.seen.isEmpty()) throw Http.fail(e, url.substringAfter("//")) }; return pin.seen }

    fun pair(i: PairInfo): String {
        var last: Exception = ApiError(0, "Geen adres in de koppelcode.")
        for (u in i.urls) {
            try {
                guard(u); val c = Http.pinned(if (u.startsWith("https")) i.fp else "").newBuilder().connectTimeout(4, TimeUnit.SECONDS).build()
                val r = read(c.newCall(Request.Builder().url("$u/api/pair/finish").post(Http.body(obj("code" to i.code, "device" to deviceName(), "platform" to "android"))).build()).execute()) as JSONObject
                val name = try { hello(u, if (u.startsWith("https")) i.fp else "").s("host") } catch (e: Exception) { "" }
                disconnect(); app.store.wipeRemote(); app.secrets["token"] = r.getString("token"); p.pcUrl = u; p.pcUrls = i.urls.joinToString(","); p.pcFp = i.fp; p.deviceId = r.s("deviceId"); p.pcName = name.ifEmpty { r.s("name").ifEmpty { "Computer" } }; p.syncAt = 0
                client = Http.pinned(i.fp); setOnline(true); connect(); app.changed("pc"); return p.pcName
            } catch (e: Exception) { last = Http.fail(e, u.substringAfter("//")); if (last is ApiError && last.status in 400..499) throw last }
        }
        throw last
    }
    fun unpair() { val t = app.secrets["token"]; val u = p.pcUrl; val c = client; if (t != null && u.isNotEmpty()) app.io { try { c.newCall(Request.Builder().url("$u/api/logout").header("Authorization", "Bearer $t").post(Http.body(null)).build()).execute().close() } catch (_: Exception) {} }; disconnect(); app.secrets["token"] = null; p.pcUrl = ""; p.pcFp = ""; p.pcUrls = ""; p.pcName = ""; status = null; online = false; app.changed("pc") }

    /** Checks the connection and tries the other known addresses (home network or Tailscale). */
    fun probe(): Boolean {
        if (!p.paired || app.secrets["token"] == null) { setOnline(false); return false }
        for (u in (listOf(p.pcUrl) + p.pcUrls.split(',')).filter { it.isNotEmpty() }.distinct()) try {
            val quick = client.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
            status = read(quick.newCall(request("/api/status", u).build()).execute()) as JSONObject; if (u != p.pcUrl) p.pcUrl = u; setOnline(true); app.changed("status"); return true
        } catch (e: ApiError) { if (e.status == 401) { app.changed("signedout"); break } } catch (_: Exception) {}
        setOnline(false); return false
    }

    /** Streams an answer; returns the call so it can be cancelled. */
    fun chat(body: JSONObject, on: (String, JSONObject) -> Unit, done: (Exception?) -> Unit): Call {
        val c = client.newBuilder().readTimeout(10, TimeUnit.MINUTES).build().newCall(request("/api/chat").header("Accept", "text/event-stream").post(Http.body(body)).build())
        app.io {
            try {
                c.execute().use { r ->
                    if (!r.isSuccessful) { val t = r.body?.string() ?: ""; throw ApiError(r.code, try { JSONObject(t).s("error") } catch (e: Exception) { "Fout ${r.code}" }) }
                    setOnline(true); val sse = SseParser { e, d -> try { on(e, JSONObject(d)) } catch (_: org.json.JSONException) {} }; val rd = r.body!!.charStream(); val buf = CharArray(4096)
                    while (true) { val n = rd.read(buf); if (n < 0) break; sse.feed(java.nio.CharBuffer.wrap(buf, 0, n)) }; sse.end()
                }; done(null)
            } catch (e: Exception) { val x = Http.fail(e, host); if (x.status == 0 && x.code != "stopped") setOnline(false); done(x) }
        }
        return c
    }
    fun transcribe(wav: ByteArray, lang: String): String { val r = read(client.newCall(request("/api/voice/transcribe?lang=$lang").post(RequestBody.create(MediaTypes.WAV, wav)).build()).execute()) as JSONObject; return r.s("text") }

    // ---- live channel -------------------------------------------------------------------------------------------
    fun connect() { wanted = true; if (ws == null && p.paired) open() }
    fun disconnect() { wanted = false; main.removeCallbacksAndMessages(null); ws?.close(1000, null); ws = null; ready = false }
    val live get() = ready
    fun sendInfo() { if (ready) ws?.send(obj("type" to "device.info", "info" to app.tools.info()).toString()) }
    private fun open() {
        val token = app.secrets["token"] ?: return; val base = p.pcUrl; try { guard(base) } catch (e: ApiError) { return }
        ws = client.newBuilder().pingInterval(60, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build().newWebSocket(Request.Builder().url("$base/ws").header("Authorization", "Bearer $token").build(), object : WebSocketListener() {
            override fun onOpen(w: WebSocket, response: Response) { w.send(obj("type" to "hello", "token" to token, "device" to if (p.allowControl) obj("name" to deviceName(), "platform" to "android", "info" to app.tools.info(), "tools" to app.tools.describe()) else null).toString()) }
            override fun onMessage(w: WebSocket, text: String) {
                val m = try { JSONObject(text) } catch (e: Exception) { return }
                when (m.s("type")) {
                    "ready" -> { ready = true; delay = 2000; setOnline(true); app.changed("live"); app.io { app.sync.run() } }
                    "event" -> app.event(m.s("name"), m.optJSONObject("data") ?: JSONObject())
                    "device.call" -> app.io { val r = obj("type" to "device.result", "id" to m.s("id")); try { val v = app.tools.run(m.s("tool"), m.optJSONObject("args") ?: JSONObject(), nl.jarvis.app.device.By.PC); r.put("ok", true).put("value", v).put("data", v) } catch (e: Exception) { r.put("ok", false).put("error", e.message ?: "Mislukt") }; w.send(r.toString()) }
                }
            }
            override fun onClosed(w: WebSocket, code: Int, reason: String) = lost(w, code)
            override fun onClosing(w: WebSocket, code: Int, reason: String) { w.close(1000, null) }
            override fun onFailure(w: WebSocket, t: Throwable, response: Response?) = lost(w, response?.code ?: 0)
        })
    }
    private fun lost(w: WebSocket, code: Int) { if (ws !== w) return; ws = null; ready = false; app.changed("live"); if (!wanted || code == 4001 || code == 401) return; main.postDelayed({ if (wanted && ws == null) app.io { probe(); if (wanted && ws == null) open() } }, delay); delay = (delay * 2).coerceAtMost(if ((app as App).visible) 120_000L else 900_000L) }

    companion object { fun deviceName(): String { val m = Build.MODEL ?: "Telefoon"; return if (m.startsWith(Build.MANUFACTURER, true)) m else "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} $m" } }
}
object MediaTypes { val WAV = with(MediaType.Companion) { "audio/wav".toMediaType() } }
