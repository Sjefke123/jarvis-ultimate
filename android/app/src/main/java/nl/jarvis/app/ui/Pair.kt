package nl.jarvis.app.ui

import nl.jarvis.app.logic.Ago
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import nl.jarvis.app.R
import nl.jarvis.app.logic.PairInfo
import nl.jarvis.app.logic.Pairing

class PairScreen(m: MainActivity, private val link: PairInfo? = null) : Screen(m) {
    override val title get() = t("Computer", "Computer"); private lateinit var out: LinearLayout
    override fun build(): View { out = ui.col(gap = 10); if (link != null) ask(link) else if (app.prefs.paired) linked() else start(); return ui.page(out).first }
    private fun linked() { val p = app.prefs; out.swap(ui.group(ui.item(R.drawable.ic_monitor, app.pc.host, if (app.pc.online) t("Verbonden", "Connected") else t("Niet bereikbaar", "Not reachable")), ui.item(R.drawable.ic_link, t("Adres", "Address"), p.pcUrl.substringAfter("//")), ui.item(R.drawable.ic_settings, t("Wat mag JARVIS hier", "What JARVIS may do here"), t("Alles of alleen bepaalde dingen", "Everything or only some things"), ui.arrow()) { m.open(GrantsScreen(m)) }, ui.item(R.drawable.ic_shield, t("Beveiliging", "Security"), if (p.pcFp.isEmpty()) t("Via Tailscale of een erkend certificaat", "Through Tailscale or a recognised certificate") else t("Vast certificaat ", "Pinned certificate ") + Pairing.prettyFp(p.pcFp).take(19) + "…"), ui.item(R.drawable.ic_refresh, t("Nu synchroniseren", "Sync now"), app.sync.error.ifEmpty { if (p.syncAt > 0) t("Laatst ", "Last ") + Ago.text(p.syncAt, System.currentTimeMillis(), app.nl) else "" }, ui.arrow()) { load({ if (!app.sync.run()) throw Exception(app.sync.error) }) { app.toast(t("Gesynchroniseerd", "Synced")); linked() } }), ui.space(6), ui.button(t("Andere computer koppelen", "Link another computer"), false, icon = R.drawable.ic_link) { start() }, ui.space(6), ui.button(t("Ontkoppelen", "Unlink"), false, true) { ui.confirm(t("Computer ontkoppelen?", "Unlink computer?"), t("Gesprekken en geheugen op deze telefoon blijven staan.", "Conversations and memory stay on this phone."), t("Ontkoppelen", "Unlink"), true) { app.pc.unpair(); app.applyBackground(); m.refresh() } }) }
    private fun start() { val adr = ui.field(t("Adres, bijvoorbeeld 192.168.1.10", "Address, for example 192.168.1.10"), url = true); val code = ui.field(t("Code van 8 tekens", "8-character code")).apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        out.swap(ui.text(t("Open JARVIS op je computer en kies Telefoon koppelen. Scan de code die daar verschijnt.", "Open JARVIS on your computer and choose Link phone. Scan the code shown there."), 15, C.MUTED), ui.space(10), ui.button(t("Code scannen", "Scan code"), icon = R.drawable.ic_camera) { m.ask(android.Manifest.permission.CAMERA) { ok -> if (ok) m.open(ScanScreen(m)) else app.toast(t("Zonder camera kun je de code hieronder intypen.", "Without the camera you can type the code below.")) } }, ui.section(t("Of typ het over", "Or type it")), adr, ui.space(10), code, ui.space(10), ui.button(t("Verder", "Continue"), false) { val u = Pairing.address(adr.text.toString()); val c = Pairing.normalizeCode(code.text.toString()); if (u == null || c.length < 6) app.toast(t("Vul het adres en de code in.", "Enter the address and the code.")) else load({ app.pc.peekFingerprint(u) }) { fp -> ask(PairInfo(listOf(u), c, fp), fp.isNotEmpty()) } }) }
    /** Typing the address by hand means the certificate must be compared by eye. */
    private fun ask(i: PairInfo, manual: Boolean = false) { val fp = Pairing.prettyFp(i.fp)
        out.swap(ui.card(ui.row(ui.icon(R.drawable.ic_monitor, C.ACCENT), ui.grow(ui.text(i.urls.first().substringAfter("//"), 17, C.TEXT, true))), ui.text(if (manual) t("Vergelijk deze controlecode met die op je computer. Koppel alleen als ze gelijk zijn.", "Compare this check code with the one on your computer. Only link if they are the same.") else t("Je telefoon krijgt toegang tot JARVIS op deze computer. Doe dit alleen met je eigen computer.", "Your phone will get access to JARVIS on this computer. Only do this with your own computer."), 14, C.MUTED), *(if (manual) arrayOf<View>(ui.text(fp, 15, C.BRIGHT).apply { typeface = Ui.MONO; setLineSpacing(0f, 1.4f) }) else emptyArray()), gap = 12), ui.space(10), ui.button(if (manual) t("Codes zijn gelijk, koppelen", "Codes match, link") else t("Koppelen", "Link"), icon = R.drawable.ic_link) { out.swap(ui.empty(R.drawable.ic_link, t("Koppelen…", "Linking…"), "")); load({ app.pc.pair(i) }, { e -> out.swap(ui.empty(R.drawable.ic_x, t("Koppelen lukte niet", "Linking failed"), e, ui.button(t("Opnieuw", "Try again"), false) { start() })) }) { n -> app.prefs.welcomed = true; app.applyBackground(); out.swap(ui.empty(R.drawable.ic_check, t("Gekoppeld met $n", "Linked with $n"), t("Gesprekken, geheugen en skills zijn nu gedeeld.", "Conversations, memory and skills are now shared."), ui.button(t("Beginnen", "Start")) { m.askNotify { m.tab(0) } })) } }, ui.space(8), ui.button(t("Annuleren", "Cancel"), false) { m.back() }) }
}

/** Reads the pairing QR code with the camera; pictures are never stored. */
class ScanScreen(m: MainActivity, /** reads a ServerDeck code instead of one of the computer */ private val deck: ((String) -> Unit)? = null) : Screen(m) {
    override val title get() = t("Code scannen", "Scan code"); private var cam: CameraDevice? = null; private var ses: CameraCaptureSession? = null; private var rd: ImageReader? = null; private var th: HandlerThread? = null; private var done = false; private lateinit var tv: TextureView
    override fun build(): View { tv = TextureView(m); tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener { override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) = start(s, w, h); override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {}; override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { stop(); return true }; override fun onSurfaceTextureUpdated(s: SurfaceTexture) {} }
        return FrameLayout(m).apply { addView(tv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)); addView(View(m).apply { background = ui.box(0, 28, C.BRIGHT) }, FrameLayout.LayoutParams(ui.dp(250), ui.dp(250), Gravity.CENTER)); addView(ui.text(t("Richt op de code op je computerscherm", "Point at the code on your computer screen"), 15).apply { gravity = Gravity.CENTER; background = ui.box(0xCC000000.toInt(), 20, null); setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10)) }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = ui.dp(32) }) } }
    override fun hidden() = stop()
    @SuppressLint("MissingPermission") private fun start(st: SurfaceTexture, vw: Int, vh: Int) {
        val cm = m.getSystemService(Context.CAMERA_SERVICE) as CameraManager; try {
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: cm.cameraIdList.firstOrNull() ?: throw Exception(t("Geen camera gevonden.", "No camera found.")); val ch = cm.getCameraCharacteristics(id); val z = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputSizes(ImageFormat.YUV_420_888).filter { it.width in 640..1920 }.minByOrNull { kotlin.math.abs(it.width * it.height - 1280 * 720) }!!
            st.setDefaultBufferSize(z.width, z.height); val r = vh * z.height.toFloat() / (vw * z.width); tv.setTransform(android.graphics.Matrix().apply { if (r < 1) setScale(1f / 1f, 1f, vw / 2f, vh / 2f); val s = z.width.toFloat() / z.height * vw / vh; if (s >= 1) setScale(1f, s, vw / 2f, vh / 2f) else setScale(1 / s, 1f, vw / 2f, vh / 2f) })
            val t = HandlerThread("scan").apply { start() }; th = t; val h = Handler(t.looper); val q = QRCodeReader(); val ir = ImageReader.newInstance(z.width, z.height, ImageFormat.YUV_420_888, 2); rd = ir
            ir.setOnImageAvailableListener({ x -> val im = x.acquireLatestImage() ?: return@setOnImageAvailableListener; try { if (!done) { val p = im.planes[0]; val b = ByteArray(p.buffer.remaining()); p.buffer.get(b); val txt = q.decode(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(b, p.rowStride, im.height, 0, 0, im.width, im.height, false))), mapOf(DecodeHintType.TRY_HARDER to true)).text; if (deck != null) { if ("\"serverdeck\"" in txt) { done = true; app.main.post { m.back(); deck.invoke(txt) } } } else Pairing.parse(txt)?.let { i -> done = true; app.main.post { m.back(); m.back(); m.open(PairScreen(m, i)) } } } } catch (_: Exception) {} finally { q.reset(); im.close() } }, h)
            cm.openCamera(id, object : CameraDevice.StateCallback() { override fun onOpened(c: CameraDevice) { cam = c; val pv = Surface(st); @Suppress("DEPRECATION") c.createCaptureSession(listOf(pv, ir.surface), object : CameraCaptureSession.StateCallback() { override fun onConfigured(s: CameraCaptureSession) { ses = s; try { s.setRepeatingRequest(c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(pv); addTarget(ir.surface); set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) }.build(), null, h) } catch (_: Exception) {} }; override fun onConfigureFailed(s: CameraCaptureSession) {} }, h) }; override fun onDisconnected(c: CameraDevice) = c.close(); override fun onError(c: CameraDevice, e: Int) { c.close() } }, h)
        } catch (e: Exception) { app.toast(e.message ?: "Camera werkt niet") }
    }
    private fun stop() { try { ses?.close() } catch (_: Exception) {}; cam?.close(); rd?.close(); th?.quitSafely(); ses = null; cam = null; rd = null; th = null }
}

class Welcome(m: MainActivity) : Screen(m) {
    override val title = "JARVIS"; override val bar = false
    override fun build(): View { val go = { s: Screen? -> m.open(GrantsScreen(m) { app.prefs.welcomed = true; m.tab(0); s?.let { m.open(it) } }) }; val best = app.local.ranked().firstOrNull { it.recommended }?.model
        val tongue = LinearLayout(m).apply { gravity = Gravity.CENTER; for ((k, n) in listOf("nl" to "Nederlands", "en" to "English")) addView(ui.chip(n, app.prefs.lang == k) { if (app.prefs.lang != k) { app.prefs.lang = k; app.prefs.langSet = true; m.refresh() } }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(ui.dp(5), 0, ui.dp(5), ui.dp(6)) }) }
        return ui.page(ui.space(18), Orb(m).apply { layoutParams = LinearLayout.LayoutParams(ui.dp(190), ui.dp(190)).apply { gravity = Gravity.CENTER } }, ui.text(t("Hallo, ik ben JARVIS", "Hello, I am JARVIS"), 25, C.TEXT, true).apply { gravity = Gravity.CENTER }, ui.text(t("Hoe wil je beginnen? Je kunt later alles combineren.", "How do you want to start? You can combine everything later."), 15, C.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, ui.dp(10)) }, tongue,
            ui.group(ui.item(R.drawable.ic_monitor, t("Koppel mijn computer", "Link my computer"), t("Alle agents, skills en bediening op afstand", "All agents, skills and remote control"), ui.arrow()) { go(PairScreen(m)) }, ui.item(R.drawable.ic_globe, t("Gebruik een online aanbieder", "Use an online provider"), t("FreeLLMAPI, OpenRouter, Groq en meer", "FreeLLMAPI, OpenRouter, Groq and more"), ui.arrow()) { go(SourcesScreen(m)) }, *(if (app.local.available) arrayOf(ui.item(R.drawable.ic_cpu, t("Draai AI op deze telefoon", "Run AI on this phone"), t("Werkt zonder internet", "Works without internet") + (best?.let { " · ${it.name}, ${it.mb} MB" } ?: ""), ui.arrow()) { go(ModelsScreen(m)) }) else emptyArray())), ui.button(t("Eerst rondkijken", "Look around first"), false) { go(null) }).first }
}
