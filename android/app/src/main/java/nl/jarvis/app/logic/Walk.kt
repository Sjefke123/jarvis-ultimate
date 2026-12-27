package nl.jarvis.app.logic

/** The step sensor only counts since the phone was switched on. This keeps where today began. */
data class Walk(/** yyyy-MM-dd */ val day: String = "", /** Steps today before [base] was read. */ val before: Long = 0, val base: Long = 0, val last: Long = 0, /** Minutes after midnight when counting for [day] began; 0 when the whole day is known. */ val since: Int = 0) {
    val steps get() = before + (last - base)
    /** A new reading. [up] is how many minutes the phone has been on. */
    fun read(today: String, minute: Int, now: Long, up: Long): Walk = when {
        // Switched on today: everything the sensor has, happened today.
        day != today && up < minute -> Walk(today, 0, 0, now, 0)
        day == today && now >= last -> copy(last = now)
        // Restarted in the meantime: the sensor began at zero again.
        day == today -> Walk(today, steps, 0, now, since)
        // First look at a new day. What was counted at night is not known, so say from when it counts.
        else -> Walk(today, 0, now, now, minute)
    }
    override fun toString() = "$day|$before|$base|$last|$since"
    companion object { fun of(s: String): Walk = try { val p = s.split('|'); Walk(p[0], p[1].toLong(), p[2].toLong(), p[3].toLong(), p[4].toInt()) } catch (e: Exception) { Walk() } }
}
