package nl.jarvis.app.logic

/** Splits a growing answer into sentences, so speech can start before the answer is complete. */
class SentenceSplitter {
    private val buf = StringBuilder(); private var fence = false; private var first = true
    fun push(t: String): List<String> { buf.append(t); return drain(false) }
    fun end(): List<String> = drain(true)
    fun reset() { buf.setLength(0); fence = false; first = true }
    private fun drain(all: Boolean): List<String> {
        val out = mutableListOf<String>()
        while (true) {
            var cut = -1; var i = 0
            while (i < buf.length) {
                val c = buf[i]
                if (c == '\n') { cut = i + 1; break }
                if (c in ".!?" && i + 1 < buf.length && buf[i + 1].isWhitespace() && i >= 12 && !abbreviation(i)) { cut = i + 1; break }
                i++
            }
            // The first words do not wait for the end of a long sentence, so the answer starts sooner.
            if (first && cut !in 1..60) { val a = buf.indexOf(", ", 24); if (a in 24..90 && (cut < 0 || a < cut)) cut = a + 1 }
            // A sentence that never seems to end: speak it in parts. Voices refuse very long texts.
            val end = if (cut < 0) buf.length else cut; if (end > 320) { val a = buf.lastIndexOf(", ", 300).takeIf { it > 80 } ?: buf.lastIndexOf(" ", 300); if (a > 80) cut = a + 1 else if (end > 1000) cut = 300 }
            if (cut < 0) { if (!all || buf.isEmpty()) break; cut = buf.length }
            val raw = buf.substring(0, cut); buf.delete(0, cut)
            if (raw.trimStart().startsWith("```")) { fence = !fence; continue }
            if (fence) continue
            speakable(raw).takeIf { it.any(Char::isLetterOrDigit) }?.let { out.add(it); first = false }
        }
        return out
    }
    private fun abbreviation(i: Int): Boolean {
        val w = buf.substring(0, i).takeLastWhile { !it.isWhitespace() }.lowercase()
        return w.length <= 1 || w in setOf("bijv", "bv", "dhr", "mevr", "dr", "nr", "ca", "enz", "o.a", "d.w.z", "i.v.m", "mr", "mrs", "e.g", "i.e") || w.all { it.isDigit() }
    }
    companion object {
        fun speakable(t: String): String = t.replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1").replace(Regex("https?://\\S+"), "").replace(Regex("^\\s*(#{1,6}|>|[-*+]|\\d+\\.)\\s+"), "").replace(Regex("[*_`~|]+"), "").replace(Regex("\\s+"), " ").trim()
    }
}

/** Removes the hidden reasoning some models put between think tags, also while streaming. */
class ThinkFilter {
    private var hidden = false; private var hold = ""
    fun push(t: String): String {
        var s = hold + t; hold = ""; val out = StringBuilder()
        while (s.isNotEmpty()) {
            val tag = if (hidden) "</think>" else "<think>"; val i = s.indexOf(tag)
            if (i >= 0) { if (!hidden) out.append(s, 0, i); hidden = !hidden; s = s.substring(i + tag.length); continue }
            val keep = (minOf(tag.length - 1, s.length) downTo 1).firstOrNull { tag.startsWith(s.substring(s.length - it)) } ?: 0
            if (!hidden) out.append(s, 0, s.length - keep); hold = s.substring(s.length - keep); break
        }
        return out.toString()
    }
    fun end(): String { val r = if (hidden) "" else hold; hold = ""; return r }
}

/** Simple commands the phone understands without any AI. */
sealed class PhoneCommand {
    data class Tool(val name: String, val args: Map<String, Any>) : PhoneCommand()
    data class Say(val text: String) : PhoneCommand()
}
object Commands {
    fun strip(t: String) = t.trim().lowercase().replace(Regex("^(hey|hé|hee|hi|oké|ok)?[ ,]*jarvis[ ,!]*"), "").replace(Regex("^(kun|kan|wil|zou) (je|jij|u) "), "").replace(Regex("[ ,]*(alsjeblieft|graag|please|aub)\\b"), "").trim(' ', '.', '!', '?')
    /** True when more words can't change what [text] asks, so it may be done at once. */
    fun finished(text: String): Boolean {
        val c = find(text) ?: return false; val end = Regex("\\b(aan|uit|on|off)$").containsMatchIn(strip(text))
        return c is PhoneCommand.Say && !strip(text).endsWith("laat") || c is PhoneCommand.Tool && end && c.name in setOf("phone_flashlight", "home_control")
    }
    /** As said, or else with misspelled and misheard words repaired. */
    fun find(text: String): PhoneCommand? = match(text) ?: Mend.text(text).let { if (it == text.lowercase()) null else match(it) }
    private fun now(p: String, l: String) = java.text.SimpleDateFormat(p, java.util.Locale(l)).format(java.util.Date())
    fun match(text: String): PhoneCommand? {
        Regex("^(?:(?:hey |hé |ok )?jarvis[ ,]+)?(?:vraag|laat|zeg tegen|ask|let|tell) (claude(?: code)?|open ?code)(?: op (?:de |mijn )?([\\p{L}\\d._-]+))? in (?:het |de |mijn |the |my )?(?:project |map |folder )?([\\p{L}\\d._/~-]+)[,:]? (?:om |to )?(?:te )?(.{4,900})$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(text.trim())?.let { m -> val (a, h, d, w) = m.destructured; return PhoneCommand.Tool("computer_code_start", mapOf("agent" to if (a.startsWith("o", true)) "opencode" else "claude", "host" to h, "project" to d, "task" to w.trim())) }
        Browse.letter(text)?.let { return PhoneCommand.Tool("email_send", mapOf("to" to it.to, "subject" to it.subject, "text" to it.text)) }
        Browse.unfinished(text)?.let { return PhoneCommand.Say("Wat wil je sturen? Zeg bijvoorbeeld: stuur een mail naar ${it.ifEmpty { "Jan" }}: ik kom iets later.") }
        val t = strip(text); if (t.length > 90) return null
        Quick.answer(t.ifEmpty { text.trim().lowercase().trim(' ', '.', '!', '?') })?.let { return PhoneCommand.Say(it) }
        if (Regex("^(?:log ?in|inloggen|log me in|open) (?:in |op |bij |to )?(?:mijn |my )?(?:e-?mail|mail)$").matches(t)) return PhoneCommand.Tool("site_login", mapOf("site" to "mail"))
        if (Regex("^(?:is |hoe gaat het met |hoe staat het met |hoe ver is )(?:claude(?: code)?|open ?code|de opdracht)(?: al| nu)?(?: klaar)?$").matches(t)) return PhoneCommand.Tool("computer_code_status", emptyMap())
        if (Regex("^(?:zoek|vind|find) (?:alle |opnieuw |all )?(?:de )?apps op (?:mijn |de |al mijn )?servers?$").matches(t)) return PhoneCommand.Tool("server_apps_scan", emptyMap()); if (Regex("^(?:welke|toon|laat) (?:mijn |de |alle )?apps (?:draaien er |staan er |zien )?op (?:mijn |de )?servers?(?: zien)?$").matches(t)) return PhoneCommand.Tool("server_apps", emptyMap())
        if (Regex("^(?:welke (?:apparaten|computers) (?:staan|zijn) (?:er )?(?:aan|online)|toon mijn apparaten)$").matches(t)) return PhoneCommand.Tool("computer_devices", emptyMap())
        Regex("^(?:(?:log(?: me| mij)? in|inloggen|log ?in) (?:bij|op|in|to)(?: mijn| my)?|(maak|nieuw)(?: een)?(?: nieuw)? account(?: aan)? (?:bij|op|voor)) ([\\p{L}\\d.-]{2,60})$").find(t)?.let { return PhoneCommand.Tool("site_login", mapOf("site" to it.groupValues[2], "new_account" to it.groupValues[1].isNotEmpty())) }
        if (Regex("^(?:ik (?:heb|ben) )?(?:d[iy]s+l[eaiy]+(?:x|ks|c|k|t|s)+(?:ie|isch|ish|ies|ia|ic|i|y)+|makkelijk(?:er)? lezen|easy reading)(?: aan| on)?$|^i (?:have|am) dyslex(?:ia|ic)$|^(?:zet |turn on )(?:makkelijk lezen|easy reading)(?: aan)?$").matches(t)) return PhoneCommand.Tool("setting_change", mapOf("what" to "jarvis_easy_reading", "value" to "aan"))
        Regex("^(?:(verberg|verstop|hide|haal|doe)|(toon|laat|show|zet)) (?:het |de |the |je |your )?(?:zwevende )?(?:logo|icoon|icoontje|icon|bubbel|bubble)(?: (?:zien|weg|uit|away|(aan)))?$").find(t)?.let { m -> return PhoneCommand.Tool("setting_change", mapOf("what" to "jarvis_bubble", "value" to if (m.groupValues[2].isNotEmpty() && !t.endsWith(" uit") || m.groupValues[3].isNotEmpty()) "aan" else "uit")) }
        Regex("^(?:werk|ga|doe alles|gebruik|zet|go|work|alles)? ?(?:nu |maar )?(?:helemaal |alleen )?(?:offline|zonder internet|op (?:deze|mijn) telefoon|without internet)(?: werken| modus| mode)?( uit| off)?(?: aan| on)?$").find(t)?.let { return PhoneCommand.Tool("setting_change", mapOf("what" to "jarvis_offline", "value" to if (it.groupValues[1].isEmpty()) "aan" else "uit")) }
        if (Regex("^(?:gebruik|kies|neem|pak|use|choose) (?:nu |maar |weer )?(?:de |het |een |the |a )?(?:(?:lokale?|local) (?:ai|model)|(?:ai|model) op (?:mijn|de) telefoon)$").matches(t)) return PhoneCommand.Tool("setting_change", mapOf("what" to "jarvis_offline", "value" to "aan"))
        if (Regex("^(?:gebruik|kies|neem|pak|use|choose) (?:nu |maar |weer )?(?:(?:de |the )?api(?:'?s)?|online ai|automatisch(?: de)? ai|(?:de )?ai automatisch)$").matches(t)) return PhoneCommand.Tool("setting_change", mapOf("what" to "jarvis_offline", "value" to "uit"))
        if (Regex("^(?:ga |werk |go |gebruik )?(?:weer |maar )?(?:online|internet)(?: gebruiken| aan)?$").matches(t)) return PhoneCommand.Tool("setting_change", mapOf("what" to "jarvis_offline", "value" to "uit"))
        Regex("^(?:gebruik|zet|doe|use|switch to|reken op) (?:de |the |nu )*(gpu|cpu)(?: (?:aan|gebruiken|on|in ?plaats van (?:de )?[cg]pu|instead of (?:the )?[cg]pu))?$").find(t)?.let { return PhoneCommand.Tool("setting_change", mapOf("what" to "jarvis_engine", "value" to it.groupValues[1])) }
        Regex("^(?:(?:doe|wees|antwoord|reageer|werk|ga|be|answer) )?(?:eens |iets |wat |nu |even )*(sneller|slimmer|faster|smarter)(?: (?:antwoorden|reageren|werken|zijn))?$").find(t)?.let { return PhoneCommand.Tool("setting_change", mapOf("what" to "jarvis_pace", "value" to if (it.groupValues[1] in setOf("sneller", "faster")) "snel" else "slim")) }
        if (Regex("^(?:zet |turn off )?(?:makkelijk lezen|easy reading)(?: uit| off)?$").matches(t)) return PhoneCommand.Tool("setting_change", mapOf("what" to "jarvis_easy_reading", "value" to "uit"))
        if (Regex("^(?:(?:zeg|vertel|weet)(?: je| me| mij| eens| even)* )?(?:hoe laat(?: (?:is|ist)(?: het| t|'t)?| het is)?|(?:wh?at|wa|wad) (?:is|iz) (?:de|the|het|e) (?:tijd|tijdt|tijt|teid|teit|tij)|(?:de |hoe )?tijd|tijt)(?: nu| op dit moment)?$").matches(t)) return PhoneCommand.Say("Het is ${now("H:mm", "nl")}."); if (Regex("^(?:tell me |do you know )?what(?: time(?: is it| it is)?|'?s the time| is the time)(?: now)?$").matches(t)) return PhoneCommand.Say("It's ${now("H:mm", "en")}.")
        if (Regex("^(?:welke dag is het|wat voor dag is het|(?:wat is|welke) (?:de )?datum(?: is het)?)(?: vandaag| nu)?$").matches(t)) return PhoneCommand.Say("Het is ${now("EEEE d MMMM yyyy", "nl")}."); if (Regex("^what(?: day is it|'?s the date| is the date)(?: today)?$").matches(t)) return PhoneCommand.Say("It's ${now("EEEE d MMMM yyyy", "en")}.")
        if (Regex("\\b(zaklamp|flashlight|torch)\\b").containsMatchIn(t)) { if (Regex("\\b(uit|off)\\b").containsMatchIn(t)) return PhoneCommand.Tool("phone_flashlight", mapOf("on" to false)); if (Regex("\\b(aan|on|zaklamp)\\b").containsMatchIn(t)) return PhoneCommand.Tool("phone_flashlight", mapOf("on" to true)) }
        if (Regex("^(hoe ?veel|wat is|hoe vol is|how much|what is|what's)?.*\\b(batterij|accu|battery)\\b.*").matches(t) && t.split(' ').size <= 9 && !Regex("tip|bespa|langer|save").containsMatchIn(t)) return PhoneCommand.Tool("phone_battery", emptyMap())
        Times.timer(t)?.let { return PhoneCommand.Tool("phone_timer", mapOf("seconds" to it)) }; Times.alarm(t)?.let { (h, m) -> return PhoneCommand.Tool("phone_alarm", mapOf("hour" to h, "minute" to m)) }
        Home.container(t)?.let { (act, name) -> return if (act.isEmpty()) PhoneCommand.Tool("server_containers", emptyMap()) else PhoneCommand.Tool("server_container", mapOf("name" to name, "action" to act)) }
        Home.command(t)?.let { (act, what, value) -> return PhoneCommand.Tool("home_control", mapOf("name" to what, "action" to act, "value" to value)) }
        if (!Regex("\\b(pc|computer|laptop|tv|server)\\b").containsMatchIn(t)) {
            Regex("^(?:zet |stel |set |turn )?(?:het |de |the )?(?:media ?)?(?:volume|geluid)(?: van (?:mijn |de )?telefoon)? (?:in )?(?:op|naar|to|at) (\\d{1,3}) ?(?:%|procent|percent)?$").find(t)?.let { return PhoneCommand.Tool("phone_volume", mapOf("percent" to it.groupValues[1].toInt().coerceAtMost(100))) }
            Regex("^(?:zet |maak |doe |turn )?(?:het |de |the |it )?(?:media ?)?(?:volume|geluid|muziek|music)?(?: (?:een )?(?:beetje|wat|a bit|a little))* ?(zachter|harder|omhoog|omlaag|louder|quieter|up|down)$").find(t)?.let { if (t.contains(' ') || t in setOf("zachter", "harder", "louder", "quieter")) return PhoneCommand.Tool("phone_volume", mapOf("step" to if (it.groupValues[1] in setOf("harder", "omhoog", "louder", "up")) 20 else -20)) }
            if (Regex("^(?:(?:volgende?|skip|next)(?: (?:het |the )?(?:nummer|liedje|track|song))|skip)$").matches(t)) return PhoneCommand.Tool("phone_media", mapOf("action" to "volgende")); if (Regex("^(?:vorige?|previous) (?:nummer|liedje|track|song)$").matches(t)) return PhoneCommand.Tool("phone_media", mapOf("action" to "vorige"))
            if (Regex("^(?:pauzeer|pauze|stop|pause|hervat|resume)(?: (?:de |het |the ))?(?:muziek|liedje|nummer|music|song)$").matches(t.replace("  ", " "))) return PhoneCommand.Tool("phone_media", mapOf("action" to "play-pauze"))
        }
        if (Finds.steps(t)) return PhoneCommand.Tool("phone_steps", emptyMap()); Finds.command(t)?.let { return PhoneCommand.Tool("phone_search", mapOf("app" to it.place, "query" to it.what)) }
        Regex("^(?:open|start|launch|ga naar|go to) (?:eens |even |nu |maar )*(?:de |het |the |mijn |my )?(?:app )?([\\p{L}\\d .&+-]{2,30}?)(?: app)?(?: op (?:mijn |de )?telefoon| on my phone)?$").find(t)?.let { m -> val n = m.groupValues[1]; if (!Regex("\\b(pc|computer|laptop|map|bestand|website|project)\\b| (?:en|and) ").containsMatchIn(t)) return PhoneCommand.Tool("phone_open_app", mapOf("name" to n)) }
        return null
    }
}
