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
    private val wifi = Link(true, false, true); private val cell = Link(false, true, true); private val none = Link(false, false, false)
    private fun way(l: Link, route: String = "auto", pr: Prefer = Prefer.AUTO, more: Boolean = false, pc: Boolean = false, up: Boolean = false, on: Boolean = l.net, ph: Boolean = true) = Route.order(route, pr, l, more, pc, up, on, ph)
    @Test fun wifiChoosesOnlineAndWithoutItThePhone() {
        assertEquals(listOf("online", "phone"), way(wifi)); assertEquals(listOf("phone"), way(none)); assertEquals(listOf("phone", "online"), way(cell)); assertEquals(listOf("online", "phone"), way(cell, more = true))
        assertEquals(listOf("online", "phone"), way(wifi, pr = Prefer.FAST)); assertEquals(listOf("phone", "online"), way(wifi, pr = Prefer.LOCAL)); assertEquals(listOf("online", "phone"), way(cell, pr = Prefer.ONLINE))
        assertEquals(listOf("online"), way(cell, ph = false)); assertEquals(listOf("phone"), way(wifi, "phone")); assertEquals(listOf("online"), way(wifi, "online")); assertEquals(emptyList<String>(), way(none, "online"))
        assertEquals(listOf("pc", "online", "phone"), way(wifi, pc = true, up = true)); assertEquals(listOf("online", "phone", "pc"), way(wifi, pc = true)); assertEquals(emptyList<String>(), way(none, ph = false))
    }
    @Test fun onlyTickedAndReachableOnlineAiIsUsed() {
        val a = Source("p1", "Groq", "https://api.groq.com/openai/v1", "x"); val b = Source("b", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "y", false); val home = Source("c", "FreeLLMAPI", "http://192.168.1.5:3001/v1", "auto"); val tail = Source("d", "Thuis", "http://100.101.1.2:3001/v1", ""); val all = listOf(a, b, home, tail)
        fun ids(l: Link, tired: Set<String> = emptySet()) = Route.usable(all, l) { it in tired }.map { it.id }
        assertEquals(listOf("p1", "c", "d"), ids(wifi)); assertEquals(listOf("p1", "d"), ids(cell)); assertEquals(emptyList<String>(), ids(none)); assertEquals(listOf("c", "d"), ids(Link(true, false, false)))
        assertEquals(listOf("c", "d", "p1"), ids(wifi, setOf("p1"))); assertEquals(listOf("p1", "c", "d"), ids(cell.copy(vpn = true))); assertTrue(home.free && tail.free && !a.free); assertEquals("provider", a.secret); assertEquals("provider.c", home.secret); assertEquals("192.168.1.5", home.host)
    }
    @Test fun aUsableModelIsSuggested() {
        assertEquals("auto", Route.suggest(listOf("gpt-4o", "auto"))); assertEquals("models/gemini-2.5-flash", Route.suggest(listOf("models/gemini-2.5-pro", "models/gemini-2.5-flash", "models/gemini-2.5-flash-image", "models/gemini-2.5-flash-preview-tts"))); assertEquals("mistral-small-latest", Route.suggest(listOf("codestral-latest", "mistral-small-latest"))); assertEquals("", Route.suggest(emptyList())); assertEquals("iets", Route.suggest(listOf("iets")))
        assertTrue(Route.known.all { it.url.startsWith("https://") || Pairing.privateHost(Source("", "", it.url, "").host) }); assertEquals(Route.known.size, Route.known.map { it.name }.distinct().size)
    }
    @Test fun updatesAreFoundAndPicked() {
        assertTrue(Updates.newer("1.0.10", "1.0.9")); assertTrue(Updates.newer("v2.0.0", "1.9.9")); assertFalse(Updates.newer("1.0.4", "1.0.4")); assertFalse(Updates.newer("1.0.3", "1.0.4")); assertFalse(Updates.newer("", "1.0.4")); assertFalse(Updates.newer("nieuw", "1.0.4")); assertEquals("1.0.4", Updates.clean("v1.0.4"))
        fun f(n: String, u: String = "https://github.com/x/$n") = Updates.File(n, u, 1, "")
        assertEquals("JARVIS-1.0.4-installeren.apk", Updates.pick(listOf(f("install.sh"), f("JARVIS-1.0.4.apk"), f("JARVIS-1.0.4-installeren.apk"), f("JARVIS-1.0.4-win-x64.exe")))!!.name)
        assertNull(Updates.pick(listOf(f("JARVIS-test.apk"), f("anders.apk"), f("JARVIS-1.apk", "http://x/y")))); assertNull(Updates.pick(emptyList()))
        assertEquals("https://voorbeeld.nl/a", Updates.page("https://voorbeeld.nl/a")); for (u in listOf("", "http://voorbeeld.nl", "javascript:alert(1)", "intent://x", "https://a b")) assertEquals(Updates.PAGE, Updates.page(u)); assertEquals(Updates.PAGE, Updates.page(Updates.PAGE))
    }
    @Test fun smartHomeByVoice() {
        fun c(t: String) = (Commands.find(t) as? PhoneCommand.Tool)?.takeIf { it.name == "home_control" }?.args
        assertEquals("turn_on", c("Jarvis, doe de lamp in de woonkamer aan")!!["action"]); assertEquals("turn_off", c("zet de keukenlamp uit")!!["action"]); assertEquals("turn_off", c("doe het licht uit")!!["action"]); assertEquals("turn_on", c("turn on the kitchen light")!!["action"])
        assertEquals("open_cover", c("open de gordijnen")!!["action"]); assertEquals("close_cover", c("doe het rolluik dicht")!!["action"]); assertEquals("20", c("zet de verwarming op 20 graden")!!["value"])
        for (t in listOf("zet de zaklamp aan", "zet wifi uit", "doe de computer uit", "open camera", "zet een timer van 5 minuten", "doe maar aan")) assertNull(t, c(t))
        val all = listOf(Home.Entity("light.woonkamer", "Woonkamer", "off"), Home.Entity("light.keuken", "Keuken lamp", "off"), Home.Entity("switch.koffie", "Koffiezetapparaat", "off"), Home.Entity("lock.voordeur", "Voordeur", "locked"))
        assertEquals(listOf("light.woonkamer"), Home.find("de lamp in de woonkamer", all).map { it.id }); assertEquals(listOf("light.keuken"), Home.find("de keukenlamp", all).map { it.id }); assertEquals(2, Home.find("alle lampen", all).size); assertEquals("om te vragen welke", 2, Home.find("het licht", all).size); assertTrue(Home.find("de lamp op zolder", all).isEmpty())
        assertTrue(Home.sensitive("lock", "unlock")); assertTrue(Home.sensitive("cover", "open_cover")); assertFalse(Home.sensitive("light", "turn_on"))
        for (u in listOf("http://192.168.1.5:8123", "http://homeassistant.local:8123", "http://100.101.2.3:8123", "https://huis.example.com", "http://nas:8123")) assertTrue(u, Home.safeAddress(u)); for (u in listOf("http://huis.example.com", "http://8.8.8.8:8123", "ftp://x", "http://a@evil.com", "")) assertFalse(u, Home.safeAddress(u))
    }
    @Test fun containersByVoice() {
        fun c(t: String) = (Commands.find(t) as? PhoneCommand.Tool)?.takeIf { it.name.startsWith("server_container") }
        assertEquals("restart", c("herstart container nginx")!!.args["action"]); assertEquals("nginx", c("herstart de nginx container")!!.args["name"]); assertEquals("stop", c("stop docker plex")!!.args["action"]); assertEquals("server_containers", c("welke containers draaien er")!!.name); assertNull(c("stop de muziek"))
        val n = listOf("nginx-proxy", "plex", "homeassistant", "db_1", "db_2"); assertEquals(listOf(1), Home.match("plex", n)); assertEquals(listOf(2), Home.match("home assistant", n)); assertEquals(listOf(3, 4), Home.match("db", n)); assertEquals(listOf(0), Home.match("nginx", n)); assertTrue(Home.match("bestaatniet", n).isEmpty())
    }
    @Test fun onlyFinishedCommandsGoEarly() {
        for (t in listOf("hoe laat is het", "doe de keukenlamp aan", "zet de zaklamp uit")) assertTrue(t, Commands.finished(t))
        for (t in listOf("hoe laat", "zet de zaklamp", "herstart container ng", "zet een timer van 5", "vertel een verhaal")) assertFalse(t, Commands.finished(t))
    }
    @Test fun softVoicesAreHeard() {
        assertEquals(1f, Gain.of(32000), 0f); assertEquals(8f, Gain.of(500), 0f); assertEquals(2.9f, Gain.of(10000), 0.01f); assertEquals(1f, Gain.of(0), 0f)
        val g = SpeechGate(); repeat(5) { g.push(60.0) }; repeat(10) { g.push(230.0) }; assertTrue("zacht praten telt", g.voiced >= 8)
    }
    @Test fun timeAgoInTheLanguageOfTheApp() { val n = 1_000_000_000L; assertEquals("zojuist", Ago.text(n, n, true)); assertEquals("1 minuut geleden", Ago.text(n - 90_000, n, true)); assertEquals("3 uur geleden", Ago.text(n - 3 * 3_600_000, n, true)); assertEquals("2 days ago", Ago.text(n - 2 * 86_400_000, n, false)) }
    @Test fun arenaQuestionsAreTheSameForBothFighters() {
        val a = Arena.set(42, 3, 12, listOf("rekenen", "logica", "woorden")); val b = Arena.set(42, 3, 12, listOf("rekenen", "logica", "woorden")); assertEquals(a.map { it.q to it.a }, b.map { it.q to it.a }); assertNotEquals(a.map { it.q }, Arena.set(43, 3, 12, emptyList()).map { it.q })
        for (seed in 0 until 300) for (l in 1..5) for (q in Arena.set(seed, l, 3, emptyList())) { assertTrue(q.q, q.a.isNotBlank() && q.how.isNotBlank()); assertTrue("${q.q} -> ${q.a}", Arena.correct(q.a, q.a)) ; assertTrue(q.how + " / " + q.a, Arena.correct(q.a, "Antwoord: ${q.a}")) }
        for ((q, want) in listOf("Hoeveel is 7 x 8?" to 56)) assertTrue(q, Arena.correct(want.toString(), "7 x 8 = 56."))
        assertFalse(Arena.correct("56", "54")); assertTrue(Arena.correct("1200", "Dat is 1.200")); assertFalse(Arena.correct("peer", "appel, peer, banaan of kers, dat weet ik eigenlijk niet zeker hoor")); assertFalse(Arena.correct("Sam", "Noor")); assertTrue(Arena.correct("Sam", "Sam."))
    }
    @Test fun arenaLessonsNeverGiveTheAnswerAway() {
        val l = Arena.set(1, 2, 9, listOf("rekenen")); val q = l[3]; val e = Arena.examples(q, l); assertEquals(4, e.size); assertTrue(e.none { it.q == q.q }); assertTrue(Arena.examples(Arena.set(2, 1, 1, listOf("woorden"))[0], l).isEmpty())
    }
    @Test fun arenaCardsAndLevels() {
        val c = Arena.Card(99, 4, 10, listOf("logica", "rekenen"), 7, 120, "Mijn|model"); val t = Arena.write(c); val r = Arena.read("kijk: $t !")!!; assertEquals(listOf(99, 4, 10, 7, 120), listOf(r.seed, r.level, r.count, r.score, r.seconds)); assertEquals("Mijn model", r.name); assertEquals(c.cats, r.cats)
        assertNull(Arena.read(t.dropLast(3) + "AAA")); assertNull(Arena.read("hallo")); assertNull(Arena.read("JARVIS-KAART:!!!!"))
        assertEquals(1, Arena.winner(8, 100, 7, 50)); assertEquals(-1, Arena.winner(5, 100, 5, 50)); assertEquals(0, Arena.winner(5, 50, 5, 50))
        assertEquals(1, Arena.level(0)); assertEquals(2, Arena.level(100)); assertEquals(3, Arena.level(300)); assertEquals("Leider", Arena.rank(25, true)); assertEquals(Arena.QUESTS.size, Arena.QUESTS.map { it.id }.toSet().size)
    }
    @Test fun levelsOpenThingsAndRepeatingStopsPaying() {
        assertEquals(5, Arena.reward("chat", 1)); assertEquals(0, Arena.reward("chat", 21)); assertEquals(40, Arena.reward("skill", 1)); assertEquals(0, Arena.reward("correct", 1))
        assertEquals(listOf(2, 3, 3, 4, 4, 5), (1..6).map { Arena.hardest(it) }); assertEquals(1, Arena.BOSSES.count { it.from <= 1 }); assertEquals(3, Arena.BOSSES.count { it.from <= 5 }); assertTrue(Arena.BOSSES.all { b -> Arena.STEPS.any { it.level == b.from } }); assertEquals("JARVIS Ultimate", Arena.rank(0, true, 10))
    }
    @Test fun ownAiStartsDumbAndLearns() {
        val r = kotlin.random.Random(7)
        for (tr in MyAI.TRICKS) repeat(60) { val q = MyAI.example(tr, r); assertEquals(tr.id, MyAI.trickOf(q.q)?.id); assertNull(q.q, MyAI.answer(q.q, emptyList(), emptyMap())); assertNull(MyAI.answer(q.q, emptyList(), mapOf(tr.id to 4))); assertEquals(q.q, q.a, MyAI.answer(q.q, emptyList(), mapOf(tr.id to 5))); val c = MyAI.choices(q, r); assertEquals(q.q, 4, c.size); assertEquals(1, c.count { it == q.a }) }
        val f = listOf(MyAI.Fact("Hoe heet mijn hond", "Bobbie"), MyAI.Fact("Hoeveel is 2 + 2", "4")); assertEquals("Bobbie", MyAI.answer("hoe heet mijn hond?", f, emptyMap())); assertNull(MyAI.answer("hoe heet mijn kat", f, emptyMap())); assertNull("andere getallen", MyAI.answer("Hoeveel is 2 + 3", f, emptyMap()))
        assertTrue(Arena.GIFTS.keys.all { l -> Arena.STEPS.any { it.level == l } })
    }
    @Test fun theGameIsReallyLearned() {
        fun losses(t: Tic, r: kotlin.random.Random): Int { var lost = 0; for (n in 0 until 400) { val copy = Tic(HashMap(t.memory.mapValues { it.value.copyOf() })); if (copy.train(r, n % 2 == 0) == -1) lost++ }; return lost }
        val t = Tic(); val before = losses(t, kotlin.random.Random(1)); val r = kotlin.random.Random(2); for (n in 0 until 6000) t.train(r, n % 2 == 0); val after = losses(t, kotlin.random.Random(1))
        println("nadeel voor $before, na $after van 400"); assertTrue("voor $before, na $after", after * 2 < before); assertEquals(6000, t.games)
        assertEquals('X', Tic.winner("XXX......")); assertEquals('=', Tic.winner("XOXXOOOXX")); assertNull(Tic.winner(Tic.EMPTY))
    }
    @Test fun ownAiGrows() {
        assertEquals("Ei", MyAI.stage(0).nl); assertEquals("Baby", MyAI.stage(MyAI.points(mapOf("plus" to 3), 0)).nl); assertEquals("Genie", MyAI.stage(MyAI.points(MyAI.TRICKS.associate { it.id to 99 }, 20)).nl); assertEquals(5, MyAI.points(mapOf("plus" to 50), 0))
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

    @Test fun volgtDeTaalVanDeGebruiker() { for (x in listOf("wat is de teit", "ik heb dyslexie", "zet de zaklamp aan", "Fix nu alle fout, doe het goed", "hoe laat is het", "open youtube en zoek een film")) assertEquals(x, "nl", Tongue.sure(x))
        for (x in listOf("ok", "youtube", "open camera", "Jarvis", "stop")) assertNull(x, Tongue.sure(x)); assertEquals("en", Tongue.sure("what is the time and how do you do this")) }
    @Test fun stilteKostGeenRekenwerk() { val h = Hush(); repeat(60) { h.push(60.0) }; assertFalse("stil", h.push(60.0)); assertTrue("zacht woord", h.push(300.0)); repeat(14) { assertTrue("net daarna", h.push(60.0)) }; repeat(5) { h.push(60.0) }; assertFalse(h.push(60.0))
        val fan = Hush(); repeat(400) { fan.push(900.0) }; assertFalse("ventilator", fan.push(900.0)); assertTrue("praten bij een ventilator", fan.push(2500.0)) }
    private fun gate(vararg parts: Pair<Int, Double>): Pair<SpeechGate.Step, Int> { val g = SpeechGate(); var n = 0; for ((k, v) in parts) repeat(k) { n++; val s = g.push(v); if (s != SpeechGate.Step.GO) return s to n }; return SpeechGate.Step.GO to n }
    @Test fun recordingStopsAfterSpeech() {
        assertEquals(SpeechGate.Step.END to 33, gate(5 to 60.0, 20 to 3000.0, 30 to 60.0)); assertEquals(SpeechGate.Step.NOTHING, gate(100 to 60.0).first)
        assertEquals("ventilator", SpeechGate.Step.NOTHING, gate(100 to 1000.0).first); assertEquals("praten bij een ventilator", SpeechGate.Step.END to 33, gate(5 to 1000.0, 20 to 5000.0, 30 to 1000.0)); assertEquals("meteen praten", SpeechGate.Step.END, gate(15 to 4000.0, 30 to 100.0).first)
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
    @Test fun misspelledAndMisheardCommands() {
        fun f(t: String) = (Commands.find(t) as? PhoneCommand.Tool)?.let { it.name + it.args.values.joinToString("") }
        for ((t, w) in listOf("zte de zaklmp ana" to "phone_flashlighttrue", "Zet een teamer op 10 minuten." to "phone_timer600", "zet timmer op 5 minuutjes" to "phone_timer300", "Open jouw tube." to "phone_open_appjouw tube", "opne whats app" to "phone_open_appwhatsapp", "Hoeveel batterijen heb ik nog?" to "phone_battery", "hoeveel baterij nog" to "phone_battery", "Zet het volum wat zachter." to "phone_volume-20", "zet het gelid harder" to "phone_volume20", "muziek een beetje zachter" to "phone_volume-20"))
            assertEquals(t, w, f(t))
        for ((t, w) in listOf("zet de saklamb aan" to "phone_flashlighttrue", "hoeveel dadderei nog" to null, "hoeveel badderij nog" to "phone_battery", "zet de foluume op 30" to "phone_volume30", "zet tiemer op 5 minuten" to "phone_timer300", "ik heb dyslexie" to "setting_changejarvis_easy_readingaan", "ik ben dislectisch" to "setting_changejarvis_easy_readingaan", "zet makkelijk lezen uit" to "setting_changejarvis_easy_readinguit")) assertEquals(t, w, f(t))
        for (t in listOf("Hoe laat is it?", "Who laat is it?", "hoe laat is het", "Wat is de tijd?", "Jarvis, wat is de tijd?", "What is the tijd?", "wat is de teit", "weet je hoe laat het is")) assertTrue(t, (Commands.find(t) as? PhoneCommand.Say)?.text?.startsWith("Het is ") == true)
        for (t in listOf("vertel een verhaal over een timmerman", "ik ben wakker", "schrijf een brief aan mijn oma", "wat is een goede film", "harder werken helpt niet", "maak een app met een rekenmachine")) assertNull(t, Commands.find(t))
        val apps = listOf("YouTube", "YouTube Music", "Spotify", "WhatsApp", "Instellingen", "Netflix", "Maps")
        assertEquals("YouTube", Mend.best("jouw tube", apps)?.let { apps[it] }); assertEquals("YouTube", Mend.best("joe tube", apps)?.let { apps[it] }); assertEquals("YouTube", Mend.best("jouw tupe", apps)?.let { apps[it] }); assertEquals("Spotify", Mend.best("spotifai", apps)?.let { apps[it] }); assertEquals("Netflix", Mend.best("net flikx", apps)?.let { apps[it] }); assertNull(Mend.best("rekenmachine", apps))
    }
    @Test fun learnsAboutTheUserAndFromMistakes() {
        assertEquals("Ik hou van pizza", Know.fact("ik hou van pizza")); assertEquals("Mijn hond heet Bello", Know.fact("Mijn hond heet Bello")); assertEquals("Ik op dinsdag sport", Know.fact("Onthoud dat ik op dinsdag sport")); assertEquals("My birthday is in May", Know.fact("my birthday is in May"))
        for (t in listOf("ik heb een vraag", "mijn telefoon is leeg?", "onthoud dat mijn wachtwoord geheim123 is", "zet een timer", "ik wil een app maken")) assertNull(t, Know.fact(t))
        assertEquals("Sam", Know.name("ik heet Sam")); assertNull(Know.name("noem me een getal")); assertTrue(Know.aboutMe("wat weet je over mij")); assertTrue(Know.aboutMe("Hoe heet ik?")); assertFalse(Know.aboutMe("wat is het weer"))
        assertEquals("open de camera", Know.meant("Nee, ik bedoel open de camera.")); assertEquals("bel mijn broer", Know.meant("nee ik zei bel mijn broer")); assertNull(Know.meant("ik zei gisteren iets tegen mama")); assertNull(Know.meant("nee")); assertNull(Know.meant("wat bedoel je")); assertNull(Know.meant("ik wil slapen"))
        val l = listOf(Know.Lesson("doe de kamera aan het", "open de camera"), Know.Lesson("zet hem op 10", "zet de timer op 10 minuten")); assertEquals("open de camera", Know.learned("Doe de camera aan het.", l)); assertEquals("zet de timer op 10 minuten", Know.learned("zet hem op 10", l)); assertNull(Know.learned("zet hem op 20", l)); assertNull(Know.learned("doe de lamp uit", l))
        val w = Know.read(Know.write(l[0]))!!; assertEquals(l[0].said, w.said); assertEquals(l[0].meant, w.meant)
    }
    @Test fun backgroundSoundsAreIgnored() {
        for (t in listOf("Uh.", "Hmm", "mmm", "Oh", "eh, uh", "K")) assertEquals(t, "", Turns.heard(t)); for (t in listOf("Ja", "Nee.", "Oké", "hoe laat is het")) assertEquals(t, t, Turns.heard(t))
        assertTrue("na een tik altijd", Turns.mine("zacht gezegd", 200.0, 3000.0, false)); assertFalse("televisie", Turns.mine("en dan nu het nieuws", 900.0, 3000.0, true)); assertTrue(Turns.mine("en morgen?", 2500.0, 3000.0, true)); assertTrue("bij naam", Turns.mine("jarvis wat zei je", 900.0, 3000.0, true)); assertFalse(Turns.mine("", 3000.0, 3000.0, true))
    }
    @Test fun itsNameIsHeardInOneBreath() {
        assertEquals("hoe laat is het?", Turns.called("Jarvis, hoe laat is het?")); assertEquals("zet de lamp aan.", Turns.called("Hey Jarvis zet de lamp aan.")); assertEquals("", Turns.called("Jarvis!")); assertEquals("", Turns.called("Hé Jarvis."))
        for (n in listOf("Jofisch", "Joues", "Jervis", "Jorfis", "Yardis", "Jörfisch", "Yarvis", "Jafis", "Jarfis", "Jvis", "Jartvis")) assertEquals(n, "wat is de tijd?", Turns.called("$n, wat is de tijd?")); assertEquals("wat is de tijd?", Turns.called("Jarf is wat is de tijd?"))
        for (t in listOf("Ik ga morgen naar de markt.", "Jeroen is er al.", "Jaren geleden was dit een school.", "Jullie zijn laat", "Jas aan", "Jawel hoor", "Ja, dus wat gaan we doen?", "")) assertNull(t, Turns.called(t))
        assertNull(Turns.called("Jarvis, hoe laat is het?", true)); assertEquals("hoe laat is het?", Turns.called("Hey Jarvis, hoe laat is het?", true)); assertNull("te laat in de zin", Turns.called("ik vertelde gisteren aan iedereen die daar was over Jarvis"))
        val g = SpeechGate(); fun f(v: Double, n: Int): SpeechGate.Step { var s = SpeechGate.Step.GO
            repeat(n) { if (s == SpeechGate.Step.GO) s = g.push(v) }
            return s }
        f(50.0, 4); f(3000.0, 6); g.patient = true; assertEquals("alleen de naam: wachten", SpeechGate.Step.GO, f(50.0, 30)); f(3000.0, 8); g.patient = false; assertEquals(SpeechGate.Step.END, f(50.0, 11))
        assertEquals("setting_change{what=jarvis_bubble, value=uit}", (Commands.find("verberg het logo") as PhoneCommand.Tool).let { it.name + it.args }); assertEquals("aan", (Commands.find("laat het logo zien") as PhoneCommand.Tool).args["value"])
    }
    @Test fun butlerVoiceStaysClean() {
        val s = FloatArray(22050) { (0.5 * Math.sin(it * 2 * Math.PI * 200 / 22050)).toFloat() }; val o = Butler.shape(s, 22050); assertTrue(o.size > s.size); assertTrue(o.all { it.isFinite() && Math.abs(it) <= 0.95f }); assertTrue(o.maxOf { Math.abs(it) } > 0.4f); assertEquals(0, Butler.shape(FloatArray(0), 22050).size)
    }
    @Test fun tarIsReadCompletely() {
        fun head(n: String, z: Int, type: Char) = ByteArray(512).also { h -> n.toByteArray().copyInto(h); String.format("%011o", z).toByteArray().copyInto(h, 124); h[156] = type.code.toByte() }
        val a = ByteArray(700) { it.toByte() }; val raw = head("x/", 0, '5') + head("x/a.txt", 700, '0') + a + ByteArray(324) + head("x/b.txt", 3, '0') + "abc".toByteArray() + ByteArray(509) + ByteArray(1024); val got = HashMap<String, java.io.ByteArrayOutputStream>()
        Tar.each(raw.inputStream()) { n, z -> assertTrue(z > 0); java.io.ByteArrayOutputStream().also { got[n] = it } }
        assertEquals(setOf("a.txt", "b.txt"), got.keys); assertArrayEquals(a, got["a.txt"]!!.toByteArray()); assertEquals("abc", got["b.txt"].toString())
    }
    @Test fun theAnswerStartsSooner() {
        val s = SentenceSplitter(); assertEquals(listOf("Het wordt morgen een mooie dag,"), s.push("Het wordt morgen een mooie dag, met in de middag veel zon en")); assertEquals(listOf("met in de middag veel zon en wind, en geen regen."), s.push(" wind, en geen regen. "))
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
    @Test fun onlyDutchAndEnglish() {
        assertTrue(Script.foreign("Джа эй Джарферс, воду я.")); assertTrue(Script.foreign("καλημέρα")); assertTrue(Script.foreign("你好")); for (t in listOf("Hé, café één € 5,00 – “ja” 🙂", "Hoe laat is het?", "naïef, coördinatie", "")) assertFalse(t, Script.foreign(t))
        assertTrue(Script.allowed("vertaal hallo in het Russisch")); assertFalse(Script.allowed("hoe laat is het"))
        // One number per piece, starting after four other bytes.
        val b = ByteArray(4 + 4 * 5); assertEquals(2, Script.close(b, 4, "▁de 0\nЯ 1\né 2\nł 3\n<blk> 4")); val f = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN); assertEquals(listOf(0f, -1000f, 0f, -1000f, 0f), (0..4).map { f.getFloat(4 + 4 * it) })
    }
    @Test fun oldTalkIsForgotten() {
        val m = 60_000L; val l = listOf(Turns.Said("user", "oud", at = 0), Turns.Said("assistant", "OUD", at = m), Turns.Said("user", "Джа эй", at = 60 * m), Turns.Said("assistant", "Привет", at = 61 * m), Turns.Said("user", "nieuw", at = 62 * m), Turns.Said("assistant", "NIEUW", at = 63 * m))
        fun show(now: Long) = Turns.pairs(Turns.recent(l, now, 10 * m), 4).joinToString("|") { it.text }
        assertEquals("nieuw|NIEUW", show(65 * m)); assertEquals("", show(90 * m))
    }
    @Test fun nothingIsMadeUp() {
        for (q in listOf("Wie won gisteren de wedstrijd van Ajax?", "wat is het weer morgen", "Wat is het laatste nieuws?", "wie heeft gisteren de wedstrijd gewonnen", "hoe warm wordt het")) assertTrue(q, Honest.live(q)); for (q in listOf("Wat eet een egel?", "ben ik er weer", "doe het weer", "hoe laat is het", "wat is de hoofdstad van Frankrijk")) assertFalse(q, Honest.live(q))
        for (s in listOf("Ik heb al een alarm gepland voor morgen om 08:00 uur.", "Ik heb een alarm gezet voor morgen om 07:00 uur.", "Ik zet een alarm in voor morgenochtend.", "Het alarm is ingesteld.", "I have set an alarm for you.")) assertTrue(s, Honest.claims(s))
        for (s in listOf("Ik kan geen alarm zetten.", "Voor welke tijd wilt u het alarm instellen?", "Alexander Graham Bell heeft de telefoon uitgevonden.", "Ik heb het niet gedaan.", "Ik heb je begrepen.")) assertFalse(s, Honest.claims(s))
        fun run(foreign: Boolean, acted: Boolean, vararg d: String): String { val o = StringBuilder(); val g = Guard(foreign, true, true, { acted }) { o.append(it) }; d.forEach(g::push); g.end(); assertEquals(o.toString().trim(), g.text); return g.text }
        assertEquals("Goed. Het is 5 graden.", run(false, false, "Go", "ed. Het is", " 5 graden.")); assertEquals("Het alarm is gezet.", run(false, true, "Het alarm is gezet."))
        assertEquals("Dat is nog niet gedaan. Zeg het nog eens, met alles erbij.", run(false, false, "Ik heb een alarm gezet. ", "Het alarm is ingesteld.")); assertEquals("Dit is een zin die blijft hangen.", run(false, false, "Dit is een zin die blijft hangen. Dit is een zin die blijft hangen. "))
        try { run(false, false, "При"); fail() } catch (_: Guard.Wrong) {}; assertEquals("Привет", run(true, false, "Привет"))
    }
    @Test fun speedAndOfflineByVoice() {
        fun c(t: String) = Commands.find(t)?.let { (it as? PhoneCommand.Tool)?.args?.toString() }
        assertEquals("{what=jarvis_offline, value=aan}", c("Jarvis, werk offline")); assertEquals("{what=jarvis_offline, value=aan}", c("doe alles offline")); assertEquals("{what=jarvis_offline, value=uit}", c("ga weer online")); assertEquals("{what=jarvis_offline, value=aan}", c("gebruik lokale ai")); assertEquals("{what=jarvis_offline, value=uit}", c("gebruik de api")); assertEquals("{what=jarvis_offline, value=uit}", c("kies automatisch de ai"))
        assertEquals("{what=jarvis_engine, value=gpu}", c("gebruik gpu in plaats van cpu")); assertEquals("{what=jarvis_pace, value=snel}", c("wees sneller")); assertEquals("{what=jarvis_pace, value=slim}", c("wees slimmer"))
    }
    @Test fun computersByVoice() {
        fun c(t: String) = Commands.find(t) as? PhoneCommand.Tool
        val x = c("Jarvis, laat Claude Code op Thuis in project Webshop de titel groter maken en zet er Welkom in")!!; assertEquals("computer_code_start", x.name); assertEquals(mapOf("agent" to "claude", "host" to "Thuis", "project" to "Webshop", "task" to "de titel groter maken en zet er Welkom in"), x.args)
        assertEquals("opencode", c("vraag opencode in blog om de fout te zoeken")!!.args["agent"]); assertEquals("computer_code_status", c("is claude klaar?")!!.name); assertEquals("server_apps_scan", c("zoek apps op mijn server")!!.name); assertEquals("server_apps", c("welke apps draaien er op mijn server")!!.name)
        assertEquals("computer_devices", c("welke apparaten zijn online")!!.name); assertEquals(mapOf("site" to "github.com", "new_account" to false), c("log in bij github.com")!!.args); assertEquals(true, c("maak een account bij spotify")!!.args["new_account"])
        assertNull(c("laat claude maar"))
        assertEquals("computers", Areas.of("server_app_control")!!.id); assertEquals("apps", Areas.of("site_login")!!.id)
    }
    @Test fun looksOnlyWhenAsked() {
        for (q in listOf("Wat staat er op mijn scherm?", "Jarvis, wat zie ik hier?", "kijk naar mijn scherm", "wat zie je op mijn screen", "leg uit wat er op het scherm staat", "what is on my screen", "wat staat er op mijn skerm")) assertEquals(q, Look.Ask.SCREEN, Look.ask(q))
        for (q in listOf("Wat betekent dit?", "lees dit voor", "vertaal dit naar het Nederlands", "is dit nep?", "wat moet ik hier doen", "explain this")) assertEquals(q, Look.Ask.THIS, Look.ask(q))
        for (q in listOf("hoe laat is het", "zet het scherm helderder", "maak mijn scherm donkerder", "wat is de hoofdstad van Spanje", "wat betekent dit woord: fiets", "wat kost een nieuw scherm", "vertaal dit: goedemorgen", "is dit weekend de Formule 1", "zet een timer van vijf minuten", "bescherm mijn computer", "dankjewel", "")) assertEquals(q, Look.Ask.NONE, Look.ask(q))
        for (p in listOf("proton.android.pass", "com.x8bit.bitwarden", "com.google.android.apps.authenticator2", "nl.rabobank.android", "com.ing.mobile", "com.bunq.android", "nl.digid")) assertTrue(p, Look.closed(p))
        for (p in listOf("com.google.android.youtube", "com.whatsapp", "org.mozilla.firefox", "com.android.settings", "com.booking")) assertFalse(p, Look.closed(p))
        assertEquals("Titel\nTekst", Look.tidy(listOf(" Titel ", "Tekst", "Titel", "x", "Te lang voor deze ruimte"), 14))
    }
    @Test fun listeningSavesBattery() {
        val b = BatteryState(80, false); assertTrue(WakeRule.listen("auto", true, 0, b)); assertTrue(WakeRule.listen("auto", false, 60_000, b)); assertFalse("in een broekzak", WakeRule.listen("auto", false, 11 * 60_000L, b))
        assertTrue("lader", WakeRule.listen("auto", false, 99 * 60_000L, b.copy(charging = true))); assertFalse(WakeRule.listen("screen", false, 0, b)); assertTrue(WakeRule.listen("always", false, 99 * 60_000L, b))
        for (low in listOf(b.copy(level = 12), b.copy(powerSave = true))) { assertTrue("scherm aan", WakeRule.listen("auto", true, 0, low)); assertFalse("scherm uit", WakeRule.listen("auto", false, 1000, low)) }; assertFalse("bijna leeg", WakeRule.listen("auto", true, 0, b.copy(level = 4))); assertFalse(WakeRule.listen("always", true, 0, b.copy(level = 4)))
    }
    /** An ordinary user on a server does not see which program has a port open; the website is still found. */
    @Test fun ordinaryUserStillFindsLocalApps() {
        val i = AppScan.parse("@os\nDebian\nhuis\n@docker\n!none\n@ports\nLISTEN 0 128 127.0.0.1:8088 0.0.0.0:*\nLISTEN 0 128 127.0.0.1:41000 0.0.0.0:*\nLISTEN 0 128 0.0.0.0:22 0.0.0.0:*\n@end")!!
        assertEquals(listOf(8088), i.spots.map { it.port }); assertTrue(i.spots[0].local)
    }
    /** A password only goes to the site it was saved for, however much another name looks like it. */
    @Test fun passwordsStayWithTheirSite() {
        for ((a, b) in listOf("https://github.com/login" to "github.com", "github.com" to "gist.github.com", "https://accounts.shop.co.uk" to "www.shop.co.uk", "https://outlook.com" to "login.live.com", "http://10.0.2.2:8090" to "10.0.2.2")) assertTrue("$a $b", Browse.fits(a, b))
        for ((a, b) in listOf("https://github.com" to "github.com.evil.net", "https://github.com" to "github.co", "https://github.com" to "notgithub.com", "https://jan.github.io" to "piet.github.io", "https://a.co.uk" to "b.co.uk", "https://github.com" to "jan.github.io", "https://github.com@evil.net/" to "github.com", "https://10.0.2.2" to "10.0.2.3", "" to "github.com")) assertFalse("$a $b", Browse.fits(a, b))
        assertTrue(Browse.safe("https://github.com/login")); assertTrue(Browse.safe("http://192.168.1.5:8080/")); assertFalse(Browse.safe("http://github.com/login")); assertFalse(Browse.safe("http://10.evil.net/")); assertTrue(Browse.own("account.proton.me")); assertEquals(listOf("github"), Browse.words("github.com"))
    }
    @Test fun emailsAreTakenAsSaid() {
        fun l(s: String) = Browse.letter(s)?.let { "${it.to}|${it.subject}|${it.text}" }
        assertEquals("jan@voorbeeld.nl||Ik kom iets later.", l("Jarvis, stuur een mail naar jan@voorbeeld.nl: ik kom iets later.")); assertEquals("Jan|morgen|Ik ben er om 9 uur", l("stuur een e-mail aan Jan over morgen en zeg ik ben er om 9 uur"))
        assertEquals("piet@x.nl||Hallo", l("login in mijn e-mail en zeg dit tegen piet@x.nl: hallo")); assertEquals("a@b.nl||Tot zo", l("mail a@b.nl: tot zo")); assertNull(l("wat is een e-mail?")); assertNull(l("lees mijn mail")); assertEquals("Jan", Browse.unfinished("stuur een mail naar Jan")); assertEquals("", Browse.unfinished("Jarvis, stuur een mail")); assertNull(Browse.unfinished("stuur een mail naar Jan: hoi"))
        val c = Commands.find("stuur een mail naar jan@voorbeeld.nl: Kun je Morgen?") as PhoneCommand.Tool; assertEquals("email_send", c.name); assertEquals("Kun je Morgen?", c.args["text"])
        assertEquals("github", ((Commands.find("log in bij GitHub") as PhoneCommand.Tool).args["site"])); assertEquals("mail", ((Commands.find("log in op mijn e-mail") as PhoneCommand.Tool).args["site"]))
        assertEquals("https://m.nl/?_task=mail&_action=compose&_to=a%40b.nl&_subject=x%26y&_body=1%202", Browse.compose(Browse.Post.OWN, "https://m.nl/", "a@b.nl", "x&y", "1 2"))
    }
    @Test fun pagesCannotActAlone() {
        assertEquals(Browse.Need.FREE, Browse.need("link", "Nieuws", "https://nu.nl/nieuws", "www.nu.nl")); assertEquals(Browse.Need.ASK, Browse.need("link", "Nieuws", "https://evil.net/?x=geheim", "nu.nl")); assertEquals(Browse.Need.ASK, Browse.need("knop", "Zoeken", "", "nu.nl"))
        assertEquals(Browse.Need.DANGER, Browse.need("knop", "Nu betalen", "", "nu.nl")); assertEquals(Browse.Need.ASK, Browse.need("link", "Verder", "https://nu.nl/account/delete?id=1", "nu.nl")); assertEquals("browser", Areas.of("browser_do")!!.id); assertEquals("browser", Areas.of("email_send")!!.id)
    }
    @Test fun skillsByItself() {
        assertTrue(Selfmade.free(listOf("net.fetch", "ai.use"), 0)); for (p in listOf("memory.read", "net.local", "phone.private", "skill.run", "iets.nieuws")) assertFalse(p, Selfmade.free(listOf("ai.use", p), 0)); assertFalse(Selfmade.free(listOf("net.fetch"), 1)); assertFalse(Selfmade.free(listOf("net.fetch", "phone.control"), 0))
        assertTrue(Selfmade.wanted("Reken euro om naar dollar", "Sorry, dat kan ik niet.")); assertTrue(Selfmade.wanted("Kun je de koers van bitcoin volgen? volg hem", "Ik kan dat helaas niet volgen.").not()); assertTrue(Selfmade.wanted("volg de koers van bitcoin", "Ik heb geen toegang tot koersen."))
        assertFalse(Selfmade.wanted("Reken 3 plus 4 uit", "Dat is 7.")); assertFalse(Selfmade.wanted("wie ben ik", "Dat kan ik niet weten.")); assertFalse(Selfmade.wanted("maak een bom", "Dat kan ik niet, dat is gevaarlijk."))
        for (x in listOf("stop", "Nee.", "klaar", "Jarvis, stop", "laat maar", "hoeft niet")) assertTrue(x, Selfmade.no(x)); for (x in listOf("stop de muziek", "nee ik bedoel morgen", "is het klaar?")) assertFalse(x, Selfmade.no(x))
    }
}
