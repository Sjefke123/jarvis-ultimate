package nl.jarvis.app.logic

/** Incremental parser for server-sent events, tolerant of chunks that split anywhere and of CRLF. */
class SseParser(private val on: (event: String, data: String) -> Unit) {
    private val line = StringBuilder(); private var event = ""; private val data = StringBuilder(); private var cr = false
    fun feed(chunk: CharSequence) {
        for (c in chunk) {
            if (c == '\n' && cr) { cr = false; continue }
            cr = c == '\r'
            if (c == '\n' || c == '\r') { take(line.toString()); line.setLength(0) } else line.append(c)
        }
    }
    fun end() { if (line.isNotEmpty()) { take(line.toString()); line.setLength(0) }; flush() }
    private fun take(l: String) {
        if (l.isEmpty()) return flush()
        if (l[0] == ':') return
        val i = l.indexOf(':'); val k = if (i < 0) l else l.substring(0, i); val v = if (i < 0) "" else l.substring(i + 1).removePrefix(" ")
        when (k) { "event" -> event = v; "data" -> { if (data.isNotEmpty()) data.append('\n'); data.append(v) } }
    }
    private fun flush() { if (data.isNotEmpty()) on(event.ifEmpty { "message" }, data.toString()); event = ""; data.setLength(0) }
}
