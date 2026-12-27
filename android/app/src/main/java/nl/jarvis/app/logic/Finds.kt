package nl.jarvis.app.logic

import java.net.URLEncoder

/** An app or website that can be opened with the search already filled in. [app] is a link only that app understands, [web] works everywhere. */
class Place(val id: String, val name: String, val pkg: String, names: String, private val app: String, private val web: String) {
    val names = Regex("(?:$names)")
    fun app(q: String) = app.replace("%s", enc(q)); fun web(q: String) = web.replace("%s", enc(q))
    private fun enc(q: String) = URLEncoder.encode(q, "UTF-8").replace("+", "%20")
}
/** What somebody wants to look up, and where. [place] is one of [Finds.places], or the name of another app. */
data class Find(val place: String, val what: String)

/** "Open YouTube en zoek toastgamers": searching inside an app without any AI. */
object Finds {
    val places = listOf(
        Place("youtube music", "YouTube Music", "com.google.android.apps.youtube.music", "you ?tube music|yt music", "https://music.youtube.com/search?q=%s", "https://music.youtube.com/search?q=%s"),
        Place("youtube", "YouTube", "com.google.android.youtube", "you ?tube|yt|joe ?tube|jou ?tube|jouw tube", "https://www.youtube.com/results?search_query=%s", "https://www.youtube.com/results?search_query=%s"),
        Place("maps", "Google Maps", "com.google.android.apps.maps", "(?:google )?(?:maps|meps)|(?:de |the )?(?:kaart|map)", "geo:0,0?q=%s", "https://www.google.com/maps/search/?api=1&query=%s"),
        Place("spotify", "Spotify", "com.spotify.music", "spotify|spotifi|spottify|spotivy", "spotify:search:%s", "https://open.spotify.com/search/%s"),
        Place("play", "Play Store", "com.android.vending", "(?:de |the )?(?:google )?(?:play ?store|app ?store)", "market://search?q=%s", "https://play.google.com/store/search?q=%s"),
        Place("wikipedia", "Wikipedia", "org.wikipedia", "wikipedia|wiki", "", "https://nl.wikipedia.org/w/index.php?search=%s"),
        Place("netflix", "Netflix", "com.netflix.mediaclient", "netflix", "https://www.netflix.com/search?q=%s", "https://www.netflix.com/search?q=%s"),
        Place("bol", "bol", "com.bol.shop", "bol(?:[. ]com)?", "", "https://www.bol.com/nl/nl/s/?searchtext=%s"),
        Place("marktplaats", "Marktplaats", "com.ebay.marktplaats", "markt ?plaats", "", "https://www.marktplaats.nl/q/%s/"),
        Place("google", "Google", "", "(?:de |the )?(?:google|googel|gogle|chrome|browser)", "", "https://www.google.com/search?q=%s"))
    fun place(name: String) = places.firstOrNull { it.names.matches(name.trim()) }

    private const val OPEN = "(?:open|start|ga naar|go to|launch)"; private const val SEEK = "(?:zoek|zoekt|zoeken|soek|vind|search|find|look up)(?: (?:eens|even|maar|dan|daar|er|op))*(?: (?:naar|for))?"; private const val PLAY = "(?:speel|draai|play)(?: (?:eens|even|maar|dan|daar|er))*(?: af)?"
    private val both = Regex("^$OPEN (?:de |het |the |mijn |my )?(?:app )?(.{2,30}?)(?: app)?,? (?:en|and|dan|then)(?: dan)? (?:$SEEK|$PLAY) (.{1,70})$")
    private val first = Regex("^(?:$SEEK) (?:op|in|on|bij|via) (.{2,30}?) (?:naar|for|op) (.{1,70})$"); private val last = Regex("^(?:$SEEK) (.{1,70}) (?:op|in|on|bij|via|met|with) (.{2,30})$"); private val play = Regex("^$PLAY (.{1,70}) (?:op|in|on|via|met|with) (.{2,30})$")
    private val plain = Regex("^(?:$SEEK) (?:op|in|on) (you ?tube|spotify|google|google maps|maps|netflix|wikipedia|marktplaats) (.{1,70})$"); private val google = Regex("^(?:google|googel|googelen)(?: (?:eens|even|naar|op))* (.{2,70})$")

    // Short, as it is said: “YouTube zoek toastgamers”.
    private val named = Regex("^(?:$OPEN )?(?:de |het |the )?(you ?tube music|yt music|you ?tube|yt|jou ?tube|jouw tube|google maps|maps|spotify|netflix|google|wikipedia|marktplaats|bol|play ?store)(?: app)?,? (?:en |and |dan )?(?:$SEEK|$PLAY) (.{1,70})$")

    /** [t] is lower case and without "Jarvis" in front. Null when nobody asks to look something up in an app. */
    fun command(t: String): Find? {
        both.find(t)?.let { m -> val (p, q) = m.destructured; return Find(place(p)?.id ?: p.trim(), clean(q, p) ?: return null) }
        named.find(t)?.let { m -> val (p, q) = m.destructured; place(p)?.let { return Find(it.id, clean(q, p) ?: return null) } }
        first.find(t)?.let { m -> val (p, q) = m.destructured; place(p)?.let { return Find(it.id, clean(q, p) ?: return null) } }
        plain.find(t)?.let { m -> val (p, q) = m.destructured; place(p)?.let { return Find(it.id, clean(q, p) ?: return null) } }
        for (r in listOf(last, play)) r.find(t)?.let { m -> val (q, p) = m.destructured; place(p)?.let { return Find(it.id, clean(q, p) ?: return null) } }
        google.find(t)?.let { m -> val q = m.groupValues[1]; if (place("google $q") == null && !Regex("^(?:home|drive|docs|agenda|pay|foto'?s|photos|assistent|assistant|account|play|kalender|calendar)\\b").containsMatchIn(q)) return Find("google", q.trim()) }
        return null
    }
    private fun clean(q: String, place: String): String? = q.trim().trim('"', '“', '”', '\'').replace(Regex("^(?:naar|for|op) "), "").replace(Regex(" (?:op|in|on) ${Regex.escape(place.trim())}$"), "").replace(Regex(" (?:af|daar|erop|there)$"), "").trim().ifEmpty { null }

    /** "Hoeveel stappen heb ik vandaag gelopen?" */
    fun steps(t: String) = Regex("^(?:(?:hoe ?veel|how many|wat zijn|what are|toon|laat|show(?: me)?|tel|geef|vertel|zeg)(?: me| mij)? )?(?:mijn |my |de )?(?:aantal )?(?:stappen|stapen|stape|stappe|steps)(?: zien| teller| counter)?(?: (?:heb|had|did|have|zet|liep|loop|maakte|maak|i|ik|er|al|vandaag|today|nu|gelopen|gezet|gemaakt|gedaan|tot nu toe|take|taken|walk|walked|done|so far))*$").matches(t) || t in setOf("stappenteller", "step counter", "open stappenteller", "hoeveel heb ik gelopen", "hoeveel heb ik vandaag gelopen", "how far did i walk today")
}
