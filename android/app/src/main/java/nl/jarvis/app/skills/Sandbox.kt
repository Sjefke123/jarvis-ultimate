package nl.jarvis.app.skills

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.QuickJSContext
import nl.jarvis.app.App
import nl.jarvis.app.net.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

private const val RUN = 1; private const val TEST = 2; private const val TOOL = 3; private const val KILL = 9

/**
 * Runs skill code in a separate Android process without any permission: no files of the app, no internet, no other apps.
 * The only way out is the broker in the app, which checks every request.
 */
class SandboxService : Service() {
    override fun onBind(i: Intent): IBinder = object : Binder() {
        override fun onTransact(code: Int, d: Parcel, r: Parcel?, flags: Int): Boolean {
            if (code == KILL) { Process.killProcess(Process.myPid()); return true }
            if (code !in setOf(RUN, TEST, TOOL)) return super.onTransact(code, d, r, flags)
            val q = JSONObject(d.readString()!!); val broker = d.readStrongBinder(); var out = ""
            // A thread of its own: the engine belongs to one thread and needs a larger stack than a binder thread has.
            val t = Thread(null, { out = try { when (code) { RUN -> run(q) { n, a -> ask(broker, n, a) }; TEST -> test(q); else -> tool(q) } } catch (e: Throwable) { fail(e.message ?: e.javaClass.simpleName) } }, "skill", 8L shl 20); t.start(); t.join()
            r!!.writeString(out); return true
        }
    }
    private fun ask(b: IBinder, n: String, a: String): String { val d = Parcel.obtain(); val r = Parcel.obtain(); try { d.writeString(n); d.writeString(a); b.transact(1, d, r, 0); return r.readString() ?: "{\"error\":\"Geen antwoord\"}" } finally { d.recycle(); r.recycle() } }
    private fun fail(m: String) = obj("ok" to false, "error" to when { m.contains("out of memory", true) -> "De skill gebruikte te veel geheugen (max 64 MB)."; m.contains("stack overflow", true) -> "De skill roept zichzelf eindeloos aan."; else -> m.removePrefix("Error: ").substringBefore("\n    at ").trim().take(600) }).toString()

    private fun engine(): QuickJSContext { com.whl.quickjs.android.QuickJSLoader.init(); return QuickJSContext.create().apply { setMaxStackSize(1 shl 20); setMemoryLimit(64 shl 20) } }
    private fun <T> engine(f: (QuickJSContext) -> T): T { val c = engine(); try { return f(c) } finally { try { c.destroy() } catch (_: Throwable) {} } }

    /** Every broker call answers at once, so the whole action is finished when evaluate returns. */
    private fun run(q: JSONObject, call: (String, String) -> String): String = engine { c ->
        var res: String? = null
        c.globalObject.setProperty("__call", JSCallFunction { a -> call(a[0] as String, a[1] as String) }); c.globalObject.setProperty("__ctx", q.getJSONObject("ctx").toString())
        // The computer answers with a promise; here the answer is already there.
        c.evaluate("{ const f = globalThis.__call; globalThis.__call = async (n, a) => f(n, a); }", "start.js"); c.evaluate(q.getString("prelude"), "prelude.js"); c.evaluate(q.getString("code"), "main.js")
        c.globalObject.setProperty("__done", JSCallFunction { a -> if (res == null) res = if (a[0] == true) obj("ok" to true, "json" to (a[1] as? String ?: "null")).toString() else fail(a[1]?.toString() ?: "Onbekende fout"); null })
        c.evaluate("(() => { const done = globalThis.__done; delete globalThis.__done; const f = actions[${JSONObject.quote(q.getString("action"))}]; (async () => { if (typeof f !== 'function') throw new Error('Deze actie bestaat niet in de skill.'); const r = await f(${q.optJSONObject("args") ?: JSONObject()}, jarvis); const t = JSON.stringify(r === undefined ? null : r); return t === undefined ? 'null' : t; })().then((v) => done(true, v), (e) => done(false, String((e && e.message) || e))); return 0; })()", "start.js")
        val o = res ?: fail("De skill kwam niet klaar: hij wacht op iets dat nooit komt."); if (o.length > 400_000) fail("Het resultaat van de skill is te groot.") else o
    }
    private fun value(c: QuickJSContext, js: String): String { var r = ""; c.globalObject.setProperty("__out", JSCallFunction { a -> r = a[0]?.toString() ?: ""; null }); c.evaluate("(async () => $js)().then((v) => __out(JSON.stringify({ value: v === undefined ? null : v })), (e) => __out(JSON.stringify({ error: String((e && e.message) || e) }))); 0", "check.js"); return r }
    private fun tool(q: JSONObject): String = engine { c -> c.evaluate(q.getString("engine"), "engine.js"); value(c, q.getString("js")) }
    /** Runs the tests of a skill against pretend services, next to a second engine that holds the checks. */
    private fun test(q: JSONObject): String = engine { c ->
        c.evaluate(q.getString("engine"), "engine.js"); val b = q.getJSONObject("bundle"); val tests = b.optJSONArray("tests") ?: JSONArray(); val out = JSONArray(); var good = 0; c.evaluate("globalThis.B = $b; 0", "bundle.js")
        for (i in 0 until minOf(tests.length(), 40)) {
            val t = tests.getJSONObject(i); val ctx = JSONObject(q.getJSONObject("ctx").toString()); t.optJSONObject("settings")?.let { s -> for (k in s.keys()) ctx.getJSONObject("settings").put(k, s.get(k)) }
            c.evaluate("globalThis.M = T.mock(B.manifest, B.tests[$i].mocks || {}); 0", "mock.js"); val args = JSONObject(value(c, "T.args(B, B.tests[$i].action, B.tests[$i].args || {}).args")).optJSONObject("value") ?: JSONObject()
            val r = JSONObject(run(obj("prelude" to q.getString("prelude"), "code" to b.getString("code"), "action" to t.s("action"), "args" to args, "ctx" to ctx)) { n, a -> if (n == "log") "{\"value\":true}" else value(c, "M(${JSONObject.quote(n)}, $a)") })
            val res = obj("ok" to r.optBoolean("ok"), "error" to r.s("error"), "value" to JSONObject.NULL).toString().dropLast(1).substringBefore(",\"value\"") + ",\"value\":" + r.s("json").ifEmpty { "null" } + "}"
            val bad = JSONObject(value(c, "T.judge(B.tests[$i], $res)")).let { it.s("error").ifEmpty { it.s("value") } }; if (bad.isEmpty()) good++; out.put(obj("name" to t.s("name"), "ok" to bad.isEmpty(), "error" to bad))
        }
        obj("ok" to (tests.length() > 0 && good == out.length()), "passed" to good, "total" to out.length(), "results" to out).toString()
    }
}

/** The app side: starts the separate process, answers its questions and ends it when a skill takes too long. */
class Sandbox(private val app: App) {
    private var link: IBinder? = null; private var conn: ServiceConnection? = null; @Volatile private var users = 0
    val engine by lazy { app.assets.open("skills/engine.js").bufferedReader().readText() }; val prelude by lazy { app.assets.open("skills/prelude.js").bufferedReader().readText() }
    @Synchronized private fun service(): IBinder {
        app.main.removeCallbacks(idle); link?.takeIf { it.isBinderAlive }?.let { return it }; drop(); val l = CountDownLatch(1)
        val c = object : ServiceConnection { override fun onServiceConnected(n: ComponentName, b: IBinder) { link = b; l.countDown() }; override fun onServiceDisconnected(n: ComponentName) { link = null } }
        if (!bind(Intent(app, SandboxService::class.java), c)) throw ApiError(0, "De zandbak voor skills start niet."); conn = c
        if (!l.await(20, TimeUnit.SECONDS)) { drop(); throw ApiError(0, "De zandbak voor skills start niet op tijd.") }; return link!!
    }
    /** A member function always wins from an extension with the same name, so this has its own name. */
    private fun bind(i: Intent, c: ServiceConnection) = if (android.os.Build.VERSION.SDK_INT >= 29) app.bindService(i, Context.BIND_AUTO_CREATE, { it.run() }, c) else app.bindService(i, c, Context.BIND_AUTO_CREATE)
    @Synchronized private fun drop() { conn?.let { try { app.unbindService(it) } catch (_: Exception) {} }; conn = null; link = null }
    private val idle = Runnable { if (users == 0) drop() }

    /** @param busy most time the skill itself may use; waiting for the internet or the AI does not count */
    private fun send(code: Int, q: JSONObject, busy: Long, broker: (String, JSONArray) -> Any?): String {
        val s = service(); val away = AtomicLong(); val since = AtomicLong(); val over = java.util.concurrent.atomic.AtomicBoolean(); synchronized(this) { users++ }
        val back = object : Binder() { override fun onTransact(c: Int, d: Parcel, r: Parcel?, f: Int): Boolean { if (c != 1) return super.onTransact(c, d, r, f); val n = d.readString()!!; val a = d.readString()!!; val t = System.currentTimeMillis(); since.set(t)
            val o = try { JSONObject().put("value", broker(n, JSONArray(a)) ?: JSONObject.NULL) } catch (e: Exception) { obj("error" to (e.message ?: "Mislukt")) } finally { since.set(0); away.addAndGet(System.currentTimeMillis() - t) }; r!!.writeString(o.toString().let { if (it.length > 450_000) "{\"error\":\"Het antwoord is te groot voor een skill.\"}" else it }); return true } }
        val start = System.currentTimeMillis(); val guard = object : Runnable { override fun run() { val now = System.currentTimeMillis(); val w = since.get().let { if (it > 0) now - it else 0 }; if (now - start - away.get() - w > busy || now - start > 300_000) { over.set(true); val d = Parcel.obtain(); try { s.transact(KILL, d, null, IBinder.FLAG_ONEWAY) } catch (_: Exception) {} finally { d.recycle() } } else app.main.postDelayed(this, 300) } }
        app.main.postDelayed(guard, 500); val d = Parcel.obtain(); val r = Parcel.obtain()
        try { d.writeString(q.toString()); d.writeStrongBinder(back); if (!s.transact(code, d, r, 0)) throw ApiError(0, "De zandbak antwoordt niet."); return r.readString()!! } catch (e: android.os.RemoteException) { synchronized(this) { link = null }; throw ApiError(0, if (over.get()) "De skill duurde te lang en is gestopt." else "De skill is gestopt, waarschijnlijk door te veel geheugen.") }
        finally { app.main.removeCallbacks(guard); d.recycle(); r.recycle(); synchronized(this) { users-- }; app.main.postDelayed(idle, 30_000) }
    }
    /** @return the parsed result; throws with the message of the skill when it fails */
    fun run(code: String, action: String, args: JSONObject, ctx: JSONObject, broker: (String, JSONArray) -> Any?): Any? { val r = JSONObject(send(RUN, obj("prelude" to prelude, "code" to code, "action" to action, "args" to args, "ctx" to ctx), 10_000, broker)); if (!r.optBoolean("ok")) throw ApiError(0, r.s("error").ifEmpty { "De skill mislukte." }, "skill"); return JSONObject("{\"v\":${r.getString("json")}}").get("v").takeIf { it != JSONObject.NULL } }
    fun test(bundle: JSONObject, ctx: JSONObject): JSONObject = JSONObject(send(TEST, obj("engine" to engine, "prelude" to prelude, "bundle" to bundle, "ctx" to ctx), 60_000) { _, _ -> null })
    /** Runs one of the checks in engine.js. */
    fun check(js: String): Any? { val r = JSONObject(send(TOOL, obj("engine" to engine, "js" to js), 15_000) { _, _ -> null }); if (r.has("error")) throw ApiError(0, r.s("error")); return r.opt("value").takeIf { it != JSONObject.NULL } }
}
