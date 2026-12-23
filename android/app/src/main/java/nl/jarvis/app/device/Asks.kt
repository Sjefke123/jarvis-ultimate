package nl.jarvis.app.device

import android.app.Dialog
import android.os.Looper
import nl.jarvis.app.App
import nl.jarvis.app.service.Notes
import nl.jarvis.app.ui.C
import nl.jarvis.app.ui.MainActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Permission for one action by the phone itself. Shows exactly what will happen; no answer means no. */
object Asks {
    class Ask(val title: String, val detail: String, val danger: Boolean, val always: (() -> Unit)?) { val done = CountDownLatch(1); @Volatile var ok = false; var dialog: Dialog? = null; fun answer(v: Boolean) { if (done.count > 0) { ok = v; done.countDown() } } }
    private val open = ConcurrentHashMap<String, Ask>()
    /** Waits on a background thread for the user. With the app closed a notification leads to the question. */
    fun ask(app: App, title: String, detail: String, danger: Boolean, seconds: Long = 120, always: (() -> Unit)? = null): Boolean {
        check(Looper.myLooper() != Looper.getMainLooper()); val a = Ask(title, detail, danger, always); val id = nl.jarvis.app.data.newId("ask"); open[id] = a
        try { app.changed("ask"); if (!app.visible && !app.floating && !Notes.show(app, if (app.nl) "JARVIS vraagt toestemming" else "JARVIS asks permission", title, Notes.ASK, Notes.open(app, "ask"), id.hashCode())) return false
            a.done.await(seconds, TimeUnit.SECONDS); return a.ok } finally { a.answer(false); open.remove(id); Notes.cancel(app, id.hashCode()); app.main.post { a.dialog?.dismiss(); app.changed("ask") } }
    }
    /** The oldest open question, for the floating JARVIS. */
    fun first() = open.values.firstOrNull { it.done.count > 0 }
    /** Called by the open and unlocked app. */
    fun show(m: MainActivity) { val nl = m.app.nl; val ui = m.ui; if (m.isFinishing || m.isDestroyed) return
        for (a in open.values) { if (a.done.count == 0L || a.dialog?.isShowing == true) continue
            a.dialog = ui.sheet(if (nl) "JARVIS vraagt toestemming" else "JARVIS asks permission", ui.card(ui.text(a.title, 16, C.TEXT, true), ui.text(a.detail.take(4000), 14, C.MUTED).apply { setTextIsSelectable(true) }), *(if (a.danger) arrayOf(ui.note(if (nl) "Dit kan gevolgen hebben die niet terug te draaien zijn." else "This may have effects that can't be undone.", C.WARN)) else emptyArray()),
                ui.button(if (nl) "Eén keer toestaan" else "Allow once", true, a.danger) { a.answer(true); a.dialog?.dismiss() }, *(a.always?.let { f -> arrayOf(ui.button(if (nl) "Altijd toestaan" else "Always allow", false) { f(); a.answer(true); a.dialog?.dismiss() }) } ?: emptyArray()), ui.button(if (nl) "Weigeren" else "Deny", false) { a.dialog?.dismiss() }).apply { setOnDismissListener { a.answer(false) } } }
    }
}
