package nl.jarvis.app.device

import nl.jarvis.app.App
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import org.json.JSONObject

enum class By { /** A tap or a clear command from the user. */ USER, /** The paired computer, which has already asked. */ PC, /** The AI, a skill or an automation. */ AI }

/** The choices from the setup. Only screens change them; there is no tool for it, so the AI can't widen its own rights. */
class Grants(private val app: App) {
    fun level(id: String): Level = Level.of(JSONObject(app.prefs.grants).optString(id)) ?: if (id == "computers") Level.ASK else Level.ON
    fun set(id: String, l: Level) { app.prefs.grants = JSONObject(app.prefs.grants).put(id, l.key).toString(); app.changed("grants") }
    fun all(l: Level) { app.prefs.grants = JSONObject().apply { for (a in Areas.all) put(a.id, l.key) }.toString(); app.changed("grants") }
    fun allowed(tool: String) = Areas.free(tool) || Areas.of(tool)?.let { level(it.id) != Level.OFF } ?: true
    fun off() = Areas.all.filter { level(it.id) == Level.OFF }
    /** True when changes in an area that asks by itself may go ahead without a question. Dangerous actions never may. */
    fun on(id: String) = level(id) == Level.ON
    private val words = mapOf("brightness" to ("Helderheid" to "Brightness"), "screen_timeout" to ("Scherm uit na, seconden" to "Screen off after, seconds"), "rotation" to ("Scherm meedraaien" to "Screen rotation"), "ring_volume" to ("Belvolume" to "Ring volume"), "alarm_volume" to ("Wekkervolume" to "Alarm volume"), "media_volume" to ("Mediavolume" to "Media volume"), "sound_mode" to ("Geluidsstand" to "Sound mode"), "do_not_disturb" to ("Niet storen" to "Do not disturb"), "jarvis_language" to ("Taal van JARVIS" to "JARVIS language"), "jarvis_easy_reading" to ("Makkelijk lezen" to "Easy reading"), "jarvis_speech_speed" to ("Spreeksnelheid" to "Speaking speed"), "jarvis_read_aloud" to ("Antwoorden voorlezen" to "Read answers aloud"), "jarvis_keep_listening" to ("Blijven luisteren" to "Keep listening"), "jarvis_bubble" to ("Zwevende JARVIS" to "Floating JARVIS"), "jarvis_offline" to ("Alles op deze telefoon" to "Everything on this phone"), "jarvis_engine" to ("Rekenen op" to "Compute on"), "jarvis_pace" to ("Hoe snel JARVIS antwoordt" to "How fast JARVIS answers"))
    fun check(tool: String, title: String, a: JSONObject, by: By) {
        if (Areas.free(tool)) return; val area = Areas.of(tool); val l = area?.let { level(it.id) } ?: Level.ASK
        if (l == Level.OFF) throw ApiError(403, if (app.nl) "“${area!!.nl}” staat uit voor JARVIS. Je zet het aan bij Meer, Alles, Wat mag JARVIS." else "“${area!!.en}” is off for JARVIS. Turn it on under More, Everything, What JARVIS may do.", "off")
        if (l == Level.ON || by != By.AI || area?.own == true) return
        val detail = if (tool == "setting_change") "${words[a.s("what")]?.let { if (app.nl) it.first else it.second } ?: a.s("what")}: ${a.s("value")}" else a.keys().asSequence().map { "$it: ${a.opt(it)}" }.joinToString("\n")
        if (!Asks.ask(app, title, detail, false, always = if (area == null) null else ({ set(area.id, Level.ON) }))) throw ApiError(403, if (app.nl) "De gebruiker gaf geen toestemming; er is niets uitgevoerd." else "The user did not give permission; nothing was done.", "denied")
    }
}
