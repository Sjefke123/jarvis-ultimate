package nl.jarvis.app.device

import android.content.pm.PackageManager
import nl.jarvis.app.App
import nl.jarvis.app.logic.Updates
import nl.jarvis.app.make.installApk
import nl.jarvis.app.net.ApiError
import nl.jarvis.app.net.Http
import nl.jarvis.app.net.list
import nl.jarvis.app.net.s
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Updates JARVIS itself, only after a tap. Without a file on GitHub the user goes to the download page. */
class Updater(private val app: App) {
    class Found(val version: String, val newer: Boolean, val notes: String, val page: String, val file: Updates.File?)
    private fun t(a: String, b: String) = if (app.nl) a else b
    val mine: String get() = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: ""
    @Volatile private var stop = false
    fun stop() { stop = true }

    private fun json(u: String): JSONObject? = Http.base.newCall(Request.Builder().url(u).header("User-Agent", "JARVIS").build()).execute().use { r -> if (r.code == 404) null else if (!r.isSuccessful) throw ApiError(r.code, t("GitHub gaf fout ${r.code}.", "GitHub returned error ${r.code}.")) else JSONObject(r.body!!.string()) }

    fun check(): Found {
        var bad: Exception? = null; fun get(u: String) = try { json(u) } catch (e: Exception) { bad = e; null }
        val feed = get(Updates.FEED); val rel = get(Updates.RELEASE)
        if (feed == null && rel == null) throw ApiError(0, if (!app.internet()) t("Je hebt nu geen internet.", "You have no internet now.") else (bad as? ApiError)?.message ?: t("Kijken naar een nieuwe versie lukte niet.", "Checking for a new version failed."))
        val file = Updates.pick(rel?.optJSONArray("assets")?.list().orEmpty().map { Updates.File(it.s("name"), it.s("browser_download_url"), it.optLong("size"), it.s("digest").substringAfter("sha256:", "")) })
        val a = Updates.clean(feed?.s("version") ?: ""); val b = if (file == null) "" else Updates.clean(rel!!.s("tag_name")); val best = if (b.isNotEmpty() && !Updates.newer(a, b)) b else a
        return Found(best, Updates.newer(best, mine), if (best == a) feed?.s(if (app.nl) "nl" else "en") ?: "" else "", Updates.page(feed?.s("page") ?: ""), file.takeIf { best == b })
    }

    /** Fetches the new app and checks that it really is JARVIS before Android asks the user to install it. */
    fun install(f: Updates.File, progress: (Int) -> Unit) {
        stop = false; val dir = File(app.cacheDir, "update"); dir.deleteRecursively(); dir.mkdirs(); val to = File(dir, "jarvis.apk")
        if (f.size > 0 && dir.usableSpace < f.size * 3) throw ApiError(0, t("Er is te weinig ruimte. Maak minstens ${f.size * 3 / 1_000_000} MB vrij.", "Not enough space. Free at least ${f.size * 3 / 1_000_000} MB."), "space")
        try {
            val sum = MessageDigest.getInstance("SHA-256")
            Http.base.newCall(Request.Builder().url(f.url).header("User-Agent", "JARVIS").build()).execute().use { r ->
                if (!r.isSuccessful) throw ApiError(r.code, t("Downloaden lukte niet (fout ${r.code}).", "Download failed (error ${r.code})."))
                val total = r.body!!.contentLength(); var done = 0L; var last = -1; val buf = ByteArray(1 shl 16)
                r.body!!.byteStream().use { i -> to.outputStream().use { o -> while (true) { if (stop) throw ApiError(0, t("Gestopt.", "Stopped."), "stopped"); val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n); sum.update(buf, 0, n); done += n; val p = if (total > 0) (done * 100 / total).toInt() else 0; if (p != last) { last = p; progress(p) } } } }
            }
            if (f.sha.isNotEmpty() && sum.digest().joinToString("") { "%02x".format(it) } != f.sha.lowercase()) throw ApiError(0, t("De download is beschadigd. Er is niets veranderd.", "The download is damaged. Nothing was changed."))
            genuine(to); installApk(app, to, "JARVIS")
        } finally { to.delete() }
    }
    @Suppress("DEPRECATION") private fun genuine(f: File) {
        val pm = app.packageManager; val n = pm.getPackageArchiveInfo(f.path, PackageManager.GET_SIGNING_CERTIFICATES); val o = pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        if (n == null || n.packageName != app.packageName) throw ApiError(0, t("Dit bestand is niet JARVIS. Er is niets veranderd.", "This file is not JARVIS. Nothing was changed."))
        if (n.longVersionCode <= o.longVersionCode) throw ApiError(0, t("Dit bestand is niet nieuwer. Er is niets veranderd.", "This file is not newer. Nothing was changed."))
        // Some older Androids can't read this from a file; Android itself checks the signature again while installing.
        val a = n.signingInfo?.apkContentsSigners?.toSet(); val b = o.signingInfo?.apkContentsSigners?.toSet(); if (a != null && b != null && a != b) throw ApiError(0, t("Dit bestand komt niet van de maker van jouw JARVIS. Er is niets veranderd.", "This file does not come from the maker of your JARVIS. Nothing was changed."))
    }
}
