package nl.jarvis.app.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import nl.jarvis.app.R

object C { const val BG = 0xFF000000.toInt(); const val CARD = 0xFF0B110F.toInt(); const val RAISED = 0xFF121B18.toInt(); const val LINE = 0xFF1C2925.toInt(); const val TEXT = 0xFFEAF2EE.toInt(); const val MUTED = 0xFF93A59D.toInt(); const val ACCENT = 0xFF10B981.toInt(); const val BRIGHT = 0xFF34D399.toInt(); const val TINT = 0xFF0A2E22.toInt(); const val WARN = 0xFFFBBF24.toInt(); const val BAD = 0xFFF87171.toInt() }

/** Small toolkit for building screens in code. */
class Ui(val a: android.content.Context) {
    val d = a.resources.displayMetrics.density
    fun dp(v: Number) = (v.toFloat() * d + 0.5f).toInt()
    fun box(color: Int, r: Number = 18, line: Int? = C.LINE) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat(); if (line != null) setStroke(dp(1), line) }
    fun ripple(bg: GradientDrawable, r: Number = 18) = RippleDrawable(ColorStateList.valueOf(0x2234D399), bg, box(Color.WHITE, r, null))

    fun text(s: CharSequence, size: Number = 15, color: Int = C.TEXT, bold: Boolean = false, lines: Int = 0) = TextView(a).apply { text = s; val easy = (a.applicationContext as nl.jarvis.app.App).prefs.easy; textSize = size.toFloat() * if (easy) 1.12f else 1f; setTextColor(color); typeface = if (bold) MEDIUM else Typeface.SANS_SERIF; setLineSpacing(0f, if (easy) 1.4f else 1.18f); if (easy) { letterSpacing = 0.035f }; includeFontPadding = false; if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END } }
    fun icon(res: Int, color: Int = C.MUTED, size: Number = 22) = ImageView(a).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(color); layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)) }
    fun iconButton(res: Int, label: String, color: Int = C.TEXT, on: () -> Unit) = ImageView(a).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(color); contentDescription = label; scaleType = ImageView.ScaleType.CENTER; background = RippleDrawable(ColorStateList.valueOf(0x2234D399), null, box(Color.WHITE, 24, null)); layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)); setPadding(dp(12), dp(12), dp(12), dp(12)); scaleType = ImageView.ScaleType.FIT_CENTER; setOnClickListener { on() } }
    fun col(vararg v: View, gap: Number = 0, pad: Number = 0) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; if (gap.toFloat() > 0f) GAPS[this] = dp(gap); setPadding(dp(pad), dp(pad), dp(pad), dp(pad)); v.forEachIndexed { i, x -> addView(x, (x.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)).apply { if (i > 0) topMargin = dp(gap) }) } }
    fun row(vararg v: View, gap: Number = 12, pad: Number = 0) = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(pad), dp(pad), dp(pad), dp(pad)); v.forEachIndexed { i, x -> addView(x, (x.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)).apply { if (i > 0) marginStart = dp(gap) }) } }
    fun <T : View> grow(v: T): T = v.apply { layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) }
    fun card(vararg v: View, gap: Number = 10, on: (() -> Unit)? = null) = col(*v, gap = gap, pad = 16).apply { background = if (on == null) box(C.CARD) else ripple(box(C.CARD)); if (on != null) { isClickable = true; isFocusable = true; setOnClickListener { on() } } }
    fun section(s: String) = text(s, 13, C.MUTED, true).apply { setPadding(dp(4), dp(18), 0, dp(2)) }
    fun note(s: String, color: Int = C.MUTED) = text(s, 13, color)
    fun space(h: Number) = View(a).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

    fun button(s: String, primary: Boolean = true, danger: Boolean = false, icon: Int = 0, on: () -> Unit): View = LinearLayout(a).apply {
        gravity = Gravity.CENTER; minimumHeight = dp(48); setPadding(dp(18), dp(10), dp(18), dp(10)); val fg = if (danger) C.BAD else if (primary) 0xFF00130C.toInt() else C.TEXT
        background = ripple(if (primary && !danger) box(C.ACCENT, 24, null) else box(C.RAISED, 24, if (danger) 0x55F87171 else C.LINE), 24); if (icon != 0) addView(icon(icon, fg, 18), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) }); addView(text(s, 15, fg, true).apply { gravity = Gravity.CENTER }); isClickable = true; isFocusable = true; contentDescription = s; setOnClickListener { on() } }
    fun chip(s: String, on: Boolean = false, icon: Int = 0, click: () -> Unit): View = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(44); setPadding(dp(14), dp(8), dp(14), dp(8)); background = ripple(box(if (on) C.TINT else C.CARD, 22, if (on) C.ACCENT else C.LINE), 22); if (icon != 0) addView(icon(icon, if (on) C.BRIGHT else C.ACCENT, 17), LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(8) }); addView(text(s, 14, if (on) C.BRIGHT else C.TEXT)); isSelected = on; isFocusable = true; contentDescription = s; setOnClickListener { click() } }
    /** One line in a list: icon, title, explanation and something on the right. */
    fun item(icon: Int, title: String, sub: String = "", right: View? = null, tint: Int = C.ACCENT, on: (() -> Unit)? = null): View = LinearLayout(a).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(14), dp(11), dp(12), dp(11)); if (icon != 0) addView(FrameLayout(a).apply { background = box(C.RAISED, 12, null); addView(icon(icon, tint, 20), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)) }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(13) })
        addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(text(title, 15, C.TEXT, true, 2)); if (sub.isNotEmpty()) addView(text(sub, 13, C.MUTED, false, 3), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(3) }) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); right?.let { addView(it, (it.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)).apply { marginStart = dp(10) }) }
        if (on != null) { background = RippleDrawable(ColorStateList.valueOf(0x2234D399), null, ColorDrawable(Color.WHITE)); isFocusable = true; setOnClickListener { on() } } }
    fun arrow() = icon(R.drawable.ic_next, C.MUTED, 18)
    fun group(vararg v: View) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = box(C.CARD); clipToOutline = true; v.forEachIndexed { i, x -> if (i > 0) addView(View(a).apply { setBackgroundColor(C.LINE) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1))); addView(x, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) } }
    fun toggle(on: Boolean, label: String, f: (Boolean) -> Unit) = Toggle(a, on, label, f).apply { layoutParams = LinearLayout.LayoutParams(dp(52), dp(48)) }
    fun switchItem(icon: Int, title: String, sub: String, on: Boolean, f: (Boolean) -> Unit): View { val t = toggle(on, title, f); return item(icon, title, sub, t) { t.performClick() } }
    fun field(hint: String, value: String = "", secret: Boolean = false, multi: Boolean = false, url: Boolean = false) = EditText(a).apply { this.hint = hint; setText(value); textSize = 15f; setTextColor(C.TEXT); setHintTextColor(0xFF74867E.toInt()); background = box(C.RAISED, 14); setPadding(dp(14), dp(13), dp(14), dp(13)); minHeight = dp(48); inputType = when { secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; url -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; multi -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; else -> InputType.TYPE_CLASS_TEXT }; if (multi) { minLines = 2; maxLines = 6; gravity = Gravity.TOP }; if (secret) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO }
    fun slider(title: String, min: Int, max: Int, value: Int, show: (Int) -> String, done: (Int) -> Unit): View { val v = text(show(value), 14, C.BRIGHT, true); val bar = SeekBar(a).apply { this.max = max - min; progress = value - min; progressTintList = ColorStateList.valueOf(C.ACCENT); thumbTintList = ColorStateList.valueOf(C.BRIGHT); progressBackgroundTintList = ColorStateList.valueOf(0xFF3A4C45.toInt()); contentDescription = title; setPadding(dp(12), dp(14), dp(12), dp(14)); setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { v.text = show(p + min) }; override fun onStartTrackingTouch(s: SeekBar) {}; override fun onStopTrackingTouch(s: SeekBar) { done(s.progress + min) } }) }; return col(row(grow(text(title, 15)), v).apply { setPadding(dp(14), dp(12), dp(14), 0) }, bar) }
    fun meter(name: String, pct: Double?, extra: String = "") = Meter(a, name, pct, extra).apply { layoutParams = LinearLayout.LayoutParams(0, dp(66), 1f) }
    fun page(vararg v: View): Pair<View, LinearLayout> { val c = col(*v, gap = 10).apply { setPadding(dp(16), dp(4), dp(16), dp(28)) }; return ScrollView(a).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; clipToPadding = false; addView(c, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) } to c }
    fun empty(icon: Int, title: String, sub: String, vararg more: View) = col(icon(icon, C.ACCENT, 34).apply { layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { gravity = Gravity.CENTER } }, text(title, 17, C.TEXT, true).apply { gravity = Gravity.CENTER }, text(sub, 14, C.MUTED).apply { gravity = Gravity.CENTER }, *more, gap = 12).apply { setPadding(dp(20), dp(44), dp(20), dp(24)) }

    /** Panel from the bottom for details and choices. */
    fun sheet(title: String, vararg v: View): Dialog { val dlg = Dialog(a, R.style.Sheet); val c = col(text(title, 18, C.TEXT, true).apply { setPadding(dp(4), dp(4), dp(4), dp(6)) }, *v, gap = 10).apply { setPadding(dp(18), dp(20), dp(18), dp(22)) }; dlg.setContentView(ScrollView(a).apply { background = GradientDrawable().apply { setColor(0xFF080D0B.toInt()); cornerRadii = floatArrayOf(dp(26).toFloat(), dp(26).toFloat(), dp(26).toFloat(), dp(26).toFloat(), 0f, 0f, 0f, 0f); setStroke(dp(1), C.LINE) }; addView(c); setOnApplyWindowInsetsListener { w, i -> @Suppress("DEPRECATION") w.setPadding(0, 0, 0, i.systemWindowInsetBottom); i } }); dlg.window!!.apply { setGravity(Gravity.BOTTOM); setLayout(MATCH_PARENT, WRAP_CONTENT); @Suppress("DEPRECATION") setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }; if ((a as? Activity)?.isFinishing != true) dlg.show(); return dlg }
    fun confirm(title: String, body: String, yes: String, danger: Boolean = false, no: String = "", f: () -> Unit) { var dl: Dialog? = null; dl = sheet(title, text(body, 15, C.MUTED), space(4), button(yes, true, danger) { dl?.dismiss(); f() }, button(no.ifEmpty { if ((a.applicationContext as nl.jarvis.app.App).nl) "Annuleren" else "Cancel" }, false) { dl?.dismiss() }) }
    fun choose(title: String, options: List<Triple<String, String, Boolean>>, f: (Int) -> Unit) { var dl: Dialog? = null; dl = sheet(title, group(*options.mapIndexed { i, o -> item(0, o.first, o.second, if (o.third) icon(R.drawable.ic_check, C.BRIGHT, 20) else null) { dl?.dismiss(); f(i) } }.toTypedArray())) }
    companion object { val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); val MONO: Typeface = Typeface.MONOSPACE }
}

class Toggle(c: Context, var on: Boolean, label: String, private val f: (Boolean) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var x = if (on) 1f else 0f; private val d = resources.displayMetrics.density
    init { contentDescription = label; isClickable = true; isFocusable = true; setOnClickListener { set(!on); f(on) } }
    fun set(v: Boolean) { on = v; ValueAnimator.ofFloat(x, if (v) 1f else 0f).apply { duration = 150; addUpdateListener { x = it.animatedValue as Float; invalidate() } }.start() }
    override fun onDraw(c: Canvas) { val w = 46 * d; val h = 27 * d; val l = (width - w) / 2; val t = (height - h) / 2; p.color = mix(0xFF2A3934.toInt(), C.ACCENT, x); c.drawRoundRect(l, t, l + w, t + h, h / 2, h / 2, p); p.color = Color.WHITE; c.drawCircle(l + h / 2 + (w - h) * x, t + h / 2, h / 2 - 3.5f * d, p) }
    override fun onInitializeAccessibilityNodeInfo(i: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(i); i.className = "android.widget.Switch"; i.isCheckable = true; @Suppress("DEPRECATION") i.setChecked(on) }
}
fun mix(a: Int, b: Int, t: Float): Int { fun m(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * t).toInt()
    return (m(24) shl 24) or (m(16) shl 16) or (m(8) shl 8) or m(0) }

/** Label, value and a thin bar; colour changes when something is nearly full. */
class Meter(c: Context, private val name: String, pct: Double?, private val extra: String) : View(c) {
    private val v = pct?.takeIf { !it.isNaN() }; private val d = resources.displayMetrics.density; private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { contentDescription = "$name ${v?.toInt() ?: "onbekend"}% $extra" }
    override fun onDraw(c: Canvas) { p.typeface = Typeface.SANS_SERIF; p.textSize = 12.5f * d; p.color = C.MUTED; c.drawText(name, 0f, 14 * d, p); p.typeface = Ui.MEDIUM; p.textSize = 20 * d; p.color = C.TEXT; val s = v?.let { "${Math.round(it)}%" } ?: "–"; c.drawText(s, 0f, 39 * d, p); if (extra.isNotEmpty()) { val w = p.measureText(s); p.typeface = Typeface.SANS_SERIF; p.textSize = 11.5f * d; p.color = C.MUTED; c.drawText(extra, w + 6 * d, 39 * d, p) }; val y = 52 * d; p.color = 0xFF1E2C27.toInt(); c.drawRoundRect(0f, y, width.toFloat(), y + 4 * d, 2 * d, 2 * d, p); val x = (v ?: 0.0).coerceIn(0.0, 100.0); p.color = if (x >= 90) C.BAD else if (x >= 75) C.WARN else C.ACCENT; if (x > 0) c.drawRoundRect(0f, y, (width * x / 100).toFloat().coerceAtLeast(4 * d), y + 4 * d, 2 * d, 2 * d, p) }
}

/** History of a value as a thin line with a soft fill. */
class Spark(c: Context, private val pts: List<Float>, private val label: String) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val d = resources.displayMetrics.density; init { contentDescription = label }
    override fun onDraw(c: Canvas) { if (pts.size < 2) return; val h = height - 6 * d; val path = android.graphics.Path(); pts.forEachIndexed { i, v -> val x = width * i / (pts.size - 1f); val y = 3 * d + h * (1 - v.coerceIn(0f, 100f) / 100); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }; p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = C.ACCENT; p.strokeJoin = Paint.Join.ROUND; c.drawPath(path, p); path.lineTo(width.toFloat(), height.toFloat()); path.lineTo(0f, height.toFloat()); path.close(); p.style = Paint.Style.FILL; p.shader = android.graphics.LinearGradient(0f, 0f, 0f, height.toFloat(), 0x4410B981, 0, android.graphics.Shader.TileMode.CLAMP); c.drawPath(path, p); p.shader = null }
}

/** JARVIS himself: a living cloud of points that turns in 3D and swells with the voice. */
class Orb(c: Context) : View(c) {
    var level = 0f; var mode = nl.jarvis.app.voice.Talk.IDLE; set(v) { field = v; last = 0; invalidate() }
    /** Only the points, for the small logo that floats over other apps: fewer, bigger, and nothing behind them. */
    var bare = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }; private var smooth = 0f; private var t = 0f; private var turn = 0f; private var last = 0L
    private val still = android.provider.Settings.Global.getFloat(c.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    private var glow: android.graphics.Shader? = null
    /** Points spread evenly over a ball, and room for those of each depth so they can be drawn in one go. */
    private val base = FloatArray(N * 3).also { for (i in 0 until N) { val y = 1f - 2f * (i + 0.5f) / N; val q = kotlin.math.sqrt(1f - y * y); val a = i * 2.39996f; it[i * 3] = kotlin.math.cos(a) * q; it[i * 3 + 1] = y; it[i * 3 + 2] = kotlin.math.sin(a) * q } }
    private val dots = Array(DEPTHS) { FloatArray(N * 2) }; private val count = IntArray(DEPTHS)
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { glow = android.graphics.RadialGradient(w / 2f, h / 2f, maxOf(1f, minOf(w, h) * 0.5f), intArrayOf(0x6B10B981, 0x1F10B981, 0), floatArrayOf(0f, 0.5f, 1f), android.graphics.Shader.TileMode.CLAMP) }
    override fun onDraw(c: Canvas) {
        val now = System.nanoTime(); val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.1f); last = now; val busy = mode != nl.jarvis.app.voice.Talk.IDLE
        val speed = when (mode) { nl.jarvis.app.voice.Talk.THINKING -> 1.8f; nl.jarvis.app.voice.Talk.IDLE -> 0.25f; else -> 0.7f }
        if (!still) { t += dt * (if (busy) 1.8f else 0.6f); turn += dt * speed }
        smooth += (level - smooth) * 0.25f
        val wave = when (mode) { nl.jarvis.app.voice.Talk.LISTENING -> 0.12f + smooth * 0.28f; nl.jarvis.app.voice.Talk.SPEAKING -> 0.19f + 0.07f * kotlin.math.sin(t * 6f); nl.jarvis.app.voice.Talk.THINKING -> 0.17f; else -> 0.11f }
        val cx = width / 2f; val cy = height / 2f; val r = minOf(width, height) * (if (bare) 0.39f else 0.29f)
        if (!bare) { p.style = Paint.Style.FILL; p.shader = glow; c.drawCircle(cx, cy, minOf(width, height) * 0.5f, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.012f; p.color = 0x2234D399; c.drawCircle(cx, cy, r * 1.42f, p); c.drawCircle(cx, cy, r * 1.62f, p) }
        p.style = Paint.Style.STROKE
        val s = kotlin.math.sin(turn); val co = kotlin.math.cos(turn); count.fill(0)
        for (i in 0 until N step (if (bare) 5 else 1)) {
            val x = base[i * 3]; val y = base[i * 3 + 1]; val z = base[i * 3 + 2]
            // A few slow waves through each other make the shape move like something alive.
            val n = kotlin.math.sin(x * 2.3f + t * 1.3f) * kotlin.math.sin(y * 2.9f - t) * kotlin.math.sin(z * 2.1f + t * 0.7f) + 0.55f * kotlin.math.sin(x * 4.1f - t * 1.9f + y * 3.3f) + 0.35f * kotlin.math.sin(z * 5.2f + t + x * 2f)
            val rr = 1f + wave * n; val x1 = (x * co + z * s) * rr; val z1 = (z * co - x * s) * rr
            val f = 3.4f / (3.4f - z1) * r; val d = (((z1 + 1.2f) / 2.4f) * DEPTHS).toInt().coerceIn(0, DEPTHS - 1)
            dots[d][count[d]++] = cx + x1 * f; dots[d][count[d]++] = cy + y * rr * f
        }
        for (d in 0 until DEPTHS) { val near = d / (DEPTHS - 1f)
            p.strokeWidth = r * (0.014f + 0.026f * near) * (if (bare) 2.6f else 1f)
            p.color = android.graphics.Color.argb((70 + 185 * near).toInt(), (16 + 150 * near * near).toInt(), (150 + 100 * near).toInt(), (100 + 110 * near).toInt())
            c.drawPoints(dots[d], 0, count[d], p) }
        // About thirty pictures a second while waiting, to spare the battery; Android stops them when the screen is not shown.
        if (!still && isAttachedToWindow) { if (busy) postInvalidateOnAnimation() else postInvalidateDelayed(33) }
    }
    private companion object { const val N = 1600; const val DEPTHS = 6 }
}
fun View.appear() { alpha = 0f; translationY = 14f; animate().alpha(1f).translationY(0f).setDuration(180).setInterpolator(DecelerateInterpolator()).start() }
/** The space between the parts of a column, so that it stays when the parts are replaced. */
private val GAPS = java.util.WeakHashMap<View, Int>()
fun ViewGroup.swap(vararg v: View) { removeAllViews(); val g = GAPS[this] ?: 0; v.forEachIndexed { i, x -> addView(x); if (g > 0 && i > 0) (x.layoutParams as? LinearLayout.LayoutParams)?.let { p -> if (p.topMargin == 0) { p.topMargin = g; x.layoutParams = p } } } }
