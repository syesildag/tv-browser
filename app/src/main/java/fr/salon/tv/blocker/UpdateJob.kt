package fr.salon.tv.blocker

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import fr.salon.tv.store.Store
import java.util.concurrent.TimeUnit

/** Updates the filter lists once a day, also when the app is closed and after the TV restarts. */
class UpdateJob : JobService() {
    private val main = Handler(Looper.getMainLooper())
    /** The job that the system waits for, or null after it stopped it. Only for the main thread. */
    private var running: JobParameters? = null
    internal var update = { ListUpdater(this, Store.get(this)).run() }

    override fun onStartJob(params: JobParameters): Boolean {
        running = params
        if (videoPlaying) {
            // The system only listens to the answer after this function has returned true.
            main.post { finish(params, again = true) }
        } else {
            Thread({
                val result = update()
                main.post { finish(params, again = result == UpdateResult.FAILED) }
            }, "list-update").start()
        }
        return true
    }

    private fun finish(params: JobParameters, again: Boolean) {
        if (running !== params) return
        running = null
        jobFinished(params, again)
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running = null
        return true
    }

    companion object {
        /** Set by the page while a video plays, so that nothing competes with it. */
        @Volatile var videoPlaying = false
        private const val ID = 1

        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(ID) != null) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, UpdateJob::class.java))
                    .setPeriodic(TimeUnit.DAYS.toMillis(1), TimeUnit.HOURS.toMillis(6))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(TimeUnit.MINUTES.toMillis(30), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}
