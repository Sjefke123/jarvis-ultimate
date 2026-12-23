package nl.jarvis.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.device.Updater
import nl.jarvis.app.logic.Updates

/** One button to update JARVIS; the download page is always there as the other way. */
class UpdateScreen(m: MainActivity) : Screen(m) {
    override val title get() = t("App bijwerken", "Update app"); private lateinit var box: LinearLayout; private val up = Updater(app); private var found: Updater.Found? = null
    override fun build(): View { box = ui.col(gap = 10); look(); return ui.page(box).first }
    private fun look() { show(ui.note(t("Ik kijk of er iets nieuws is…", "Checking for something new…"))); load({ up.check() }, { found = null; show(ui.note(it, C.WARN), again()) }) { found = it; result(it) } }
    private fun again() = ui.button(t("Opnieuw kijken", "Check again"), false, icon = R.drawable.ic_refresh) { look() }
    private fun result(f: Updater.Found) {
        if (!f.newer) return show(ui.row(ui.icon(R.drawable.ic_check, C.ACCENT), ui.grow(ui.text(t("Je hebt de nieuwste versie.", "You have the latest version."), 15))), again())
        val v = ArrayList<View>(); v += ui.card(ui.text(t("Versie ${f.version} is er", "Version ${f.version} is here"), 17, C.TEXT, true), ui.note(f.notes), gap = 4)
        val file = f.file; if (file != null) v += ui.button(t("Nu bijwerken", "Update now") + if (file.size > 0) " · ${file.size / 1_000_000} MB" else "", icon = R.drawable.ic_download) { start(file) }
        show(*v.toTypedArray())
    }
    private fun start(f: Updates.File) {
        if (!app.packageManager.canRequestPackageInstalls()) return ui.confirm(t("Installeren toestaan", "Allow installing"), t("Android vraagt één keer of JARVIS apps mag installeren. Zet dat aan, kom terug en tik opnieuw op Nu bijwerken.", "Android asks once whether JARVIS may install apps. Turn it on, come back and tap Update now again."), t("Verder", "Continue")) { m.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))) }
        val go = { val line = ui.text("0%", 16, C.TEXT, true); show(ui.card(ui.note(t("Downloaden. Laat de app open.", "Downloading. Keep the app open.")), line, gap = 4), ui.button(t("Stoppen", "Stop"), false) { up.stop() })
            load({ up.install(f) { p -> app.main.post { line.text = if (p < 100) "$p%" else t("Controleren…", "Checking…") } } }, { show(ui.note(it, C.WARN), again()) }) { show(ui.note(t("Klaar met downloaden. Tik op Bijwerken als Android dat vraagt.", "Download finished. Tap Update when Android asks.")), again()) } }
        if (app.link().wifi) go() else ui.confirm(t("Downloaden via mobiele data?", "Download over mobile data?"), "${f.size / 1_000_000} MB", t("Downloaden", "Download"), f = go)
    }
    /** What is going on, and below it always the way through the website. */
    private fun show(vararg top: View) {
        val url = found?.page ?: Updates.PAGE; val host = Uri.parse(url).host ?: ""; val site = found?.let { it.newer && it.file == null } == true
        box.swap(ui.note(t("Jouw versie: ${up.mine}", "Your version: ${up.mine}")), *top, ui.section(t("Via de website", "Through the website")),
            ui.button(t("Ga naar de downloadpagina", "Go to the download page"), site, icon = R.drawable.ic_globe) { try { m.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) { app.toast(url) } },
            ui.note(t("Dit opent $host. Kies daar het bestand voor jouw apparaat. Voor Android eindigt dat op .apk.", "This opens $host. Choose the file for your device there. For Android it ends in .apk.")),
            ui.note(t("Zet de nieuwe versie over de oude heen. Verwijder JARVIS niet eerst, anders ben je je gesprekken en instellingen kwijt.", "Install the new version over the old one. Don't remove JARVIS first, or you lose your conversations and settings.")))
    }
}
