package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import io.github.mackweb.browser.engine.PageEntryPoints

/** A page on the Home screen: a pinned shortcut that opens its address in Mack. Never made for a private or guest tab. */
class HomeShortcut(private val context: Context, private val theme: ChromeTheme, private val favicons: FaviconStore, private val signals: UiSignals) {
    /** Asks for the name, then the launcher asks where it goes. */
    fun ask(title: String, url: String): Dialog {
        val kit = theme.kit
        val field = StyledDialog.field(context, kit, context.getString(R.string.name), PageEntryPoints.shortcutName(title, url))
        return StyledDialog.choices(context, kit, context.getString(R.string.add_to_home), content = field, buttons = listOf(
            StyledDialog.Btn(context.getString(R.string.cancel)),
            StyledDialog.Btn(context.getString(R.string.add_word), StyledDialog.Btn.Kind.PRIMARY) { pin(PageEntryPoints.shortcutName(field.text.toString(), url), url) },
        ))
    }

    private fun pin(name: String, url: String) {
        val done = runCatching {
            val app = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component
            app != null && ShortcutManagerCompat.isRequestPinShortcutSupported(context) && ShortcutManagerCompat.requestPinShortcut(context,
                ShortcutInfoCompat.Builder(context, PageEntryPoints.shortcutId(url))
                    .setShortLabel(name)
                    .setIcon(IconCompat.createWithAdaptiveBitmap(icon(name, url)))
                    .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setComponent(app))
                    .build(), null)
        }.getOrDefault(false)
        if (!done) signals.toast(context.getString(R.string.no_shortcuts))
    }

    /** The site's icon on white, or its first letter; drawn inside the middle of an adaptive icon, which the launcher crops. */
    private fun icon(name: String, url: String): Bitmap {
        val size = 216
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val site = favicons.hostOf(url)?.let { favicons.bitmap(it) }
        if (site != null) {
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(site, null, RectF(size * .28f, size * .28f, size * .72f, size * .72f), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        } else {
            canvas.drawColor(theme.kit.accent)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = size * .34f; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
            canvas.drawText(name.take(1).uppercase(), size / 2f, size / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
        }
        return out
    }
}
