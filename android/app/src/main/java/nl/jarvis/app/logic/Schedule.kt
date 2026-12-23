package nl.jarvis.app.logic

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** When an automation starts. Times are local; the rest reacts to a change of the phone. */
sealed class Trigger {
    /** [days] 1 = Monday to 7 = Sunday. */
    data class Daily(val hour: Int, val minute: Int, val days: Set<Int> = (1..7).toSet()) : Trigger()
    data class Every(val minutes: Int) : Trigger()
    data class Charging(val on: Boolean) : Trigger()
    data class BatteryLow(val percent: Int) : Trigger()
    data class Wifi(val on: Boolean) : Trigger()

    val timed get() = this is Daily || this is Every
    fun encode() = when (this) { is Daily -> "daily|$hour|$minute|${days.sorted().joinToString("")}"; is Every -> "every|$minutes"; is Charging -> "charging|$on"; is BatteryLow -> "battery|$percent"; is Wifi -> "wifi|$on" }
    fun text(nl: Boolean): String = when (this) {
        is Daily -> (when { days.size == 7 -> if (nl) "Elke dag" else "Every day"; days == WORK -> if (nl) "Op werkdagen" else "On weekdays"; days == setOf(6, 7) -> if (nl) "In het weekend" else "At the weekend"; else -> days.sorted().joinToString(", ") { (if (nl) NL else EN)[it - 1] } }) + (if (nl) " om " else " at ") + "%d:%02d".format(hour, minute)
        is Every -> if (minutes % 60 == 0) (if (minutes == 60) (if (nl) "Elk uur" else "Every hour") else if (nl) "Elke ${minutes / 60} uur" else "Every ${minutes / 60} hours") else if (nl) "Elke $minutes minuten" else "Every $minutes minutes"
        is Charging -> if (on) (if (nl) "Als het opladen begint" else "When charging starts") else if (nl) "Als het opladen stopt" else "When charging stops"
        is BatteryLow -> if (nl) "Als de batterij onder $percent% komt" else "When the battery drops below $percent%"
        is Wifi -> if (on) (if (nl) "Als wifi verbinding maakt" else "When Wi-Fi connects") else if (nl) "Als wifi wegvalt" else "When Wi-Fi disconnects"
    }
    companion object {
        val WORK = (1..5).toSet(); val NL = listOf("ma", "di", "wo", "do", "vr", "za", "zo"); val EN = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        const val MIN_EVERY = 15
        fun decode(s: String): Trigger? = try { val p = s.split('|'); when (p[0]) { "daily" -> daily(p[1].toInt(), p[2].toInt(), p[3].map { it.digitToInt() }.toSet()); "every" -> every(p[1].toInt()); "charging" -> Charging(p[1].toBooleanStrict()); "battery" -> low(p[1].toInt()); "wifi" -> Wifi(p[1].toBooleanStrict()); else -> null } } catch (e: RuntimeException) { null }
        fun daily(h: Int, m: Int, d: Set<Int>): Daily { require(h in 0..23 && m in 0..59) { "Ongeldige tijd." }; require(d.isNotEmpty() && d.all { it in 1..7 }) { "Kies minstens één dag." }; return Daily(h, m, d) }
        fun every(m: Int): Every { require(m in MIN_EVERY..10080) { "Een interval kan van 15 minuten tot een week." }; return Every(m) }
        fun low(p: Int): BatteryLow { require(p in 5..95) { "Kies een batterijgrens van 5 tot 95 procent." }; return BatteryLow(p) }
    }
}

/** The state that event triggers compare; an automation starts when it changes, not as long as it lasts. */
data class PhoneState(val charging: Boolean, val battery: Int, val wifi: Boolean)

object Schedule {
    /** First moment after [after] in milliseconds, or null for triggers without a time. */
    fun next(t: Trigger, after: Long, zone: ZoneId, last: Long = 0): Long? = when (t) {
        is Trigger.Every -> { val step = t.minutes * 60_000L; if (last <= 0 || last > after) after + step else last + ((after - last) / step + 1) * step }
        is Trigger.Daily -> { val now = Instant.ofEpochMilli(after).atZone(zone); (0L..8L).asSequence().map { now.toLocalDate().plusDays(it) }.filter { it.dayOfWeek.value in t.days }.map { it.atTime(LocalTime.of(t.hour, t.minute)).atZone(zone).toInstant().toEpochMilli() }.first { it > after } }
        else -> null
    }
    enum class Due { WAIT, RUN, MISSED }
    /** After being switched off the phone still runs what is less than [grace] late; older moments are skipped. */
    fun due(at: Long, now: Long, grace: Long = 60 * 60_000L) = when { at > now -> Due.WAIT; now - at <= grace -> Due.RUN; else -> Due.MISSED }
    fun fires(t: Trigger, old: PhoneState, new: PhoneState): Boolean = when (t) {
        is Trigger.Charging -> old.charging != new.charging && new.charging == t.on
        is Trigger.Wifi -> old.wifi != new.wifi && new.wifi == t.on
        is Trigger.BatteryLow -> !new.charging && new.battery < t.percent && (old.battery >= t.percent || old.charging)
        else -> false
    }
    /** "7:30", "07.30" or "7" to hour and minute. */
    fun time(s: String): Pair<Int, Int>? = Regex("^(\\d{1,2})(?:[:.](\\d{2}))?$").find(s.trim())?.let { val h = it.groupValues[1].toInt(); val m = it.groupValues[2].toIntOrNull() ?: 0; if (h in 0..23 && m in 0..59) h to m else null }
    /** "elke dag", "werkdagen", "weekend" or names of days, Dutch and English. */
    fun days(s: String): Set<Int>? {
        val q = s.lowercase().trim(); if (q.isEmpty() || Regex("^(elke dag|dagelijks|every ?day|daily|alle)$").matches(q)) return (1..7).toSet(); if (Regex("^(werkdagen|doordeweeks|weekdays|workdays)$").matches(q)) return Trigger.WORK; if (Regex("^(weekend|weekends)$").matches(q)) return setOf(6, 7)
        return q.split(Regex("[,\\s]+(?:en |and )?")).filter { it.isNotEmpty() && it != "en" && it != "and" }.map { w -> DayOfWeek.entries.firstOrNull { d -> w.startsWith(Trigger.NL[d.value - 1]) || w.startsWith(Trigger.EN[d.value - 1].lowercase()) }?.value ?: return null }.toSet().ifEmpty { null }
    }
}
