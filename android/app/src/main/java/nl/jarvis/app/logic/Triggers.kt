package nl.jarvis.app.logic

/** A sentence that starts a skill, such as "weer in {stad}". [numbers] are the parameters that must be a number. */
data class Trigger(val skill: String, val action: String, val sentence: String, val numbers: Set<String> = emptySet())
data class TriggerHit(val skill: String, val action: String, val args: Map<String, String>)

object Triggers {
    private val slot = Regex("\\{(\\w+)\\}")
    /** Same rules as on the computer: a loose sentence must not swallow ordinary conversation. */
    fun match(text: String, all: List<Trigger>): TriggerHit? {
        val t = text.trim().trimEnd('?', '!', '.'); if (t.length > 300) return null
        for (tr in all) {
            val s = tr.sentence.trim(); val keys = slot.findAll(s).map { it.groupValues[1] }.toList(); val re = StringBuilder("^"); var at = 0
            for (m in slot.findAll(s)) { re.append(plain(s.substring(at, m.range.first))).append("(.{1,120}?)"); at = m.range.last + 1 }
            re.append(plain(s.substring(at))).append("$"); val m = Regex(re.toString(), RegexOption.IGNORE_CASE).find(t) ?: continue
            val args = keys.mapIndexed { i, k -> k to m.groupValues[i + 1].trim() }.toMap()
            if (keys.all { k -> val v = args[k]!!; if (k in tr.numbers) Regex("^-?\\d+([.,]\\d+)?$").matches(v) else v.length <= 80 && !Regex("[?!;:\\n]|[.,]\\s").containsMatchIn(v) }) return TriggerHit(tr.skill, tr.action, args.mapValues { (k, v) -> if (k in tr.numbers) v.replace(',', '.') else v })
        }
        return null
    }
    private fun plain(s: String) = s.split(Regex("\\s+")).joinToString("\\s+") { if (it.isEmpty()) "" else Regex.escape(it) }
}

object Json {
    /** Takes the JSON out of a model answer that may have text or a code block around it. */
    fun cut(t: String): String { val s = Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(t)?.groupValues?.get(1)?.trim()?.takeIf { it.startsWith("{") } ?: t; val a = s.indexOf('{'); val b = s.lastIndexOf('}'); return if (a < 0 || b <= a) "" else s.substring(a, b + 1) }
    fun code(t: String): String = Regex("```(?:js|javascript)?[ \\t]*\\n([\\s\\S]*?)```").findAll(t).map { it.groupValues[1].trim() }.maxByOrNull { it.length } ?: if (Regex("actions\\s*\\.\\s*\\w+\\s*=").containsMatchIn(t) && !t.contains("```")) t.trim() else ""
}
