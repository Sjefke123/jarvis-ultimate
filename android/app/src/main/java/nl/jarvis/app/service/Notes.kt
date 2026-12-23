package nl.jarvis.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import nl.jarvis.app.App
import nl.jarvis.app.R
import nl.jarvis.app.net.*
import nl.jarvis.app.ui.MainActivity
import org.json.JSONObject

object Notes {
    const val INFO = "meldingen"; const val ASK = "goedkeuren"; const val LINK = "verbinding"; const val ALERT = "waarschuwing"
    fun channels(app: App) { val m = app.getSystemService(NotificationManager::class.java)!!; val n = app.nl; for ((id, name, imp) in listOf(Triple(INFO, if (n) "Meldingen" else "Notifications", 3), Triple(ALERT, if (n) "Problemen" else "Problems", 4), Triple(ASK, if (n) "Toestemming vragen" else "Permission requests", 4), Triple(LINK, if (n) "Actief op de achtergrond" else "Active in the background", 2))) m.createNotificationChannel(NotificationChannel(id, name, imp)) }
    fun open(app: App, screen: String): PendingIntent = PendingIntent.getActivity(app, screen.hashCode(), Intent(app, MainActivity::class.java).putExtra("screen", screen).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun builder(app: App, ch: String): Notification.Builder = Notification.Builder(app, ch).setSmallIcon(R.drawable.ic_mark).setColor(0xFF10B981.toInt()).setAutoCancel(true)
    fun show(app: App, title: String, text: String, ch: String = INFO, tap: PendingIntent = open(app, "notes"), id: Int = (title + text).hashCode()): Boolean { val m = app.getSystemService(NotificationManager::class.java)!!; if (!m.areNotificationsEnabled()) return false; m.notify(id, builder(app, ch).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(tap).build()); return true }
    /** With the app lock on, approving always goes through the unlocked app. */
    fun approval(app: App, d: JSONObject) { val id = d.s("id"); val m = app.getSystemService(NotificationManager::class.java)!!; if (!m.areNotificationsEnabled()) return
        val b = builder(app, ASK).setContentTitle(if (app.nl) "JARVIS vraagt toestemming" else "JARVIS asks permission").setContentText(d.s("title")).setStyle(Notification.BigTextStyle().bigText(d.s("title") + "\n" + d.s("detail").take(400))).setContentIntent(open(app, "approvals")).setVisibility(Notification.VISIBILITY_PRIVATE)
        fun act(ok: Boolean) = PendingIntent.getBroadcast(app, (id + ok).hashCode(), Intent(app, Answer::class.java).putExtra("id", id).putExtra("ok", ok), PendingIntent.FLAG_IMMUTABLE)
        b.addAction(Notification.Action.Builder(null, if (app.nl) "Weigeren" else "Deny", act(false)).build()); if (!app.prefs.lock) b.addAction(Notification.Action.Builder(null, if (app.nl) "Eén keer toestaan" else "Allow once", act(true)).setAuth().build()); m.notify(id.hashCode(), b.build()) }
    private fun Notification.Action.Builder.setAuth() = apply { if (android.os.Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(true) }
    fun cancel(app: App, id: Int) = app.getSystemService(NotificationManager::class.java)!!.cancel(id)
}
class Answer : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { val app = c.applicationContext as App; val id = i.getStringExtra("id") ?: return; val r = goAsync(); app.io { try { app.pc.post("/api/approvals/$id", obj("approve" to i.getBooleanExtra("ok", false), "scope" to "once")); Notes.cancel(app, id.hashCode()) } catch (e: Exception) { Notes.show(app, "JARVIS", e.message ?: "Mislukt", id = id.hashCode()) } finally { r.finish() } } } }
