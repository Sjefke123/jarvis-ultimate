package nl.jarvis.app.device

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.health.connect.AggregateRecordsRequest
import android.health.connect.AggregateRecordsResponse
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.LocalTimeRangeFilter
import android.health.connect.datatypes.StepsRecord
import android.os.Build
import android.os.OutcomeReceiver
import android.os.SystemClock
import nl.jarvis.app.App
import nl.jarvis.app.logic.Walk
import nl.jarvis.app.net.ApiError
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** How many steps the user took today, from Android itself. Nothing leaves the phone. */
class Steps(private val app: App) {
    private fun t(a: String, b: String) = if (app.nl) a else b
    private fun has(p: String) = app.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private val sm get() = app.getSystemService(SensorManager::class.java)!!
    private val sensor: Sensor? get() = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private fun number(n: Long) = java.text.NumberFormat.getIntegerInstance(if (app.nl) java.util.Locale("nl") else java.util.Locale.UK).format(n)

    fun today(): String {
        // Health Connect knows the whole day, also from a watch.
        val h = if (Build.VERSION.SDK_INT >= 34 && (has(HEALTH) || !asked() && app.askPermission(HEALTH))) try { health() } catch (e: Exception) { null } else null
        if (sensor == null) return h?.takeIf { it > 0 }?.let(::whole) ?: throw ApiError(409, t("Deze telefoon heeft geen stappenteller.", "This phone has no step counter."))
        if (Build.VERSION.SDK_INT >= 29 && !app.askPermission(MOVE)) return h?.takeIf { it > 0 }?.let(::whole) ?: throw ApiError(403, t("JARVIS mag je stappen nog niet zien. Open JARVIS, vraag het nog eens en kies Toestaan.", "JARVIS may not see your steps yet. Open JARVIS, ask again and choose Allow."))
        val w = measure() ?: return h?.takeIf { it > 0 }?.let(::whole) ?: throw ApiError(504, t("De stappenteller geeft nu niets door. Loop een paar stappen en vraag het nog eens.", "The step counter gives nothing right now. Walk a few steps and ask again."))
        if (h != null && h >= w.steps && h > 0) return whole(h)
        if (w.since == 0) return whole(w.steps)
        val from = "%d:%02d".format(w.since / 60, w.since % 60)
        return if (w.steps == 0L) t("Ik tel je stappen vanaf nu ($from). Wat je daarvoor liep, weet ik niet. Vraag het later nog eens.", "I count your steps from now ($from). I don't know what you walked before. Ask me again later.") else t("Je hebt ${number(w.steps)} stappen gezet sinds $from. Van daarvoor weet ik het vandaag niet.", "You took ${number(w.steps)} steps since $from. I don't know about earlier today.")
    }
    private fun whole(n: Long) = t("Je hebt vandaag ${number(n)} stappen gezet.", "You took ${number(n)} steps today.")
    /** The extra question for Health Connect comes only once. */
    private fun asked(): Boolean { val was = app.prefs.state("steps.asked").isNotEmpty(); app.prefs.state("steps.asked", "1"); return was }

    /** Remembers where the day began, so that the next question has an answer. Does nothing without permission. */
    fun note() { if (sensor != null && (Build.VERSION.SDK_INT < 29 || has(MOVE))) try { measure() } catch (_: Exception) {} }
    @Synchronized private fun measure(): Walk? {
        val done = CountDownLatch(1); var n = -1L
        val l = object : SensorEventListener { override fun onSensorChanged(e: SensorEvent) { n = e.values[0].toLong(); done.countDown() }; override fun onAccuracyChanged(s: Sensor?, a: Int) {} }
        if (!sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL, 0)) return null
        try { done.await(2, TimeUnit.SECONDS) } finally { sm.unregisterListener(l) }
        if (n < 0) return null; val now = LocalTime.now()
        return Walk.of(app.prefs.state("steps")).read(LocalDate.now().toString(), now.hour * 60 + now.minute, n, SystemClock.elapsedRealtime() / 60_000).also { app.prefs.state("steps", it.toString()) }
    }
    @android.annotation.TargetApi(34) private fun health(): Long? {
        val m = app.getSystemService(HealthConnectManager::class.java) ?: return null; val done = CountDownLatch(1); var n: Long? = null
        val r = AggregateRecordsRequest.Builder<Long>(LocalTimeRangeFilter.Builder().setStartTime(LocalDate.now().atStartOfDay()).setEndTime(LocalDateTime.now()).build()).addAggregationType(StepsRecord.STEPS_COUNT_TOTAL).build()
        m.aggregate(r, { it.run() }, object : OutcomeReceiver<AggregateRecordsResponse<Long>, HealthConnectException> { override fun onResult(x: AggregateRecordsResponse<Long>) { n = x.get(StepsRecord.STEPS_COUNT_TOTAL); done.countDown() }; override fun onError(e: HealthConnectException) = done.countDown() })
        done.await(3, TimeUnit.SECONDS); return n
    }
    companion object { const val MOVE = "android.permission.ACTIVITY_RECOGNITION"; const val HEALTH = "android.permission.health.READ_STEPS" }
}
