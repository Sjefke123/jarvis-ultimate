package nl.jarvis.app.device

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.StatFs
import android.provider.AlarmClock
import android.view.KeyEvent
import nl.jarvis.app.App
import nl.jarvis.app.net.*
import nl.jarvis.app.service.Notes
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Things this phone can do, for spoken commands, for AI tools and for the paired computer. */
class Tools(private val app: App) {
    private class T(val name: String, val nl: String, val en: String, val desc: String, val params: JSONObject, val required: List<String>, val permission: String, val run: (JSONObject) -> Any)
    private fun p(vararg x: Triple<String, String, String>) = JSONObject().apply { for ((n, t, d) in x) put(n, obj("type" to t, "description" to d)) }
    private val list = listOf(
        T("phone_battery", "Batterij", "Battery", "Batterijniveau en laadstatus van de telefoon.", p(), listOf(), "read") { info() },
        T("phone_flashlight", "Zaklamp", "Flashlight", "Zet de zaklamp van de telefoon aan of uit.", p(Triple("on", "boolean", "Aan of uit")), listOf("on"), "act") { flash(it.optBoolean("on", true)) },
        T("phone_timer", "Timer", "Timer", "Zet een timer op de telefoon.", p(Triple("seconds", "integer", "Aantal seconden"), Triple("label", "string", "Naam")), listOf("seconds"), "act") { a -> val s = a.getInt("seconds"); if (s !in 1..86400) throw ApiError(400, "Een timer kan van 1 seconde tot 24 uur."); launch(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s).putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, a.s("label").ifEmpty { "JARVIS" }), if (app.nl) "Timer van ${span(s)} gezet." else "Timer set for ${span(s)}.") },
        T("phone_alarm", "Wekker", "Alarm", "Zet een wekker op de telefoon.", p(Triple("hour", "integer", "Uur 0-23"), Triple("minute", "integer", "Minuut"), Triple("label", "string", "Naam")), listOf("hour"), "act") { a -> launch(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, a.getInt("hour").coerceIn(0, 23)).putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute").coerceIn(0, 59)).putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, a.s("label").ifEmpty { "JARVIS" }), (if (app.nl) "Wekker gezet om " else "Alarm set for ") + "%d:%02d.".format(a.getInt("hour"), a.optInt("minute"))) },
        T("phone_open_app", "App openen", "Open app", "Open een app op de telefoon.", p(Triple("name", "string", "Naam van de app")), listOf("name"), "act") { openApp(it.getString("name")) },
        T("phone_open_url", "Website openen", "Open website", "Open een webadres op de telefoon.", p(Triple("url", "string", "Webadres")), listOf("url"), "act") { a -> val u = a.getString("url").let { if (it.contains("://")) it else "https://$it" }; if (!Regex("^https?://\\S+$").matches(u)) throw ApiError(400, "Alleen webadressen kunnen worden geopend."); launch(Intent(Intent.ACTION_VIEW, Uri.parse(u)), if (app.nl) "Geopend: $u" else "Opened: $u") },
        T("phone_ring", "Telefoon laten rinkelen", "Ring phone", "Laat de telefoon 20 seconden hard rinkelen om hem te vinden, ook op stil.", p(Triple("stop", "boolean", "Stoppen met rinkelen")), listOf(), "act") { ring(it.optBoolean("stop")) },
        T("phone_volume", "Volume", "Volume", "Stel het mediavolume in.", p(Triple("percent", "integer", "0 tot 100")), listOf("percent"), "act") { a -> val m = audio(); val v = a.getInt("percent").coerceIn(0, 100); m.setStreamVolume(AudioManager.STREAM_MUSIC, m.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * v / 100, 0); "Volume $v%." },
        T("phone_media", "Muziek bedienen", "Control music", "Muziek pauzeren, afspelen, volgende of vorige.", p(Triple("action", "string", "play-pauze, volgende of vorige")), listOf("action"), "act") { a -> val k = when (a.getString("action")) { "volgende", "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; "vorige", "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE }; audio().dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k)); audio().dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k)); if (app.nl) "Doorgegeven aan de muziekspeler." else "Sent to the music player." },
        T("phone_notify", "Melding tonen", "Show notification", "Toon een melding op de telefoon.", p(Triple("title", "string", "Titel"), Triple("text", "string", "Tekst")), listOf("title"), "act") { a -> if (!Notes.show(app, a.getString("title"), a.s("text"))) throw ApiError(403, "Meldingen staan uit voor JARVIS op deze telefoon."); if (app.nl) "Melding getoond." else "Notification shown." },
        T("phone_apps", "Apps bekijken", "List apps", "Welke apps staan er op de telefoon.", p(), listOf(), "read") { JSONArray(apps().map { it.first }) },
        T("memory_save", "Onthouden", "Remember", "Onthoud een feit of voorkeur van de gebruiker.", p(Triple("text", "string", "Het feit in één zin")), listOf("text"), "act") { a -> app.store.saveMemory(a.getString("text").take(1000)); app.changed("memory"); if (app.nl) "Onthouden." else "Remembered." },
        T("memory_search", "Geheugen doorzoeken", "Search memory", "Zoek in wat onthouden is.", p(Triple("query", "string", "Waarover")), listOf("query"), "read") { a -> JSONArray(app.store.recall(a.getString("query"), 8)) },
    )
    private val remote get() = list.filter { it.name.startsWith("phone_") }
    fun describe() = JSONArray(remote.map { obj("name" to it.name, "nl" to it.nl, "desc" to it.desc, "params" to it.params, "required" to JSONArray(it.required), "permission" to it.permission) })
    fun openai() = JSONArray(list.map { obj("type" to "function", "function" to obj("name" to it.name, "description" to it.desc, "parameters" to obj("type" to "object", "properties" to it.params, "required" to JSONArray(it.required)))) })
    fun title(n: String) = list.firstOrNull { it.name == n }?.let { if (app.nl) it.nl else it.en } ?: n
    fun run(name: String, a: JSONObject): Any { val t = list.firstOrNull { it.name == name } ?: throw ApiError(404, "De telefoon kent $name niet."); for (r in t.required) if (!a.has(r)) throw ApiError(400, "$r ontbreekt."); return try { t.run(a) } catch (e: org.json.JSONException) { throw ApiError(400, "Onjuiste gegevens: ${e.message}") } }
    /** A spoken sentence for a tool result. */
    fun say(v: Any): String = if (v is JSONObject && v.has("battery")) { val b = v.getInt("battery"); if (app.nl) "De batterij is $b procent${if (v.optBoolean("charging")) " en laadt op" else ""}." else "The battery is at $b percent${if (v.optBoolean("charging")) " and charging" else ""}." } else v.toString()

    fun info(): JSONObject { val b = app.battery(); val st = StatFs(app.filesDir.path); val cm = app.getSystemService(ConnectivityManager::class.java)!!; val net = cm.getNetworkCapabilities(cm.activeNetwork); return obj("battery" to b.level, "charging" to b.charging, "powerSave" to b.powerSave, "storageFreeGb" to Math.round(st.availableBytes / 1e8) / 10.0, "network" to when { net == null -> "geen"; net.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"; net.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"; net.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobiel"; else -> "anders" }, "android" to android.os.Build.VERSION.RELEASE, "localModel" to app.local.running.ifEmpty { null }, "power" to app.local.power().nl) }
    private fun audio() = app.getSystemService(AudioManager::class.java)!!
    private fun span(s: Int) = when { s % 3600 == 0 -> "${s / 3600} ${if (app.nl) "uur" else "hour(s)"}"; s % 60 == 0 -> "${s / 60} ${if (app.nl) (if (s == 60) "minuut" else "minuten") else "minute(s)"}"; else -> "$s ${if (app.nl) "seconden" else "seconds"}" }
    private fun flash(on: Boolean): String { val m = app.getSystemService(CameraManager::class.java)!!; val id = m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: throw ApiError(404, if (app.nl) "Dit toestel heeft geen zaklamp." else "This device has no flashlight."); try { m.setTorchMode(id, on) } catch (e: Exception) { throw ApiError(409, if (app.nl) "De zaklamp is nu in gebruik door een andere app." else "The flashlight is in use by another app.") }; return if (app.nl) "Zaklamp ${if (on) "aan" else "uit"}." else "Flashlight ${if (on) "on" else "off"}." }
    private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^a-z0-9]"), "")
    fun apps(): List<Pair<String, String>> = app.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.loadLabel(app.packageManager).toString() to it.activityInfo.packageName }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
    private fun openApp(q: String): String {
        val n = fold(q); val all = apps(); val special = when (n) { "camera" -> Intent("android.media.action.STILL_IMAGE_CAMERA"); "instellingen", "settings" -> Intent(android.provider.Settings.ACTION_SETTINGS); "telefoon", "phone" -> Intent(Intent.ACTION_DIAL); else -> null }
        val hit = all.firstOrNull { fold(it.first) == n } ?: all.filter { fold(it.first).startsWith(n) }.minByOrNull { it.first.length } ?: (if (n.length >= 4) all.firstOrNull { fold(it.first).contains(n) } else null)
        val i = hit?.let { app.packageManager.getLaunchIntentForPackage(it.second) } ?: special ?: throw ApiError(404, if (app.nl) "Ik vind geen app met de naam “$q” op deze telefoon." else "I can't find an app called “$q” on this phone.", "unknown_app"); return launch(i, (hit?.first ?: q.replaceFirstChar { it.uppercase() }) + if (app.nl) " geopend." else " opened.")
    }
    /** Android only lets a visible app open another one; otherwise a notification offers it. */
    private fun launch(i: Intent, ok: String): String {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (i.resolveActivity(app.packageManager) == null) throw ApiError(404, if (app.nl) "Er is geen app op deze telefoon die dit kan." else "No app on this phone can do this.")
        if (app.visible || android.os.Build.VERSION.SDK_INT < 29 || android.provider.Settings.canDrawOverlays(app)) { app.startActivity(i); return ok }
        val shown = Notes.show(app, "JARVIS", if (app.nl) "Tik om uit te voeren: ${ok.trimEnd('.')}" else "Tap to run: ${ok.trimEnd('.')}", Notes.ASK, PendingIntent.getActivity(app, i.hashCode(), i, PendingIntent.FLAG_IMMUTABLE)); if (!shown) throw ApiError(409, "JARVIS staat niet open op de telefoon en meldingen staan uit."); return if (app.nl) "Er staat een melding klaar op de telefoon; tik erop om dit uit te voeren." else "A notification is waiting on the phone; tap it to run this."
    }
    private var player: MediaPlayer? = null; private var oldVol = -1
    private fun ring(stop: Boolean): String {
        val a = audio(); player?.let { try { it.stop() } catch (_: Exception) {}; it.release() }; player = null; if (oldVol >= 0) { a.setStreamVolume(AudioManager.STREAM_ALARM, oldVol, 0); oldVol = -1 }
        if (stop) return if (app.nl) "Gestopt met rinkelen." else "Stopped ringing."
        val u = RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_RINGTONE) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: throw ApiError(404, "Er is geen beltoon ingesteld."); oldVol = a.getStreamVolume(AudioManager.STREAM_ALARM); a.setStreamVolume(AudioManager.STREAM_ALARM, a.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        player = MediaPlayer().apply { setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()); setDataSource(app, u); isLooping = true; prepare(); start() }; app.main.postDelayed({ ring(true) }, 20_000); return if (app.nl) "De telefoon rinkelt nu 20 seconden." else "The phone is ringing for 20 seconds."
    }
    @Suppress("unused") private fun now() = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date())
}
