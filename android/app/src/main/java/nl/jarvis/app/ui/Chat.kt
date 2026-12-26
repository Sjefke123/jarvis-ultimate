package nl.jarvis.app.ui

import nl.jarvis.app.logic.Attach
import nl.jarvis.app.logic.Ago
import nl.jarvis.app.logic.SentenceSplitter
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import nl.jarvis.app.R
import nl.jarvis.app.ai.Turn
import nl.jarvis.app.data.newId
import nl.jarvis.app.net.*
import nl.jarvis.app.voice.Talk
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Calendar

class ChatScreen(m: MainActivity) : Screen(m) {
    override val title = "JARVIS"; private var id = ""; private lateinit var list: LinearLayout; private lateinit var scroll: ScrollView; private lateinit var input: EditText; private lateinit var action: ImageView; private lateinit var shots: LinearLayout; private var source: TextView? = null; private var dot: View? = null; private val images = ArrayList<String>(); private val files = ArrayList<Pair<String, String>>(); private var live: Live? = null; private val rich = Rich(ui)
    private val busy get() = live != null

    fun header(): View = LinearLayout(m).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(10), 0, 0, 0); isFocusable = true; background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2234D399), null, null); contentDescription = t("Kies waar antwoorden vandaan komen", "Choose where answers come from"); setOnClickListener { route() }
        addView(ui.col(ui.text("JARVIS", 18, C.TEXT, true), LinearLayout(m).apply { gravity = Gravity.CENTER_VERTICAL; dot = View(m); addView(dot, LinearLayout.LayoutParams(ui.dp(7), ui.dp(7)).apply { marginEnd = ui.dp(6) }); source = ui.text("", 12.5f, C.MUTED, false, 1); addView(source) }, gap = 3), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); status() }
    override fun actions() = listOf(ui.iconButton(R.drawable.ic_history, t("Eerdere gesprekken", "Past conversations"), C.MUTED) { m.open(HistoryScreen(m) { open(it) }) }, ui.iconButton(R.drawable.ic_plus, t("Nieuw gesprek", "New conversation"), C.MUTED) { fresh() })
    private fun status() { app.io { val s = app.brain.current(); app.main.post { source?.text = s; dot?.background = ui.box(if (s.startsWith("Nog geen") || s.startsWith("Geen ") || s.startsWith("No ")) C.WARN else C.ACCENT, 4, null) } } }
    private fun route() = pickRoute(m) { status() }

    override fun build(): View {
        list = ui.col(gap = 0).apply { setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(16)) }; scroll = ScrollView(m).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(list, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        input = EditText(m).apply { hint = t("Vraag iets of geef een opdracht", "Ask something or give a command"); textSize = 16f; setTextColor(C.TEXT); setHintTextColor(0xFF7E9189.toInt()); background = null; maxLines = 6; setPadding(ui.dp(4), ui.dp(12), ui.dp(4), ui.dp(12)); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI; addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(e: android.text.Editable?) = button() }) }
        action = ImageView(m).apply { scaleType = ImageView.ScaleType.CENTER; setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12)); scaleType = ImageView.ScaleType.FIT_CENTER; setOnClickListener { press() }; setOnLongClickListener { if (input.text.isBlank() && !busy) { hold = true; m.talk(false); true } else false }; setOnTouchListener { _, e -> if (hold && (e.action == MotionEvent.ACTION_UP || e.action == MotionEvent.ACTION_CANCEL)) { hold = false; app.voice.release() }; false } }
        shots = LinearLayout(m).apply { visibility = View.GONE; setPadding(ui.dp(8), ui.dp(8), ui.dp(8), 0) }
        val bar = LinearLayout(m).apply { orientation = LinearLayout.VERTICAL; background = ui.box(C.RAISED, 26); addView(shots); addView(LinearLayout(m).apply { gravity = Gravity.BOTTOM; setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2)); addView(ui.iconButton(R.drawable.ic_plus, t("Foto of bestand toevoegen", "Add photo or file"), C.MUTED) { ui.choose(t("Wat wil je sturen?", "What do you want to send?"), listOf(Triple(t("Foto", "Photo"), t("Een afbeelding", "A picture"), false), Triple(t("Bestand", "File"), t("Tekst, code, lijst of logboek", "Text, code, list or log"), false))) { i -> if (i == 0) m.file("image/*") { u -> addImage(u) } else m.file("*/*") { u -> addFile(u) } } }); addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); addView(action, LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)).apply { setMargins(ui.dp(4), ui.dp(1), ui.dp(1), ui.dp(1)) }) }) }
        val v = LinearLayout(m).apply { orientation = LinearLayout.VERTICAL; addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)); addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(10)) }) }
        button(); if (id.isEmpty()) start() else open(id); return v
    }
    private var hold = false
    override fun shown() { attachVoice(); status() }
    override fun event(what: String) { if (what in setOf("pc", "models", "battery", "status", "net")) status() }
    fun prefill(s: String) { input.setText(s); input.setSelection(s.length); input.requestFocus() }
    fun fresh() { if (busy) app.brain.stop(); live = null; id = ""; app.voice.chat = ""; start(); button() }
    private fun button() { val typing = input.text.isNotBlank() || images.isNotEmpty() || files.isNotEmpty(); val (ic, l) = if (busy) R.drawable.ic_stop to t("Stoppen", "Stop") else if (typing) R.drawable.ic_send to t("Versturen", "Send") else R.drawable.ic_mic to t("Praten. Houd ingedrukt om te praten en laat los om te versturen", "Talk. Hold to speak and release to send"); action.setImageResource(ic); action.contentDescription = l; action.background = ui.ripple(ui.box(C.ACCENT, 23, null), 23); action.imageTintList = android.content.res.ColorStateList.valueOf(0xFF00130C.toInt()) }
    private fun press() { if (busy) return app.brain.stop(); val s = input.text.toString().trim(); if (s.isEmpty() && images.isEmpty() && files.isEmpty()) return m.talk(); input.setText(""); val im = ArrayList(images); images.clear(); val all = Attach.compose(s, files); files.clear(); thumbs(); send(all, im) }

    private fun start() {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY); val g = if (h < 6) t("Goedenacht", "Good night") else if (h < 12) t("Goedemorgen", "Good morning") else if (h < 18) t("Goedemiddag", "Good afternoon") else t("Goedenavond", "Good evening"); val n = app.prefs.userName
        val chips = LinearLayout(m).apply { orientation = LinearLayout.VERTICAL }; quick().chunked(2).forEach { r -> chips.addView(LinearLayout(m).apply { r.forEachIndexed { i, q -> addView(ui.chip(q.second, false, q.first) { send(q.second, emptyList()) }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (i > 0) marginStart = ui.dp(8) }) } }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(8) }) }
        list.swap(View(m).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) }, Orb(m).apply { layoutParams = LinearLayout.LayoutParams(ui.dp(168), ui.dp(168)).apply { gravity = Gravity.CENTER }; contentDescription = "JARVIS" }, ui.text(g + if (n.isEmpty()) "" else ", $n", 24, C.TEXT, true).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(2), 0, ui.dp(6)) }, ui.text(t("Waar kan ik mee helpen?", "How can I help?"), 15, C.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, ui.dp(14)) }, chips, View(m).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1.4f) })
    }
    private fun quick(): List<Pair<Int, String>> = if (app.pc.online) listOf(R.drawable.ic_monitor to t("Hoe gaat het met mijn pc?", "How is my PC doing?"), R.drawable.ic_server to t("Zijn er serverproblemen?", "Any server problems?"), R.drawable.ic_timer to t("Zet een timer van 10 minuten", "Set a timer for 10 minutes"), R.drawable.ic_flash to t("Zet de zaklamp aan", "Turn on the flashlight")) else listOf(R.drawable.ic_timer to t("Zet een timer van 10 minuten", "Set a timer for 10 minutes"), R.drawable.ic_flash to t("Zet de zaklamp aan", "Turn on the flashlight"), R.drawable.ic_battery to t("Hoeveel batterij heb ik nog?", "How much battery is left?"), R.drawable.ic_camera to t("Open camera", "Open camera"))

    fun open(cid: String) {
        id = cid; app.voice.chat = cid; val mine = app.store.messages(cid); draw(mine)
        if (app.pc.online) load({ app.pc.getObj("/api/chats/$cid").getJSONArray("messages").list() }, {}) { r -> if (id == cid && !busy && r.size >= mine.size) draw(r) }
    }
    private fun draw(ms: List<JSONObject>) { list.removeAllViews(); for (x in ms.takeLast(120)) if (x.s("role") == "user") user(x.s("content"), emptyList()) else if (x.s("role") == "assistant") { val b = Bubble(); b.finish(x.s("content"), x.optJSONObject("meta") ?: JSONObject(), x.s("id"), x.optInt("rating")) }; down(true) }
    private fun down(force: Boolean = false) { val near = scroll.getChildAt(0).height - scroll.height - scroll.scrollY < ui.dp(140); if (force || near) scroll.post { scroll.fullScroll(View.FOCUS_DOWN).let { } } }

    private fun user(s: String, im: List<String>) { val v = LinearLayout(m).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; im.forEach { addView(ImageView(m).apply { setImageBitmap(bitmap(it)); adjustViewBounds = true; maxHeight = ui.dp(200); maxWidth = ui.dp(240); background = ui.box(C.RAISED, 16); clipToOutline = true }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { bottomMargin = ui.dp(6) }) }; if (s.isNotEmpty()) addView(ui.text(s, 15.5f).apply { background = ui.box(C.TINT, 20, 0xFF14503B.toInt()); setPadding(ui.dp(15), ui.dp(11), ui.dp(15), ui.dp(11)); maxWidth = (m.resources.displayMetrics.widthPixels * 0.8).toInt(); setTextIsSelectable(true) }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)) }; list.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(18) }) }

    /** One answer: steps, text and a line that says who answered. */
    private inner class Bubble {
        val steps = LinearLayout(m).apply { orientation = LinearLayout.VERTICAL }; val body = LinearLayout(m).apply { orientation = LinearLayout.VERTICAL }; val foot = LinearLayout(m).apply { gravity = Gravity.CENTER_VERTICAL }; val plain = ui.text("", 15.5f).apply { setLineSpacing(0f, 1.3f) }
        val v = LinearLayout(m).apply { orientation = LinearLayout.VERTICAL; addView(steps); addView(body, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)); addView(foot, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        init { list.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(16) }) }
        fun wait(s: String) { foot.swap(ui.text(s, 12.5f, C.MUTED)); foot.setPadding(0, ui.dp(6), 0, 0) }
        fun step(title: String, st: Int) { val old = (0 until steps.childCount).map { steps.getChildAt(it) }.lastOrNull { it.tag == title }; val r = ui.row(ui.icon(when (st) { 1 -> R.drawable.ic_check; 2 -> R.drawable.ic_x; 3 -> R.drawable.ic_bot; else -> R.drawable.ic_zap }, if (st == 2) C.BAD else C.ACCENT, 15), ui.text(title, 13.5f, C.MUTED, false, 2), gap = 8).apply { tag = title; setPadding(0, ui.dp(4), 0, ui.dp(4)) }; if (old != null && st in 1..2) { val i = steps.indexOfChild(old); steps.removeViewAt(i); steps.addView(r, i) } else steps.addView(r) }
        fun stream(s: String) { if (plain.parent == null) body.swap(plain); plain.text = s }
        fun finish(s: String, meta: JSONObject, mid: String = "", rating: Int = 0) {
            steps.removeAllViews(); meta.optJSONArray("steps")?.list()?.takeIf { it.isNotEmpty() }?.let { l -> val bad = l.count { !it.optBoolean("ok") }; steps.addView(ui.row(ui.icon(if (bad > 0) R.drawable.ic_x else R.drawable.ic_check, if (bad > 0) C.WARN else C.ACCENT, 15), ui.text(if (l.size == 1) l[0].s("title").ifEmpty { l[0].s("name") } else "${l.size} ${t("stappen", "steps")}${if (bad > 0) ", $bad ${t("mislukt", "failed")}" else ""}", 13.5f, C.MUTED), ui.arrow(), gap = 8).apply { minimumHeight = ui.dp(36); isFocusable = true; setOnClickListener { ui.sheet(t("Wat JARVIS deed", "What JARVIS did"), *l.map { x -> ui.card(ui.row(ui.icon(if (x.optBoolean("ok")) R.drawable.ic_check else R.drawable.ic_x, if (x.optBoolean("ok")) C.ACCENT else C.BAD, 18), ui.grow(ui.text(x.s("title").ifEmpty { x.s("name") }, 15, C.TEXT, true))), ui.text(x.s("output").take(1200), 13, C.MUTED).apply { setTextIsSelectable(true) }) }.toTypedArray()) } }) }
            val err = meta.optBoolean("error"); body.removeAllViews(); if (err) body.addView(ui.card(ui.row(ui.icon(R.drawable.ic_x, C.BAD, 18), ui.grow(ui.text(s, 15)), gap = 10))) else rich.views(s).forEachIndexed { i, x -> body.addView(x, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (i > 0) topMargin = ui.dp(9) }) }
            foot.removeAllViews(); val who = if (meta.has("quick")) t("Direct uitgevoerd", "Done directly") else listOf(if (meta.optBoolean("local")) (if (meta.has("pc")) t("Lokaal op ", "Local on ") + meta.s("pc") else t("Op dit toestel", "On this phone")) else meta.s("providerName"), meta.s("model"), if (meta.optLong("ms") > 0) "%.1f s".format(meta.getLong("ms") / 1000.0) else "").filter { it.isNotEmpty() }.joinToString(" · ")
            foot.addView(ui.text(who, 12, C.MUTED, false, 1), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); if (!err) { foot.addView(small(R.drawable.ic_copy, t("Kopiëren", "Copy"), C.MUTED) { rich.copy(s) }); foot.addView(small(R.drawable.ic_volume, t("Voorlezen", "Read aloud"), C.MUTED) { app.voice.test(s) }); if (mid.startsWith("msg_") && meta.has("pc") || rating != 0 || (mid.isNotEmpty() && app.pc.online)) { var cur = rating; lateinit var up: ImageView; lateinit var dn: ImageView; fun rate(r: Int) { cur = if (cur == r) 0 else r; up.imageTintList = tint(cur > 0); dn.imageTintList = tint(cur < 0); load({ app.pc.post("/api/feedback", obj("messageId" to mid, "rating" to cur)) }) {} }; up = small(R.drawable.ic_thumbs_up, t("Goed antwoord", "Good answer"), C.MUTED) { rate(1) }; dn = small(R.drawable.ic_thumbs_down, t("Slecht antwoord", "Bad answer"), C.MUTED) { rate(-1) }; up.imageTintList = tint(cur > 0); dn.imageTintList = tint(cur < 0); foot.addView(up); foot.addView(dn) } }
        }
        private fun tint(on: Boolean) = android.content.res.ColorStateList.valueOf(if (on) C.BRIGHT else C.MUTED)
        private fun small(r: Int, l: String, c: Int, f: () -> Unit) = ui.iconButton(r, l, c, f).apply { layoutParams = LinearLayout.LayoutParams(ui.dp(40), ui.dp(44)); setPadding(ui.dp(11), ui.dp(13), ui.dp(11), ui.dp(13)) }
    }

    private inner class Live(val b: Bubble) : Turn {
        val text = StringBuilder(); private var dirty = false; private var label = ""; private val t0 = System.currentTimeMillis()
        val tick = object : Runnable { override fun run() { if (live !== this@Live) return; if (dirty) { dirty = false; b.stream(text.toString()); down() }; val s = (System.currentTimeMillis() - t0) / 1000; b.wait((if (text.isEmpty()) t("Denkt na", "Thinking") else t("Schrijft", "Writing")) + (if (s > 2) " · $s s" else "") + if (label.isEmpty()) "" else " · $label"); app.main.postDelayed(this, 90) } }
        private fun on(f: () -> Unit) = app.main.post { if (live === this) f() }
        override fun route(label: String, local: Boolean) { on { this.label = label } }
        override fun delta(t: String) { on { text.append(t); dirty = true } }
        override fun reset() { on { text.setLength(0); b.body.removeAllViews() } }
        override fun step(title: String, state: Int) { on { b.step(title, state); down() } }
        override fun approval(d: JSONObject) { app.main.post { Sheets.approval(m, d) } }
        override fun approvalDone(id: String) { app.main.post { Sheets.close(id) } }
        override fun done(text: String, ok: Boolean, meta: JSONObject, chat: String) { on { id = chat; app.voice.chat = chat; live = null; button(); b.finish(text, meta, "", 0); down(true); status(); if (ok && app.prefs.easy && app.voice.state == Talk.IDLE) app.voice.test(text) } }
    }
    private fun begin(s: String, im: List<String>): Live { if (id.isEmpty()) { id = newId("cnv"); app.voice.chat = id }; if (list.childCount > 0 && list.getChildAt(1) is Orb) list.removeAllViews(); user(s, im); val l = Live(Bubble()); live = l; l.tick.run(); button(); down(true); return l }
    fun send(s: String, im: List<String>) { if (busy) return; val l = begin(s, im); val cid = id; app.io { app.brain.send(s, cid, im, false, l) } }
    fun attachVoice() { app.voice.chat = id; app.voice.onHeard = { s -> val l = begin(s, emptyList()); app.voice.chat = id; app.voice.mirror = l } }

    private fun addFile(u: Uri) {
        if (files.size >= 2) return app.toast(t("Hooguit twee bestanden tegelijk.", "At most two files at once."))
        load({ val name = m.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "bestand"
            val bytes = m.contentResolver.openInputStream(u)!!.use { i -> val out = java.io.ByteArrayOutputStream(); val b = ByteArray(8192); while (out.size() <= 200_000) { val n = i.read(b); if (n < 0) break; out.write(b, 0, n) }; out.toByteArray() }
            name to (Attach.text(bytes) ?: throw ApiError(0, t("Dit kan ik nog niet lezen. Stuur een tekstbestand, of een foto.", "I can't read this yet. Send a text file, or a photo."))) }) { files += it; thumbs(); button() }
    }
    private fun addImage(u: Uri) { if (images.size >= 4) return; load({ val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; m.contentResolver.openInputStream(u).use { BitmapFactory.decodeStream(it, null, o) }; o.inSampleSize = Integer.highestOneBit((maxOf(o.outWidth, o.outHeight) / 1400).coerceAtLeast(1)); o.inJustDecodeBounds = false; val b = m.contentResolver.openInputStream(u).use { BitmapFactory.decodeStream(it, null, o) } ?: throw ApiError(0, t("Deze afbeelding kan niet worden geopend.", "This image can't be opened.")); val s = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 85, s); "data:image/jpeg;base64," + Base64.encodeToString(s.toByteArray(), Base64.NO_WRAP) }) { images.add(it); thumbs() } }
    private fun bitmap(d: String) = Base64.decode(d.substringAfter(','), Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    private fun thumbs() { shots.removeAllViews(); files.forEachIndexed { i, f -> shots.addView(ui.chip(f.first.take(24) + "  ✕", true, R.drawable.ic_folder) { files.removeAt(i); thumbs(); button() }) }; images.forEachIndexed { i, d -> shots.addView(ImageView(m).apply { setImageBitmap(bitmap(d)); scaleType = ImageView.ScaleType.CENTER_CROP; background = ui.box(C.CARD, 12); clipToOutline = true; contentDescription = t("Afbeelding ${i + 1}, tik om te verwijderen", "Image ${i + 1}, tap to remove"); setOnClickListener { images.removeAt(i); thumbs() } }, LinearLayout.LayoutParams(ui.dp(60), ui.dp(60)).apply { marginEnd = ui.dp(8) }) }; shots.visibility = if (images.isEmpty() && files.isEmpty()) View.GONE else View.VISIBLE; button() }
}

class HistoryScreen(m: MainActivity, private val pick: (String) -> Unit) : Screen(m) {
    override val title get() = t("Gesprekken", "Conversations"); private lateinit var out: LinearLayout; private var q = ""
    override fun build(): View { val f = ui.field(t("Zoeken in gesprekken", "Search conversations")); out = ui.col(); f.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(e: android.text.Editable) { q = e.toString().trim(); app.main.removeCallbacks(go); app.main.postDelayed(go, 250) } }); find(); return ui.page(f, out).first }
    private val go = Runnable { find() }
    private fun find() { val w = q; draw(app.store.chats(w)); if (app.pc.online) load({ app.pc.getList("/api/chats?q=" + Uri.encode(w)) }, {}) { r -> if (w == q) { val ids = r.map { it.s("id") }.toSet(); draw((r + app.store.chats(w).filter { it.s("id") !in ids && it.optInt("dirty") == 1 }).sortedByDescending { it.optLong("updated_at") }) } } }
    private fun draw(l: List<JSONObject>) { if (l.isEmpty()) return out.swap(ui.empty(R.drawable.ic_chat, t("Geen gesprekken", "No conversations"), if (q.isEmpty()) t("Wat je met JARVIS bespreekt staat hier.", "Your conversations with JARVIS appear here.") else t("Niets gevonden voor “$q”.", "Nothing found for “$q”."))); out.swap(ui.group(*l.take(100).map { c -> ui.item(0, c.s("title"), Ago.text(c.optLong("updated_at"), System.currentTimeMillis(), app.nl).toString() + " · " + c.s("preview").replace('\n', ' ').take(90), ui.iconButton(R.drawable.ic_trash, t("Verwijderen", "Delete"), C.MUTED) { ui.confirm(t("Gesprek verwijderen?", "Delete conversation?"), "“${c.s("title")}” ${t("wordt op deze telefoon en op je computer verwijderd.", "will be deleted on this phone and on your computer.")}", t("Verwijderen", "Delete"), true) { load({ if (app.prefs.paired && c.optInt("dirty") != 1) app.pc.call("DELETE", "/api/chats/${c.s("id")}"); app.store.removeChat(c.s("id")) }) { find() } } }) { m.back(); pick(c.s("id")) } }.toTypedArray())) }
}
@Suppress("unused") private val unused = listOf<Any?>(HorizontalScrollView::class, JSONArray::class, Talk.IDLE)

/** Full-screen conversation by voice. */
class VoiceView(private val m: MainActivity) : FrameLayout(m) {
    private val ui = m.ui; private val v = m.app.voice; private val nl get() = m.app.nl; private val orb = Orb(m); private val head = ui.text("", 20, C.TEXT, true).apply { gravity = Gravity.CENTER }; private val said = ui.text("", 17, C.MUTED).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.3f) }; private val answer = ui.text("", 18).apply { gravity = Gravity.CENTER; setLineSpacing(0f, 1.35f) }; private val sc = ScrollView(m); private val mid = LinearLayout(m); private val hands = LinearLayout(m)
    init {
        setBackgroundColor(0xFF000000.toInt()); isClickable = true; setPadding(ui.dp(22), ui.dp(48), ui.dp(22), ui.dp(34)); sc.isVerticalScrollBarEnabled = false; sc.addView(ui.col(said, answer, gap = 16)); mid.gravity = Gravity.CENTER
        addView(LinearLayout(m).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; addView(orb, LinearLayout.LayoutParams(ui.dp(250), ui.dp(250))); addView(head); addView(sc, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = ui.dp(16); bottomMargin = ui.dp(16) }); addView(mid) }, LayoutParams(MATCH_PARENT, MATCH_PARENT)); // Phones with three buttons at the bottom need more room than phones with a line.
        addOnAttachStateChangeListener(object : OnAttachStateChangeListener { override fun onViewAttachedToWindow(x: View) { rootWindowInsets?.let { i -> @Suppress("DEPRECATION") setPadding(ui.dp(22), maxOf(ui.dp(48), i.systemWindowInsetTop + ui.dp(12)), ui.dp(22), maxOf(ui.dp(34), i.systemWindowInsetBottom + ui.dp(20))) } }; override fun onViewDetachedFromWindow(x: View) {} })
        orb.contentDescription = "JARVIS"; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; update()
    }
    fun level() { orb.level = v.level }
    fun update() {
        orb.mode = v.state; orb.level = v.level; head.text = if (v.problem.isNotEmpty()) (if (nl) "Dat lukte niet" else "That didn't work") else when (v.state) { Talk.LISTENING -> if (nl) "Ik luister" else "I'm listening"; Talk.THINKING -> if (nl) "Even denken" else "Thinking"; Talk.SPEAKING -> "JARVIS"; else -> "" }
        said.text = v.problem.ifEmpty { v.heard }; answer.text = if (v.state == Talk.LISTENING) "" else v.answer.split('\n').joinToString("\n") { SentenceSplitter.speakable(it) }.trim(); if (v.state == Talk.SPEAKING || v.state == Talk.THINKING) sc.post { sc.fullScroll(FOCUS_DOWN) }
        val key = "${v.state}${v.problem.isEmpty()}$nl"; if (mid.tag == key) return; mid.tag = key; mid.removeAllViews()
        fun add(x: View) = mid.addView(x, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(ui.dp(5), 0, ui.dp(5), 0) })
        if (v.problem.isNotEmpty()) add(ui.button(if (nl) "Opnieuw" else "Try again", icon = R.drawable.ic_mic) { m.talk() }) else if (v.state == Talk.LISTENING) add(ui.button(if (nl) "Klaar" else "Done", icon = R.drawable.ic_check) { v.release() }) else add(ui.button(if (nl) "Onderbreken" else "Interrupt", icon = R.drawable.ic_mic) { m.app.brain.stop(); m.talk() }); add(ui.button(if (nl) "Sluiten" else "Close", false, icon = R.drawable.ic_x) { m.closeVoice() })
    }
    @Suppress("unused") private val h = hands
}
