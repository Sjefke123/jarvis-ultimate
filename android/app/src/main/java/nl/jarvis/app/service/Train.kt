package nl.jarvis.app.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import nl.jarvis.app.App
import nl.jarvis.app.device.Mine
import nl.jarvis.app.logic.MyAI

/** The own AI practises by itself: one example of a trick it can't do yet, and a few hundred games. Only when the user switched it on. */
class TrainJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean { val app = application as App; app.io { try { once(app) } finally { jobFinished(p, false) } }; return true }
    override fun onStopJob(p: JobParameters) = false
    companion object {
        private const val ID = 2
        fun plan(app: App) {
            val s = app.getSystemService(JobScheduler::class.java)!!
            if (!Mine.auto(app)) return s.cancel(ID)
            if (s.getPendingJob(ID) == null) s.schedule(JobInfo.Builder(ID, ComponentName(app, TrainJob::class.java)).setPeriodic(15 * 60_000L).setRequiresBatteryNotLow(true).setPersisted(true).build())
        }
        @Synchronized fun once(app: App) {
            if (!Mine.auto(app)) return
            val game = Mine.game(app); val r = kotlin.random.Random(System.nanoTime()); for (i in 0 until 200) game.train(r, i % 2 == 0); Mine.keep(app, game)
            val taught = Mine.taught(app); val next = MyAI.TRICKS.filter { (taught[it.id] ?: 0) < MyAI.NEEDED }.maxByOrNull { taught[it.id] ?: 0 }
            val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())
            if (next != null) Mine.example(app, next.id)
            val done = next != null && (taught[next.id] ?: 0) + 1 == MyAI.NEEDED
            Mine.setLog(app, if (app.nl) "Laatst zelf getraind om $time: ${game.games} potjes" + (next?.let { ", geoefend met ${it.nl}" } ?: "") + "." else "Last trained by itself at $time: ${game.games} games" + (next?.let { ", practised ${it.en}" } ?: "") + ".")
            if (done) Notes.show(app, Mine.name(app), if (app.nl) "Ik kan nu: ${next!!.nl}!" else "I can now do: ${next!!.en}!", tap = Notes.open(app, "myai"))
        }
    }
}
