package nl.jarvis.app.server

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import nl.jarvis.app.App
import nl.jarvis.app.logic.*
import nl.jarvis.app.net.*
import org.json.JSONArray
import org.json.JSONObject

/** Only a title and where it is kept. */
class Entry(val title: String, val vault: String, val changed: String)
/** A login for one website, in memory only while signing in. [sure] means that it was saved for exactly this site. */
class PassLogin(val id: String, val title: String, val user: String, val password: String, val sure: Boolean) { override fun toString() = title }
/** What JARVIS wants to open for the user: signing in, or a new account to be confirmed first. */
class Wish(val site: String, val user: String, val create: Boolean)

/**
 * Proton Pass, only through ways that Proton itself offers: its autofill service on Android, its own app, and the official program pass-cli on a
 * computer of the user. There is no other public way in. The password of the Proton account is only typed on Proton's own page.
 */
class Proton(private val app: App) {
    private val sp = app.getSharedPreferences("proton", Context.MODE_PRIVATE); private fun t(a: String, b: String) = if (app.nl) a else b
    companion object { const val PASS = "proton.android.pass"; private const val AUTH = "proton.android.authenticator" }
    enum class Phone { MISSING, OFF, ON }
    fun phone(): Phone = if (app.packageManager.getLaunchIntentForPackage(PASS) == null) Phone.MISSING else if (filler().contains(PASS)) Phone.ON else Phone.OFF
    /** The service that fills in passwords on this phone now, as Android stores it. */
    fun filler(): String = try { Settings.Secure.getString(app.contentResolver, "autofill_service").orEmpty() } catch (_: Exception) { "" }
    fun openApp(): Intent? = app.packageManager.getLaunchIntentForPackage(PASS)
    /** Android's own question which app may fill in passwords. */
    fun choose() = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:$PASS"))
    fun store() = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$PASS"))

    /** Copies a new password for one minute. Android 13 and later doesn't show it in the preview. */
    fun copy(secret: String) { val c = app.getSystemService(ClipboardManager::class.java)!!; val d = ClipData.newPlainText("JARVIS", secret); d.description.extras = PersistableBundle().apply { putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }; c.setPrimaryClip(d)
        app.main.postDelayed({ try { val now = c.primaryClip?.getItemAt(0)?.text; if (now == null || now.toString() == secret) c.clearPrimaryClip() } catch (_: Exception) {} }, 60_000) }

    @Volatile var wish: Wish? = null
    /** The screen shows what will happen; nothing is opened or made before a tap there. */
    fun want(w: Wish) { wish = w; app.changed("proton.wish"); if (!app.visible) nl.jarvis.app.service.Notes.show(app, if (w.create) t("Nieuw account voor ${w.site}", "New account for ${w.site}") else t("Inloggen bij ${w.site}", "Sign in to ${w.site}"), t("Tik om te bekijken wat JARVIS wil doen.", "Tap to see what JARVIS wants to do."), nl.jarvis.app.service.Notes.ASK, nl.jarvis.app.service.Notes.open(app, "proton")) }

    // ---- pass-cli on a computer of the user --------------------------------------------------------------------------------
    var host: String get() = sp.getString("host", "")!!; private set(v) { sp.edit().putString("host", v).apply() }
    fun server(): ServerInfo? = app.servers.list().firstOrNull { it.id == host }
    fun forget() { host = ""; app.changed("proton") }
    // A server without a desktop has no lasting key store, so the key of the session stays in a file that only this user can read, as Proton documents.
    private val env = CodeRun.PATH + "; [ \"\$(uname -s)\" = Linux ] && export PROTON_PASS_KEY_PROVIDER=fs; export NO_COLOR=1; "
    private fun cli(s: ServerInfo, args: String, input: String? = null, ms: Long = 60_000) = app.servers.machine(s).script(env + "command -v pass-cli >/dev/null || exit 127; pass-cli $args", ms, input)
    enum class Link { NONE, NO_PROGRAM, SIGNED_OUT, READY }
    fun link(s: ServerInfo? = server()): Link { s ?: return Link.NONE; val x = cli(s, "info >/dev/null 2>&1 </dev/null", null, 40_000); return if (x.code == 0) Link.READY else if (x.code == 127) Link.NO_PROGRAM else Link.SIGNED_OUT }
    fun use(s: ServerInfo) { host = s.id; app.changed("proton") }
    /** Starts Proton's own sign-in on that computer and returns the address to open on the phone. */
    fun login(s: ServerInfo): String { val m = app.servers.machine(s); m.script(env + "umask 077; mkdir -p \"\$HOME/.jarvis\"; pkill -f 'pass-cli login' 2>/dev/null; rm -f \"\$HOME/.jarvis/proton\"; nohup pass-cli login </dev/null >\"\$HOME/.jarvis/proton\" 2>&1 & sleep 1; echo ok", 20_000)
        for (i in 0..12) { val x = m.script("cat \"\$HOME/.jarvis/proton\" 2>/dev/null", 10_000).out; Regex("https://[\\w.-]*proton\\.(me|dev)\\S*").find(x)?.let { return it.value }; if (Regex("Successfully logged in|already", RegexOption.IGNORE_CASE).containsMatchIn(x)) return ""; Thread.sleep(1200) }
        throw SshError(t("Proton gaf geen inlogadres. Probeer op ${s.name} zelf: pass-cli login", "Proton gave no sign-in address. Try on ${s.name} itself: pass-cli login")) }
    /** What became of the sign-in: empty while waiting. */
    fun after(s: ServerInfo): String { if (link(s) == Link.READY) { use(s); app.servers.machine(s).script("rm -f \"\$HOME/.jarvis/proton\"", 10_000); return "ok" }; val x = app.servers.machine(s).script("cat \"\$HOME/.jarvis/proton\" 2>/dev/null", 10_000).out
        return when { x.contains("not included in your current plan") -> t("Proton laat pass-cli alleen toe bij een betaald Proton Pass-abonnement. Invullen op je telefoon werkt wel gewoon.", "Proton only allows pass-cli with a paid Proton Pass plan. Filling in on your phone still works."); x.contains("extra password", true) -> t("Je Proton heeft een extra wachtwoord. Typ dat zelf op ${s.name}, met: pass-cli login. JARVIS vraagt daar nooit om.", "Your Proton has an extra password. Type it yourself on ${s.name}, with: pass-cli login. JARVIS never asks for it."); else -> "" } }
    private fun ready(): ServerInfo = server() ?: throw SshError(t("Proton Pass is nog niet gekoppeld via een computer. Dat kan bij Meer, Alles, Wachtwoorden.", "Proton Pass is not linked through a computer yet. You can do that under More, Everything, Passwords."), "proton")
    private fun json(x: Output): JSONObject { if (x.code == 127) throw SshError(t("pass-cli staat niet op deze computer.", "pass-cli is not on this computer."), "proton"); if (x.code != 0) throw SshError(if (Regex("session|log ?in|authenticat", RegexOption.IGNORE_CASE).containsMatchIn(x.err + x.out)) t("Je sessie bij Proton is verlopen. Log opnieuw in bij Meer, Alles, Wachtwoorden.", "Your Proton session has expired. Sign in again under More, Everything, Passwords.") else "Proton Pass: " + x.err.trim().take(200), "proton"); return try { JSONObject(x.out.substring(x.out.indexOf('{').coerceAtLeast(0))) } catch (_: Exception) { throw SshError(t("Proton Pass gaf een onbekend antwoord.", "Proton Pass gave an unknown answer."), "proton") } }
    fun vaults(): List<Pair<String, String>> = json(cli(ready(), "vault list --output json")).optJSONArray("vaults")?.list().orEmpty().map { it.s("share_id") to it.s("name") }
    /** Titles only: this answer of Proton holds no passwords. */
    fun entries(): List<Entry> { val s = ready(); return vaults().flatMap { (id, name) -> json(cli(s, "item list --share-id ${CodeRun.q(id)} --filter-type login --filter-state active --output json")).optJSONArray("items")?.list().orEmpty().map { Entry(it.s("title"), name, it.s("modify_time").take(10)) } }.sortedBy { it.title.lowercase() } }
    fun find(q: String): List<Entry> { val w = Sites.domain(q).substringBefore('.').lowercase().ifEmpty { q.lowercase() }; return entries().filter { w in it.title.lowercase() || it.title.length > 3 && it.title.lowercase() in q.lowercase() } }
    /** The logins of the user for the website [page], asked for by the user. The choosing happens on the user's computer, so other passwords never leave it. */
    fun logins(page: String): List<PassLogin> { val s = ready(); val words = Browse.words(page); if (words.isEmpty() || Browse.own(page)) return emptyList(); val m = app.servers.machine(s)
        val py = "import sys,json\nW=[w.lower() for w in sys.argv[1:]]\ndef g(o,k):\n  if isinstance(o,dict):\n    v=o.get(k)\n    if isinstance(v,str) and v: return v\n    for x in o.values():\n      r=g(x,k)\n      if r: return r\n  elif isinstance(o,list):\n    for x in o:\n      r=g(x,k)\n      if r: return r\n  return ''\ndef u(o):\n  if isinstance(o,dict):\n    for k,v in o.items():\n      if k=='urls' and isinstance(v,list): return [x if isinstance(x,str) else (x.get('url') or '') for x in v if isinstance(x,(str,dict))]\n    for v in o.values():\n      r=u(v)\n      if r: return r\n  elif isinstance(o,list):\n    for v in o:\n      r=u(v)\n      if r: return r\n  return []\nd=sys.stdin.read()\nfor i in json.loads(d[d.index('{'):]).get('items',[]):\n  t=g(i,'title'); a=u(i)\n  if any(w in (t+' '+' '.join(a)).lower() for w in W): print('J'+json.dumps({'title':t,'user':g(i,'username') or g(i,'email'),'password':g(i,'password'),'urls':a}))\n"
        val out = vaults().flatMap { (id, _) -> val x = cli(s, "item list --share-id ${CodeRun.q(id)} --filter-type login --filter-state active --show-secrets --output json | python3 -c ${CodeRun.q(py)} ${words.joinToString(" ") { CodeRun.q(it) }}", null, 60_000); if (x.code == 127) throw SshError(t("Hiervoor is python3 nodig op ${s.name}.", "This needs python3 on ${s.name}.")); if (x.code != 0) throw SshError(t("Proton Pass gaf geen antwoord. Kijk bij Meer, Alles, Wachtwoorden.", "Proton Pass gave no answer. Look under More, Everything, Passwords.")); x.out.split('\n').filter { it.startsWith("J{") }.map { JSONObject(it.drop(1)) } }
        // Saved for another website: never offered here, also when the name is the same.
        return out.mapIndexedNotNull { i, o -> val urls = o.optJSONArray("urls")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty().filter { it.isNotBlank() }; val sure = urls.any { Browse.fits(it, page) }; if (o.s("password").isEmpty() || !sure && urls.isNotEmpty()) null else PassLogin("$i", o.s("title"), o.s("user"), o.s("password"), sure) }.sortedByDescending { it.sure } }
    /** Stores a new login after the user confirmed it, and looks whether it is really there. The password goes through the encrypted connection to the program's input, never on a command line. */
    fun save(title: String, user: String, password: String, url: String, vault: String): String { val s = ready(); val mail = user.contains('@'); val x = cli(s, "item create login --share-id ${CodeRun.q(vault)} --from-template -", JSONObject().put("title", title).put("username", if (mail) JSONObject.NULL else user).put("email", if (mail) user else JSONObject.NULL).put("password", password).put("urls", JSONArray(listOf(url))).toString())
        app.servers.access.note(s.name, "Proton Pass: nieuw item $title", false, "gebruiker", if (x.code == 0) 1 else 0); if (x.code != 0) throw SshError("Proton Pass: " + x.err.replace(password, "•••").trim().take(200).ifEmpty { "code ${x.code}" }, "proton"); if (entries().none { it.title == title }) throw SshError(t("Proton meldde geen fout, maar het item staat er niet. Bewaar het zelf in Proton Pass.", "Proton reported no error, but the item isn't there. Save it in Proton Pass yourself."), "proton"); return t("“$title” staat in Proton Pass.", "“$title” is in Proton Pass.") }
    class Doctor(val total: Int, val weak: List<String>, val same: List<List<String>>, val twice: List<String>)
    /** Weak and reused passwords. The comparing happens on the user's computer; only the titles come to the phone. */
    fun doctor(): Doctor { val s = ready(); val py = "import sys,json,hashlib\ndef pw(o):\n  if isinstance(o,dict):\n    for k,v in o.items():\n      if k=='password' and isinstance(v,str): return v\n    for v in o.values():\n      r=pw(v)\n      if r: return r\n  elif isinstance(o,list):\n    for v in o:\n      r=pw(v)\n      if r: return r\n  return ''\ndef ti(o):\n  return o.get('title') or (o.get('content') or {}).get('title') or '?'\nd=sys.stdin.read()\nfor i in json.loads(d[d.index('{'):]).get('items',[]):\n  p=pw(i)\n  if not p: continue\n  k=sum([any(c.islower() for c in p),any(c.isupper() for c in p),any(c.isdigit() for c in p),any(not c.isalnum() for c in p)])\n  w=len(p)<10 or (len(p)<14 and k<3) or len(set(p))<6\n  print(('W' if w else 'G')+'|'+hashlib.sha256((sys.argv[1]+p).encode()).hexdigest()[:16]+'|'+ti(i).replace('\\n',' '))\n"
        val salt = newId(); val rows = vaults().flatMap { (id, _) -> val x = cli(s, "item list --share-id ${CodeRun.q(id)} --filter-type login --filter-state active --show-secrets --output json | python3 -c ${CodeRun.q(py)} $salt", null, 90_000); if (x.code == 127) throw SshError(t("Hiervoor is python3 nodig op ${s.name}.", "This needs python3 on ${s.name}.")); if (x.code != 0) throw SshError("Proton Pass: " + x.err.trim().take(200)); x.out.split('\n').map { it.trim().split('|', limit = 3) }.filter { it.size == 3 } }
        return Doctor(rows.size, rows.filter { it[0] == "W" }.map { it[2] }, rows.groupBy { it[1] }.values.filter { it.size > 1 }.map { g -> g.map { it[2] } }, entries().groupBy { it.title.lowercase() }.values.filter { it.size > 1 }.map { it[0].title }) }
    private fun newId() = java.util.UUID.randomUUID().toString().replace("-", "")
}
