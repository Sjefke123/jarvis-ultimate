package nl.jarvis.app.logic

/** Smart home and containers by voice: what was asked, and which device or container is meant. */
object Home {
    data class Entity(val id: String, val name: String, val state: String) { val domain get() = id.substringBefore('.') }
    /** These open the house or switch off the alarm: always ask first. */
    fun sensitive(domain: String, action: String) = domain in setOf("lock", "alarm_control_panel") && action !in setOf("lock") || domain == "cover" && action != "close_cover" || domain in setOf("script", "scene", "automation", "button")

    private const val THING = "lamp(?:en|je|jes)?|licht(?:en|je|jes)?|lights?|stopcontact(?:en)?|schakelaar|ventilator|fan|gordijn(?:en)?|rolluik(?:en)?|zonnescherm|garagedeur|garage"
    /** Null when this is not about the house. The result is (what to do, what was named, value). */
    fun command(t: String): Triple<String, String, String>? {
        Regex("^(?:zet|doe|set) (?:de |het )?((?:verwarming|thermostaat)(?: .+?)?) (?:op|to) (\\d{1,2}(?:[.,]5)?)(?: graden| degrees)?$").find(t)?.let { return Triple("set_temperature", it.groupValues[1], it.groupValues[2].replace(',', '.')) }
        if (Regex("\\b(zaklamp|flashlight)\\b|\\b(scherm|screen|telefoon|phone|pc|computer|laptop|server)\\b").containsMatchIn(t)) return null
        val has = Regex("(?:$THING)\\b")
        fun hit(action: String, what: String) = if (has.containsMatchIn(what)) Triple(action, what.trim(), "") else null
        Regex("^(?:doe|zet|schakel|turn|switch) (.+?) (aan|on|uit|off)$").find(t)?.let { return hit(if (it.groupValues[2] in setOf("aan", "on")) "turn_on" else "turn_off", it.groupValues[1]) }
        Regex("^(?:turn|switch) (on|off) (.+)$").find(t)?.let { return hit("turn_" + it.groupValues[1], it.groupValues[2]) }
        Regex("^(?:doe|zet) (.+?) (open|dicht)$").find(t)?.let { return hit(if (it.groupValues[2] == "open") "open_cover" else "close_cover", it.groupValues[1]) }
        Regex("^(open|sluit|close) (.*(?:gordijn|rolluik|zonnescherm|garage).*)$").find(t)?.let { return hit(if (it.groupValues[1] == "open") "open_cover" else "close_cover", it.groupValues[2]) }
        Regex("^((?:alle )?(?:de |het )?(?:\\p{L}*(?:lamp|licht|lampen|lichten)|light|lights)) (aan|uit|on|off)$").find(t)?.let { return Triple(if (it.groupValues[2] in setOf("aan", "on")) "turn_on" else "turn_off", it.groupValues[1], "") }
        return null
    }

    private val SKIP = setOf("de", "het", "een", "the", "in", "op", "van", "bij", "my", "mijn", "alle", "all", "of", "aan", "uit")
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\d]+")).filter { it.isNotEmpty() && it !in SKIP }
    /** Which domains a word like "lamp" can mean. */
    private fun domains(q: String): Set<String>? = when {
        Regex("lamp|licht|light").containsMatchIn(q) -> setOf("light", "switch", "input_boolean")
        Regex("stopcontact|schakelaar|switch|plug").containsMatchIn(q) -> setOf("switch", "input_boolean")
        Regex("gordijn|rolluik|zonnescherm|garage|blind|curtain").containsMatchIn(q) -> setOf("cover")
        Regex("ventilator|\\bfan\\b").containsMatchIn(q) -> setOf("fan", "switch")
        Regex("verwarming|thermostaat|heating").containsMatchIn(q) -> setOf("climate")
        else -> null
    }
    private val KIND = Regex("lamp(?:en|je|jes)?|licht(?:en|je|jes)?|lights?|stopcontact(?:en)?|schakelaar|verwarming|thermostaat|gordijn(?:en)?|rolluik(?:en)?|ventilator")
    /**
     * The devices meant by [q]. One device when it is clear, all of a kind when "all" was said,
     * several when JARVIS has to ask which one, empty when nothing fits.
     */
    fun find(q: String, all: List<Entity>): List<Entity> {
        all.firstOrNull { it.id == q || it.name.equals(q, true) }?.let { return listOf(it) }
        val want = domains(q.lowercase()); val every = Regex("\\b(alle|all|overal)\\b|lampen|lichten|lights").containsMatchIn(q.lowercase())
        var pool = all.filter { want == null || it.domain in want }
        // A switch only counts as a lamp when its name says so.
        if (want != null && "light" in want) pool = pool.filter { it.domain == "light" || Regex("lamp|licht|light").containsMatchIn((it.name + it.id).lowercase()) }
        val named = words(q).map { it.replace(KIND, "") }.filter { it.length > 1 }
        if (named.isEmpty()) return pool
        val scored = pool.map { e -> val hay = (e.name + " " + e.id.substringAfter('.')).lowercase().replace(Regex("[^\\p{L}\\d]"), ""); e to named.count { hay.contains(it) } }.filter { it.second > 0 }
        val best = scored.maxOfOrNull { it.second } ?: return emptyList(); val top = scored.filter { it.second == best }.map { it.first }
        val lamps = top.filter { it.domain == "light" }
        return if (every || top.size == 1) top else if (lamps.size == 1) lamps else top
    }
    /** True when [found] may all be switched at once for [q]. */
    fun many(q: String) = Regex("\\b(alle|all|overal)\\b|lampen|lichten|lights").containsMatchIn(q.lowercase())

    /** Makes a complete address of what was typed: "homeassistant.local", "192.168.1.5" or the address copied from the browser. */
    fun address(typed: String): String {
        val s = typed.trim(); val m = Regex("^(?:(https?)://)?([A-Za-z0-9._-]+)(?::(\\d{1,5}))?(?:[/?#].*)?$", RegexOption.IGNORE_CASE).find(s) ?: return s
        val (scheme, host, port) = m.destructured; val outside = host.endsWith(".ui.nabu.casa", true) || host.endsWith(".duckdns.org", true)
        val sc = scheme.lowercase().ifEmpty { if (outside || !safeAddress("http://$host")) "https" else "http" }
        return "$sc://${host.lowercase()}" + if (port.isNotEmpty()) ":$port" else if (sc == "http") ":8123" else ""
    }
    /** A key that opens the house may only travel unencrypted inside the own network. */
    fun safeAddress(url: String): Boolean {
        val m = Regex("^(https?)://([A-Za-z0-9._-]+)(?::\\d{1,5})?(/.*)?$").find(url) ?: return false
        if (m.groupValues[1] == "https") return true
        val h = m.groupValues[2].lowercase()
        return h == "localhost" || '.' !in h || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa") || h.endsWith(".ts.net") ||
            Regex("^(10\\.\\d+|127\\.\\d+|192\\.168|172\\.(1[6-9]|2\\d|3[01])|100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7]))\\.\\d+\\.\\d+$").matches(h)
    }

    /** (start, stop or restart) and the name of a container; an empty action asks for the list. */
    fun container(t: String): Pair<String, String>? {
        if (Regex("^(?:(?:welke|toon|laat|show|list) )?(?:(?:de|mijn|alle|my|all) )?(?:docker )?containers(?: (?:draaien|staan|zijn))?(?: er)?(?: zien| aan)?$").matches(t)) return "" to ""
        val m = Regex("^(herstart|restart|start|stop) (?:de |het |the )?(?:(?:docker ?)?container (.+)|(.+?)[ -](?:docker ?)?container|docker (.+))$").find(t) ?: return null
        val name = m.groupValues.drop(2).firstOrNull { it.isNotEmpty() }?.trim() ?: return null
        return (if (m.groupValues[1] in setOf("herstart", "restart")) "restart" else m.groupValues[1]) to name
    }
    /** The container meant by a spoken name; several when it is not clear. */
    fun match(q: String, names: List<String>): List<Int> {
        fun k(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\d]"), "")
        val n = k(q); if (n.isEmpty()) return emptyList()
        names.indices.filter { k(names[it]) == n }.let { if (it.isNotEmpty()) return it }
        names.indices.filter { n.length >= 2 && k(names[it]).contains(n) }.let { if (it.isNotEmpty()) return it }
        return listOfNotNull(Mend.best(q, names))
    }
}
