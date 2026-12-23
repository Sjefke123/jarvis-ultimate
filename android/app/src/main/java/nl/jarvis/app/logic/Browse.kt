package nl.jarvis.app.logic

import java.net.URLEncoder

/** Rules for the browser inside JARVIS, without Android, so every one of them can be tested. */
object Browse {
    private val TWO = setOf("co", "com", "net", "org", "gov", "ac", "edu")
    /** Names under which anyone can have a site: there only exactly the same name counts. */
    private val SHARED = listOf("github.io", "gitlab.io", "pages.dev", "workers.dev", "vercel.app", "netlify.app", "herokuapp.com", "onrender.com", "web.app", "firebaseapp.com", "blogspot.com", "duckdns.org", "ts.net", "ngrok.io", "ngrok-free.app", "trycloudflare.com", "azurewebsites.net", "cloudfront.net", "amazonaws.com", "wordpress.com", "sharepoint.com", "myshopify.com")
    /** One company with one account over several names. */
    private val FAMILY = listOf(setOf("outlook.com", "hotmail.com", "live.com", "microsoft.com", "microsoftonline.com", "office.com"), setOf("google.com", "gmail.com", "youtube.com"), setOf("icloud.com", "apple.com"))
    fun host(url: String): String = url.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').substringBefore(':').lowercase().trimEnd('.')
    private fun plain(h: String) = h.removePrefix("www.")
    /** "login.shop.co.uk" to "shop.co.uk"; an IP address or a shared name stays whole. */
    fun base(h0: String): String { val h = plain(h0.lowercase()); if (Regex("[\\d.]+").matches(h) || ':' in h || SHARED.any { h == it || h.endsWith(".$it") }) return h; val p = h.split('.'); if (p.size <= 2) return h; val n = if (p.last().length == 2 && p[p.size - 2] in TWO) 3 else 2; return p.takeLast(n).joinToString(".") }
    private fun family(b: String) = FAMILY.firstOrNull { b in it }
    /** Does a login that was saved for [saved] belong to the page at [page]? Names that only look alike never fit. */
    fun fits(saved: String, page: String): Boolean { val a = base(host(saved)); val b = base(page); return a.isNotEmpty() && (a == b || family(a)?.contains(b) == true) }
    /** Words to look for in the password manager. */
    fun words(page: String): List<String> { val b = base(page); return ((family(b) ?: setOf(b)).map { if (Regex("[\\d.]+").matches(it)) it else it.substringBefore('.') }).filter { it.length > 1 }.distinct() }
    /** The password of Proton itself is only typed by the user. */
    fun own(page: String) = base(page) in setOf("proton.me", "protonmail.com")
    /** Passwords only go over an encrypted connection, or to a machine in the user's own network. */
    fun safe(url: String): Boolean { if (url.startsWith("https://")) return true; if (!url.startsWith("http://")) return false; val h = host(url); return h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || Regex("^(?:127|10)\\.\\d+\\.\\d+\\.\\d+$|^192\\.168\\.\\d+\\.\\d+$|^172\\.(?:1[6-9]|2\\d|3[01])\\.\\d+\\.\\d+$|^100\\.(?:6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\.\\d+\\.\\d+$").matches(h) }

    // ---- email -------------------------------------------------------------------------------------------------------------
    /** Mail in the browser. Google refuses signing in inside other apps, so Gmail goes through its own app. */
    enum class Post(val title: String, val url: String) {
        OUTLOOK("Outlook / Hotmail", "https://outlook.live.com/mail/0/deeplink/compose?to={to}&subject={subject}&body={text}"), YAHOO("Yahoo Mail", "https://compose.mail.yahoo.com/?to={to}&subject={subject}&body={text}"),
        PROTON("Proton Mail", "https://mail.proton.me/u/0/inbox/#mailto=mailto%3A{to}%3Fsubject%3D{subject2}%26body%3D{text2}"), APP("Gmail", ""), OWN("", "")
    }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    fun compose(p: Post, own: String, to: String, subject: String, text: String): String {
        val u = if (p == Post.OWN) (if ("{to}" in own) own else own.substringBefore('?').trimEnd('/') + "/?_task=mail&_action=compose&_to={to}&_subject={subject}&_body={text}") else p.url
        return u.replace("{to}", enc(to)).replace("{subject2}", enc(enc(subject))).replace("{text2}", enc(enc(text))).replace("{subject}", enc(subject)).replace("{text}", enc(text)) }
    private val MAIL = Regex("[^\\s@,;:<>\"]+@[^\\s@,;:<>\"]+\\.[A-Za-z]{2,}")
    fun address(s: String) = MAIL.matches(s.trim())
    class Letter(val to: String, val subject: String, val text: String)
    private val O = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private const val MAILED = "(?:e-?mail(?:tje)?|mail(?:tje)?)"
    private val ASKS = listOf(
        Regex("^(?:stuur|verstuur|schrijf|mail|send|write)(?: (?:een|an|a|the|even|nieuwe|new))* $MAILED (?:naar|aan|to) (.{2,60}?)(?: (?:over|met onderwerp|with subject|about) (.{2,80}?))?(?: ?: ?|, | (?:en zeg|met de tekst|met als tekst|dat|and say|saying|that) )(.{2,3000})$", O),
        Regex("^(?:log(?:in)?(?: me| mij)? ?in|login|open|ga naar)(?: (?:in|op|bij|naar|to))? (?:mijn |my |de )?$MAILED (?:en|and) (?:zeg|stuur|schrijf|say|send|tell)(?: dit| this)? (?:tegen|naar|aan|to) (.{2,60}?)()(?: ?: ?|, | dat | that )(.{2,3000})$", O),
        Regex("^mail (?:naar |aan )?(\\S+@\\S+?)()(?: ?: ?|, | dat | )(.{2,3000})$", O))
    private val OPEN = Regex("^(?:stuur|verstuur|schrijf|send|write)(?: (?:een|an|a|nieuwe|new))* $MAILED(?: (?:naar|aan|to) ([^:]{2,60}))?$", RegexOption.IGNORE_CASE)
    /** An email was asked for, but not what should be in it. Gives the receiver, or nothing. */
    fun unfinished(s: String): String? = OPEN.find(s.trim().trimEnd('.', '?', '!').replace(Regex("^(?:(?:hey |hé |hee |ok |oké )?jarvis[ ,!]+)", RegexOption.IGNORE_CASE), "").replace(Regex("^(?:kun|kan|wil) (?:je|jij) ", RegexOption.IGNORE_CASE), "").trim())?.let { it.groupValues[1].trim() }
    /** "Stuur een mail naar Jan: ik kom later", exactly as said. */
    fun letter(s: String): Letter? { val t = s.trim().replace(Regex("^(?:(?:hey |hé |hee |ok |oké )?jarvis[ ,!]+)", RegexOption.IGNORE_CASE), "").replace(Regex("^(?:kun|kan|wil) (?:je|jij) ", RegexOption.IGNORE_CASE), "").trim(); for (r in ASKS) r.find(t)?.let { m -> val (a, b, c) = m.destructured; val x = c.trim(); return Letter(a.trim().trim(',', ':'), b.trim(), x.replaceFirstChar { it.uppercase() }) }; return null }

    // ---- what the AI may press ---------------------------------------------------------------------------------------------
    private val HEAVY = Regex("\\b(?:koop|kopen|betaal|betalen|bestel|bestellen|afrekenen|verwijder|verwijderen|wissen|verzend|verzenden|verstuur|versturen|stuur|plaats|publiceer|akkoord|accepteer|accepteren|opzeggen|buy|pay|order|checkout|purchase|delete|remove|send|post|publish|agree|accept|transfer|overmaken|unsubscribe|subscribe|abonneer)\\b", RegexOption.IGNORE_CASE)
    enum class Need { FREE, ASK, DANGER }
    /** A link inside the same site only shows another page. Everything else can change or send something, so the user decides each time. */
    fun need(kind: String, label: String, href: String, page: String): Need = when { HEAVY.containsMatchIn(label) -> Need.DANGER; kind == "link" && href.startsWith("http") && base(host(href)) == base(page) && !HEAVY.containsMatchIn(href.substringAfter("://").substringAfter('/', "").replace(Regex("[^A-Za-z]"), " ")) -> Need.FREE; else -> Need.ASK }
}
