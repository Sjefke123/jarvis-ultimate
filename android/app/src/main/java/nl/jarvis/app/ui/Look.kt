package nl.jarvis.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.logic.*
import nl.jarvis.app.service.Eyes

/** Turns looking along on or off, and says plainly when JARVIS looks. */
class LookScreen(m: MainActivity) : Screen(m) {
    override val title get() = t("Meekijken met je scherm", "Look at your screen"); private lateinit var box: LinearLayout
    override fun build(): View { box = ui.col(gap = 10); draw(); return ui.page(box).first }
    override fun event(what: String) { if (what == "eyes" || what == "grants") draw() }
    override fun shown() = draw()
    private fun go(i: Intent) { try { m.startActivity(i) } catch (_: Exception) { app.toast(t("Dit scherm opent niet op deze telefoon.", "This screen does not open on this phone.")) } }
    private fun draw() {
        val on = Eyes.me != null; val l = app.grants.level("screen"); val v = ArrayList<View>()
        v += ui.note(t("JARVIS kijkt alleen als jij iets vraagt over je scherm. Vraag je niets, dan kijkt hij niet.", "JARVIS only looks when you ask something about your screen. If you ask nothing, it does not look."))
        if (!Eyes.present(app)) { v += ui.note(t("Meekijken zit niet in deze versie van de app. Maak een schermafdruk en stuur die in het gesprek, dan leg ik hem uit.", "Looking at your screen is not in this version of the app. Take a screenshot and send it in the chat, then I will explain it.")); return box.swap(*v.toTypedArray()) }
        if (!on) { v += ui.button(t("Aanzetten", "Turn on"), icon = R.drawable.ic_check) { go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            v += ui.note(t("Tik in het scherm dat opent op JARVIS en zet hem aan.", "In the screen that opens, tap JARVIS and turn it on."))
            if (Build.VERSION.SDK_INT >= 33) { v += ui.note(t("Zegt Android dat het beperkt is? Open dan de app-info, tik rechtsboven op de drie puntjes en kies Beperkte instellingen toestaan. Probeer het daarna opnieuw.", "Does Android say it is restricted? Open the app info, tap the three dots at the top right and choose Allow restricted settings. Then try again.")); v += ui.button(t("App-info openen", "Open app info"), false) { go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}"))) } }
        } else { val names = listOf(t("Aan", "On"), t("Eerst vragen", "Ask first"), t("Uit", "Off")); val k = listOf(Level.ON, Level.ASK, Level.OFF)
            v += ui.group(ui.item(R.drawable.ic_search, t("Kijken als ik iets vraag", "Look when I ask"), names[k.indexOf(l)], ui.arrow()) { ui.choose(t("Kijken als ik iets vraag", "Look when I ask"), names.mapIndexed { i, n -> Triple(n, "", l == k[i]) }) { app.grants.set("screen", k[it]); draw() } })
            v += ui.button(t("Helemaal uitzetten", "Turn off completely"), false) { go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }
        v += ui.section(t("Zo gebruik je het", "How to use it"))
        v += ui.note(t("Open een andere app. Tik op het zwevende logo of zeg Hey Jarvis. Vraag dan: “Wat staat er op mijn scherm?”, “Wat betekent dit?” of “Lees dit voor.”", "Open another app. Tap the floating logo or say Hey Jarvis. Then ask: “What is on my screen?”, “What does this mean?” or “Read this.”"))
        v += ui.section(t("Privé", "Private"))
        v += ui.note(t("Wat JARVIS ziet, wordt niet bewaard. Met een AI op de telefoon blijft het op je telefoon. Met online AI gaat de tekst van dat scherm naar die aanbieder. Wachtwoordvelden, wachtwoord-apps en bekende bank-apps leest JARVIS nooit.", "What JARVIS sees is not kept. With an AI on the phone it stays on your phone. With online AI the text of that screen goes to that provider. JARVIS never reads password fields, password apps and known bank apps."))
        box.swap(*v.toTypedArray())
    }
}
