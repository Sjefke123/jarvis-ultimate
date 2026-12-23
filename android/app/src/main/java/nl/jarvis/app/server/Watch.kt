package nl.jarvis.app.server

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import nl.jarvis.app.App

class Point(val at: Long, val cpu: Double, val ram: Double, val disk: Double, val temp: Double?, val rx: Long, val tx: Long, /** False when the server did not answer. */ val up: Boolean)

/** Measurements per server for the graphs, thirty days at most, only on this phone. */
class Watch(private val app: App) {
    private val db by lazy { object : SQLiteOpenHelper(app, "bewaking.db", null, 1) { override fun onCreate(d: SQLiteDatabase) { d.execSQL("CREATE TABLE punt(server TEXT NOT NULL,at INTEGER NOT NULL,cpu REAL,ram REAL,disk REAL,temp REAL,rx INTEGER,tx INTEGER,up INTEGER NOT NULL)"); d.execSQL("CREATE INDEX punt_at ON punt(server,at)") }; override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) {} }.writableDatabase }
    private val last = HashMap<String, Long>()
    /** At most one point per minute, so looking at a server does not fill the database. */
    @Synchronized fun keep(id: String, s: Seen) { if (s.at - (last[id] ?: 0) < 55_000) return; last[id] = s.at; val x = s.status
        db.insert("punt", null, ContentValues().apply { put("server", id); put("at", s.at); put("up", if (x == null) 0 else 1); if (x != null) { put("cpu", x.cpu); put("ram", x.ram); put("disk", x.disk); x.temp?.let { put("temp", it) }; put("rx", x.rx); put("tx", x.tx) } }); db.delete("punt", "at<?", arrayOf("${s.at - 30 * 86_400_000L}")) }
    fun points(id: String, hours: Int): List<Point> = db.rawQuery("SELECT at,cpu,ram,disk,temp,rx,tx,up FROM punt WHERE server=? AND at>? ORDER BY at", arrayOf(id, "${System.currentTimeMillis() - hours * 3_600_000L}")).use { q -> val l = ArrayList<Point>(); while (q.moveToNext()) l += Point(q.getLong(0), q.getDouble(1), q.getDouble(2), q.getDouble(3), if (q.isNull(4)) null else q.getDouble(4), q.getLong(5), q.getLong(6), q.getInt(7) == 1); l }
    /** Averages and peaks in words, for a report and for the AI. */
    fun report(s: ServerInfo, hours: Int): String { fun t(a: String, b: String) = if (app.nl) a else b
        val all = points(s.id, hours); val l = all.filter { it.up }; if (l.isEmpty()) return t("${s.name}: nog geen metingen in deze tijd.", "${s.name}: no measurements in this period yet."); val clock = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale(if (app.nl) "nl" else "en"))
        fun line(n: String, f: (Point) -> Double) = "$n: ${t("gemiddeld", "average")} ${l.map(f).average().toInt()}%, ${t("hoogste", "highest")} ${l.maxOf(f).toInt()}% (${clock.format(java.util.Date(l.maxBy(f).at))})"
        val first = l.first(); val end = l.last(); val grow = end.disk - first.disk; val days = (end.at - first.at) / 86_400_000.0
        val full = if (days >= 1 && grow > 0.5) ((100 - end.disk) / (grow / days)).toInt() else null
        return listOfNotNull("${s.name}, ${t("laatste $hours uur, ${l.size} metingen", "last $hours hours, ${l.size} measurements")}", line(t("Processor", "Processor")) { it.cpu }, line(t("Geheugen", "Memory")) { it.ram }, line(t("Schijf", "Disk")) { it.disk }, l.mapNotNull { it.temp }.maxOrNull()?.let { t("Warmst: ${it.toInt()} °C", "Hottest: ${it.toInt()} °C") }, all.count { !it.up }.takeIf { it > 0 }?.let { t("Niet bereikbaar bij $it van de ${all.size} controles", "Not reachable in $it of ${all.size} checks") }, full?.takeIf { it < 60 }?.let { t("Let op: als het zo doorgaat is de schijf over ongeveer $it dagen vol", "Note: at this rate the disk is full in about $it days") }).joinToString("\n") }
}
