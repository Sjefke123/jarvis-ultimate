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
import nl.jarvis.app.logic.Finds
import nl.jarvis.app.logic.Mend
import nl.jarvis.app.logic.Loud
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
    private val reach = Reach(app, ::launch)
    private class T(val name: String, val nl: String, val en: String, val desc: String, val params: JSONObject, val required: List<String>, val permission: String, /** What a skill must ask for; null means skills cannot use it. */ val skill: String? = "phone.control", val run: (JSONObject) -> Any)
    private fun p(vararg x: Triple<String, String, String>) = JSONObject().apply { for ((n, t, d) in x) put(n, obj("type" to t, "description" to d)) }
    private val list = listOf(
        T("phone_battery", "Batterij", "Battery", "Batterijniveau en laadstatus van de telefoon.", p(), listOf(), "read", "system.info") { info() },
        T("phone_flashlight", "Zaklamp", "Flashlight", "Zet de zaklamp van de telefoon aan of uit.", p(Triple("on", "boolean", "Aan of uit")), listOf("on"), "act") { flash(it.optBoolean("on", true)) },
        T("phone_timer", "Timer", "Timer", "Zet een timer op de telefoon.", p(Triple("seconds", "integer", "Aantal seconden"), Triple("label", "string", "Naam")), listOf("seconds"), "act") { a -> val s = a.getInt("seconds"); if (s !in 1..86400) throw ApiError(400, "Een timer kan van 1 seconde tot 24 uur."); launch(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s).putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, a.s("label").ifEmpty { "JARVIS" }), if (app.nl) "Timer van ${span(s)} gezet." else "Timer set for ${span(s)}.") },
        T("phone_alarm", "Wekker", "Alarm", "Zet een wekker op de telefoon.", p(Triple("hour", "integer", "Uur 0-23"), Triple("minute", "integer", "Minuut"), Triple("label", "string", "Naam")), listOf("hour"), "act") { a -> launch(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, a.getInt("hour").coerceIn(0, 23)).putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute").coerceIn(0, 59)).putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, a.s("label").ifEmpty { "JARVIS" }), (if (app.nl) "Wekker gezet om " else "Alarm set for ") + "%d:%02d.".format(a.getInt("hour"), a.optInt("minute"))) },
        T("phone_open_app", "App openen", "Open app", "Open een app op de telefoon.", p(Triple("name", "string", "Naam van de app")), listOf("name"), "act") { openApp(it.getString("name")) },
        T("phone_search", "Zoeken in een app", "Search in an app", "Open een app met de zoekopdracht al ingevuld: youtube, google, maps, spotify, netflix, wikipedia, marktplaats, bol, play of een andere app.", p(Triple("app", "string", "Naam van de app"), Triple("query", "string", "Zoekwoorden")), listOf("app", "query"), "act") { searchIn(it.getString("app"), it.getString("query").trim()) },
        T("jarvis_short", "Kort antwoorden", "Short answers", "Zet heel korte antwoorden aan of uit.", p(Triple("on", "boolean", "Aan of uit")), listOf("on"), "act", null) { val on = it.optBoolean("on", true); app.prefs.short = on; if (app.nl) (if (on) "Kort. Goed." else "Ik antwoord weer uitgebreider.") else (if (on) "Short. Good." else "I will answer in more detail again.") },
        T("jarvis_can", "Wat JARVIS nu kan", "What JARVIS can do now", "Wat er op dit moment echt aan staat en gekoppeld is.", p(), listOf(), "read", null) { can() },
        T("phone_steps", "Stappen van vandaag", "Steps today", "Hoeveel stappen de gebruiker vandaag heeft gezet, uit de stappenteller van de telefoon.", p(), listOf(), "read", "phone.private") { steps.today() },
        T("phone_open_url", "Website openen", "Open website", "Open een webadres op de telefoon.", p(Triple("url", "string", "Webadres")), listOf("url"), "act") { a -> val u = a.getString("url").let { if (it.contains("://")) it else "https://$it" }; if (!Regex("^https?://\\S+$").matches(u)) throw ApiError(400, "Alleen webadressen kunnen worden geopend."); launch(Intent(Intent.ACTION_VIEW, Uri.parse(u)), if (app.nl) "Geopend: $u" else "Opened: $u") },
        T("phone_ring", "Telefoon laten rinkelen", "Ring phone", "Laat de telefoon 20 seconden hard rinkelen om hem te vinden, ook op stil.", p(Triple("stop", "boolean", "Stoppen met rinkelen")), listOf(), "act") { ring(it.optBoolean("stop")) },
        T("phone_volume", "Volume", "Volume", "Stel het mediavolume in, of zet het harder of zachter.", p(Triple("percent", "integer", "0 tot 100"), Triple("step", "integer", "In plaats van percent: zoveel harder, of zachter met een min")), listOf(), "act") { a -> val m = audio(); val top = m.getStreamMaxVolume(AudioManager.STREAM_MUSIC); if (!a.has("percent") && !a.has("step")) throw ApiError(400, if (app.nl) "Zeg hoe hard." else "Say how loud."); val v = (if (a.has("percent")) a.getInt("percent") else Math.round(m.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / top) + a.getInt("step")).coerceIn(0, 100); m.setStreamVolume(AudioManager.STREAM_MUSIC, Loud.step(m.getStreamMaxVolume(AudioManager.STREAM_MUSIC), v), 0); "Volume $v%." },
        T("phone_media", "Muziek bedienen", "Control music", "Muziek pauzeren, afspelen, volgende of vorige.", p(Triple("action", "string", "play-pauze, volgende of vorige")), listOf("action"), "act") { a -> val k = when (a.getString("action")) { "volgende", "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; "vorige", "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE }; audio().dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k)); audio().dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k)); if (app.nl) "Doorgegeven aan de muziekspeler." else "Sent to the music player." },
        T("phone_notify", "Melding tonen", "Show notification", "Toon een melding op de telefoon.", p(Triple("title", "string", "Titel"), Triple("text", "string", "Tekst")), listOf("title"), "act") { a -> if (!Notes.show(app, a.getString("title"), a.s("text"))) throw ApiError(403, "Meldingen staan uit voor JARVIS op deze telefoon."); if (app.nl) "Melding getoond." else "Notification shown." },
        T("phone_apps", "Apps bekijken", "List apps", "Welke apps staan er op de telefoon.", p(), listOf(), "read", "phone.private") { JSONArray(apps().map { it.first }) },
        T("memory_save", "Onthouden", "Remember", "Onthoud een feit of voorkeur van de gebruiker.", p(Triple("text", "string", "Het feit in één zin")), listOf("text"), "act", null) { a -> val s = a.getString("text").trim().take(1000); if (app.store.memories().none { it.s("text").equals(s, true) }) app.store.saveMemory(s); app.changed("memory"); if (app.nl) "Onthouden." else "Remembered." },
        T("memory_search", "Geheugen doorzoeken", "Search memory", "Zoek in wat onthouden is.", p(Triple("query", "string", "Waarover")), listOf("query"), "read", null) { a -> JSONArray(app.store.recall(a.getString("query"), 8)) },
        T("wiki_lookup", "Wikipedia", "Wikipedia", "Korte uitleg over een persoon, plaats of begrip uit Wikipedia.", p(Triple("subject", "string", "Onderwerp")), listOf("subject"), "read", null) { reach.wiki(it.getString("subject")) },
        T("web_search", "Zoeken op internet", "Search the web", "Zoek actuele informatie op internet. Lees daarna zo nodig een pagina met web_read. Noem de bron.", p(Triple("query", "string", "Zoekwoorden")), listOf("query"), "read", null) { reach.search(it.getString("query")) },
        T("web_read", "Webpagina lezen", "Read web page", "Lees de tekst van een openbare webpagina.", p(Triple("url", "string", "Webadres")), listOf("url"), "read", null) { reach.page(it.getString("url")) },
        T("message_prepare", "Bericht klaarzetten", "Prepare message", "Zet een sms, WhatsApp of e-mail klaar. De gebruiker drukt zelf op verzenden.", p(Triple("via", "string", "sms, whatsapp of email"), Triple("to", "string", "Naam van een contact, telefoonnummer of e-mailadres"), Triple("text", "string", "Het bericht")), listOf("via", "text"), "act") { a -> reach.message(a.getString("via"), a.s("to"), a.getString("text")) },
        T("call_prepare", "Bellen", "Call", "Open de telefoon met het nummer van een contact; de gebruiker drukt zelf op bellen.", p(Triple("to", "string", "Naam of nummer")), listOf("to"), "act") { reach.call(it.getString("to")) },
        T("contacts_search", "Contacten zoeken", "Search contacts", "Zoek een telefoonnummer in de contacten.", p(Triple("name", "string", "Naam")), listOf("name"), "read", "phone.private") { reach.contacts(it.getString("name")) },
        T("calendar_read", "Agenda bekijken", "Read calendar", "Afspraken van nu tot een aantal dagen vooruit.", p(Triple("days", "integer", "Aantal dagen, standaard 7")), listOf(), "read", "phone.private") { reach.calendar(it.optInt("days", 7)) },
        T("calendar_add", "Afspraak klaarzetten", "Prepare appointment", "Zet een nieuwe afspraak klaar in de agenda; de gebruiker drukt op opslaan.", p(Triple("title", "string", "Titel"), Triple("start", "string", "Begin als JJJJ-MM-DD UU:MM"), Triple("minutes", "integer", "Duur in minuten, standaard 60"), Triple("place", "string", "Plaats")), listOf("title", "start"), "act") { a -> reach.event(a.getString("title"), a.getString("start"), a.optInt("minutes", 60), a.s("place")) },
        T("location", "Locatie bepalen", "Get location", "Waar de telefoon nu ongeveer is.", p(), listOf(), "read", "phone.private") { reach.place() },
        T("navigate", "Route openen", "Open route", "Open de kaart bij een adres of plaats.", p(Triple("to", "string", "Adres of plaats")), listOf("to"), "act") { reach.navigate(it.getString("to")) },
        T("setting_change", "Instelling wijzigen", "Change setting", "Wijzig zelf een instelling. what is een van: brightness (1-100 of auto), screen_timeout (seconden), rotation (aan/uit), ring_volume, alarm_volume, media_volume (0-100), sound_mode (geluid/trillen/stil), do_not_disturb (aan/uit), jarvis_language (nl/en), jarvis_speech_speed (50-200), jarvis_read_aloud, jarvis_easy_reading (makkelijk lezen bij dyslexie), jarvis_keep_listening, jarvis_bubble (aan/uit), jarvis_offline (aan/uit), jarvis_engine (auto/gpu/cpu), jarvis_pace (snel/auto/slim). Voor wifi, bluetooth en vliegtuigstand: settings_open.", p(Triple("what", "string", "Naam uit de lijst"), Triple("value", "string", "Nieuwe waarde")), listOf("what", "value"), "act") { a -> if (a.getString("what").startsWith("jarvis_")) app.main.post { app.changed("settings") }; reach.change(a.getString("what"), a.getString("value")) },
        T("settings_open", "Instellingen openen", "Open settings", "Open de juiste Android-instelling: wifi, bluetooth, locatie, scherm, geluid, batterij, opslag, updates, meldingen, apps, back-up. Omzetten doet de gebruiker.", p(Triple("what", "string", "Welke instelling")), listOf("what"), "act") { reach.settings(it.getString("what")) },
        T("file_list", "Bestanden bekijken", "List files", "Bestanden in de map die de gebruiker koos.", p(Triple("path", "string", "Submap, leeg voor de hoofdmap")), listOf(), "read", null) { reach.files(it.s("path")) },
        T("file_read", "Bestand lezen", "Read file", "Lees een tekstbestand uit de gekozen map.", p(Triple("path", "string", "Pad")), listOf("path"), "read", null) { reach.read(it.getString("path")) },
        T("file_write", "Bestand maken", "Create file", "Maak een nieuw tekstbestand in de gekozen map. Bestaande bestanden blijven staan.", p(Triple("path", "string", "Pad met naam"), Triple("text", "string", "Inhoud")), listOf("path", "text"), "act", null) { a -> reach.write(a.getString("path"), a.getString("text")) },
        T("skill_run", "Skill uitvoeren", "Run skill", "Voer een geïnstalleerde skill uit. De lijst staat in je instructies.", p(Triple("skill", "string", "id van de skill"), Triple("action", "string", "Naam van de actie"), Triple("args", "object", "Argumenten")), listOf("skill", "action"), "act", null) { a -> app.skills.say(app.skills.run(a.getString("skill"), a.getString("action"), a.optJSONObject("args") ?: JSONObject())) },
        T("skill_make", "Skill maken", "Make skill", "Laat een nieuwe skill bouwen als JARVIS iets nog niet kan of als de gebruiker om een skill vraagt. Eén aanroep per skill; bij meer skills roep je dit vaker aan. Bouwen duurt enkele minuten; daarna neemt JARVIS hem zelf in gebruik, of vraagt toestemming als de skill bij privédingen wil.", p(Triple("request", "string", "Precies wat de skill moet doen, met invoer en uitkomst")), listOf("request"), "act", null) { a -> app.factory.start(a.getString("request")); if (app.nl) "De skill wordt nu gebouwd en getest. De voortgang staat bij Meer, Skills. Hij is nog niet klaar en nog niet geïnstalleerd." else "The skill is being built and tested now. Progress is under More, Skills. It is not ready or installed yet." },
    ) + nl.jarvis.app.make.MakeTools.list(app).map { T(it.name, it.nl, it.en, it.desc, it.params, it.required, it.permission, null, it.run) } + nl.jarvis.app.auto.AiTools.list(app).map { T(it.name, it.nl, it.en, it.desc, it.params, it.required, it.permission, null, it.run) }
    private val remote get() = list.filter { it.name.startsWith("phone_") }
    fun skillPermission(n: String): String? = list.firstOrNull { it.name == n }?.skill
    fun forSkills() = list.filter { it.skill != null }.joinToString("\n") { t -> "${t.name}(${t.params.keys().asSequence().joinToString(", ") { k -> k + (if (k in t.required) "" else "?") + ": " + t.params.getJSONObject(k).s("type") }}): ${t.desc}" + if (t.skill != "phone.control") " [${t.skill}]" else "" }
    fun describe() = JSONArray(remote.map { obj("name" to it.name, "nl" to it.nl, "desc" to it.desc, "params" to it.params, "required" to JSONArray(it.required), "permission" to it.permission) })
    /** @param few for small models: only the tools that seem to fit the question */
    private fun own(few: String?) = JSONArray((if (few == null) list else pick(few)).filter { app.grants.allowed(it.name) }.map { obj("type" to "function", "function" to obj("name" to it.name, "description" to it.desc, "parameters" to obj("type" to "object", "properties" to it.params, "required" to JSONArray(it.required)))) })
    fun openai(few: String? = null): JSONArray = own(few).also { a -> plugins.openai(few).forEach { a.put(it) } }
    private fun pick(q: String): List<T> { val w = q.lowercase().split(Regex("[^\\p{L}\\d]+")).filter { it.length > 3 }; return list.map { t -> val d = "${t.name} ${t.nl} ${t.en} ${t.desc}".lowercase(); t to w.count { d.contains(it.take(6)) } }.filter { it.second > 0 }.sortedByDescending { it.second }.take(5).map { it.first } }
    fun title(n: String) = list.firstOrNull { it.name == n }?.let { if (app.nl) it.nl else it.en } ?: plugins.title(n) ?: n
    fun run(name: String, a: JSONObject, by: By = By.USER): Any { if (name.startsWith("plug_")) return plugins.run(name, a, by); val t = list.firstOrNull { it.name == name } ?: throw ApiError(404, "De telefoon kent $name niet."); for (r in t.required) if (!a.has(r)) throw ApiError(400, "$r ontbreekt."); app.grants.check(name, title(name), a, by); return try { t.run(a) } catch (e: org.json.JSONException) { throw ApiError(400, "Onjuiste gegevens: ${e.message}") } }
    fun address(to: String) = reach.address(to)
    fun mailApp(l: nl.jarvis.app.logic.Browse.Letter) = reach.mailApp(l)
    /** A spoken sentence for a tool result. */
    fun say(v: Any): String = if (v is JSONObject && v.has("battery")) { val b = v.getInt("battery"); if (app.nl) "De batterij is $b procent${if (v.optBoolean("charging")) " en laadt op" else ""}." else "The battery is at $b percent${if (v.optBoolean("charging")) " and charging" else ""}." } else v.toString()

    fun info(): JSONObject { val b = app.battery(); val st = StatFs(app.filesDir.path); val cm = app.getSystemService(ConnectivityManager::class.java)!!; val net = cm.getNetworkCapabilities(cm.activeNetwork); return obj("battery" to b.level, "charging" to b.charging, "powerSave" to b.powerSave, "storageFreeGb" to Math.round(st.availableBytes / 1e8) / 10.0, "network" to when { net == null -> "geen"; net.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"; net.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"; net.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobiel"; else -> "anders" }, "android" to android.os.Build.VERSION.RELEASE, "localModel" to app.local.running.ifEmpty { null }, "power" to app.local.power().nl) }
    private fun audio() = app.getSystemService(AudioManager::class.java)!!
    private fun span(s: Int) = when { s % 3600 == 0 -> "${s / 3600} ${if (app.nl) "uur" else "hour(s)"}"; s % 60 == 0 -> "${s / 60} ${if (app.nl) (if (s == 60) "minuut" else "minuten") else "minute(s)"}"; else -> "$s ${if (app.nl) "seconden" else "seconds"}" }
    private fun flash(on: Boolean): String { val m = app.getSystemService(CameraManager::class.java)!!; val id = m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: throw ApiError(404, if (app.nl) "Dit toestel heeft geen zaklamp." else "This device has no flashlight."); try { m.setTorchMode(id, on) } catch (e: Exception) { throw ApiError(409, if (app.nl) "De zaklamp is nu in gebruik door een andere app." else "The flashlight is in use by another app.") }; return if (app.nl) "Zaklamp ${if (on) "aan" else "uit"}." else "Flashlight ${if (on) "on" else "off"}." }
    private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^a-z0-9]"), "")
    fun apps(): List<Pair<String, String>> = app.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.loadLabel(app.packageManager).toString() to it.activityInfo.packageName }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
    /** Only what is really there right now; nothing is promised that is not set up. */
    private fun can(): String {
        fun t(a: String, b: String) = if (app.nl) a else b
        val l = ArrayList<String>(); l += t("Op je telefoon: timer, wekker, zaklamp, volume, apps openen, zoeken in apps en stappen tellen.", "On your phone: timer, alarm, flashlight, volume, opening apps, searching in apps and counting steps.")
        val sk = app.skills.list().filter { it.optBoolean("on") }.map { app.skills.man(it).s("name") }; if (sk.isNotEmpty()) l += t("Skills: ", "Skills: ") + sk.joinToString(", ") + "."
        val pl = plugins.list().filter { it.optBoolean("on") }.map { it.s("name") }; if (pl.isNotEmpty()) l += t("Plugins: ", "Plugins: ") + pl.joinToString(", ") + "."
        if (app.prefs.paired) l += t("Computer ${app.pc.host}: ", "Computer ${app.pc.host}: ") + if (app.pc.online) t("verbonden.", "connected.") else t("nu niet bereikbaar.", "not reachable now.")
        val sv = app.servers.list().map { it.name }; if (sv.isNotEmpty()) l += t("Servers: ", "Servers: ") + sv.joinToString(", ") + "."
        if (app.prefs.haUrl.isNotEmpty()) l += t("Slim huis: Home Assistant is gekoppeld.", "Smart home: Home Assistant is linked.")
        l += if (app.prefs.sources.any { it.on }) t("Online AI staat aan.", "Online AI is on.") else if (app.local.installed().isNotEmpty()) t("Alleen de AI op je telefoon.", "Only the AI on your phone.") else t("Nog geen AI ingesteld.", "No AI set up yet.")
        return l.joinToString("\n")
    }
    val steps = Steps(app); val plugins = Plugins(app)
    private fun installed(p: String) = p.isNotEmpty() && try { app.packageManager.getPackageInfo(p, 0); true } catch (e: PackageManager.NameNotFoundException) { false }
    /** Opens an app with the search filled in. First the app itself, else its website. */
    private fun searchIn(where: String, q: String): String {
        if (q.isEmpty()) return openApp(where); val pl = Finds.place(where.lowercase())
        fun ok(n: String) = if (app.nl) "Ik zoek “$q” in $n." else "Searching “$q” in $n."
        if (pl != null) {
            val own = Intent(Intent.ACTION_VIEW, Uri.parse(pl.app(q).ifEmpty { "x:" })).setPackage(pl.pkg)
            if (pl.app(q).isNotEmpty() && installed(pl.pkg) && own.resolveActivity(app.packageManager) != null) return launch(own, ok(pl.name))
            return launch(Intent(Intent.ACTION_VIEW, Uri.parse(pl.web(q))), ok(pl.name))
        }
        val all = apps(); val i = appFor(where, all) ?: return openApp(where); val (name, pkg) = all[i]
        for (a in listOf(Intent.ACTION_SEARCH, "com.google.android.gms.actions.SEARCH_ACTION")) { val x = Intent(a).setPackage(pkg).putExtra(android.app.SearchManager.QUERY, q); if (x.resolveActivity(app.packageManager)?.let { r -> try { app.packageManager.getActivityInfo(r, 0).exported } catch (e: Exception) { false } } == true) return launch(x, ok(name)) }
        openApp(where); return if (app.nl) "$name is open. Daar kan ik niet voor je in zoeken; typ zelf “$q”." else "$name is open. I can't search in it for you; type “$q” yourself."
    }
    /** The app that is meant by a spoken or misspelled name. */
    private fun appFor(q: String, all: List<Pair<String, String>>): Int? { val n = fold(q); return all.indexOfFirst { fold(it.first) == n }.takeIf { it >= 0 } ?: all.withIndex().filter { fold(it.value.first).startsWith(n) }.minByOrNull { it.value.first.length }?.index ?: (if (n.length >= 4) all.indexOfFirst { fold(it.first).contains(n) }.takeIf { it >= 0 } else null) ?: Mend.best(q, all.map { it.first }) }
    private fun openApp(q: String): String {
        val n = fold(q); val all = apps(); val special = when (n) { "camera" -> Intent("android.media.action.STILL_IMAGE_CAMERA"); "instellingen", "settings" -> Intent(android.provider.Settings.ACTION_SETTINGS); "telefoon", "phone" -> Intent(Intent.ACTION_DIAL); else -> null }
        val hit = all.firstOrNull { fold(it.first) == n } ?: all.filter { fold(it.first).startsWith(n) }.minByOrNull { it.first.length } ?: (if (n.length >= 4) all.firstOrNull { fold(it.first).contains(n) } else null) ?: (if (special == null) Mend.best(q, all.map { it.first })?.let { all[it] } else null)
        val i = hit?.let { app.packageManager.getLaunchIntentForPackage(it.second) } ?: special ?: app.finder.find(q)?.let { a -> /* not on the phone, but on a server */ val u = try { app.finder.address(a) } catch (e: Exception) { throw ApiError(502, e.message ?: a.name) }; return launch(app.finder.intent(u), a.name) + if (a.login) (if (app.nl) " Je moet daar inloggen." else " You have to sign in there.") else "" } ?: throw ApiError(404, if (app.nl) "Ik vind geen app met de naam “$q” op deze telefoon." else "I can't find an app called “$q” on this phone.", "unknown_app"); return launch(i, (hit?.first ?: q.replaceFirstChar { it.uppercase() }) + if (app.nl) " geopend." else " opened.")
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
        player = MediaPlayer().apply { setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()); setDataSource(app, u); isLooping = true; prepare(); start() }; val mine = player; app.main.postDelayed({ if (player === mine) ring(true) }, 20_000); return if (app.nl) "De telefoon rinkelt nu 20 seconden." else "The phone is ringing for 20 seconds."
    }
    @Suppress("unused") private fun now() = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date())
}
