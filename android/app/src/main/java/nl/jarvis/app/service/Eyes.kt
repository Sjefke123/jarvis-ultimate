package nl.jarvis.app.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import nl.jarvis.app.App
import nl.jarvis.app.logic.Look
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Reads the screen at the moment the user asks about it. It subscribes to no events at all, so in between nothing reaches JARVIS. */
class Eyes : AccessibilityService() {
    override fun onServiceConnected() { me = this; (application as App).changed("eyes") }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(i: android.content.Intent?): Boolean { me = null; (application as App).changed("eyes"); return super.onUnbind(i) }
    override fun onDestroy() { me = null; super.onDestroy() }

    class Seen(val app: String, val pkg: String, val text: String)

    /** The app in front, without JARVIS itself, the keyboard and the status bar. */
    fun look(max: Int): Seen? {
        val top = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.sortedByDescending { it.layer }.mapNotNull { it.root }.firstOrNull { it.packageName != null && it.packageName != packageName } ?: rootInActiveWindow?.takeIf { it.packageName != null && it.packageName != packageName } ?: return null
        val pkg = top.packageName.toString(); val name = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
        if (Look.closed(pkg)) return Seen(name, pkg, "")
        val out = ArrayList<Triple<Int, Int, String>>(); val end = SystemClock.elapsedRealtime() + 2500; val b = Rect(); val todo = ArrayDeque<AccessibilityNodeInfo>(); todo += top; var n = 0
        while (todo.isNotEmpty() && n++ < 4000 && SystemClock.elapsedRealtime() < end) {
            val x = todo.removeFirst(); if (!x.isVisibleToUser) continue
            if (!x.isPassword) { val s = (x.text ?: x.contentDescription)?.toString().orEmpty(); if (s.isNotBlank()) { x.getBoundsInScreen(b); out += Triple(b.top / 24, b.left, s.take(3000)) } }
            for (i in 0 until x.childCount) x.getChild(i)?.let { todo += it }
        }
        return Seen(name, pkg, Look.tidy(out.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }, max))
    }

    /** One picture as a data address, or null when this phone or this app does not allow it. It is never stored. */
    fun shot(): String? {
        if (Build.VERSION.SDK_INT < 30) return null; val done = CountDownLatch(1); var out: String? = null
        try { takeScreenshot(Display.DEFAULT_DISPLAY, { it.run() }, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) { try { val h = r.hardwareBuffer; val a = Bitmap.wrapHardwareBuffer(h, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false); h.close(); if (a != null) { val k = minOf(1f, 1280f / maxOf(a.width, a.height)); val s = Bitmap.createScaledBitmap(a, (a.width * k).toInt(), (a.height * k).toInt(), true); val o = ByteArrayOutputStream(); s.compress(Bitmap.CompressFormat.JPEG, 80, o); out = "data:image/jpeg;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP) } } catch (_: Exception) {} finally { done.countDown() } }
            override fun onFailure(code: Int) { done.countDown() }
        }) } catch (_: Exception) { return null }
        done.await(4, TimeUnit.SECONDS); return out
    }
    companion object { @Volatile var me: Eyes? = null; private set
        /** The slim app is made without this service. */
        fun present(c: android.content.Context) = try { c.packageManager.getServiceInfo(android.content.ComponentName(c, Eyes::class.java), 0); true } catch (_: android.content.pm.PackageManager.NameNotFoundException) { false } }
}
