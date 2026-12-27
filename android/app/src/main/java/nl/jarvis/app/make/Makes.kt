package nl.jarvis.app.make

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import nl.jarvis.app.App
import nl.jarvis.app.ai.Local
import nl.jarvis.app.ai.Provider
import nl.jarvis.app.data.newId
import nl.jarvis.app.git.GitHub
import nl.jarvis.app.logic.Models
import nl.jarvis.app.logic.PhoneBot
import nl.jarvis.app.logic.Prefer
import nl.jarvis.app.logic.Source
import nl.jarvis.app.net.*
import nl.jarvis.app.service.Notes
import org.json.JSONArray
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.security.auth.x500.X500Principal

/** The projects on this phone: runs them in the background, keeps them, and installs or shares what came out. */
class Makes private constructor(private val app: App) {
    private val dir = File(app.filesDir, "made").apply { mkdirs() }; private val all = ConcurrentHashMap<String, Project>(); private val running = ConcurrentHashMap<String, Maker>(); private val coders = ConcurrentHashMap<String, Coder>(); private val nl get() = app.nl
    private fun t(a: String, b: String) = if (nl) a else b
    init { dir.listFiles()?.forEach { d -> Project.load(d)?.let { all[it.id] = it } } }
    fun list() = all.values.sortedByDescending { it.updated }
    fun get(id: String) = all[id]
    fun busy(p: Project) = running.containsKey(p.id)

    // ---- GitHub account -------------------------------------------------------------------------------------------------
    val linked get() = app.secrets.has("github"); val login: String get() = app.prefs.sp.getString("ghLogin", "") ?: ""; val expires: String get() = app.prefs.sp.getString("ghExpires", "") ?: ""
    fun hub(): GitHub? = app.secrets["github"]?.let { GitHub(it, nl = nl) }
    /** Tests the token first; only a working one is stored, encrypted. */
    fun link(token: String): String { val k = token.trim(); if (!GitHub.looksRight(k)) throw ApiError(0, t("Dit is geen GitHub-token. Hij begint met github_pat_.", "This is not a GitHub token. It starts with github_pat_.")); val g = GitHub(k, nl = nl); val (me, end) = g.user(); g.repos(); app.secrets["github"] = k; app.prefs.sp.edit().putString("ghLogin", me).putString("ghExpires", end).apply(); app.changed("github"); return me }
    fun test(): String { val g = hub() ?: throw ApiError(0, t("Koppel eerst GitHub.", "Link GitHub first.")); val (me, end) = g.user(); app.prefs.sp.edit().putString("ghLogin", me).putString("ghExpires", end).apply(); val n = g.repos().size; return t("Verbonden als $me. De token ziet $n repo's.", "Connected as $me. The token sees $n repositories.") }
    fun unlink() { app.secrets["github"] = null; app.prefs.sp.edit().remove("ghLogin").remove("ghExpires").apply(); app.changed("github") }

    // ---- running ----------------------------------------------------------------------------------------------------------
    fun create(request: String, kind: Kind?): Project { val r = request.trim(); if (r.length < 8) throw ApiError(400, t("Beschrijf iets uitgebreider wat je wilt maken.", "Describe in a bit more detail what you want to make.")); val p = Project(File(dir, newId("prj"))); p.request = r.take(6000); p.kind = kind ?: Kind.guess(r); p.title = r.take(40); p.status = t("Begint", "Starting"); p.save(); all[p.id] = p; start(p); return p }
    fun load(full: String): Project { val p = Project(File(dir, newId("prj"))); try { maker().load(p, full) } catch (e: Exception) { p.dir.deleteRecursively(); throw e }; all[p.id] = p; app.changed("make"); return p }
    fun change(p: Project, wish: String) { if (busy(p)) return; maker().ask(p, wish); start(p) }
    fun publish(p: Project, target: String = "") { if (busy(p)) return; maker().publish(p, target); start(p) }
    fun again(p: Project) { if (busy(p)) return; maker().again(p); start(p) }
    fun stop(p: Project) { val m = running[p.id] ?: return; m.stopped = true; coders[p.id]?.stop(); if (p.step == Step.BUILD && p.runId > 0) app.io { hub()?.cancel(p.repo, p.runId) } }
    fun remove(p: Project) { stop(p); all.remove(p.id); app.io { for (i in 0..50) { if (!busy(p)) break; Thread.sleep(200) }; p.dir.deleteRecursively(); app.changed("make") }; app.changed("make") }
    /** Picks up what was going on when Android closed the app. */
    fun resume() { for (p in all.values) if (p.step.busy && !busy(p)) start(p); if (running.isNotEmpty()) app.keepAlive("make", true) }
    fun status(): String = running.keys.mapNotNull { all[it] }.joinToString(" · ") { "${it.title}: ${it.status}" }.ifEmpty { t("Apps maken", "Making apps") }

    private fun maker(coder: Coder = Coder(app)) = Maker(nl, { coder.also { it.check() } }, ::hub, { listOfNotNull(app.secrets["github"], app.secrets["token"]) + app.prefs.sources.mapNotNull { app.secrets[it.secret] } }, { app.changed("make") }, ::sign, { me -> all.values.filter { it !== me }.map { it.slug }.toSet() })
    private fun start(p: Project) {
        val c = Coder(app); val m = maker(c); if (running.putIfAbsent(p.id, m) != null) return; coders[p.id] = c; app.keepAlive("make", true); app.changed("make")
        app.io {
            // Building can take long with the screen off; the lock ends by itself.
            val lock = app.getSystemService(PowerManager::class.java)!!.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:maken").apply { setReferenceCounted(false); acquire(60 * 60_000L) }
            try { m.run(p) } finally { try { lock.release() } catch (_: Exception) {}; coders.remove(p.id); running.remove(p.id); if (running.isEmpty()) app.keepAlive("make", false); app.changed("make"); if (!app.visible && all.containsKey(p.id)) tell(p) }
        }
    }
    private fun tell(p: Project) { val (a, b) = when (p.step) { Step.REVIEW -> t("${p.title} staat klaar", "${p.title} is ready") to t("Bekijk de bestanden en beslis of JARVIS mag bouwen.", "Look at the files and decide whether JARVIS may build."); Step.DONE -> t("${p.title} is gelukt", "${p.title} succeeded") to t("De build is geslaagd en het resultaat staat op je telefoon.", "The build succeeded and the result is on your phone."); Step.FAILED -> t("${p.title} is niet gelukt", "${p.title} failed") to p.error; else -> return }; Notes.show(app, a, b, if (p.step == Step.FAILED) Notes.ALERT else Notes.INFO, Notes.open(app, "make"), p.id.hashCode()) }

    // ---- result -------------------------------------------------------------------------------------------------------------
    private fun sign(p: Project, f: File) {
        val name = app.packageManager.getPackageArchiveInfo(f.path, 0)?.packageName ?: throw ApiError(0, t("Android kan deze APK niet lezen.", "Android can't read this APK.")); if (!p.imported && name != p.pkg || name == app.packageName) throw ApiError(0, t("De APK heeft een onverwachte naam ($name) en wordt niet gebruikt.", "The APK has an unexpected name ($name) and is not used."))
        if (ApkSign.signed(f)) return; val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(KEY)) KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").run { initialize(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_SIGN).setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256).setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1).setCertificateSubject(X500Principal("CN=JARVIS apps")).build()); generateKeyPair() }
        val to = File(f.path + ".new"); ApkSign.sign(f, to, ks.getKey(KEY, null) as PrivateKey, ks.getCertificate(KEY) as X509Certificate); if (!to.renameTo(f)) throw ApiError(0, t("Opslaan mislukt.", "Saving failed."))
    }
    fun mayInstall() = app.packageManager.canRequestPackageInstalls()
    /** Android itself asks the user for confirmation; the answer arrives in [InstallResult]. */
    fun install(p: Project) {
        val f = p.resultFile ?: throw ApiError(0, t("Er is nog geen APK.", "There is no APK yet.")); installApk(app, f, p.title)
    }
    /** The source code as a zip; also works without GitHub. */
    fun source(p: Project): File = File(p.out, "${p.slug}-broncode.zip").also { Zip.pack(p.all(), it, p.slug) }
    private fun mime(f: File) = when (f.extension) { "apk" -> "application/vnd.android.package-archive"; "jar" -> "application/java-archive"; else -> "application/zip" }
    fun share(p: Project, f: File): Intent { val u = Uri.parse("content://${Shared.AUTHORITY}/${p.id}/${f.name}"); return Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime(f)).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("", u) }, null) }
    val canSave = Build.VERSION.SDK_INT >= 29
    fun save(f: File) {
        if (Build.VERSION.SDK_INT < 29) throw ApiError(0, t("Gebruik Delen op deze Android-versie.", "Use Share on this Android version.")); val r = app.contentResolver; val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, f.name); put(MediaStore.MediaColumns.MIME_TYPE, mime(f)); put(MediaStore.MediaColumns.IS_PENDING, 1) }
        val u = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw ApiError(0, t("Opslaan mislukt.", "Saving failed.")); try { r.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; r.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Exception) { r.delete(u, null, null); throw ApiError(0, t("Opslaan mislukt.", "Saving failed.")) }
    }
    companion object { private const val KEY = "jarvis-apps"; @Volatile private var one: Makes? = null; fun of(app: App): Makes = one ?: synchronized(this) { one ?: Makes(app).also { one = it } } }
}

/** The AI for writing code: the online provider or the model on this phone, in the order the user chose for Programming. */
class Coder(private val app: App) : Ai {
    @Volatile private var call: okhttp3.Call? = null
    fun stop() { call?.cancel() }
    private fun order(): List<String> { val b = PhoneBot.CODING; val on = app.brain.sources().isNotEmpty(); val ph = app.local.pick(b) != null; val pr = app.prefs.bot(b.id).first; val l = when (app.prefs.route) { "online" -> listOf("online"); "phone" -> listOf("phone"); else -> if (pr == Prefer.LOCAL) listOf("phone", "online") else listOf("online", "phone") }; return l.filter { it == "online" && on || it == "phone" && ph } }
    fun ready() = order().isNotEmpty()
    fun check() { if (!ready()) throw ApiError(0, if (app.nl) "Stel eerst een AI in bij Meer → Alles → AI op je telefoon: een online aanbieder of een model op dit toestel." else "Set up an AI first under More → AI models: an online provider or a model on this phone.", "noai") }
    override val chars: Int get() = if (order().firstOrNull() == "phone") (app.local.limits().ctx * 3 / 2).coerceAtLeast(3000) else 60_000
    override fun ask(system: String, user: String, code: Boolean): String {
        check(); var last: ApiError? = null; val msgs = JSONArray().put(obj("role" to "system", "content" to system)).put(obj("role" to "user", "content" to user))
        for (kind in order()) { if (kind == "phone") try { return phone(msgs, code) } catch (e: ApiError) { if (e.code == "stopped") throw e; last = e; continue }
            // Every ticked AI gets a turn before waiting and starting over.
            val left = app.brain.sources().toMutableList(); for (i in 0..2) { var busy = false
                for (s in left.toList()) try { return app.brain.provider(s).chat(model(s), msgs, null, if (code) 8000 else 3000, 0.2, null, { call = it }) {}.text.also { app.brain.worked(s) } }
                catch (e: ApiError) { if (e.code == "stopped") throw e; last = e; app.brain.failed(s, e); if (e.status in setOf(401, 403, 404) || e.code == "plain") left.remove(s) else if (e.status == 429) busy = true }
                if (left.isEmpty()) break; if (i < 2) Thread.sleep(if (busy) 25_000 else 4_000) } }
        throw last!!
    }
    /** Same choice as in conversations: the programming model, or the smartest one of FreeLLMAPI. */
    private fun model(s: Source): String { val own = app.prefs.bot(PhoneBot.CODING.id).second.takeIf { it.isNotEmpty() && Models.catalog.none { m -> m.id == it } && !it.startsWith("eigen-") }; return own ?: if (s.free) "auto:smart" else s.model }
    private fun phone(msgs: JSONArray, code: Boolean): String = synchronized(Coder::class.java) {
        val lim = app.local.limits(); if (lim.threads == 0) throw ApiError(0, if (app.nl) "De batterij is te laag of de telefoon te warm voor een model op dit toestel. Leg hem aan de lader en ga dan verder." else "The battery is too low or the phone too hot for a model on this phone. Charge it and then continue.", "battery"); val m = app.local.pick(PhoneBot.CODING) ?: throw ApiError(0, "Geen model op dit toestel.")
        app.local.use { app.local.provider(m, lim).chat(m.id, msgs, null, if (code) lim.ctx / 2 else minOf(lim.ctx / 3, 1200), 0.2, Local.NO_THINK, { call = it }) {}.text }
    }
}

/** Hands an app to Android, which always asks the user first. */
fun installApk(app: App, f: File, title: String) {
    val i = app.packageManager.packageInstaller; val id = i.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setSize(f.length()); app.packageManager.getPackageArchiveInfo(f.path, 0)?.packageName?.let { setAppPackageName(it) } })
    i.openSession(id).use { s -> s.openWrite("app", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o, 1 shl 16) }; s.fsync(o) }; s.commit(PendingIntent.getBroadcast(app, id, Intent(app, InstallResult::class.java).putExtra("title", title), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender) }
}

/** What Android says about an installation: ask the user, done, or refused. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext as App; val n = i.getStringExtra("title") ?: "App"; val nl = app.nl
        when (val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> { @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return; if (app.visible) app.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) else Notes.show(app, if (nl) "$n installeren" else "Install $n", if (nl) "Tik om te bevestigen." else "Tap to confirm.", Notes.ASK, PendingIntent.getActivity(app, n.hashCode(), ask, PendingIntent.FLAG_IMMUTABLE)) }
            PackageInstaller.STATUS_SUCCESS -> { app.toast(if (nl) "$n is geïnstalleerd" else "$n is installed"); app.changed("make") }
            PackageInstaller.STATUS_FAILURE_ABORTED -> app.toast(if (nl) "Installeren geannuleerd" else "Installation cancelled")
            PackageInstaller.STATUS_FAILURE_CONFLICT -> app.toast(if (nl) "Er staat al een versie van $n met een andere handtekening. Verwijder die eerst." else "A version of $n with a different signature is installed. Remove it first.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> app.toast(if (nl) "Te weinig opslag om $n te installeren" else "Not enough storage to install $n")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> app.toast(if (nl) "Android of Play Protect blokkeert deze installatie" else "Android or Play Protect blocks this installation")
            else -> app.toast((if (nl) "Installeren van $n mislukt" else "Installing $n failed") + " ($s)")
        }
    }
}

/** Lends exactly one result file to the app the user picked in the share sheet; read only. */
class Shared : ContentProvider() {
    private fun file(u: Uri): File { val s = u.pathSegments; if (s.size != 2 || !Regex("prj_[a-z0-9]{16}").matches(s[0]) || !Regex("[a-z0-9-]+\\.(apk|jar|zip)").matches(s[1])) throw java.io.FileNotFoundException(); val base = File(context!!.filesDir, "made/${s[0]}/out").canonicalFile; val f = File(base, s[1]).canonicalFile; if (f.parentFile != base || !f.isFile) throw java.io.FileNotFoundException(); return f }
    override fun onCreate() = true
    override fun openFile(u: Uri, mode: String): ParcelFileDescriptor { if (mode != "r") throw SecurityException("alleen lezen"); return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY) }
    override fun getType(u: Uri) = when (u.path?.substringAfterLast('.')) { "apk" -> "application/vnd.android.package-archive"; "jar" -> "application/java-archive"; else -> "application/zip" }
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor { val f = file(u); val c = (p ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }; return MatrixCursor(c.toTypedArray()).apply { addRow(c.map { if (it == OpenableColumns.SIZE) f.length() else f.name }) } }
    override fun insert(u: Uri, v: ContentValues?): Uri? = throw UnsupportedOperationException(); override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = throw UnsupportedOperationException(); override fun delete(u: Uri, s: String?, a: Array<String>?) = throw UnsupportedOperationException()
    companion object { const val AUTHORITY = "nl.jarvis.app.gedeeld" }
}
