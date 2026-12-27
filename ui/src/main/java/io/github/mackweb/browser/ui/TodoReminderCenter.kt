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
 * sets the one alarm. Everything stays on the device. Nothing here starts a page.
 *
 * The alarm is inexact and may wake an idle device (`setAndAllowWhileIdle`), so no exact-alarm permission is needed.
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

    private fun channel(c: Context) = manager(c).createNotificationChannel(NotificationChannel(CHANNEL, "To-Do reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
        description = "Deadlines of your To-Do tasks"; lockscreenVisibility = Notification.VISIBILITY_PRIVATE })

    private fun lists(c: Context): NewTabPrefs {
        val p = c.getSharedPreferences("newtab", Context.MODE_PRIVATE)
        return NewTabPrefs(object : KeyValue {
            override fun get(key: String): String? = p.getString(key, null)
            override fun put(key: String, value: String?) = p.edit { if (value == null) remove(key) else putString(key, value) }
        })
    }

    private fun tag(key: String) = key.substringBeforeLast('|')

    /** Brings notifications and the alarm in step with the lists. Safe to call at any time and as often as wanted. */
    fun sync(context: Context, zone: ZoneId = ZoneId.systemDefault()) {
        val c = context.applicationContext
        try {
            val data = lists(c)
            val items = ProfileRepository.of(c).all().flatMap { p -> data.todo(p.id).map { p.id to it } }
            val store = c.getSharedPreferences("todo_reminders", Context.MODE_PRIVATE)
            fun read(k: String) = store.getStringSet(k, null)?.toSet().orEmpty()
            val before = TodoReminders.State(read("armed"), read("posted"), read("summary"))
            val plan = TodoReminders.plan(items.map { (p, t) -> TodoReminders.Task(p, t.id, t.due, t.done) }, before, System.currentTimeMillis(), zone, enabled(c))
            if (plan.state != before) store.edit { putStringSet("armed", plan.state.armed); putStringSet("posted", plan.state.posted); putStringSet("summary", plan.state.summary) }

            val nm = manager(c)
            plan.dismiss.forEach { nm.cancel(tag(it), NOTIFICATION_ID) }
            if (plan.dismissSummary) nm.cancel(SUMMARY_TAG, NOTIFICATION_ID)
            fun text(t: TodoReminders.Task) = items.firstOrNull { it.first == t.profile && it.second.id == t.id }?.second?.text.orEmpty()
            if (plan.post.isNotEmpty() || plan.missed.isNotEmpty()) channel(c)
            plan.post.forEach { t -> nm.notify(t.profile + "|" + t.id, NOTIFICATION_ID, notification(c, text(t), if (t.due!!.length == 10) "Due today" else "Deadline reached", t.profile, t.id)) }
            if (plan.missed.isNotEmpty()) nm.notify(SUMMARY_TAG, NOTIFICATION_ID, notification(c, "${plan.missed.size} deadlines passed", plan.missed.joinToString(" \u00b7 ") { text(it) }, plan.missed.first().profile, null))

            val alarms = c.getSystemService(AlarmManager::class.java)
            val wake = PendingIntent.getBroadcast(c, 0, Intent(c, TodoReminderReceiver::class.java).setAction(ACTION_WAKE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val at = plan.wakeAt
            if (at == null) alarms.cancel(wake) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
        } catch (e: Exception) { android.util.Log.w("TodoReminders", "sync failed", e) }   // a reminder must never take the browser down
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
        fun base() = Notification.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder).setContentIntent(open).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER)
        val b = base().setContentTitle(title).setContentText(body).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(base().setContentTitle("Task reminder").setContentText("Open Mack to see it").build())
        if (id != null) {
            val done = PendingIntent.getBroadcast(c, 0, Intent(c, TodoReminderReceiver::class.java).setAction(ACTION_DONE).setData(Uri.parse("mackreminder://done/$profile/$id"))
                .putExtra(EXTRA_PROFILE, profile).putExtra(EXTRA_ID, id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            b.addAction(Notification.Action.Builder(null, "Done", done).apply { if (Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(true) }.build())
        }
        return b.build()
    }
}

/** Not exported: the system's own broadcasts still arrive, and only this app can send the other two. */
class TodoReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            TodoReminderCenter.ACTION_DONE -> TodoReminderCenter.done(context, intent.getStringExtra(TodoReminderCenter.EXTRA_PROFILE) ?: return, intent.getStringExtra(TodoReminderCenter.EXTRA_ID) ?: return)
            Intent.ACTION_TIMEZONE_CHANGED -> TodoReminderCenter.sync(context, intent.getStringExtra(Intent.EXTRA_TIMEZONE)?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault())
            TodoReminderCenter.ACTION_WAKE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED -> TodoReminderCenter.sync(context)
        }
    }
}
