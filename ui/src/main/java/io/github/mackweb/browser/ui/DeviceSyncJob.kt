package io.github.mackweb.browser.ui

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.mackweb.browser.engine.SyncRetryPolicy

/**
 * Sends a tab list that did not get through while Mack was open: offline, or ended by Android. It runs only with a network, backs
 * off between tries and gives up as [SyncRetryPolicy] says. It never shows anything and never opens a tab; declared in the manifest
 * of the app.
 */
class DeviceSyncJob : JobService() {
    private val main = Handler(Looper.getMainLooper())
    /** Changes when Android stops a run, so that answers still on their way are ignored. */
    private var run = 0

    override fun onStartJob(params: JobParameters): Boolean {
        val context = applicationContext
        val queue = queue(context)
        val profiles = ProfileRepository.of(context)
        val uploads = PendingUploads(queue, DriveAppDataRemote(), System::currentTimeMillis) { id, email -> profiles.get(id)?.account?.email == email }
        val due = ArrayDeque(uploads.due())
        if (due.isEmpty()) return false
        val mine = ++run
        fun next() {
            if (mine != run) return
            val p = due.removeFirstOrNull() ?: return jobFinished(params, !queue.isEmpty)
            DriveSync.authorizeQuietly(context, p.email) { token, failure ->
                if (mine != run) return@authorizeQuietly
                if (token == null) { uploads.settle(p, failure ?: SyncRetryPolicy.Outcome.TEMPORARY); next() }
                else tabSyncIo.execute { uploads.send(p.profile, token); main.post { next() } }
            }
        }
        next()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { run++; return !queue(applicationContext).isEmpty }

    companion object {
        private const val JOB_ID = 0x4d53

        internal fun queue(context: Context) = DeviceSyncQueue(context.getSharedPreferences(DeviceSyncQueue.PREFS, Context.MODE_PRIVATE))

        /** A new list to send: the tries start over. */
        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            jobs.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, DeviceSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(SyncRetryPolicy.FIRST_DELAY_MS)
                .setBackoffCriteria(SyncRetryPolicy.FIRST_DELAY_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build())
        }

        fun cancelIfIdle(context: Context) {
            if (queue(context).isEmpty) context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        }
    }
}
