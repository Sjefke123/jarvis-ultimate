package nl.jarvis.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

fun newId(p: String): String { val a = "abcdefghijkmnpqrstuvwxyz23456789"; val r = SecureRandom(); return p + "_" + (1..16).map { a[r.nextInt(a.length)] }.joinToString("") }

/** Local copy of conversations and memory, so the phone keeps working without the computer. */
class Store(c: Context) : SQLiteOpenHelper(c, "jarvis.db", null, 1) {
    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE chats(id TEXT PRIMARY KEY,title TEXT NOT NULL,created_at INTEGER NOT NULL,updated_at INTEGER NOT NULL,dirty INTEGER NOT NULL DEFAULT 1,removed INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE messages(id TEXT PRIMARY KEY,chat TEXT NOT NULL,role TEXT NOT NULL,content TEXT NOT NULL,meta TEXT NOT NULL DEFAULT '{}',created_at INTEGER NOT NULL,dirty INTEGER NOT NULL DEFAULT 1)")
        db.execSQL("CREATE INDEX messages_chat ON messages(chat,created_at)")
        db.execSQL("CREATE TABLE memories(id TEXT PRIMARY KEY,kind TEXT NOT NULL,text TEXT NOT NULL,tags TEXT NOT NULL DEFAULT '[]',updated_at INTEGER NOT NULL,dirty INTEGER NOT NULL DEFAULT 1,deleted INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE cache(name TEXT PRIMARY KEY,value TEXT NOT NULL,ts INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {}
    fun rows(sql: String, vararg a: Any?): List<JSONObject> = readableDatabase.rawQuery(sql, a.map { it?.toString() }.toTypedArray()).use { q ->
        val out = ArrayList<JSONObject>(q.count); while (q.moveToNext()) { val o = JSONObject(); for (i in 0 until q.columnCount) o.put(q.getColumnName(i), when (q.getType(i)) { Cursor.FIELD_TYPE_NULL -> JSONObject.NULL; Cursor.FIELD_TYPE_INTEGER -> q.getLong(i); Cursor.FIELD_TYPE_FLOAT -> q.getDouble(i); else -> q.getString(i) }); out += o }; out
    }
    private fun put(t: String, vararg kv: Pair<String, Any?>) { val v = ContentValues(); for ((k, x) in kv) when (x) { null -> v.putNull(k); is Long -> v.put(k, x); is Int -> v.put(k, x); else -> v.put(k, x.toString()) }; writableDatabase.insertWithOnConflict(t, null, v, SQLiteDatabase.CONFLICT_REPLACE) }

    fun chats(q: String = ""): List<JSONObject> = rows("SELECT c.*,(SELECT content FROM messages m WHERE m.chat=c.id ORDER BY created_at DESC LIMIT 1) preview FROM chats c WHERE removed=0 AND (?1='' OR title LIKE '%'||?1||'%' OR EXISTS(SELECT 1 FROM messages m WHERE m.chat=c.id AND content LIKE '%'||?1||'%')) ORDER BY updated_at DESC LIMIT 200", q)
    fun chat(id: String): JSONObject? = rows("SELECT * FROM chats WHERE id=?", id).firstOrNull()
    fun messages(id: String): List<JSONObject> = rows("SELECT * FROM (SELECT rowid r,* FROM messages WHERE chat=? ORDER BY created_at DESC,rowid DESC LIMIT 200) ORDER BY created_at,r", id).onEach { it.put("meta", try { JSONObject(it.getString("meta")) } catch (e: Exception) { JSONObject() }) }
    fun addMessage(chat: String, role: String, content: String, meta: JSONObject = JSONObject(), id: String = newId("msg"), at: Long = System.currentTimeMillis(), dirty: Boolean = true): String {
        val c = chat(chat); put("chats", "id" to chat, "title" to (c?.getString("title") ?: title(content)), "created_at" to (c?.getLong("created_at") ?: at), "updated_at" to maxOf(at, c?.getLong("updated_at") ?: 0), "dirty" to if (dirty) 1 else (c?.getInt("dirty") ?: 0), "removed" to 0)
        put("messages", "id" to id, "chat" to chat, "role" to role, "content" to content, "meta" to meta, "created_at" to at, "dirty" to if (dirty) 1 else 0); return id
    }
    fun removeChat(id: String) { writableDatabase.delete("messages", "chat=?", arrayOf(id)); writableDatabase.delete("chats", "id=?", arrayOf(id)) }
    private fun title(t: String) = t.replace(Regex("\\s+"), " ").trim().take(60).replaceFirstChar { it.uppercase() }.ifEmpty { "Gesprek" }

    fun memories(q: String = ""): List<JSONObject> = rows("SELECT * FROM memories WHERE deleted=0 AND (?1='' OR text LIKE '%'||?1||'%') ORDER BY updated_at DESC LIMIT 500", q)
    fun saveMemory(text: String, kind: String = "long", id: String = newId("mem"), at: Long = System.currentTimeMillis(), dirty: Boolean = true, tags: JSONArray = JSONArray()): String { put("memories", "id" to id, "kind" to kind, "text" to text, "tags" to tags, "updated_at" to at, "dirty" to if (dirty) 1 else 0, "deleted" to 0); return id }
    fun removeMemory(id: String) { writableDatabase.execSQL("UPDATE memories SET deleted=1,dirty=1,updated_at=? WHERE id=?", arrayOf<Any>(System.currentTimeMillis(), id)) }
    /** Best matching memories by shared words; good enough for a few hundred notes. */
    fun recall(q: String, n: Int = 5): List<String> { val w = words(q); if (w.isEmpty()) return emptyList(); return memories().map { it.getString("text") to words(it.getString("text")).let { x -> x.count { a -> w.any { b -> a == b || (a.length > 4 && b.length > 4 && (a.startsWith(b.take(5)))) } } } }.filter { it.second > 0 }.sortedByDescending { it.second }.take(n).map { it.first } }
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\d]+")).filter { it.length > 2 && it !in STOP }.toSet()

    fun cache(name: String): String? = rows("SELECT value FROM cache WHERE name=?", name).firstOrNull()?.getString("value")
    fun cache(name: String, value: String) = put("cache", "name" to name, "value" to value, "ts" to System.currentTimeMillis())
    fun wipeRemote() { writableDatabase.delete("cache", null, null) }
    fun clean(table: String, ids: List<String>) { for (i in ids) writableDatabase.execSQL("UPDATE $table SET dirty=0 WHERE id=?", arrayOf(i)) }
    companion object { private val STOP = setOf("een", "het", "van", "dat", "die", "mijn", "wat", "hoe", "waar", "met", "voor", "the", "and", "you", "what", "how", "mij", "ben", "zijn", "heb", "kun", "kan") }
}
