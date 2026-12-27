package nl.jarvis.app.ai

import nl.jarvis.app.logic.Pairing
import nl.jarvis.app.logic.SseParser
import nl.jarvis.app.logic.ThinkFilter
import nl.jarvis.app.net.*
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ToolCall(val id: String, var name: String, val args: StringBuilder)
class Reply(val text: String, val calls: List<ToolCall>, val model: String, val tokens: Int, val tps: Double, val via: String, /** How many words per second were read. */ val read: Double = 0.0)

/** Any OpenAI-compatible service: FreeLLMAPI, OpenRouter, Groq, Ollama, or the model on this phone. */
class Provider(val name: String, private val base: String, private val key: String?, val local: Boolean = false) {
    private fun url(path: String): String { val u = base.trimEnd('/') + path; val h = u.toHttpUrl(); if (!h.isHttps && !Pairing.privateHost(h.host)) throw ApiError(0, "Gebruik een https-adres voor $name; de sleutel zou anders leesbaar over internet gaan.", "plain"); return u }
    private fun req(path: String) = Request.Builder().url(url(path)).apply { key?.takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it"); if (base.startsWith("https://api.anthropic.com/")) { header("x-api-key", it); header("anthropic-version", "2023-06-01") } } }
    private fun explain(code: Int, t: String): ApiError { val m = try { val o = if (t.trimStart().startsWith("[")) JSONArray(t).getJSONObject(0) else JSONObject(t); (o.optJSONObject("error")?.s("message") ?: o.s("error")).ifEmpty { o.s("message") } } catch (e: Exception) { "" }; if (code == 400 && Regex("api[ _-]?key", RegexOption.IGNORE_CASE).containsMatchIn(m)) return ApiError(401, "$name weigert de API-sleutel."); return ApiError(code, when (code) { 401, 403 -> "$name weigert de API-sleutel."; 402 -> "Je tegoed bij $name is op."; 404 -> "$name kent dit model of adres niet."; 429 -> "$name is even aan de limiet. Probeer het zo weer."; else -> "$name gaf fout $code${if (m.isNotEmpty()) ": ${m.take(200)}" else ""}." }) }

    fun models(): List<String> { try { Http.base.newCall(req("/models").build()).execute().use { val t = it.body?.string() ?: ""; if (!it.isSuccessful) throw explain(it.code, t); val a = JSONObject(t).optJSONArray("data") ?: throw ApiError(0, "$name gaf geen lijst met modellen."); return a.list().map { m -> m.s("id") }.filter { m -> m.isNotEmpty() && !Regex("embed|whisper|tts|rerank|moderation", RegexOption.IGNORE_CASE).containsMatchIn(m) } } } catch (e: org.json.JSONException) { throw ApiError(0, "Op dit adres draait geen OpenAI-compatibele dienst.") } catch (e: Exception) { throw Http.fail(e, name) } }

    /** Asks for one word. A list of models says nothing about the key: OpenRouter, for example, gives it to everybody. */
    fun check(model: String) { try { chat(model, JSONArray().put(obj("role" to "user", "content" to "Zeg: ok")), maxTokens = 32, wait = 45) {} } catch (e: ApiError) { if (e.code != "empty" && e.status != 429) throw e } }

    fun chat(model: String, messages: JSONArray, tools: JSONArray? = null, maxTokens: Int = 1500, temperature: Double = 0.5, extra: JSONObject? = null, onCall: (Call) -> Unit = {}, wait: Long = 0, onDelta: (String) -> Unit): Reply {
        val body = obj("model" to model, "messages" to messages, "stream" to true); if (base.startsWith("https://api.openai.com/")) body.put("max_completion_tokens", maxTokens) else { body.put("max_tokens", maxTokens); if (model !in fixed) body.put("temperature", temperature) }; if (tools != null && tools.length() > 0) body.put("tools", tools); extra?.keys()?.forEach { body.put(it, extra.get(it)) }
        val c = Http.base.newBuilder().readTimeout(if (wait > 0) wait else if (local) 600L else 90L, TimeUnit.SECONDS).build().newCall(req("/chat/completions").post(Http.body(body)).build()); onCall(c)
        val out = StringBuilder(); val think = ThinkFilter(); val calls = sortedMapOf<Int, ToolCall>(); var used = model; var tokens = 0; var tps = 0.0; var read = 0.0; var bad: ApiError? = null
        try {
            c.execute().use { r ->
                if (!r.isSuccessful) { val t = r.body?.string() ?: ""
                    // Some newer models refuse a temperature of their own.
                    if (r.code == 400 && body.has("temperature") && "temperature" in t) { fixed += model; return chat(model, messages, tools, maxTokens, temperature, extra, onCall, wait, onDelta) }
                    throw explain(r.code, t) }
                val via = r.header("x-routed-via") ?: ""
                val sse = SseParser { _, d ->
                    if (d == "[DONE]") return@SseParser
                    val o = try { JSONObject(d) } catch (e: Exception) { return@SseParser }
                    if (o.has("error")) { bad = explain(0, d); return@SseParser }
                    o.s("model").takeIf { it.isNotEmpty() }?.let { used = it }; o.optJSONObject("usage")?.let { tokens = it.optInt("completion_tokens") }; o.optJSONObject("timings")?.let { tps = it.optDouble("predicted_per_second", 0.0); read = it.optDouble("prompt_per_second", 0.0) }
                    val delta = o.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: return@SseParser
                    think.push(delta.s("content")).takeIf { it.isNotEmpty() }?.let { val t = if (out.isEmpty()) it.trimStart() else it; if (t.isNotEmpty()) { out.append(t); onDelta(t) } }
                    delta.optJSONArray("tool_calls")?.list()?.forEach { t -> val i = t.optInt("index", calls.size); val f = t.optJSONObject("function"); val x = calls.getOrPut(i) { ToolCall(t.s("id").ifEmpty { "call_$i" }, "", StringBuilder()) }; f?.s("name")?.takeIf { it.isNotEmpty() }?.let { x.name = it }; x.args.append(f?.s("arguments") ?: "") }
                }
                val rd = r.body!!.charStream(); val buf = CharArray(4096); while (true) { val n = rd.read(buf); if (n < 0) break; sse.feed(java.nio.CharBuffer.wrap(buf, 0, n)) }; sse.end(); bad?.let { throw it }
                think.end().takeIf { it.isNotEmpty() }?.let { out.append(it); onDelta(it) }
                if (out.isBlank() && calls.isEmpty()) throw ApiError(0, "$name gaf een leeg antwoord.", "empty")
                return Reply(out.toString().trim(), calls.values.toList(), used, tokens, tps, via, read)
            }
        } catch (e: nl.jarvis.app.logic.Guard.Wrong) { c.cancel(); throw e } catch (e: Exception) { throw Http.fail(e, name) }
    }
    fun transcribe(wav: ByteArray, lang: String): String { val b = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("model", "whisper-1").addFormDataPart("file", "spraak.wav", wav.toRequestBody("audio/wav".toMediaType())); if (lang != "auto") b.addFormDataPart("language", lang); try { Http.base.newCall(req("/audio/transcriptions").post(b.build()).build()).execute().use { val t = it.body?.string() ?: ""; if (!it.isSuccessful) throw explain(it.code, t); return JSONObject(t).s("text").trim() } } catch (e: Exception) { throw Http.fail(e, name) } }
    private companion object { /** Models that only accept their own temperature. */ val fixed: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet() }
}
