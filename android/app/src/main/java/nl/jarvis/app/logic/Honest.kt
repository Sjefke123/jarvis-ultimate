package nl.jarvis.app.logic

/** Small models make things up. What can be checked without AI is checked here. */
object Honest {
    private val I = RegexOption.IGNORE_CASE
    private val LIVE = Regex("\\b(?:weer(?:bericht|sverwachting)|(?:het|wat voor) weer (?:is|wordt|vandaag|morgen|vanavond|nu)|hoe (?:is|wordt) het weer|hoe warm (?:is|wordt) het|regent het|gaat het regenen|laatste nieuws|het nieuws|nieuws van|wie (?:heeft|hebben|had) (?:er )?(?:gisteren|vandaag|vanavond)? ?.{0,40}gewonnen|wie won|uitslag(?:en)?|tussenstand|hoeveel staat het|koers|bitcoin|benzineprijs|staan er files|file-?informatie|weather|forecast|latest news|who won|score of|stock price|hoeveel (?:mensen|inwoners)|wie is (?:nu |de huidige |op dit moment )?(?:de )?(?:president|premier|minister-president|koning|burgemeester|paus)|(?:wat|hoeveel) kost|prijs van|(?:nieuwste|laatste) (?:versie|model|telefoon|iphone|film|album)|how many people|who is (?:the )?(?:current )?(?:president|prime minister|king|pope)|how much (?:is|does)|latest version)\\b", I)
    /** Is this about something that changes every day, which no model can know by itself? */
    fun live(q: String) = LIVE.containsMatchIn(q)
    private val ASKS = Regex("^(?:(?:hey |hé |hoi )?jarvis[ ,]+)?(?:hoeveel|wat (?:is|zijn|was|waren|betekent|doet|eet|eten)|wie|waarom|wanneer|waar (?:ligt|liggen|komt|komen|is)|welke?|hoe (?:oud|groot|hoog|ver|lang|zwaar|diep|snel|werkt|werken|komt|ontstaat|maak je|kook)|leg uit|how (?:many|much|old|big|far|tall|does|do)|what (?:is|are|was|were|does)|who|why|when|where (?:is|are))\\b", I)
    /** The user's own things, or something to be done: that needs the functions of JARVIS. */
    private val OWN = Regex("\\b(?:ik|mijn|mij|me|jij|je|jouw|jarvis kan|ons|onze|i|my|mine|you|your|our|agenda|afspraak|afspraken|bericht(?:en)?|mail|e-?mail|contact(?:en)?|batterij|accu|opslag|wifi|telefoon|scherm|computers?|pc|laptop|servers?|containers?|docker|apps?|bestand(?:en)?|map|foto'?s?|lamp(?:en)?|licht|thermostaat|verwarming|timers?|wekkers?|alarm|herinnering(?:en)?|notities|lijstje|skills?|plugins?|stappen gelopen|calendar|appointments?|messages?|battery|storage|phone|files?|lights?|reminders?|https?)\\b", I)
    /** A question about the world that can be answered in one go, without the list of functions. When in doubt: no. */
    fun plain(q: String) = q.length in 5..200 && '\n' !in q && ASKS.containsMatchIn(q.trim()) && !OWN.containsMatchIn(q)

    private const val DONE = "gezet|ingesteld|gepland|gestuurd|verstuurd|verzonden|geopend|aangezet|uitgezet|gebeld|gestart|geactiveerd|ingeschakeld|uitgeschakeld|verwijderd|geïnstalleerd|afgespeeld|geboekt|besteld"
    private val NL = Regex("\\bik (?:zet|stel) (?!graag)[^.?!]{0,40}\\b(?:alarm|wekker|timer|herinnering)\\b[^.?!]*\\bin\\b|\\bik (?:heb|zet|stel)\\b[^.?!]*\\b(?:$DONE)\\b|\\b(?:de |het |je |uw |een )?(?:alarm|wekker|timer|herinnering|bericht|zaklamp|lamp|licht|muziek|afspraak|app|wifi|bluetooth)\\b[^.?!]{0,60}\\b(?:is|zijn|staat|werd)\\b[^.?!]{0,60}\\b(?:$DONE|aan|uit)\\b", I)
    private val EN = Regex("\\bi(?:'ve| have)\\b[^.?!]*\\b(?:set|sent|opened|scheduled|turned (?:on|off)|started|called|deleted|installed|booked|ordered)\\b|\\b(?:alarm|timer|reminder|message)\\b[^.?!]{0,40}\\b(?:has been|is) (?:set|sent|scheduled)\\b", I)
    private val NOT = Regex("\\b(?:niet|geen|nog|kan|als|wil|zou|not|no|if|can|cannot|can't|haven't)\\b|\\?", I)
    /** Does this sentence say that something was done on the phone? Only true when a tool really ran. */
    fun claims(s: String) = (NL.containsMatchIn(s) || EN.containsMatchIn(s)) && !NOT.containsMatchIn(s)
}

/**
 * Stands between a model and the user. Passes whole sentences on, so nothing wrong is shown or said first.
 * @param foreign other alphabets are fine here  @param acted something was really done
 */
class Guard(private val foreign: Boolean, private val nl: Boolean, private val sentences: Boolean, private val acted: () -> Boolean, private val out: (String) -> Unit) {
    /** Another alphabet, or words that form no sentence. */
    class Wrong : RuntimeException("alphabet")
    private val buf = StringBuilder(); private val all = StringBuilder(); private val said = HashSet<String>(); var changed = false; private set; private var checked = 0
    val text get() = all.toString().trim()
    fun push(d: String) {
        if (!foreign && Script.foreign(d)) throw Wrong()
        if (!sentences) return emit(d)
        buf.append(d); while (true) { val m = END.find(buf) ?: break; checked = 0; take(buf.substring(0, m.range.last + 1)); buf.delete(0, m.range.last + 1) }
        // Nonsense often never ends a sentence; do not wait for that.
        if (buf.length >= checked + 160) { checked = buf.length; if (Sane.garbage(all.toString() + buf, false)) throw Wrong() }
    }
    fun end() { if (buf.isNotEmpty()) { take(buf.toString()); buf.setLength(0) } }
    private fun take(s: String) {
        if (Sane.garbage(s) || Sane.garbage(all.toString() + s, false)) throw Wrong()
        val key = s.lowercase().filter { it.isLetterOrDigit() }
        // A small model that gets stuck says the same sentence over and over.
        if (key.length > 12 && !said.add(key)) return
        if (Honest.claims(s) && !acted()) { if (!changed) emit(if (nl) "Dat is nog niet gedaan. Zeg het nog eens, met alles erbij. " else "That has not been done yet. Please say it again with all details. "); changed = true; return }
        emit(s)
    }
    private fun emit(s: String) { if (s.isEmpty()) return; all.append(s); out(s) }
    private companion object { val END = Regex("[.!?…][\"”’)]*\\s+|\\n+") }
}

/** What a model on the phone is told. Short, because the phone reads every word again, and tested with real small models. */
object Persona {
    fun phone(nl: Boolean, extra: String, name: String, voice: Boolean, tools: Boolean): String = buildString {
        append(if (nl) "Je bent JARVIS, de kalme, beleefde butler van de gebruiker. $extra Antwoord altijd in goed en foutloos Nederlands. Geef meteen antwoord, in korte, duidelijke zinnen" else "You are JARVIS, the user's calm, polite butler. Always answer in correct English. Answer right away, in short, clear sentences")
        append(if (nl) (if (voice) ", hooguit drie, zonder opmaak. " else ". ") else if (voice) ", three at most, without markup. " else ". ")
        append(if (nl) "Er kunnen woorden verkeerd verstaan of gespeld zijn: beantwoord wat waarschijnlijk bedoeld is, en zeg niets over de fouten. Antwoord alleen op de laatste vraag. Verzin nooit iets: weet je iets niet zeker, zeg dan “Dat weet ik niet.” Nieuws, uitslagen en het weer van nu ken je niet. " else "Words may be misheard or misspelled: answer what was probably meant and don't mention the mistakes. Only answer the last question. Never make anything up: if you are not sure, say “I don't know.” You don't know current news, scores or weather. ")
        append(if (nl) "Een korte vraag zonder vraagteken is ook een vraag: geef gewoon antwoord. " else "A short question without a question mark is still a question: just answer it. "); append(if (nl) "Vaste kennis beantwoord je meteen. Wat in de loop van de tijd verandert, zoek je eerst op." else "Answer fixed knowledge right away. Look up first what changes over time.")
        if (name.isNotEmpty()) append(if (nl) " De gebruiker heet $name." else " The user is called $name.")
        append(" "); append(if (tools) (if (nl) "Moet er iets op de telefoon gebeuren, gebruik dan een tool en meld alleen wat echt gelukt is. " else "If something has to be done on the phone, use a tool and only report what really worked. ") else if (nl) "Je kunt nu geen apps of apparaten bedienen; zeg nooit dat je iets hebt gedaan. " else "You can't control apps or devices now; never say you did something. ")
    }
}
