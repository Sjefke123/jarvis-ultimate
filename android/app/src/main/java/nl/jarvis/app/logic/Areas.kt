package nl.jarvis.app.logic

enum class Level(val key: String) { OFF("off"), ASK("ask"), ON("on"); companion object { fun of(k: String?) = values().firstOrNull { it.key == k } } }

/** What someone can switch on or off for JARVIS on the phone. [own] areas ask by themselves, with the exact action, when something changes. */
class Area(val id: String, val nl: String, val en: String, val nlInfo: String, val enInfo: String, private val names: Set<String>, private val starts: List<String> = emptyList(), val own: Boolean = false) { fun has(t: String) = t in names || starts.any { t.startsWith(it) } }

object Areas {
    val all = listOf(
        Area("base", "Timers, zaklamp, geluid en muziek", "Timers, flashlight, sound and music", "Ook wekker, volume en meldingen", "Also alarm, volume and notifications", setOf("phone_battery", "phone_flashlight", "phone_timer", "phone_alarm", "phone_ring", "phone_volume", "phone_media", "phone_notify")),
        Area("apps", "Apps, websites en routes", "Apps, websites and routes", "Openen op je scherm", "Open them on your screen", setOf("phone_open_app", "phone_search", "phone_open_url", "phone_apps", "navigate", "site_login", "password_find")),
        Area("browser", "Browser in JARVIS en e-mail", "Browser in JARVIS and email", "Verzenden doe je altijd zelf", "You always press send yourself", setOf("email_send"), listOf("browser_"), true),
        Area("settings", "Instellingen van de telefoon", "Phone settings", "Helderheid, geluid, niet storen en meer", "Brightness, sound, do not disturb and more", setOf("setting_change", "settings_open")),
        Area("screen", "Meekijken met je scherm", "Look at your screen", "Alleen als jij er iets over vraagt", "Only when you ask about it", setOf("screen_look")),
        Area("people", "Contacten, berichten en bellen", "Contacts, messages and calls", "Verzenden en bellen doe je zelf", "You press send and call yourself", setOf("contacts_search", "message_prepare", "call_prepare")),
        Area("calendar", "Agenda", "Calendar", "Afspraken lezen en klaarzetten", "Read and prepare appointments", setOf("calendar_read", "calendar_add")),
        Area("location", "Locatie", "Location", "Waar je telefoon nu is", "Where your phone is now", setOf("location")),
        Area("health", "Stappenteller", "Step counter", "Hoeveel je vandaag liep", "How much you walked today", setOf("phone_steps")),
        Area("web", "Zoeken op internet", "Search the web", "Zoeken en pagina's lezen", "Search and read pages", setOf("web_search", "web_read", "wiki_lookup")),
        Area("files", "Bestanden", "Files", "Alleen in de map die jij kiest", "Only in the folder you choose", emptySet(), listOf("file_")),
        Area("skills", "Skills", "Skills", "Gebruiken en nieuwe maken", "Use them and make new ones", emptySet(), listOf("skill_"), true),
        Area("home", "Slim huis (Home Assistant)", "Smart home (Home Assistant)", "Lampen en schakelaars; sloten en deuren vragen altijd", "Lights and switches; locks and doors always ask", setOf("home_devices", "home_control")),
        Area("make", "Apps maken en GitHub", "Make apps and GitHub", "Publiceren doe je altijd zelf", "You always publish yourself", emptySet(), listOf("app_", "github_"), true),
        Area("auto", "Automatiseringen", "Automations", "Vaste taken op deze telefoon", "Recurring tasks on this phone", emptySet(), listOf("automation_"), true),
        Area("computers", "Computers en servers via SSH", "Computers and servers over SSH", "Opdrachten, bestanden en beheer", "Commands, files and management", emptySet(), listOf("server_", "computer_"), true))
    /** Its own memory needs no choice; anything unknown is treated as something to ask about. */
    fun free(t: String) = t.startsWith("memory_") || t == "jarvis_can" || t == "jarvis_short"
    fun of(t: String) = all.firstOrNull { it.has(t) }
}
