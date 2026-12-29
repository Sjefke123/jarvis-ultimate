package nl.jarvis.app

import nl.jarvis.app.logic.*
import org.junit.Assert.*
import org.junit.Test

class NewTest {
    private fun tool(t: String) = Commands.find(t) as? PhoneCommand.Tool
    private fun search(t: String) = tool(t)?.takeIf { it.name == "phone_search" }?.args?.let { it["app"] as String to it["query"] as String }

    @Test fun searchingInsideApps() {
        assertEquals("youtube" to "toastgamers", search("Open YouTube en zoek toastgamers"))
        assertEquals("youtube" to "toastgamers", search("Jarvis, open youtube en zoek naar toastgamers alsjeblieft"))
        assertEquals("youtube" to "toastgamers", search("open jouw tube en zoek toastgamers"))
        assertEquals("youtube" to "toastgamers", search("zoek toastgamers op youtube"))
        assertEquals("maps" to "pizzeria", search("open google maps en zoek pizzeria"))
        assertEquals("spotify" to "snelle", search("speel snelle op spotify"))
        assertEquals("google" to "het weer in breda", search("google het weer in breda"))
        assertEquals("google" to "goedkope fietsen", search("open google en zoek goedkope fietsen"))
        assertEquals("whatsapp" to "mama", search("open whatsapp en zoek mama"))
        for (t in listOf("zoek restaurants in amsterdam", "zoek de apps op mijn servers", "open camera", "google drive", "wat vind je van youtube")) assertNull(t, search(t))
    }
    @Test fun searchingSaidShort() {
        for (t in listOf("youtube zoek toasgamer", "YouTube zoek naar toasgamer", "open youtube zoek toasgamer", "Jarvis youtube zoek toasgamer")) assertEquals(t, "youtube" to "toasgamer", search(t))
        assertEquals("spotify" to "snelle", search("spotify speel snelle")); assertEquals("google" to "fietsen", search("google zoek fietsen")); assertEquals("google" to "fietsen", search("google fietsen"))
    }
    @Test fun askingWhatItCanDo() { for (t in listOf("wat kun je", "Jarvis, wat kan jij allemaal?", "wat kun je voor me doen", "what can you do")) assertEquals(t, "jarvis_can", tool(t)?.name); assertNull(tool("wat kun je koken met eieren")) }
    /** What the speech recognition really made of spoken sentences in a test with the voice models. */
    @Test fun misheardSpeech() { assertEquals("phone_steps", tool("Hoeveel stoppen heb ik gelopen?")?.name); assertEquals("phone_flashlight", tool("Zet de zakkamp aan.")?.name); assertEquals("youtube", search("Open jouw tube en zoek Dostchamers.")?.first); assertEquals("youtube", search("jou te bezoek doorstamers.")?.first) }
    @Test fun typingMistakes() { assertEquals("youtube" to "toastgamers", search("open youtub en zoke toastgamers")); assertEquals("phone_flashlight", tool("zet de zaklap aan")?.name); assertEquals("spotify", search("zoek snelle op spotifi")?.first) }
    @Test fun shortDutchQuestionIsDutch() { for (s in listOf("Hoeveel mensen op aarde", "waarom regent het", "wie is Einstein")) assertEquals(s, "nl", Tongue.sure(s)); for (s in listOf("open camera", "ok", "youtube", "stop")) assertNull(s, Tongue.sure(s)) }
    @Test fun whatChangesIsLookedUp() { for (q in listOf("Hoeveel mensen op aarde", "wie is de president van Frankrijk", "wat kost een iphone", "nieuwste versie van android")) assertTrue(q, Honest.live(q)); for (q in listOf("wat is de hoofdstad van België", "waarom is de lucht blauw", "wie was Einstein")) assertFalse(q, Honest.live(q)) }
    @Test fun encyclopediaQuestions() {
        for ((q, s) in listOf("Wie is Einstein?" to "einstein", "wat is een zwart gat" to "zwart gat", "Jarvis, wat betekent dyslexie" to "dyslexie")) assertEquals(q, s, tool(q)?.takeIf { it.name == "wiki_lookup" }?.args?.get("subject"))
        for (q in listOf("wie ben jij", "wat is de tijd", "wat is de hoofdstad van België", "wie is de president", "wat is 5 plus 5", "wat is mijn naam")) assertNotEquals(q, "wiki_lookup", tool(q)?.name)
        assertTrue(Wiki.fits("Albert Einstein", "einstein")); assertTrue(Wiki.fits("Zwart gat", "zwarte gaten") || Wiki.fits("Zwart gat", "zwart gat")); assertFalse(Wiki.fits("Berlijn", "einstein"))
    }
    @Test fun cavemanAndPonytail() { for (s in listOf("caveman", "doe cave man gedrag", "ponytail aan", "antwoord kort")) assertEquals(s, true, tool(s)?.takeIf { it.name == "jarvis_short" }?.args?.get("on")); for (s in listOf("caveman uit", "antwoord weer uitgebreid")) assertEquals(s, false, tool(s)?.args?.get("on")); assertNull(tool("vertel iets over een caveman in de oertijd")) }
    @Test fun plainQuestionsNeedNoFunctions() {
        for (q in listOf("Hoeveel mensen op aarde", "waarom is de lucht blauw", "wat is de hoofdstad van België", "wie is de president van Frankrijk", "how many people are on earth")) assertTrue(q, Honest.plain(q))
        for (q in listOf("hoeveel stappen heb ik gelopen", "wat is mijn volgende afspraak", "hoeveel batterij heb ik nog", "welke containers draaien er", "wat staat er in de agenda", "zet de lamp aan", "stuur mama een bericht", "wat is er mis met de server", "hoeveel opslag is er vrij", "maak een skill")) assertFalse(q, Honest.plain(q))
    }
    @Test fun aSlowSourceDoesNotHoldUpTheAnswer() {
        fun src(n: String, ms: Long, vararg r: String): Pair<String, () -> List<String>> = n to { Thread.sleep(ms); r.toList() }
        val broken: Pair<String, () -> List<String>> = "a" to { throw RuntimeException("stuk") }
        fun took(f: () -> Unit): Long { val a = System.nanoTime(); f(); return (System.nanoTime() - a) / 1_000_000 }
        assertEquals("a", Race.best(listOf(src("a", 30, "x"), src("b", 0, "y")), 500, 2000)?.first) // the best one, when it is quick
        assertTrue(took { assertEquals("b", Race.best(listOf(src("a", 5000, "x"), src("b", 0, "y")), 200, 2000)?.first) } < 1500)
        assertTrue(took { assertEquals("b", Race.best(listOf(broken, src("b", 20, "y")), 3000, 5000)?.first) } < 1500)
        val why = ArrayList<String>(); assertNull(Race.best(listOf(broken, src("b", 0), src("c", 5000, "z")), 50, 300, why)); assertEquals(listOf("a: stuk", "b", "c: te traag"), why)
    }
    @Test fun openingAnyApp() {
        for (t in listOf("open whatsapp", "start even de rekenmachine", "ga naar instagram", "launch the camera app")) assertEquals(t, "phone_open_app", tool(t)?.name)
        for (t in listOf("open een nieuwe map op mijn computer", "open whatsapp en stuur mama hoi")) assertNull(t, tool(t))
    }
    @Test fun askingForSteps() {
        for (t in listOf("Hoeveel stappen heb ik gelopen", "hoeveel stappen heb ik vandaag gezet?", "Jarvis, hoeveel stappen heb ik al", "mijn stappen", "how many steps did i take today", "stappenteller")) assertEquals(t, "phone_steps", tool(t)?.name)
        for (t in listOf("hoeveel stappen zijn er om een ei te koken", "leg in stappen uit hoe dit werkt")) assertNotEquals(t, "phone_steps", tool(t)?.name)
    }
    @Test fun countingSteps() {
        // Switched on two hours ago, at ten in the morning: everything the sensor has is from today.
        assertEquals(500L to 0, Walk().read("2026-12-27", 600, 500, 120).let { it.steps to it.since })
        // Running for days: the first look only starts the count.
        val a = Walk().read("2026-12-27", 600, 90_000, 5000); assertEquals(0L to 600, a.steps to a.since)
        val b = a.read("2026-12-27", 700, 91_200, 5100); assertEquals(1200L, b.steps)
        // A restart sets the sensor back to zero; what was counted stays.
        val c = b.read("2026-12-27", 800, 300, 30); assertEquals(1500L, c.steps); assertEquals(c, Walk.of(c.toString()))
        assertEquals(0L, c.read("2026-12-28", 500, 4000, 800).steps); assertEquals(Walk(), Walk.of("kapot"))
    }
    @Test fun addressesAreCompleted() {
        assertEquals("http://homeassistant.local:8123", Home.address("homeassistant.local"))
        assertEquals("http://192.168.1.5:8123", Home.address(" 192.168.1.5 "))
        assertEquals("http://192.168.1.5:8123", Home.address("http://192.168.1.5:8123/lovelace/0"))
        assertEquals("https://abc.ui.nabu.casa", Home.address("abc.ui.nabu.casa"))
        assertEquals("https://huis.example.com", Home.address("huis.example.com"))
        assertEquals("http://192.168.1.10:11434/v1", Route.address("192.168.1.10:11434"))
        assertEquals("https://api.groq.com/openai/v1", Route.address("https://api.groq.com/openai/v1/chat/completions"))
        assertEquals("https://openrouter.ai/v1", Route.address("openrouter.ai/"))
    }
    @Test fun nonsenseIsNoticed() {
        for (s in listOf("naMke aboutSets tree Blokken vanWel maar huisDoor kaart fietsKomt lamp", "de de de de de de de de de de", "ik ben ik ben ik ben ik ben ik ben ik ben")) assertTrue(s, Sane.garbage(s))
        for (s in listOf("Hallo! Waarmee kan ik je helpen?", "De hoofdstad van België is Brussel.", "Boodschappen: melk, brood, kaas, eieren, appels, bananen, koffie, thee, suiker.", "Dat weet ik niet.")) assertFalse(s, Sane.garbage(s))
        assertTrue(Sane.passed("De kat van Anna heet Minoes.")); assertFalse(Sane.passed("Bobbie."))
    }
    @Test fun nothingPrivateGoesIntoTheStore() {
        for (s in listOf("const k = 'sk-abcdefghijklmnopqrstuv'", "token: \"a1b2c3d4e5f6\"", "mail jan@jansen.nl", "bel 06-12345678", "http://192.168.1.5:8123", "https://jan:geheim@nas.nl")) assertFalse(s, Shop.leaks(s, emptyList(), true).isEmpty())
        assertTrue(Shop.leaks("actions.weer = async (a, j) => j.fetch('https://api.open-meteo.com/v1/forecast?q=' + a.plaats) // test@example.com", listOf("Sjaak"), true).isEmpty())
        assertFalse(Shop.leaks("Hallo MijnGeheim99", listOf("MijnGeheim99"), true).isEmpty())
        assertTrue(Shop.newer("1.0.10", "1.0.9")); assertFalse(Shop.newer("1.0.0", "1.0.0")); assertTrue(Shop.matches("weer bre", "Weer", "voor Breda"))
    }
    @Test fun failingIsFriendly() {
        assertNotNull(Shop.impossible("hack de wifi van de buren", true)); assertNotNull(Shop.impossible("zet koffie voor me", true))
        for (s in listOf("maak een timer voor koffie zetten", "vertel welke afvalbak morgen aan de weg moet", "geef me een kook recept")) assertNull(s, Shop.impossible(s, true))
        assertFalse("tests" in Shop.sorry("De skill slaagt na 3 herstelrondes niet voor zijn tests", "tests", true))
        assertEquals(listOf("json" to "{}", "js" to "x=1"), Shop.blocks("```json\n{}\n```\ntekst\n```js\nx=1\n```"))
    }
    @Test fun theStoreCheckNumberMatchesTheComputer() {
        // The same files the computer checks; see scripts/market.mjs.
        val root = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.first { java.io.File(it, "marketplace/index.json").exists() }
        val all = Regex("\"file\": \"([^\"]+)\",\\s*\"sha256\": \"([0-9a-f]{64})\"").findAll(java.io.File(root, "marketplace/index.json").readText()).toList(); assertTrue(all.size > 5)
        for (m in all) { val sha = java.security.MessageDigest.getInstance("SHA-256").digest(Shop.canon(java.io.File(root, "marketplace/" + m.groupValues[1]).readText()).toByteArray()).joinToString("") { "%02x".format(it) }; assertEquals(m.groupValues[1], m.groupValues[2], sha) }
        assertEquals("{\"manifest\":{},\"code\":\"a/b\"}", Shop.canon(Shop.file(Shop.asScript("{\"manifest\":{},\"code\":\"a\\/b\"}"), "x")))
    }
    @Test fun pluginAnswersAreRead() {
        assertEquals(listOf("{\"a\":1}"), Plugs.messages("application/json", " {\"a\":1} "))
        assertEquals(listOf("{\"id\":1}", "{\"id\":2}"), Plugs.messages("text/event-stream", "event: message\r\ndata: {\"id\":1}\r\n\r\ndata:{\"id\":2}\n\n: ping\n\n"))
        assertEquals("plug_ab12_search_docs_v2", Plugs.toolName("ab12", "search.docs v2")); assertEquals(64, Plugs.toolName("ab12", "x".repeat(90)).length)
    }
    @Test fun connectorRegistryIsSound() {
        assertEquals(Plugs.known.size, Plugs.known.map { it.name }.toSet().size)
        for (p in Plugs.known) { assertTrue(p.name, p.url.isEmpty() || p.url.startsWith("https://")); assertTrue(p.name, p.docs.startsWith("https://")); assertEquals(p.name, p.url.isEmpty(), p.proof == Proof.NONE) }
        for (n in listOf("Gmail", "Google Agenda", "Google Drive", "Google Sheets", "Google Docs", "Notion", "Slack", "Canva", "Microsoft 365", "Figma", "Atlassian", "GitHub", "n8n")) assertTrue(n, Plugs.known.any { it.name == n })
        assertEquals(listOf("Gmail"), Plugs.search("gmail").map { it.name }); assertTrue(Plugs.search("", "Google").size >= 5); assertTrue(Plugs.search("bestaat niet").isEmpty())
    }
    /** A phone with room for everything must be advised a model that is good in Dutch. */
    @Test fun theAdvisedModelSpeaksDutch() { for (ram in listOf(8000, 12000, 16000)) { val best = Models.rank(Models.catalog, emptyMap(), 8, ram, (ram * 0.55).toInt()).first { it.recommended }.model.id; assertTrue("$ram $best", best.startsWith("gemma") || best.startsWith("ministral") || best.startsWith("qwen")) } }
    @Test fun makersSettings() { assertEquals(0.1, Models.sampling("lfm2.5-1.2b")["temperature"]); assertTrue(Models.sampling("qwen3.5-2b").isEmpty()) }
}
