package nl.jarvis.app.logic

import kotlin.math.abs

/** Gives the built-in voices the sound of a calm computer butler: a little deeper, clearer, and as if it comes from the room. It is JARVIS' own sound, not a copy of an actor. */
object Butler {
    private const val DEEPER = 0.955f
    /** Talks this much faster first, because making a voice deeper also makes it slower. */
    const val SPEED = 1.06f
    fun shape(s: FloatArray, rate: Int): FloatArray {
        if (s.size < rate / 20) return s
        val n = ((s.size - 1) / DEEPER).toInt(); val tail = rate / 7; val a = FloatArray(n + tail)
        for (i in 0 until n) { val p = i * DEEPER; val k = p.toInt(); val f = p - k; a[i] = s[k] * (1 - f) + s[minOf(k + 1, s.size - 1)] * f }
        // Less rumble and a bit more clarity in the consonants.
        var low = 0f; var mid = 0f; val c = (6.2832f * 110 / rate); val h = (6.2832f * 2600 / rate).coerceAtMost(0.9f); for (i in a.indices) { val x = a[i]; low += c * (x - low); val y = x - low; mid += h * (y - mid); a[i] = y + 0.35f * (y - mid) }
        // A second, slightly later voice and a few soft reflections.
        val o = FloatArray(a.size); val at = intArrayOf(rate * 9 / 1000, rate * 17 / 1000, rate * 31 / 1000, rate * 47 / 1000, rate * 71 / 1000); val by = floatArrayOf(0.26f, 0.16f, 0.12f, 0.08f, 0.05f)
        for (i in a.indices) { var x = a[i]; for (k in at.indices) if (i >= at[k]) x += a[i - at[k]] * by[k]; o[i] = x }
        var before = 0f; for (x in s) before = maxOf(before, abs(x)); var peak = 1e-6f; for (x in o) peak = maxOf(peak, abs(x)); val g = minOf(maxOf(before, 0.5f), 0.95f) / peak; for (i in o.indices) o[i] *= g; return o
    }
}
