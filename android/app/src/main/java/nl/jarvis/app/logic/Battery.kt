package nl.jarvis.app.logic

/** What the phone may spend on on-device AI. Ordered from most to least powerful. */
enum class Power(val nl: String, val en: String) { FULL("Volle kracht", "Full power"), BALANCED("Gebalanceerd", "Balanced"), SAVER("Zuinig", "Saver"), OFF("Lokale AI uit", "Local AI off") }

/** User-adjustable thresholds in percent. */
data class BatteryRules(val full: Int = 60, val balanced: Int = 30, val saver: Int = 15, val chargingFull: Boolean = true, val ignore: Boolean = false) {
    /** Keeps the three thresholds in a sensible order whatever the sliders say. */
    fun normalized(): BatteryRules { val s = saver.coerceIn(0, 100); val b = balanced.coerceIn(s, 100); return copy(saver = s, balanced = b, full = full.coerceIn(b, 100)) }
}

/** @param thermal value of PowerManager.getCurrentThermalStatus: 0 none, 2 moderate, 3 severe, 4+ critical */
data class BatteryState(val level: Int, val charging: Boolean, val powerSave: Boolean = false, val thermal: Int = 0)

/** Concrete limits for the local engine. */
data class Limits(val threads: Int, val ctx: Int, val maxTokens: Int, val maxModelMb: Int, val idleSeconds: Int)

object BatteryPolicy {
    fun decide(s: BatteryState, r0: BatteryRules): Power {
        val r = r0.normalized()
        if (s.thermal >= 4) return Power.OFF
        val hot = s.thermal == 3
        if (r.ignore) return if (hot) Power.SAVER else Power.FULL
        val base = when {
            s.charging && r.chargingFull -> Power.FULL
            s.level < r.saver -> Power.OFF
            // Battery saver asks for less, not for nothing: with a full battery the phone can still answer by itself.
            s.powerSave -> if (s.level >= r.full) Power.BALANCED else Power.SAVER
            s.level >= r.full -> Power.FULL
            s.level >= r.balanced -> Power.BALANCED
            else -> Power.SAVER
        }
        val cap = if (hot) Power.SAVER else if (s.thermal == 2) Power.BALANCED else Power.FULL
        return if (base.ordinal > cap.ordinal) base else cap
    }

    /** Leaves room for Android itself: never more than ~55% of memory for a model. */
    fun limits(p: Power, cores: Int, ramMb: Int): Limits {
        val big = (cores / 2).coerceIn(2, 6)
        val room = (ramMb * 0.55).toInt()
        return when (p) {
            Power.FULL -> Limits(big, if (ramMb >= 7000) 8192 else 4096, 1200, room, 1800)
            Power.BALANCED -> Limits((big - 1).coerceAtLeast(2), 4096, 700, minOf(room, 3200), 240)
            Power.SAVER -> Limits(2, 2048, 350, minOf(room, 1400), 60)
            Power.OFF -> Limits(0, 0, 0, 0, 0)
        }
    }

    fun why(s: BatteryState, r: BatteryRules, nl: Boolean): String {
        val p = decide(s, r)
        val cause = when {
            s.thermal >= 3 -> if (nl) "telefoon is warm" else "phone is hot"
            s.charging && r.chargingFull -> if (nl) "aan de lader" else "charging"
            s.powerSave && !r.ignore -> if (nl) "batterijbesparing staat aan" else "battery saver is on"
            else -> if (nl) "batterij ${s.level}%" else "battery ${s.level}%"
        }
        return "${if (nl) p.nl else p.en} · $cause"
    }
}
