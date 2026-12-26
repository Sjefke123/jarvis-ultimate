package nl.jarvis.app.ui

import android.view.View
import android.widget.LinearLayout
import nl.jarvis.app.R
import nl.jarvis.app.device.HomeAssistant

/** Link Home Assistant once; after that the lights and switches are here and work by voice. */
class SmartHomeScreen(m: MainActivity) : Screen(m) {
    override val title get() = t("Slim huis", "Smart home"); private lateinit var box: LinearLayout; private val ha = HomeAssistant(app)
    override fun build(): View { box = ui.col(gap = 10); if (ha.linked) devices() else form(""); return ui.page(box).first }
    private fun form(problem: String) {
        // A Home Assistant that was found on one of the servers is filled in already.
        val found = try { app.finder.list().firstOrNull { (it.name + " " + it.about).replace(" ", "").contains("homeassistant", true) }?.url ?: "" } catch (e: Exception) { "" }
        val url = ui.field(t("Adres, bijvoorbeeld http://192.168.1.5:8123", "Address, for example http://192.168.1.5:8123"), ha.url.ifEmpty { found }, url = true); val key = ui.field(t("Langlevende toegangssleutel", "Long-lived access token"), secret = true)
        box.swap(ui.note(t("In Home Assistant: tik op je naam, kies Beveiliging en maak een langlevende toegangssleutel. Plak die hier.", "In Home Assistant: tap your name, choose Security and create a long-lived access token. Paste it here.")), url, key,
            ui.button(t("Koppelen", "Link"), icon = R.drawable.ic_link) { val a = url.text.toString(); val k = key.text.toString(); if (a.isBlank() || k.isBlank()) app.toast(t("Vul het adres en de sleutel in.", "Enter the address and the key.")) else { box.addView(ui.note(t("Even kijken…", "Checking…"))); load({ ha.link(a, k) }, { form(it) }) { app.toast(t("Gekoppeld: $it apparaten", "Linked: $it devices")); devices() } } },
            ui.note(problem, C.WARN), ui.note(t("De sleutel staat versleuteld op deze telefoon en gaat alleen naar dit adres.", "The key is stored encrypted on this phone and only goes to this address.")))
    }
    private fun devices() {
        box.swap(ui.note(t("Apparaten ophalen…", "Getting devices…")))
        load({ ha.entities() }, { box.swap(ui.note(it, C.WARN), ui.button(t("Opnieuw proberen", "Try again"), false, icon = R.drawable.ic_refresh) { devices() }, unlink()) }) { all ->
            val rows = all.filter { it.domain in setOf("light", "switch", "fan", "input_boolean") && it.state in setOf("on", "off") }.sortedWith(compareBy({ it.domain != "light" }, { it.name.lowercase() })).take(60)
            val list: View = if (rows.isEmpty()) ui.note(t("Geen lampen of schakelaars gevonden.", "No lights or switches found.")) else ui.group(*rows.map { e -> ui.switchItem(R.drawable.ic_zap, e.name, "", e.state == "on") { on -> load({ ha.control(e.id, if (on) "turn_on" else "turn_off", sure = true) }, { app.toast(it); devices() }) {} } }.toTypedArray())
            box.swap(ui.note(t("Zeg bijvoorbeeld: “Jarvis, doe de lamp in de woonkamer aan.”", "Say for example: “Jarvis, turn on the living room lamp.”")), list, ui.button(t("Vernieuwen", "Refresh"), false, icon = R.drawable.ic_refresh) { devices() }, unlink())
        }
    }
    private fun unlink() = ui.button(t("Ontkoppelen", "Unlink"), false, danger = true) { ui.confirm(t("Ontkoppelen?", "Unlink?"), t("De sleutel wordt van deze telefoon gewist.", "The key is removed from this phone."), t("Ontkoppelen", "Unlink"), true) { ha.unlink(); form("") } }
}
