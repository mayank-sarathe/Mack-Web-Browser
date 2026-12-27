package io.github.mackweb.browser.ui

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import androidx.core.content.edit
import io.github.mackweb.browser.engine.UsageAssets
import io.github.mackweb.browser.engine.UsageCounter
import io.github.mackweb.browser.engine.UsageState
import io.github.mackweb.browser.engine.UsageStore
import kotlin.random.Random

/** [UsageStore] in a preferences file of its own. One instance per process: it is the lock of [UsageCounter]. */
internal class PrefsUsageStore(private val prefs: SharedPreferences) : UsageStore {
    override var on: Boolean get() = prefs.getBoolean("on", true); set(v) = prefs.edit { putBoolean("on", v) }
    override var noticed: Boolean get() = prefs.getBoolean("noticed", false); set(v) = prefs.edit { putBoolean("noticed", v) }
    override var lastDay: Long?
        get() = if (prefs.contains("last_day")) prefs.getLong("last_day", 0) else null
        set(v) = prefs.edit { if (v == null) remove("last_day") else putLong("last_day", v) }
    override var queue: String get() = prefs.getString("queue", "").orEmpty(); set(v) = prefs.edit { putString("queue", v) }
    override var log: String get() = prefs.getString("log", "").orEmpty(); set(v) = prefs.edit { putString("log", v) }
}

/**
 * The Android side of the anonymous usage counts ([UsageAssets]): the stored queue and the job that sends one counter at a time at its
 * random time. Debug builds send nothing, so that development does not count. See PRIVACY.md.
 */
class UsageReporter private constructor(private val context: Context) {
    val store: UsageStore = PrefsUsageStore(context.getSharedPreferences("usage_counts", Context.MODE_PRIVATE))
    val counter = UsageCounter(store)
    val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    val version: String get() = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }
    val sdk get() = android.os.Build.VERSION.SDK_INT
    val smallestWidthDp get() = context.resources.configuration.smallestScreenWidthDp

    /** Mack is in use in a normal tab: queue today's counters if that was not done yet, and see that the job is waiting. */
    fun used(state: UsageState) {
        if (debug) return
        counter.plan(version, sdk, smallestWidthDp, state, System.currentTimeMillis(), Random.Default)
        schedule(justSent = false, replace = false)
    }

    /** The notice's buttons and the Settings switch. */
    fun setOn(on: Boolean) {
        counter.setOn(on)
        if (!on) jobs()?.cancel(JOB_ID)
    }

    /** Blocking: one request at most. */
    internal fun sendOne() { if (!debug) counter.sendOne(System.currentTimeMillis()) { UsageAssets.get(it) } }

    internal fun schedule(justSent: Boolean, replace: Boolean) {
        val js = jobs() ?: return
        if (!replace && js.getPendingJob(JOB_ID) != null) return
        val delay = counter.nextDelay(System.currentTimeMillis(), justSent, Random.Default) ?: return
        js.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, UsageCountsJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(delay).build())
    }

    private fun jobs() = context.getSystemService(JobScheduler::class.java)

    companion object {
        private const val JOB_ID = 0x4d55
        @Volatile private var inst: UsageReporter? = null
        fun of(context: Context): UsageReporter = inst ?: synchronized(this) { inst ?: UsageReporter(context.applicationContext).also { inst = it } }
    }
}

/** Sends one counter, then waits for the next one's time; declared in the manifest of the app. */
class UsageCountsJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread({
            val usage = UsageReporter.of(this)
            try { usage.sendOne() } catch (_: Throwable) {}
            jobFinished(params, false)
            try { usage.schedule(justSent = true, replace = true) } catch (_: Throwable) {}
        }, "mdx-usage-count").apply { priority = Thread.MIN_PRIORITY; start() }
        return true
    }
    override fun onStopJob(params: JobParameters) = false // one attempt: the counter has already left the queue
}
