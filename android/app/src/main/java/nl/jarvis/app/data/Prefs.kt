package nl.jarvis.app.data

import android.content.Context
import nl.jarvis.app.logic.BatteryRules
import nl.jarvis.app.logic.Prefer
import nl.jarvis.app.logic.Source
import org.json.JSONArray
import org.json.JSONObject
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class Prefs(c: Context) {
    val sp = c.getSharedPreferences("jarvis", Context.MODE_PRIVATE)
    fun state(k: String): String = sp.getString("s:$k", "")!!
    fun state(k: String, v: String) = sp.edit().putString("s:$k", v).apply()
    private inner class P<T : Any>(val d: T) : ReadWriteProperty<Any?, T> {
        @Suppress("UNCHECKED_CAST") override fun getValue(thisRef: Any?, property: KProperty<*>): T = when (d) { is Boolean -> sp.getBoolean(property.name, d); is Int -> sp.getInt(property.name, d); is Long -> sp.getLong(property.name, d); is Float -> sp.getFloat(property.name, d); else -> sp.getString(property.name, d as String)!! } as T
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) = sp.edit().run { when (value) { is Boolean -> putBoolean(property.name, value); is Int -> putInt(property.name, value); is Long -> putLong(property.name, value); is Float -> putFloat(property.name, value); else -> putString(property.name, value as String) }; apply() }
    }
    var lang by P(if (java.util.Locale.getDefault().language == "nl") "nl" else "en"); /** The user chose the language; before that JARVIS follows the language it hears. */ var langSet by P(false); var welcomed by P(false); var userName by P("")
    // computer
    var pcUrls by P(""); var pcUrl by P(""); var pcFp by P(""); var pcName by P(""); var deviceId by P(""); var allowControl by P(true)
    // where answers come from: auto, pc, online, phone
    var route by P("auto")
    // from before there could be more than one online AI; read once by [sources]
    private var provUrl by P(""); private var provModel by P(""); private var provName by P(""); private var provs by P("")
    /** Without wifi the AI on the phone answers first; with this on, online AI is also first over mobile data. */
    var mobileAi by P(false)
    /** The online AIs, in the order in which JARVIS tries them. */
    var sources: List<Source>
        get() = if (provs.isEmpty()) (if (provUrl.isEmpty()) emptyList() else listOf(Source(Source.FIRST, provName.ifEmpty { "Online" }, provUrl, provModel))) else JSONArray(provs).let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { Source(it.getString("id"), it.getString("name"), it.getString("url"), it.optString("model"), it.optBoolean("on", true)) } }
        set(v) { provs = JSONArray(v.map { JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("model", it.model).put("on", it.on) }).toString() }
    // voice
    var speak by P(true); var speed by P(1.0f); var pitch by P(1.0f); var volume by P(1.0f); var voice by P(""); /* address of Home Assistant; the key is in the vault */ var haUrl by P(""); var handsfree by P(true); var offlineSpeech by P(false); var sttLang by P("auto"); /* who listens: auto, phone or own */ var ears by P("auto"); /* until when the phone's own recognition is skipped, because it does not work here */ var earsSkip by P(0L); /* fetch the better recognition by itself over wifi */ /* "Jarvis" is enough, without "hey" */ var wakeShort by P(true); /* asked once per reason: 2 since listening on works outside the app */ var wakeOffered by P(0); /* asked Android to let JARVIS work on */ var stayAsked by P(false); var earsAuto by P(true); var earsAsked by P(0L); /* bigger, more open text, short sentences and typed answers read aloud */ var easy by P(true); var wake by P(false); var wakeConsent by P(false); var wakeSense by P(0.65f)
    // notifications: "direct" keeps a connection open, "zuinig" looks every 15 minutes, "uit"
    /* when to listen for the name: auto, screen or always */ var wakeWhen by P("auto"); var notify by P("zuinig"); var lastNote by P(0L)
    /** What JARVIS may control, chosen at the first start. */
    var grants by P("{}")
    /** The small JARVIS over other apps; its place is kept as a part of the screen, so it survives turning the phone. */
    var bubble by P(false); var bubbleX by P(0.8f); var bubbleY by P(0.35f)
    var lock by P(false); var lockMinutes by P(1); /** Off: only the everyday things are on screen. */ var showAll by P(false); /** Short answers, the simplest way. */ var short by P(true)
    // on-device model
    var battFull by P(60); var battBalanced by P(30); var battSaver by P(15); var battCharging by P(true); var battIgnore by P(false); var localOn by P(true); /* what the model computes on: auto, cpu or gpu */ var engine by P("auto"); private var engines by P("{}")
    var syncAt by P(0L); var autoLearn by P(true); /** Makes a skill by itself when JARVIS can't do something. */ var autoSkill by P(true)
    private var bots by P("{}"); private var benches by P("{}")

    var rules: BatteryRules get() = BatteryRules(battFull, battBalanced, battSaver, battCharging, battIgnore); set(v) { val n = v.normalized(); battFull = n.full; battBalanced = n.balanced; battSaver = n.saver; battCharging = n.chargingFull; battIgnore = n.ignore }
    fun bot(id: String): Pair<Prefer, String> { val o = JSONObject(bots).optJSONObject(id); return Prefer.of(o?.optString("prefer")) to (o?.optString("model") ?: "") }
    fun setBot(id: String, p: Prefer, model: String) { bots = JSONObject(bots).put(id, JSONObject().put("prefer", p.key).put("model", model)).toString() }
    val bench: Map<String, Double> get() { val o = JSONObject(benches); return o.keys().asSequence().associateWith { o.getDouble(it) } }
    fun setBench(id: String, tps: Double) { benches = JSONObject(benches).put(id, tps).toString() }
    /** What turned out best for a model: gpu, cpu, or broken when the graphics chip cannot run it. */
    fun engineOf(id: String): String = JSONObject(engines).optString(id)
    fun setEngine(id: String, v: String) { engines = JSONObject(engines).put(id, v).toString() }
    val paired get() = pcUrl.isNotEmpty()
}
