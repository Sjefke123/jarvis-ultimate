package nl.jarvis.app.logic

/** Splits an answer into blocks the screen can draw. */
sealed class Block {
    data class Para(val text: String) : Block()
    data class Head(val text: String, val level: Int) : Block()
    data class Item(val mark: String, val text: String, val depth: Int) : Block()
    data class Code(val lang: String, val code: String) : Block()
    data class Table(val rows: List<List<String>>) : Block()
    data class Quote(val text: String) : Block()
}
object Markdown {
    fun blocks(src: String): List<Block> {
        val out = mutableListOf<Block>(); val para = StringBuilder(); val lines = src.replace("\r", "").split('\n'); var i = 0
        fun flush() { if (para.isNotBlank()) out += Block.Para(para.toString().trim()); para.setLength(0) }
        while (i < lines.size) {
            val l = lines[i]; val t = l.trim()
            if (t.startsWith("```")) { flush(); val lang = t.drop(3).trim(); val c = StringBuilder(); i++; while (i < lines.size && !lines[i].trim().startsWith("```")) c.append(lines[i++]).append('\n'); out += Block.Code(lang, c.toString().trimEnd('\n')); i++; continue }
            val h = Regex("^(#{1,6})\\s+(.*)").find(t); val li = Regex("^(\\s*)([-*+•]|\\d+[.)])\\s+(.*)").find(l)
            when {
                t.isEmpty() -> flush()
                h != null -> { flush(); out += Block.Head(h.groupValues[2].trimEnd('#', ' '), h.groupValues[1].length) }
                t.startsWith("|") && i + 1 < lines.size && Regex("^\\|?[\\s:|-]+\\|?$").matches(lines[i + 1].trim()) && lines[i + 1].contains('-') -> { flush(); val rows = mutableListOf(cells(t)); i += 2; while (i < lines.size && lines[i].trim().startsWith("|")) rows += cells(lines[i++].trim()); out += Block.Table(rows); continue }
                li != null -> { flush(); val m = li.groupValues[2]; out += Block.Item(if (m[0].isDigit()) m.dropLast(1) + "." else "•", li.groupValues[3], li.groupValues[1].length / 2) }
                t.startsWith(">") -> { flush(); out += Block.Quote(t.drop(1).trim()) }
                Regex("^([-*_])\\1{2,}$").matches(t) -> flush()
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(t) }
            }
            i++
        }
        flush(); return out
    }
    private fun cells(l: String) = l.trim('|').split('|').map { it.trim() }
}
