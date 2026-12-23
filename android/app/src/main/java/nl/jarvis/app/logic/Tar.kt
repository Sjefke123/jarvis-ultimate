package nl.jarvis.app.logic

import java.io.InputStream

/** Reads a tar archive from front to back. */
object Tar {
    private fun full(s: InputStream, b: ByteArray): Boolean { var n = 0; while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) return false; n += r }; return true }
    /** [take] gets the name without folders and the size, and returns where to write it, or null to skip. */
    fun each(s: InputStream, take: (String, Long) -> java.io.OutputStream?) {
        val h = ByteArray(512); val b = ByteArray(1 shl 17)
        while (full(s, h)) {
            if (h[0].toInt() == 0) return; val name = String(h, 0, 100, Charsets.UTF_8).substringBefore('\u0000'); val size = String(h, 124, 12, Charsets.US_ASCII).trim('\u0000', ' ').ifEmpty { "0" }.toLong(8); val plain = h[156].toInt() == 0 || h[156].toInt().toChar() == '0'
            val o = if (plain) take(name.substringAfterLast('/'), size) else null; var left = size
            try { while (left > 0) { val n = s.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) throw java.io.EOFException("Het archief is niet compleet."); o?.write(b, 0, n); left -= n } } finally { o?.close() }
            var pad = ((512 - size % 512) % 512).toInt(); while (pad > 0) { val n = s.read(b, 0, pad); if (n < 0) return; pad -= n }
        }
    }
}
