package nl.jarvis.app

import nl.jarvis.app.logic.*
import org.junit.Assert.*
import org.junit.Test

class LogicTest {
    private val r = BatteryRules()
    private fun p(level: Int, charging: Boolean = false, save: Boolean = false, heat: Int = 0, rules: BatteryRules = r) = BatteryPolicy.decide(BatteryState(level, charging, save, heat), rules)

    @Test fun batteryFollowsThresholds() {
        assertEquals(Power.FULL, p(60)); assertEquals(Power.BALANCED, p(59)); assertEquals(Power.BALANCED, p(30)); assertEquals(Power.SAVER, p(29)); assertEquals(Power.SAVER, p(15)); assertEquals(Power.OFF, p(14))
        assertEquals(Power.FULL, p(5, charging = true)); assertEquals(Power.OFF, p(90, save = true))
        assertEquals(Power.OFF, p(5, charging = true, rules = r.copy(chargingFull = false)))
    }
    @Test fun heatAlwaysWins() { assertEquals(Power.SAVER, p(100, charging = true, heat = 3)); assertEquals(Power.OFF, p(100, charging = true, heat = 4)); assertEquals(Power.BALANCED, p(100, heat = 2)); assertEquals(Power.OFF, p(100, heat = 4, rules = r.copy(ignore = true))); assertEquals(Power.FULL, p(3, rules = r.copy(ignore = true))) }
    @Test fun thresholdsStayOrdered() { val n = BatteryRules(full = 10, balanced = 5, saver = 40).normalized(); assertTrue(n.saver <= n.balanced && n.balanced <= n.full); assertEquals(Power.OFF, p(39, rules = BatteryRules(10, 5, 40))) }
    @Test fun limitsShrinkWithPower() { val l = Power.entries.map { BatteryPolicy.limits(it, 8, 8000) }; assertTrue(l[0].maxModelMb > l[1].maxModelMb && l[1].maxModelMb > l[2].maxModelMb); assertEquals(0, l[3].threads); assertTrue(l[0].threads <= 6) }

    @Test fun fastestIsOnTop() {
        val l = Models.rank(Models.catalog, emptyMap(), 8, 8000, 4400); assertEquals("qwen3.5-0.8b", l.first().model.id); assertEquals(l.map { it.tps }.sortedDescending(), l.map { it.tps }); assertEquals(1, l.count { it.recommended })
        val m = Models.rank(Models.catalog, mapOf("qwen3.5-2b" to 99.0), 8, 8000, 4400); assertEquals("qwen3.5-2b", m.first().model.id); assertTrue(m.first().measured)
        val small = Models.rank(Models.catalog, emptyMap(), 8, 4000, 1300); assertFalse(small.last().fits); assertTrue(small.first().fits)
    }
    @Test fun pickRespectsBatteryAndChoice() {
        val all = Models.catalog; fun pick(pw: Power, pr: Prefer = Prefer.AUTO, code: Boolean = false, fixed: String = "") = Models.pick(all, emptyMap(), 8, 12000, BatteryPolicy.limits(pw, 8, 12000), pw, pr, code, fixed)
        assertNull(pick(Power.OFF)); assertEquals("qwen3.5-0.8b", pick(Power.SAVER)!!.id); assertEquals("qwen3.5-0.8b", pick(Power.FULL, Prefer.FAST)!!.id); assertEquals("qwen3.5-4b", pick(Power.FULL, Prefer.SMART)!!.id)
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
}
