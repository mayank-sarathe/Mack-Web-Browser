package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.mackweb.browser.engine.StatsStorage

/** Keeps the Privacy card's numbers and switches in a SharedPreferences file of their own. */
class PrefsStatsStorage(private val prefs: SharedPreferences) : StatsStorage {
    override fun getLong(key: String) = prefs.getLong(key, 0L)
    override fun putLong(key: String, value: Long) = prefs.edit { putLong(key, value) }
    override fun getBoolean(key: String, default: Boolean) = prefs.getBoolean(key, default)
    override fun putBoolean(key: String, value: Boolean) = prefs.edit { putBoolean(key, value) }
}

/** [io.github.mackweb.browser.engine.ShieldsHistory] text kept in one private preference. */
class PrefsHistoryStorage(private val prefs: SharedPreferences) : io.github.mackweb.browser.engine.HistoryStorage {
    override fun read(): String = prefs.getString("text", "") ?: ""
    override fun write(text: String) { prefs.edit().putString("text", text).apply() }
}

/** The one place the Start Pages and mack://shields get their numbers: a snapshot (and its JSON) of the shared [io.github.mackweb.browser.engine.ShieldsHistory]. */
object PrivacyPayload {
    fun json(s: io.github.mackweb.browser.engine.PrivacyStatsSnapshot, meetings: Boolean, protectedNow: Boolean, locale: java.util.Locale = java.util.Locale.ENGLISH): org.json.JSONObject = org.json.JSONObject()
        .put("today", s.blockedToday).put("last7", s.blocked7Days).put("all", s.blockedAllTime)
        .put("bytesToday", s.estimatedBytesSavedToday).put("bytesAll", s.estimatedBytesSavedAllTime)
        .put("msToday", s.estimatedMsSavedToday).put("msAll", s.estimatedMsSavedAllTime)
        .put("dataToday", s.dataToday).put("dataAll", s.dataAllTime).put("timeToday", s.timeToday).put("timeAll", s.timeAllTime)
        .put("visible", s.showNumbers).put("gpc", s.gpcEnabled).put("meetings", meetings).put("protected", protectedNow)
        .put("days", days(s.daily, locale))

    /** `[{d:"yyyy-MM-dd", w:"M", n:131}]`, oldest first: the per-day bars. Real totals only ([io.github.mackweb.browser.engine.ShieldsHistory.dailyTotals]); with fewer than two days the pages draw no bars. */
    fun days(daily: List<Pair<String, Long>>, locale: java.util.Locale = java.util.Locale.ENGLISH): org.json.JSONArray = org.json.JSONArray().also { a -> daily.forEach { (day, n) ->
        val w = try { java.time.LocalDate.parse(day).dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, locale) } catch (_: Exception) { "" }
        a.put(org.json.JSONObject().put("d", day).put("w", w).put("n", n))
    } }
}
