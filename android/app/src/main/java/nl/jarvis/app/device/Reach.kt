package nl.jarvis.app.device

import android.Manifest
import android.content.ContentUris
import android.content.Intent
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.DocumentsContract
import android.provider.Settings
import nl.jarvis.app.App
import nl.jarvis.app.ai.Provider
import nl.jarvis.app.logic.Html
import nl.jarvis.app.net.*
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Internet, contacts, calendar, location, messages, settings and files on this phone. Messages are only prepared; the user presses send. */
class Reach(private val app: App, private val launch: (Intent, String) -> String) {
    private val nl get() = app.nl; private fun t(a: String, b: String) = if (nl) a else b
    /** Asks Android's own permission at the moment it is needed. */
    private fun need(p: String, what: String) { if (!app.askPermission(p)) throw ApiError(403, t("JARVIS mag je $what nog niet gebruiken. Open JARVIS en sta het toe, of zet het aan bij de app-instellingen van Android.", "JARVIS may not use your $what yet. Open JARVIS and allow it, or turn it on in Android's app settings.")) }

    // ---- internet ---------------------------------------------------------------------------------------------------
    private fun get(url: String, body: okhttp3.RequestBody? = null, key: String? = null): Pair<String, String> { val c = Http.base.newBuilder().callTimeout(15, TimeUnit.SECONDS).build(); val r = Request.Builder().url(url).header("Accept-Language", "nl,en;q=0.8").header("User-Agent", "Mozilla/5.0 (Android) JARVIS"); if (key != null) r.header("Authorization", "Bearer $key"); if (body != null) r.post(body); return c.newCall(r.build()).execute().use { x -> if (!x.isSuccessful) throw ApiError(x.code, t("De site gaf fout ${x.code}.", "The site returned error ${x.code}.")); val s = x.body!!.source(); s.request(2_000_000); s.buffer.clone().let { b -> b.readString(minOf(b.size, 2_000_000), x.body!!.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8) } to (x.header("Content-Type") ?: "") } }
    fun search(q: String): JSONObject {
        val why = ArrayList<String>(); fun made(src: String, l: List<JSONObject>) = obj("source" to src, "results" to JSONArray(l.take(6)))
        val e = URLEncoder.encode(q, "UTF-8")
        val tries = ArrayList<Pair<String, () -> List<JSONObject>>>()
        if (app.prefs.provName == "FreeLLMAPI") tries.add("FreeLLMAPI" to { JSONObject(get(app.prefs.provUrl.trimEnd('/') + "/search", Http.body(obj("query" to q, "max_results" to 6)), app.secrets["provider"]).first).optJSONArray("results")?.list().orEmpty().map { obj("title" to it.s("title"), "url" to it.s("url"), "text" to it.s("content").ifEmpty { it.s("snippet") }.take(400)) } })
        tries.add("DuckDuckGo" to { Html.duck(get("https://html.duckduckgo.com/html/", FormBody.Builder().add("q", q).add("kl", "nl-nl").build()).first).map { obj("title" to it.first, "url" to it.second, "text" to it.third) } })
        tries.add("Wikipedia" to { val w = if (nl) "nl" else "en"; JSONObject(get("https://$w.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=6&srsearch=$e").first).getJSONObject("query").getJSONArray("search").list().map { obj("title" to it.s("title"), "url" to "https://$w.wikipedia.org/wiki/" + URLEncoder.encode(it.s("title").replace(' ', '_'), "UTF-8"), "text" to Html.text(it.s("snippet"))) } })
        for ((n, f) in tries) try { val l = f(); if (l.isNotEmpty()) return made(n, l); why.add(n) } catch (x: Exception) { why.add("$n: ${x.message}") }
        throw ApiError(502, t("Zoeken op internet lukt nu niet (${why.joinToString("; ")}).", "Searching the web doesn't work right now (${why.joinToString("; ")})."))
    }
    fun page(url: String): JSONObject { val u = (if (url.contains("://")) url else "https://$url").toHttpUrlOrNull() ?: throw ApiError(400, t("Dit is geen geldig webadres.", "This is not a valid web address.")); if (java.net.InetAddress.getAllByName(u.host).any { it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress }) throw ApiError(403, t("Apparaten in je eigen netwerk leest JARVIS niet als webpagina.", "JARVIS does not read devices in your own network as a web page.")); val (b, ty) = get(u.toString()); if (ty.isNotEmpty() && !Regex("text|json|xml").containsMatchIn(ty)) throw ApiError(415, t("Dit is geen leesbare pagina.", "This is not a readable page.")); return obj("url" to u.toString(), "title" to Html.title(b), "text" to (if (ty.contains("html") || b.trimStart().startsWith("<")) Html.text(b) else b).take(5500)) }

    // ---- people and calendar ----------------------------------------------------------------------------------------
    fun contacts(q: String): JSONArray { need(Manifest.permission.READ_CONTACTS, t("contacten", "contacts")); val out = LinkedHashMap<String, JSONObject>(); val u = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(q))
        app.contentResolver.query(u, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { while (it.moveToNext() && out.size < 10) { val n = it.getString(1) ?: continue; out.getOrPut(n.filter { c -> c.isDigit() || c == '+' }) { obj("name" to it.getString(0), "number" to n) } } }; return JSONArray(out.values) }
    /** A number stays a number; a name must point at exactly one person. */
    private fun number(to: String): String { if (Regex("^[+\\d][\\d ()-]{4,}$").matches(to.trim())) return to.filter { it.isDigit() || it == '+' }; val l = contacts(to.trim()).list(); val names = l.map { it.s("name") }.distinct(); if (l.isEmpty()) throw ApiError(404, t("Ik vind geen contact met de naam “$to”.", "I can't find a contact called “$to”.")); val exact = l.filter { it.s("name").equals(to.trim(), true) }; if (exact.isEmpty() && names.size > 1) throw ApiError(409, t("Er zijn meer contacten: ", "There are several contacts: ") + names.take(5).joinToString(", ")); return (exact.firstOrNull() ?: l[0]).s("number").filter { it.isDigit() || it == '+' } }
    fun message(via: String, to: String, text: String): String {
        if (via.lowercase().contains("mail")) return launch(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + if (to.contains('@')) Uri.encode(to, "@") else "")).putExtra(Intent.EXTRA_TEXT, text), t("E-mail staat klaar. Controleer hem en druk op verzenden.", "The email is ready. Check it and press send."))
        if (via.lowercase().contains("what")) { val n = if (to.isEmpty()) "" else number(to).let { if (it.startsWith("00")) it.drop(2) else if (it.startsWith("0") && country() != null) country() + it.drop(1) else it.removePrefix("+") }; return launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$n?text=${Uri.encode(text)}")), t("WhatsApp-bericht staat klaar. Druk op verzenden.", "The WhatsApp message is ready. Press send.")) }
        if (to.isEmpty()) return launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null), t("Kies met welke app je dit verstuurt.", "Choose which app to send this with.")); return launch(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${number(to)}")).putExtra("sms_body", text), t("Sms staat klaar. Druk op verzenden.", "The text message is ready. Press send."))
    }
    private fun country(): String? = mapOf("nl" to "31", "be" to "32", "de" to "49", "fr" to "33", "gb" to "44")[(app.getSystemService(android.telephony.TelephonyManager::class.java)?.simCountryIso?.ifEmpty { null } ?: Locale.getDefault().country).lowercase()]
    fun call(to: String): String = launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${number(to)}")), t("Het nummer staat klaar. Druk op bellen.", "The number is ready. Press call."))
    fun calendar(days: Int): JSONArray { need(Manifest.permission.READ_CALENDAR, t("agenda", "calendar")); val a = System.currentTimeMillis(); val u = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, a); ContentUris.appendId(it, a + days.coerceIn(1, 60) * 86_400_000L) }.build(); val out = JSONArray(); val f = SimpleDateFormat("EEE d MMM HH:mm", Locale(app.prefs.lang))
        app.contentResolver.query(u, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.ALL_DAY), null, null, "begin ASC")?.use { while (it.moveToNext() && out.length() < 40) out.put(obj("title" to it.getString(0), "start" to f.format(Date(it.getLong(1))), "end" to f.format(Date(it.getLong(2))), "place" to (it.getString(3) ?: ""), "allDay" to (it.getInt(4) == 1))) }; return out }
    fun event(title: String, start: String, minutes: Int, place: String): String { val d = listOf("yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd HH:mm").firstNotNullOfOrNull { try { SimpleDateFormat(it, Locale.ROOT).apply { isLenient = false }.parse(start.take(16)) } catch (e: Exception) { null } } ?: throw ApiError(400, t("Geef de begintijd als 2026-01-31 14:30.", "Give the start as 2026-01-31 14:30.")); return launch(Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, title).putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, d.time).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, d.time + minutes.coerceIn(5, 1440) * 60_000L).putExtra(CalendarContract.Events.EVENT_LOCATION, place), t("De afspraak staat klaar. Druk op opslaan.", "The appointment is ready. Press save.")) }

    // ---- place, photo and settings ----------------------------------------------------------------------------------
    @Suppress("DEPRECATION") fun place(): JSONObject {
        need(Manifest.permission.ACCESS_COARSE_LOCATION, t("locatie", "location")); val lm = app.getSystemService(LocationManager::class.java)!!; if (!lm.isLocationEnabled) throw ApiError(409, t("Locatie staat uit op je telefoon.", "Location is off on your phone.")); val ps = lm.getProviders(true).filter { it != LocationManager.GPS_PROVIDER || app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == 0 }
        var l: Location? = try { ps.mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time } } catch (e: SecurityException) { null }
        if (l == null || System.currentTimeMillis() - l.time > 600_000) { val w = CountDownLatch(1); val p = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { it in ps }; if (p != null) { val li = object : android.location.LocationListener { override fun onLocationChanged(x: Location) { l = x; w.countDown() }; @Deprecated("oud") override fun onStatusChanged(a: String?, b: Int, c: android.os.Bundle?) {}; override fun onProviderEnabled(a: String) {}; override fun onProviderDisabled(a: String) {} }; try { lm.requestSingleUpdate(p, li, app.mainLooper); w.await(20, TimeUnit.SECONDS) } catch (_: SecurityException) {} finally { lm.removeUpdates(li) } } }
        val x = l ?: throw ApiError(504, t("Je locatie is nu niet te bepalen.", "Your location can't be determined right now.")); val a = try { if (Geocoder.isPresent()) Geocoder(app, Locale(app.prefs.lang)).getFromLocation(x.latitude, x.longitude, 1)?.firstOrNull() else null } catch (e: Exception) { null }
        return obj("latitude" to x.latitude, "longitude" to x.longitude, "accuracyMeters" to x.accuracy.toInt(), "place" to (a?.locality ?: a?.subAdminArea ?: ""), "address" to (a?.getAddressLine(0) ?: ""))
    }
    fun navigate(to: String) = launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(to)}")), t("Kaart geopend: $to", "Map opened: $to"))
    fun settings(what: String): String { val w = what.lowercase(); val a = when { w.contains("wifi") || w.contains("wi-fi") || w.contains("internet") -> if (android.os.Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS; w.contains("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS; w.contains("vliegtuig") || w.contains("airplane") -> Settings.ACTION_AIRPLANE_MODE_SETTINGS; w.contains("locatie") || w.contains("location") -> Settings.ACTION_LOCATION_SOURCE_SETTINGS; w.contains("scherm") || w.contains("helder") || w.contains("display") || w.contains("bright") -> Settings.ACTION_DISPLAY_SETTINGS; w.contains("geluid") || w.contains("sound") -> Settings.ACTION_SOUND_SETTINGS; w.contains("batterij") || w.contains("battery") -> Intent.ACTION_POWER_USAGE_SUMMARY; w.contains("opslag") || w.contains("storage") -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS; w.contains("update") -> "android.settings.SYSTEM_UPDATE_SETTINGS"; w.contains("melding") || w.contains("notif") -> "android.settings.NOTIFICATION_SETTINGS"; w.contains("back") -> Settings.ACTION_PRIVACY_SETTINGS; w.contains("app") -> Settings.ACTION_APPLICATION_SETTINGS; w.contains("nfc") -> Settings.ACTION_NFC_SETTINGS; else -> Settings.ACTION_SETTINGS }
        return try { launch(Intent(a), t("Instellingen geopend. Android laat alleen jou deze schakelaar omzetten.", "Settings opened. Android only lets you flip this switch.")) } catch (e: ApiError) { if (e.status != 404) throw e; launch(Intent(Settings.ACTION_SETTINGS), t("Instellingen geopend.", "Settings opened.")) } }

    // ---- files: only inside the folder the user picked -----------------------------------------------------------------
    private fun root(): Uri { val s = app.prefs.state("folder"); if (s.isNotEmpty() && app.contentResolver.persistedUriPermissions.any { it.uri.toString() == s && it.isReadPermission }) return Uri.parse(s); val u = app.askFolder() ?: throw ApiError(403, t("Kies eerst een map die JARVIS mag gebruiken. Open JARVIS en vraag het opnieuw.", "Choose a folder JARVIS may use first. Open JARVIS and ask again.")); app.prefs.state("folder", u.toString()); return u }
    private class F(val id: String, val name: String, val dir: Boolean, val size: Long, val at: Long)
    private fun kids(root: Uri, id: String): List<F> { val out = ArrayList<F>(); app.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(root, id), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { while (it.moveToNext()) out.add(F(it.getString(0), it.getString(1) ?: "", it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR, it.getLong(3), it.getLong(4))) }; return out }
    private fun parts(p: String) = p.split('/').map { it.trim() }.filter { it.isNotEmpty() && it != "." }.onEach { if (it == "..") throw ApiError(400, t("Buiten de gekozen map mag JARVIS niet komen.", "JARVIS may not leave the chosen folder.")) }
    private fun find(root: Uri, p: List<String>): F? { var c = F(DocumentsContract.getTreeDocumentId(root), "", true, 0, 0); for (x in p) c = kids(root, c.id).firstOrNull { it.name.equals(x, true) } ?: return null; return c }
    private fun missing(p: String): Nothing = throw ApiError(404, t("Niet gevonden: $p", "Not found: $p"))
    fun files(p: String): JSONArray { val r = root(); val d = find(r, parts(p)) ?: missing(p); val f = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT); return JSONArray(kids(r, d.id).sortedWith(compareBy({ !it.dir }, { it.name.lowercase() })).take(150).map { obj("name" to it.name, "folder" to it.dir, "kb" to it.size / 1024, "changed" to f.format(Date(it.at))) }) }
    fun read(p: String): String { val r = root(); val d = find(r, parts(p)) ?: missing(p); if (d.dir) throw ApiError(400, t("Dit is een map.", "This is a folder.")); if (d.size > 2_000_000) throw ApiError(413, t("Dit bestand is te groot om te lezen.", "This file is too large to read.")); val b = app.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(r, d.id))!!.use { it.readBytes() }; if (b.take(2000).any { it == 0.toByte() }) throw ApiError(415, t("Dit is geen tekstbestand.", "This is not a text file.")); return b.decodeToString() }
    /** Never overwrites: an existing file keeps its content and the new one gets a number. */
    fun write(p: String, text: String): String { val r = root(); val l = parts(p); if (l.isEmpty()) throw ApiError(400, t("Geef een bestandsnaam.", "Give a file name.")); var d = find(r, emptyList())!!; for (x in l.dropLast(1)) d = kids(r, d.id).firstOrNull { it.name.equals(x, true) && it.dir } ?: F(DocumentsContract.getDocumentId(DocumentsContract.createDocument(app.contentResolver, DocumentsContract.buildDocumentUriUsingTree(r, d.id), DocumentsContract.Document.MIME_TYPE_DIR, x)!!), x, true, 0, 0)
        val u = DocumentsContract.createDocument(app.contentResolver, DocumentsContract.buildDocumentUriUsingTree(r, d.id), "application/octet-stream", l.last()) ?: throw ApiError(500, t("Het bestand kon niet worden gemaakt.", "The file could not be created.")); app.contentResolver.openOutputStream(u)!!.use { it.write(text.toByteArray()) }; val n = app.contentResolver.query(u, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: l.last(); return t("Opgeslagen als $n.", "Saved as $n.") }
}
