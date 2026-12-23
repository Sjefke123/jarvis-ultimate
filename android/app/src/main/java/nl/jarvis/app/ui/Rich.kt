package nl.jarvis.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.logic.Block
import nl.jarvis.app.logic.Markdown

/** Draws an answer: paragraphs, lists, code and tables. */
class Rich(private val ui: Ui) {
    private val rx = Regex("`([^`\\n]+)`|\\*\\*(.+?)\\*\\*|__(.+?)__|~~(.+?)~~|(?<![\\w*])\\*([^*\\n]+)\\*(?!\\w)|\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|(https?://[^\\s<>()]+[^\\s<>().,!?;:])")
    fun inline(s: String): SpannableStringBuilder {
        val o = SpannableStringBuilder(); var i = 0
        for (m in rx.findAll(s)) {
            o.append(s, i, m.range.first); i = m.range.last + 1; val st = o.length; val g = m.groupValues
            fun span(vararg x: Any) = x.forEach { o.setSpan(it, st, o.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            when { g[1].isNotEmpty() -> { o.append(g[1]); span(TypefaceSpan("monospace"), ForegroundColorSpan(C.BRIGHT), BackgroundColorSpan(C.RAISED)) }; g[2].isNotEmpty() || g[3].isNotEmpty() -> { o.append(inline(g[2] + g[3])); span(StyleSpan(1)) }; g[4].isNotEmpty() -> { o.append(g[4]); span(StrikethroughSpan()) }; g[5].isNotEmpty() -> { o.append(inline(g[5])); span(StyleSpan(2)) }; else -> { o.append(g[6].ifEmpty { g[8] }); span(URLSpan(g[7].ifEmpty { g[8] })) } }
        }
        return o.append(s, i, s.length)
    }
    fun views(src: String): List<View> = Markdown.blocks(src).map { b ->
        fun t(s: String, size: Number = 15.5f, bold: Boolean = false) = ui.text(inline(s), size, C.TEXT, bold).apply { setLinkTextColor(C.BRIGHT); setTextIsSelectable(true); if (s.contains("http")) movementMethod = LinkMovementMethod.getInstance(); setLineSpacing(0f, 1.3f) }
        when (b) {
            is Block.Para -> t(b.text); is Block.Head -> t(b.text, if (b.level == 1) 20 else if (b.level == 2) 18 else 16, true); is Block.Quote -> t(b.text).apply { setTextColor(C.MUTED); setPadding(ui.dp(12), 0, 0, 0) }
            is Block.Item -> LinearLayout(ui.a).apply { setPadding(ui.dp(4 + 16 * b.depth), 0, 0, 0); addView(ui.text(b.mark, 15.5f, C.ACCENT, true).apply { setLineSpacing(0f, 1.3f) }, LinearLayout.LayoutParams(if (b.mark == "•") ui.dp(16) else ui.dp(26), WRAP_CONTENT)); addView(t(b.text), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
            is Block.Code -> LinearLayout(ui.a).apply { orientation = LinearLayout.VERTICAL; background = ui.box(C.CARD, 14); addView(ui.row(ui.grow(ui.text(b.lang.ifEmpty { "code" }, 12, C.MUTED)), ui.iconButton(R.drawable.ic_copy, "Kopiëren", C.MUTED) { copy(b.code) }).apply { setPadding(ui.dp(14), 0, ui.dp(2), 0) }); addView(HorizontalScrollView(ui.a).apply { isHorizontalScrollBarEnabled = false; addView(ui.text(b.code, 13).apply { typeface = Ui.MONO; setPadding(ui.dp(14), 0, ui.dp(14), ui.dp(14)); setTextIsSelectable(true) }) }) }
            is Block.Table -> HorizontalScrollView(ui.a).apply { isHorizontalScrollBarEnabled = false; background = ui.box(C.CARD, 14); addView(android.widget.TableLayout(ui.a).apply { setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6)); b.rows.forEachIndexed { i, r -> addView(android.widget.TableRow(ui.a).apply { r.forEach { c -> addView(ui.text(inline(c), 13.5f, if (i == 0) C.MUTED else C.TEXT, i == 0).apply { maxWidth = ui.dp(230); setPadding(0, ui.dp(7), ui.dp(18), ui.dp(7)) }) } }) } }) }
        }
    }
    fun copy(s: String) { ui.a.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText("JARVIS", s)); if (android.os.Build.VERSION.SDK_INT < 33) (ui.a.applicationContext as nl.jarvis.app.App).toast("Gekopieerd") }
}
