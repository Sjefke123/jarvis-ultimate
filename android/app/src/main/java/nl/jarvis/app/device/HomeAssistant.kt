package nl.jarvis.app.device

import nl.jarvis.app.App
import nl.jarvis.app.logic.Home
import nl.jarvis.app.net.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Home Assistant, straight from the phone. The key stays encrypted on the phone and only goes to the address the user entered. */
class HomeAssistant(private val app: App) {
    private fun t(a: String, b: String) = if (app.nl) a else b
    val url get() = app.prefs.haUrl
    val linked get() = url.isNotEmpty() && app.secrets.has("homeassistant")

    fun link(address: String, key: String): Int {
        val a = address.trim().trimEnd('/').let { if (it.contains("://")) it else "http://$it" }
        if (!Home.safeAddress(a)) throw ApiError(400, t("Gebruik een https-adres, of het adres binnen je eigen netwerk (bijvoorbeeld http://192.168.1.5:8123).", "Use an https address, or the address inside your own network (for example http://192.168.1.5:8123)."))
        val n = states(a, key.trim()).size
        app.prefs.haUrl = a; app.secrets["homeassistant"] = key.trim(); return n
    }
    fun unlink() { app.prefs.haUrl = ""; app.secrets["homeassistant"] = null }

    private fun call(base: String, key: String, path: String, body: JSONObject? = null): String {
        val r = Request.Builder().url(base + path).header("Authorization", "Bearer $key")
        if (body != null) r.post(body.toString().toRequestBody("application/json".toMediaType()))
        val res = try { Http.base.newBuilder().followRedirects(false).build().newCall(r.build()).execute() } catch (e: java.io.IOException) { throw ApiError(0, t("Home Assistant is niet bereikbaar op $base. Ben je thuis of staat de VPN aan?", "Home Assistant can't be reached at $base. Are you home or is the VPN on?")) }
        return res.use { x ->
            if (x.code == 401 || x.code == 403) throw ApiError(x.code, t("Home Assistant weigert de sleutel. Maak een nieuwe in je profiel en vul hem opnieuw in.", "Home Assistant refuses the key. Make a new one in your profile and enter it again."))
            if (!x.isSuccessful) throw ApiError(x.code, t("Home Assistant gaf fout ${x.code}.", "Home Assistant returned error ${x.code}."))
            x.body!!.string()
        }
    }
    private fun states(base: String, key: String): List<Home.Entity> {
        val a = try { JSONArray(call(base, key, "/api/states")) } catch (e: org.json.JSONException) { throw ApiError(502, t("Op dit adres antwoordt geen Home Assistant.", "There is no Home Assistant at this address.")) }
        return a.list().map { Home.Entity(it.s("entity_id"), it.optJSONObject("attributes")?.s("friendly_name")?.ifEmpty { null } ?: it.s("entity_id"), it.s("state")) }
    }
    fun entities(): List<Home.Entity> {
        if (!linked) throw ApiError(409, t("Home Assistant is nog niet gekoppeld. Dat kan bij Meer, Slim huis.", "Home Assistant is not linked yet. Do that under More, Smart home."), "no_home")
        return states(url, app.secrets["homeassistant"]!!)
    }

    private val SHOWN = setOf("light", "switch", "fan", "cover", "climate", "lock", "scene", "script", "input_boolean", "media_player", "sensor", "binary_sensor", "alarm_control_panel")
    fun describe(q: String): String {
        val l = entities().filter { it.domain in SHOWN && (q.isBlank() || q.lowercase() in (it.name + " " + it.id).lowercase()) }
        return if (l.isEmpty()) t("Niets gevonden in Home Assistant.", "Nothing found in Home Assistant.") else l.take(80).joinToString("\n") { "${it.name} (${it.id}): ${it.state}" }
    }

    /** Switches the named device or devices and says what Home Assistant did. [sure] means the user just tapped it. */
    fun control(q: String, action: String, value: String = "", sure: Boolean = false): String {
        if (!Regex("^[a-z_]+$").matches(action)) throw ApiError(400, t("Onbekende actie.", "Unknown action."))
        val found = Home.find(q, entities().filter { it.domain in SHOWN && it.domain != "sensor" && it.domain != "binary_sensor" })
        if (found.isEmpty()) throw ApiError(404, t("Ik vind “$q” niet in Home Assistant.", "I can't find “$q” in Home Assistant."))
        if (found.size > 1 && !Home.many(q)) return t("Welke bedoel je: ", "Which one do you mean: ") + found.take(5).joinToString(", ") { it.name } + "?"
        val names = if (found.size == 1) found[0].name else t("${found.size} apparaten", "${found.size} devices")
        if (!sure && found.any { Home.sensitive(it.domain, action) } && !Asks.ask(app, t("Slim huis", "Smart home"), "$names: ${action.replace('_', ' ')}", true)) throw ApiError(403, t("De gebruiker gaf geen toestemming; er is niets uitgevoerd.", "The user did not give permission; nothing was done."), "denied")
        for (e in found) {
            val domain = if (action in setOf("turn_on", "turn_off", "toggle")) "homeassistant" else e.domain
            val body = obj("entity_id" to e.id); if (action == "set_temperature") body.put("temperature", value.toDoubleOrNull()?.takeIf { it in 5.0..30.0 } ?: throw ApiError(400, t("Kies een temperatuur van 5 tot 30.", "Choose a temperature from 5 to 30.")))
            call(url, app.secrets["homeassistant"]!!, "/api/services/$domain/$action", body)
        }
        Progress.add(app, "home")
        val did = when (action) { "turn_on" -> t("aan", "on"); "turn_off" -> t("uit", "off"); "open_cover" -> t("gaat open", "is opening"); "close_cover" -> t("gaat dicht", "is closing"); "set_temperature" -> t("op $value graden", "set to $value degrees"); else -> t("gedaan", "done") }
        return "$names $did."
    }
}
