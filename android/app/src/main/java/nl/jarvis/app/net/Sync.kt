package nl.jarvis.app.net

import nl.jarvis.app.App
import org.json.JSONArray
import org.json.JSONObject

/** Two-way exchange with the computer; the newest change wins and nothing disappears without an explicit delete. */
class Sync(private val app: App) {
    @Volatile var error = ""; private set
    @Synchronized fun run(): Boolean {
        val s = app.store; if (!app.prefs.paired) return false
        try {
            val mem = s.rows("SELECT * FROM memories WHERE dirty=1 LIMIT 500"); val chats = s.rows("SELECT * FROM chats WHERE dirty=1 LIMIT 50"); val sent = ArrayList<String>()
            val body = obj("since" to app.prefs.syncAt,
                "memories" to JSONArray(mem.map { obj("id" to it.s("id"), "kind" to it.s("kind"), "text" to it.s("text"), "tags" to JSONArray(it.s("tags")), "updated_at" to it.getLong("updated_at")).apply { if (it.getInt("deleted") == 1) put("deleted", true) } }),
                "chats" to JSONArray(chats.map { c -> val ms = s.rows("SELECT * FROM messages WHERE chat=? AND dirty=1 ORDER BY created_at", c.s("id")); sent += ms.map { it.s("id") }; obj("id" to c.s("id"), "title" to c.s("title"), "created_at" to c.getLong("created_at"), "messages" to JSONArray(ms.map { m -> obj("id" to m.s("id"), "role" to m.s("role"), "content" to m.s("content"), "created_at" to m.getLong("created_at"), "meta" to JSONObject(m.s("meta"))) })) }))
            val r = app.pc.post("/api/sync", body, 120) as JSONObject
            // Only clear what has not changed again in the meantime.
            for (m in mem) if (s.rows("SELECT updated_at FROM memories WHERE id=?", m.s("id")).firstOrNull()?.getLong("updated_at") == m.getLong("updated_at")) s.clean("memories", listOf(m.s("id"))); s.clean("messages", sent); s.clean("chats", chats.map { it.s("id") }); s.writableDatabase.delete("memories", "deleted=1 AND dirty=0", null)
            for (m in r.optJSONArray("memories")?.list().orEmpty()) { val old = s.rows("SELECT updated_at,dirty FROM memories WHERE id=?", m.s("id")).firstOrNull(); if (old != null && old.getInt("dirty") == 1 && old.getLong("updated_at") > m.optLong("updated_at")) continue; if (m.optBoolean("deleted")) s.writableDatabase.delete("memories", "id=?", arrayOf(m.s("id"))) else s.saveMemory(m.s("text"), m.s("kind").ifEmpty { "long" }, m.s("id"), m.optLong("updated_at"), false, m.optJSONArray("tags") ?: JSONArray()) }
            for (c in r.optJSONArray("chats")?.list().orEmpty()) { for (m in c.optJSONArray("messages")?.list().orEmpty()) if (m.s("role") in setOf("user", "assistant")) s.addMessage(c.s("id"), m.s("role"), m.s("content"), m.optJSONObject("meta") ?: JSONObject(), m.s("id"), m.optLong("created_at"), false); if (c.s("title").isNotEmpty()) s.writableDatabase.execSQL("UPDATE chats SET title=? WHERE id=?", arrayOf(c.s("title"), c.s("id"))) }
            r.optJSONObject("settings")?.optJSONObject("general")?.s("userName")?.takeIf { it.isNotEmpty() }?.let { app.prefs.userName = it }
            r.optJSONArray("skills")?.let { s.cache("skills", it.toString()) }
            app.prefs.syncAt = r.optLong("now", System.currentTimeMillis()); error = ""; app.changed("sync"); return true
        } catch (e: Exception) { error = e.message ?: "Synchroniseren mislukt"; return false }
    }
}
