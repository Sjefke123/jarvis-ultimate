package nl.jarvis.app.logic

import java.net.URLEncoder

/** A plain "who is" or "what is a" question is answered straight from Wikipedia: faster than a model, and nothing is made up. */
object Wiki {
    private val ASK = Regex("^(?:wie (?:is|was|zijn|waren)|wat (?:is|zijn) (?:een|de|het)|wat betekent|who (?:is|was|are)|what (?:is|are) (?:a|an|the)|what does) (.{2,40}?)(?: mean)?$")
    /** Words that make it a question about here and now, or about the user, which an encyclopedia can't answer. */
    private val NOT = Regex("\\b(?:ik|jij|je|u|mijn|jouw|hij|zij|dit|dat|deze|die|er|hier|van|in|op|met|voor|nu|vandaag|morgen|beste|snelste|goed|goede|leuk|leuke|mooi|mooie|lekker|lekkere|nieuw|nieuwe|grappig|grappige|handig|handige|good|nice|fun|funny|new|verschil|tijd|datum|dag|weer|my|your|this|that|of|in|today|time|date|weather|best)\\b|\\d")
    /** What to look up, or null when this is not such a question. [t] is lower case, without "Jarvis" and the question mark. */
    fun subject(t: String): String? = ASK.find(t)?.groupValues?.get(1)?.trim()?.takeIf { it.split(' ').size <= 3 && !NOT.containsMatchIn(it) && !Honest.live(t) }
    fun address(subject: String, lang: String) = "https://$lang.wikipedia.org/w/api.php?action=query&format=json&generator=search&gsrlimit=1&prop=extracts&exintro=1&explaintext=1&exsentences=2&redirects=1&gsrsearch=" + URLEncoder.encode(subject, "UTF-8")
    /** An article only counts when its title is really about the subject. */
    fun fits(title: String, subject: String): Boolean { val a = title.lowercase(); return subject.lowercase().split(' ').filter { it.length > 2 }.ifEmpty { listOf(subject.lowercase()) }.all { it.trimEnd('s', 'n') in a } }
}
