package nl.jarvis.app

import nl.jarvis.app.logic.*
import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    private val r = BatteryRules()
    private fun p(level: Int, charging: Boolean = false, save: Boolean = false, heat: Int = 0, rules: BatteryRules = r) = BatteryPolicy.decide(BatteryState(level, charging, save, heat), rules)

    @Test fun batteryFollowsThresholds() {
        assertEquals(Power.FULL, p(60)); assertEquals(Power.BALANCED, p(59)); assertEquals(Power.BALANCED, p(30)); assertEquals(Power.SAVER, p(29)); assertEquals(Power.SAVER, p(15)); assertEquals(Power.OFF, p(14))
        assertEquals(Power.FULL, p(5, charging = true)); assertEquals(Power.BALANCED, p(90, save = true)); assertEquals(Power.OFF, p(10, save = true))
        assertEquals(Power.OFF, p(5, charging = true, rules = r.copy(chargingFull = false)))
    }
    @Test fun heatAlwaysWins() { assertEquals(Power.SAVER, p(100, charging = true, heat = 3)); assertEquals(Power.OFF, p(100, charging = true, heat = 4)); assertEquals(Power.BALANCED, p(100, heat = 2)); assertEquals(Power.OFF, p(100, heat = 4, rules = r.copy(ignore = true))); assertEquals(Power.FULL, p(3, rules = r.copy(ignore = true))) }
    @Test fun thresholdsStayOrdered() { val n = BatteryRules(full = 10, balanced = 5, saver = 40).normalized(); assertTrue(n.saver <= n.balanced && n.balanced <= n.full); assertEquals(Power.OFF, p(39, rules = BatteryRules(10, 5, 40))) }
    @Test fun limitsShrinkWithPower() { val l = Power.entries.map { BatteryPolicy.limits(it, 8, 8000) }; assertTrue(l[0].maxModelMb > l[1].maxModelMb && l[1].maxModelMb > l[2].maxModelMb); assertEquals(0, l[3].threads); assertTrue(l[0].threads <= 6) }

    @Test fun fastestIsOnTop() {
        val l = Models.rank(Models.catalog, emptyMap(), 8, 8000, 4400); val f = l.filter { it.fits }; assertEquals(Models.catalog.filter { it.mb <= 4400 }.minByOrNull { it.active }!!.id, l.first().model.id); assertEquals(f.map { it.tps }.sortedDescending(), f.map { it.tps }); assertEquals(f, l.take(f.size)); assertEquals(1, l.count { it.recommended })
        val m = Models.rank(Models.catalog, mapOf("qwen3.5-2b" to 99.0), 8, 8000, 4400); assertEquals("qwen3.5-2b", m.first().model.id); assertTrue(m.first().measured)
        val small = Models.rank(Models.catalog, emptyMap(), 8, 4000, 1300); assertFalse(small.last().fits); assertTrue(small.first().fits)
    }
    @Test fun pickRespectsBatteryAndChoice() {
        val all = Models.catalog; fun pick(pw: Power, pr: Prefer = Prefer.AUTO, code: Boolean = false, fixed: String = "") = Models.pick(all, emptyMap(), 8, 12000, BatteryPolicy.limits(pw, 8, 12000), pw, pr, code, fixed)
        assertNull(pick(Power.OFF)); val quick = all.minByOrNull { it.active }!!.id; assertEquals(quick, pick(Power.SAVER)!!.id); assertEquals(quick, pick(Power.FULL, Prefer.FAST)!!.id); assertEquals(all.maxOf { it.quality }, pick(Power.FULL, Prefer.SMART)!!.quality)
        assertEquals("lfm2.5-1.2b", pick(Power.FULL, fixed = "lfm2.5-1.2b")!!.id); assertTrue(pick(Power.FULL)!!.quality >= 50); assertTrue(pick(Power.SAVER, fixed = "gemma4-e2b")!!.mb <= 1400)
        assertNull(Models.pick(emptyList(), emptyMap(), 8, 8000, BatteryPolicy.limits(Power.FULL, 8, 8000), Power.FULL, Prefer.AUTO, false))
    }
    @Test fun botPerTask() { assertEquals(PhoneBot.CODING, PhoneBot.pick("schrijf een python script")); assertEquals(PhoneBot.RESEARCH, PhoneBot.pick("Vergelijk deze twee telefoons")); assertEquals(PhoneBot.MAIN, PhoneBot.pick("Hoe laat eten we?")) }

    @Test fun sseSurvivesAnySplit() {
        val raw = ": hoi\r\nevent: delta\r\ndata: {\"text\":\"a\"}\r\n\r\ndata: een\ndata: twee\n\nevent: final\ndata: {}\n\n"
        for (n in 1..raw.length) { val got = mutableListOf<String>(); val s = SseParser { e, d -> got += "$e|$d" }; raw.chunked(n).forEach(s::feed); s.end(); assertEquals("stuk $n", listOf("delta|{\"text\":\"a\"}", "message|een\ntwee", "final|{}"), got) }
        val last = mutableListOf<String>(); SseParser { _, d -> last += d }.apply { feed("data: x"); end() }; assertEquals(listOf("x"), last)
    }

    @Test fun pairingLink() {
        val fp = "ab".repeat(32); val x = Pairing.parse("jarvis://pair?url=https%3A%2F%2F192.168.1.5%3A7700&code=abc-123&fp=$fp")!!
        assertEquals(listOf("https://192.168.1.5:7700"), x.urls); assertEquals("ABC123", x.code); assertEquals(fp, x.fp)
        assertEquals(2, Pairing.parse("jarvis://pair?url=https://10.0.0.2:7700,http://100.64.1.2:7700&code=ABC123&fp=$fp")!!.urls.size)
        for (bad in listOf("https://pair?code=ABC123", "jarvis://pair?code=ABC123", "jarvis://pair?url=https://a&code=1", "jarvis://pair?url=ftp://a:1&code=ABC123", "jarvis://pair?url=https://a:7700&code=ABC123&fp=zz")) assertNull(bad, Pairing.parse(bad))
    }
    @Test fun addresses() {
        assertEquals("https://192.168.1.10:7700", Pairing.address("192.168.1.10")); assertEquals("https://pc:7701", Pairing.address("pc:7701/")); assertEquals("https://jarvis.voorbeeld.nl:443", Pairing.address("https://jarvis.voorbeeld.nl")); assertNull(Pairing.address("a b")); assertNull(Pairing.address("https://user@host"))
        assertTrue(Pairing.plainAllowed("100.100.1.1")); assertTrue(Pairing.plainAllowed("pc.tail1.ts.net")); assertFalse(Pairing.plainAllowed("192.168.1.10")); assertFalse(Pairing.plainAllowed("100.1.1.1")); assertFalse(Pairing.plainAllowed("8.8.8.8")); assertTrue(Pairing.privateHost("192.168.1.10")); assertFalse(Pairing.privateHost("example.com"))
    }

    @Test fun sentences() {
        val s = SentenceSplitter(); val got = mutableListOf<String>(); "Dit is de eerste zin. Dit is bijv. de tweede! \n```js\nlet a = 1. ;\n```\n- **Laatste** punt".chunked(3).forEach { got += s.push(it) }; got += s.end()
        assertEquals(listOf("Dit is de eerste zin.", "Dit is bijv. de tweede!", "Laatste punt"), got)
    }
    @Test fun thinkingIsHidden() { for (n in 1..12) { val f = ThinkFilter(); val o = StringBuilder(); "<think>geheim < x</think>Hallo <b>jij</b>".chunked(n).forEach { o.append(f.push(it)) }; o.append(f.end()); assertEquals("Hallo <b>jij</b>", o.toString()) } }
    @Test fun phoneCommands() {
        fun tool(t: String) = Commands.match(t) as? PhoneCommand.Tool
        assertEquals(true, tool("Hey Jarvis, zet de zaklamp aan")!!.args["on"]); assertEquals(false, tool("zaklamp uit")!!.args["on"]); assertEquals(600, tool("zet een timer van 10 minuten")!!.args["seconds"]); assertEquals(300, tool("timer vijf minuten alsjeblieft")!!.args["seconds"])
        assertEquals(mapOf("hour" to 7, "minute" to 30), tool("zet de wekker om 7:30")!!.args); assertEquals("whatsapp", tool("open WhatsApp")!!.args["name"]); assertEquals("phone_battery", tool("hoeveel batterij heb ik nog?")!!.name)
        assertNull(tool("open de map downloads op mijn pc")); assertNull(tool("geef tips om mijn batterij te besparen")); assertNull(tool("schrijf een verhaal over een draak"))
    }
    @Test fun markdown() {
        val b = Markdown.blocks("# Kop\nTekst **vet**\nverder\n\n- een\n  - twee\n1. drie\n```kotlin\nval a = 1\n\n```\n| a | b |\n|---|---|\n| 1 | 2 |\n> citaat")
        assertEquals(listOf("Head", "Para", "Item", "Item", "Item", "Code", "Table", "Quote"), b.map { it.javaClass.simpleName }); assertEquals("val a = 1", (b[5] as Block.Code).code); assertEquals(2, (b[6] as Block.Table).rows.size); assertEquals(1, (b[3] as Block.Item).depth)
        assertEquals(1, Markdown.blocks("```\nnog open").size)
    }
    @Test fun modelFilesAreRecognised() {
        // Both names that the source really uses; the first is what made downloads fail in 1.0.0.
        assertTrue(Models.isModel("application/vnd.cncf.model.weight.v1.raw", 532517120)); assertTrue(Models.isModel("application/vnd.docker.ai.gguf.v3", 2147023008)); assertFalse(Models.isModel("application/vnd.docker.ai.mmproj", 841501856)); assertFalse(Models.isModel("application/vnd.docker.ai.license", 12624))
    }
    @Test fun batterySaverStillAllowsLocalAi() {
        val r = BatteryRules(); assertEquals(Power.BALANCED, BatteryPolicy.decide(BatteryState(96, false, true), r)); assertEquals(Power.SAVER, BatteryPolicy.decide(BatteryState(40, false, true), r)); assertEquals(Power.OFF, BatteryPolicy.decide(BatteryState(8, false, true), r))
    }
    @Test fun skillSentences() {
        val l = listOf(Trigger("weer", "nu", "weer in {stad}"), Trigger("eenheden", "om", "{aantal} {van} naar {naar}", setOf("aantal")))
        assertEquals(TriggerHit("weer", "nu", mapOf("stad" to "Den Bosch")), Triggers.match("Weer in Den Bosch?", l)); assertEquals("2.5", Triggers.match("2,5 km naar meter", l)!!.args["aantal"]); assertNull(Triggers.match("ik ga naar huis", l)); assertNull(Triggers.match("vertel iets over het weer", l))
    }
    @Test fun modelAnswers() { assertEquals("{\"a\":1}", Json.cut("Hier:\n```json\n{\"a\":1}\n```")); assertEquals("", Json.cut("niets")); assertEquals("actions.x = 1", Json.code("Tekst\n```js\nactions.x = 1\n```")) }
    @Test fun webText() {
        assertEquals("Kop\n\nEén & twee", Html.text("<nav>menu</nav><h1>Kop</h1><script>x()</script><p>E&eacute;n &amp; twee</p>"))
        val d = Html.duck("<a rel=\"nofollow\" class=\"result__a\" href=\"//duckduckgo.com/l/?uddg=https%3A%2F%2Fknmi.nl%2F&amp;rut=1\"><b>KNMI</b> weer</a><a class=\"result__snippet\" href=\"x\">Het weer</a>"); assertEquals(1, d.size); assertEquals("https://knmi.nl/", d[0].second); assertEquals("KNMI weer", d[0].first); assertEquals("Het weer", d[0].third)
    }
    @Test fun everyToolBelongsToOneChoice() {
        for (t in listOf("phone_timer", "phone_open_app", "setting_change", "contacts_search", "calendar_add", "location", "web_read", "file_write", "skill_make", "app_make", "github_repos", "automation_create", "server_run", "computer_run")) assertEquals(t, 1, Areas.all.count { it.has(t) })
        assertTrue(Areas.free("memory_save")); assertNull(Areas.of("iets_nieuws")); assertEquals(Areas.all.size, Areas.all.map { it.id }.toSet().size)
    }

    private fun gate(vararg parts: Pair<Int, Double>): Pair<SpeechGate.Step, Int> { val g = SpeechGate(); var n = 0; for ((k, v) in parts) repeat(k) { n++; val s = g.push(v); if (s != SpeechGate.Step.GO) return s to n }; return SpeechGate.Step.GO to n }
    @Test fun recordingStopsAfterSpeech() {
        assertEquals(SpeechGate.Step.END to 34, gate(5 to 60.0, 20 to 3000.0, 30 to 60.0)); assertEquals(SpeechGate.Step.NOTHING, gate(100 to 60.0).first)
        assertEquals("ventilator", SpeechGate.Step.NOTHING, gate(100 to 1000.0).first); assertEquals("praten bij een ventilator", SpeechGate.Step.END to 34, gate(5 to 1000.0, 20 to 5000.0, 30 to 1000.0)); assertEquals("meteen praten", SpeechGate.Step.END, gate(15 to 4000.0, 30 to 100.0).first)
    }
    @Test fun voiceKeepsTheLanguage() {
        assertTrue(Tongue.english("Timer set.", false)); assertTrue(Tongue.english("Volume 30%.", true)); assertFalse(Tongue.english("Volume 30%.", false)); assertFalse(Tongue.english("De timer staat aan.", true)); assertTrue(Tongue.english("The lights are on.", false))
        assertEquals("Het is 20 graden buiten", Tongue.spoken("Het is 20°C buiten \uD83D\uDE00", false)); assertEquals("It is 5 degrees", Tongue.spoken("It is 5° ✅", true)); assertEquals("Dat kost € 5", Tongue.spoken("Dat kost € 5", false))
    }

    @Test fun spokenTimes() {
        for ((t, w) in listOf("zet de wekker om half 8" to "7:30", "wekker om half acht" to "7:30", "zet een wekker om 10 over 7" to "7:10", "wekker om kwart voor 8" to "7:45", "wekker om kwart over zeven" to "7:15", "wekker om 5 voor half 9" to "8:25", "wekker om tien over half negen" to "8:40", "zet de wekker op 7 uur 30" to "7:30", "wekker 06:45" to "6:45", "wekker om 7 uur 's avonds" to "19:00", "maak me morgen om zes uur wakker" to "6:00", "wekker om een uur 's nachts" to "1:00", "wekker om half een" to "0:30", "set an alarm for half past seven" to "7:30", "set an alarm for 7 pm" to "19:00", "alarm at quarter to six" to "5:45", "set an alarm for twenty five past six" to "6:25", "zet de wekker van 7 uur uit" to null, "wekker elke maandag om 7 uur" to null, "hoe laat staat mijn wekker" to null, "wekker over 10 minuten" to null))
            assertEquals(t, w, Times.alarm(t)?.let { (h, m) -> "%d:%02d".format(h, m) })
        for ((t, w) in listOf("zet een timer van 1 uur en 30 minuten" to 5400, "timer van vijf minuten" to 300, "timer van anderhalf uur" to 5400, "timer van een half uur" to 1800, "timer van een kwartier" to 900, "timer van drie kwartier" to 2700, "timer 5 minuten en 30 seconden" to 330, "zet over vijfentwintig minuten een timer" to 1500, "set a timer for an hour" to 3600, "timer for half an hour" to 1800, "set a timer for twenty five minutes" to 1500, "stop de timer van 5 minuten" to null, "zet een timer" to null))
            assertEquals(t, w, Times.timer(t))
    }
    @Test fun volumeAndMusicWithoutAi() {
        fun f(t: String) = (Commands.match(t) as? PhoneCommand.Tool)?.let { it.name + it.args.values.first() }
        assertEquals("phone_volume30", f("Jarvis, zet het volume op 30%")); assertEquals("phone_volume30", f("Zet het media volume op 30%")); assertEquals("phone_mediavolgende", f("Volgende nummer.")); assertEquals("phone_mediaplay-pauze", f("pauzeer de muziek")); assertNull(f("zet het volume van de pc op 30%"))
    }
    @Test fun longTextIsSpokenInParts() {
        val s = SentenceSplitter(); val word = "woord ".repeat(200); val l = s.push(word) + s.end(); assertTrue(l.size > 3); assertTrue(l.all { it.length <= 320 }); assertEquals(word.trim(), l.joinToString(" "))
        val c = SentenceSplitter(); assertEquals(listOf("Een.", "twee"), listOf(1).flatMap { c.push("Een.\ntwee") + c.end() }); val x = SentenceSplitter(); assertTrue((x.push("a".repeat(5000)) + x.end()).all { it.length <= 1000 })
    }
    @Test fun volumeRoundsAndStaysAudible() { assertEquals(listOf(0, 1, 5, 8, 15), listOf(0, 2, 30, 50, 100).map { Loud.step(15, it) }) }
    @Test fun conversationKeepsWholePairs() {
        fun u(t: String) = Turns.Said("user", t)
        fun a(t: String, bad: Boolean = false) = Turns.Said("assistant", t, bad)
        fun show(l: List<Turns.Said>) = l.joinToString("|") { it.text }
        assertEquals("1|A|3|C", show(Turns.pairs(listOf(a("los"), u("1"), a("A"), u("2"), a("fout", true), u("3"), a("C"), u("open")), 10))); assertEquals("3|C", show(Turns.pairs(listOf(u("1"), a("A"), u("3"), a("C")), 1)))
        assertEquals(null, Tongue.again("nl", "en")); assertEquals(null, Tongue.again("<|en|>", "nl")); assertEquals("nl", Tongue.again("af", "en")); assertEquals("en", Tongue.again("ja", "en"))
        assertEquals("", Turns.heard(" Ondertitels ingediend door de Amara.org gemeenschap")); assertEquals("", Turns.heard("[Muziek]")); assertEquals("zet muziek aan", Turns.heard("zet muziek aan"))
    }
}
