package io.github.mackweb.browser

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import io.github.mackweb.browser.engine.LaunchAction
import io.github.mackweb.browser.engine.SearchWidgetShape

/**
 * The Home screen search bar: search, voice search and the QR scanner. It draws fixed words and icons only, never anything from the
 * browser, so it cannot show what was browsed. Each tap carries one [LaunchAction] to Mack's non-exported entry.
 */
class SearchWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = ids.forEach { draw(context, manager, it) }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draw(context, manager, id)

    private fun draw(context: Context, manager: AppWidgetManager, id: Int) {
        val camera = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        fun views(widthDp: Int) = bar(context, SearchWidgetShape.forWidth(widthDp, camera))
        // Android 12 picks the shape for the size itself; before that the launcher reports the width and the bar is drawn for it.
        val views = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) RemoteViews(SearchWidgetShape.WIDTHS_DP.associate { SizeF(it.toFloat(), MIN_HEIGHT_DP) to views(it) })
        else views(manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH))
        manager.updateAppWidget(id, views)
    }

    private fun bar(context: Context, shape: SearchWidgetShape) = RemoteViews(context.packageName, R.layout.widget_search).apply {
        setViewVisibility(R.id.widget_hint, if (shape.showHint) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_scan, if (shape.showScan) View.VISIBLE else View.GONE)
        setOnClickPendingIntent(R.id.widget_search, tap(context, LaunchAction.SEARCH))
        setOnClickPendingIntent(R.id.widget_voice, tap(context, LaunchAction.VOICE))
        setOnClickPendingIntent(R.id.widget_scan, tap(context, LaunchAction.SCAN))
    }

    private fun tap(context: Context, action: LaunchAction): PendingIntent =
        PendingIntent.getActivity(context, action.ordinal, LaunchActivity.toBrowser(context, action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private companion object { const val MIN_HEIGHT_DP = 40f }
}
