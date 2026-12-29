package io.github.mackweb.browser.ui

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.edit
import io.github.mackweb.browser.engine.KeyValue
import io.github.mackweb.browser.engine.NewTabPrefs
import io.github.mackweb.browser.engine.TodoList
import io.github.mackweb.browser.engine.TodoReminders
import java.time.ZoneId

/**
 * The Android side of the deadline reminders: it reads the profiles' task lists, lets [TodoReminders] decide, then posts, cancels and
 * sets the alarms. Everything stays on the device. Nothing here starts a page.
 *
 * When the user has allowed "Alarms & reminders" the next deadline has an exact alarm, with an inexact one behind it as a safety net
 * ([TodoReminders.schedule]); otherwise there is one inexact alarm. Both may wake an idle device. Nothing is asked for at startup.
 */
object TodoReminderCenter {
    const val CHANNEL = "todo_reminders"
    /** The non-exported alias of the main activity: only this app can send a reminder's "open To-Do" intent. */
    const val ENTRY = "io.github.mackweb.browser.TodoEntry"
    const val EXTRA_PROFILE = "todo_profile"
    const val EXTRA_ID = "todo_id"
    const val ACTION_WAKE = "io.github.mackweb.browser.todo.WAKE"
    const val ACTION_DONE = "io.github.mackweb.browser.todo.DONE"
    private const val ACTION_OPEN = "io.github.mackweb.browser.todo.OPEN"
    private const val SUMMARY_TAG = "todo-missed"
    private const val NOTIFICATION_ID = 1
    private const val ALARM_MAIN = 0
    private const val ALARM_SAFETY = 1
    /** A run that failed as a whole (nothing could be read or decided) is tried again after this. */
    private const val RETRY_MS = 60 * 60_000L

    /** Set while the browser is on screen, so a "Done" from a notification redraws the open Start Pages. */
    var onChanged: (() -> Unit)? = null

    private fun settings(c: Context) = c.getSharedPreferences("browser", Context.MODE_PRIVATE)
    fun enabled(c: Context): Boolean = settings(c).getBoolean(PrefKeys.TODO_REMINDERS, true)
    fun setEnabled(c: Context, on: Boolean) { settings(c).edit { putBoolean(PrefKeys.TODO_REMINDERS, on) }; sync(c) }

    private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)
    /** True when Android would not show a reminder: permission refused, the app's notifications off, or this channel blocked. */
    fun blocked(c: Context): Boolean = manager(c).let { !it.areNotificationsEnabled() || it.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE }

    /** Android's page for the thing that is blocking: this channel, or the app's notifications as a whole. */
    fun openSystemSettings(c: Context) {
        channel(c)
        val app = !manager(c).areNotificationsEnabled()
        val i = Intent(if (app) Settings.ACTION_APP_NOTIFICATION_SETTINGS else Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { c.startActivity(i) } catch (e: Exception) { android.util.Log.w("TodoReminders", "no notification settings", e) }
    }

    /** True when Android lets Mack set an alarm for the exact minute. Always so before Android 12. */
    fun exactAllowed(c: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || runCatching { c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }.getOrDefault(false)

    /** Android's "Alarms & reminders" page for Mack, only ever from the user's tap; the app's own page if that cannot be opened. */
    fun openExactSettings(c: Context) {
        if (Build.VERSION.SDK_INT >= 31 && open(c, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${c.packageName}")))) return
        openAppDetails(c)
    }

    fun openAppDetails(c: Context) { open(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) }

    private fun open(c: Context, i: Intent): Boolean =
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { android.util.Log.w("TodoReminders", "cannot open ${i.action}", e); false }

    private fun channel(c: Context) = c.inAppLanguage().let { w ->
        manager(c).createNotificationChannel(NotificationChannel(CHANNEL, w.getString(R.string.todo_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = w.getString(R.string.todo_channel_note); lockscreenVisibility = Notification.VISIBILITY_PRIVATE })
    }

    private fun lists(c: Context): NewTabPrefs {
        val p = c.getSharedPreferences("newtab", Context.MODE_PRIVATE)
        return NewTabPrefs(object : KeyValue {
            override fun get(key: String): String? = p.getString(key, null)
            override fun put(key: String, value: String?) = p.edit { if (value == null) remove(key) else putString(key, value) }
        })
    }

    private fun tag(key: String) = key.substringBeforeLast('|')

    /** Brings notifications and the alarms in step with the lists. Safe to call at any time, from any thread, as often as wanted. */
    @Synchronized
    fun sync(context: Context, zone: ZoneId = ZoneId.systemDefault()) {
        val c = context.applicationContext
        try { run(c, zone) } catch (e: Exception) {   // a reminder must never take the browser down
            android.util.Log.w("TodoReminders", "sync failed", e)
            // the alarm that led here may be used up: leave one behind, so there is a next run
            place(c, ALARM_SAFETY, System.currentTimeMillis() + RETRY_MS)
        }
    }

    private fun run(c: Context, zone: ZoneId) {
        val data = lists(c)
        val items = ProfileRepository.of(c).all().flatMap { p -> data.todo(p.id).map { p.id to it } }
        val store = c.getSharedPreferences("todo_reminders", Context.MODE_PRIVATE)
        fun read(k: String) = store.getStringSet(k, null)?.toSet().orEmpty()
        var saved = TodoReminders.State(read("armed"), read("posted"), read("summary"))
        fun save(s: TodoReminders.State) { if (s != saved) store.edit { putStringSet("armed", s.armed); putStringSet("posted", s.posted); putStringSet("summary", s.summary) }; saved = s }
        val now = System.currentTimeMillis()
        val plan = TodoReminders.plan(items.map { (p, t) -> TodoReminders.Task(p, t.id, t.due, t.done) }, saved, now, zone, enabled(c))
        val due = plan.post + plan.missed
        // "notified once" is recorded only after the notification is out: a crash in between says it again (same tag, so it replaces)
        save(TodoReminders.settle(plan, due.map(TodoReminders::key).toSet()))

        val failed = LinkedHashSet<String>(); val thrown = ArrayList<TodoReminders.Task>()
        fun post(tasks: List<TodoReminders.Task>, show: () -> Unit) =
            try { show() } catch (e: Exception) { android.util.Log.w("TodoReminders", "could not post", e); thrown += tasks; failed += tasks.map(TodoReminders::key) }
        try {
            val nm = manager(c)
            plan.dismiss.forEach { runCatching { nm.cancel(tag(it), NOTIFICATION_ID) } }
            if (plan.dismissSummary) runCatching { nm.cancel(SUMMARY_TAG, NOTIFICATION_ID) }
            fun text(t: TodoReminders.Task) = items.firstOrNull { it.first == t.profile && it.second.id == t.id }?.second?.text.orEmpty()
            if (due.isNotEmpty()) runCatching { channel(c) }
            // while Android shows nothing, nothing counts as said: it is said once the user lets it through
            if (due.isNotEmpty() && blocked(c)) failed += due.map(TodoReminders::key)
            else {
                plan.post.forEach { t -> post(listOf(t)) { nm.notify(t.profile + "|" + t.id, NOTIFICATION_ID, notification(c, text(t), c.inAppLanguage().getString(if (t.due!!.length == 10) R.string.todo_due_today else R.string.todo_deadline), t.profile, t.id)) } }
                if (plan.missed.isNotEmpty()) post(plan.missed) { nm.notify(SUMMARY_TAG, NOTIFICATION_ID, notification(c, c.inAppLanguage().resources.getQuantityString(R.plurals.todo_missed, plan.missed.size, plan.missed.size), plan.missed.joinToString(" \u00b7 ") { text(it) }, plan.missed.first().profile, null)) }
            }
            save(TodoReminders.settle(plan, failed))
        } finally {
            arm(c, plan, TodoReminders.retryAt(thrown, now, zone))   // whatever happened above, the next alarm is set
        }
    }

    private fun alarm(c: Context, code: Int) =
        PendingIntent.getBroadcast(c, code, Intent(c, TodoReminderReceiver::class.java).setAction(ACTION_WAKE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun arm(c: Context, plan: TodoReminders.Plan, retryAt: Long?) {
        val now = System.currentTimeMillis()
        var s = TodoReminders.schedule(plan.wakeAt, plan.nextAt, retryAt, now, exactAllowed(c))
        val main = s.main
        if (main != null && main.exact) {
            try { c.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, main.at, alarm(c, ALARM_MAIN)) }
            catch (e: SecurityException) {   // withdrawn between the question and the call
                android.util.Log.w("TodoReminders", "no exact alarm", e)
                s = TodoReminders.schedule(plan.wakeAt, plan.nextAt, retryAt, now, exactAllowed = false)
            }
        }
        if (s.main?.exact != true) place(c, ALARM_MAIN, s.main?.at)
        place(c, ALARM_SAFETY, s.safety)
    }

    /** Sets the inexact alarm [code] for [at], or cancels it. */
    private fun place(c: Context, code: Int, at: Long?) {
        try {
            val alarms = c.getSystemService(AlarmManager::class.java)
            if (at == null) alarms.cancel(alarm(c, code)) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(c, code))
        } catch (e: Exception) { android.util.Log.w("TodoReminders", "no alarm", e) }   // SecurityException, or too many alarms
    }

    /** The notification's Done button. A task that is gone, or already done, only loses its notification. */
    fun done(context: Context, profile: String, id: String) {
        val c = context.applicationContext
        manager(c).cancel("$profile|$id", NOTIFICATION_ID)
        if (!TodoList.validId(id) || ProfileRepository.of(c).get(profile) == null) return
        val data = lists(c)
        val r = TodoList.apply(data.todo(profile), TodoList.Done(id, true), System.currentTimeMillis())
        if (r.changed) data.setTodo(profile, r.list)
        sync(c)
        if (r.changed) onChanged?.invoke()
    }

    private fun notification(c: Context, title: String, body: String, profile: String, id: String?): Notification {
        // the data address makes each PendingIntent its own, so no two tasks or profiles can share one
        val open = PendingIntent.getActivity(c, 0, Intent(ACTION_OPEN, Uri.parse("mackreminder://open/$profile")).setClassName(c.packageName, ENTRY).putExtra(EXTRA_PROFILE, profile)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun base() = Notification.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder).setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_REMINDER)
        val w = c.inAppLanguage()
        val b = base().setContentTitle(title).setContentText(body).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle(w.getString(R.string.todo_reminder)).setContentText(w.getString(R.string.todo_open_mack)).build())
        if (id != null) {
            val done = PendingIntent.getBroadcast(c, 0, Intent(c, TodoReminderReceiver::class.java).setAction(ACTION_DONE).setData(Uri.parse("mackreminder://done/$profile/$id"))
                .putExtra(EXTRA_PROFILE, profile).putExtra(EXTRA_ID, id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            b.addAction(Notification.Action.Builder(null, w.getString(R.string.done_word), done).apply { if (Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(true) }.build())
        }
        return b.build()
    }
}

/** Not exported: the system's own broadcasts still arrive, and only this app can send the other two. */
class TodoReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        var zone = ZoneId.systemDefault()
        when (intent.action) {
            // on the main thread, like every other change to a list
            TodoReminderCenter.ACTION_DONE -> {
                try { TodoReminderCenter.done(app, intent.getStringExtra(TodoReminderCenter.EXTRA_PROFILE) ?: return, intent.getStringExtra(TodoReminderCenter.EXTRA_ID) ?: return) }
                catch (e: Exception) { android.util.Log.w("TodoReminders", "Done failed", e) }
                return
            }
            Intent.ACTION_TIMEZONE_CHANGED -> intent.getStringExtra(Intent.EXTRA_TIMEZONE)?.let { id -> runCatching { ZoneId.of(id) }.getOrNull() }?.let { zone = it }
            TodoReminderCenter.ACTION_WAKE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Unit
            else -> return
        }
        val pending = goAsync()
        Thread({
            try { TodoReminderCenter.sync(app, zone) }
            catch (e: Throwable) { android.util.Log.w("TodoReminders", "receiver failed", e) }
            finally { pending?.finish() }
        }, "mdx-todo-reminders").start()
    }
}
