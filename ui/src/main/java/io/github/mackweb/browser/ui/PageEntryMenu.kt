package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.Gravity
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.PageEntryPoints
import io.github.mackweb.browser.engine.QrCode

/** "Show QR for this page" and "Add to Home screen", offered by the desktop menu and the phone sheet. */
class PageEntryMenu(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val profiles: ProfileRepository,
    favicons: FaviconStore, private val signals: UiSignals, private val hidden: (EngineTab) -> Boolean,
    private val saved: SavePageAction,
) {
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)
    private val shortcuts = HomeShortcut(context, theme, favicons, signals)
    private var open: Dialog? = null
    /** Rows other features add for the web page in front. */
    var moreRows: (EngineTab) -> List<PageMenuRow> = { emptyList() }

    /** QR and Home screen for a web page, then the offline rows. Nothing for a private tab behind the lock. */
    fun rows(): List<PageMenuRow> = pageRows() + saved.rows(hidden)

    private fun pageRows(): List<PageMenuRow> {
        val tab = model.current ?: return emptyList()
        if (hidden(tab) || !PageEntryPoints.isWebPage(tab.url, tab.isErrorPage)) return emptyList()
        val url = tab.url
        val title = tab.title
        val private = tab.isPrivate
        return listOf(
            PageMenuRow("qr", context.getString(R.string.show_qr), true) { showQr(url, private) },
            PageMenuRow("home", context.getString(R.string.add_to_home), PageEntryPoints.canAddToHome(url, false, private, profiles.isGuest)) { dismiss(); open = shortcuts.ask(title, url) },
        ) + moreRows(tab)
    }

    /** Called when Mack is left or locked: a dialog is a window of its own and would stay above the lock screen. */
    fun dismiss() { open?.dismiss(); open = null }

    private fun showQr(url: String, private: Boolean) {
        dismiss()
        val code = QrCode.encode(url) ?: run { signals.toast(context.getString(R.string.qr_too_long)); return }
        val pixels = IntArray(code.size * code.size) { if (code.isDark(it % code.size, it / code.size)) Color.BLACK else Color.WHITE }
        val image = BitmapDrawable(context.resources, Bitmap.createBitmap(pixels, code.size, code.size, Bitmap.Config.ARGB_8888))
            .apply { isFilterBitmap = false; setAntiAlias(false) } // one pixel per module, scaled with hard edges
        // Black on white in both themes, so any camera reads it; smaller on a phone on its side so it needs no scrolling.
        val side = minOf(dp(240), (context.resources.displayMetrics.heightPixels * .4f).toInt())
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(ImageView(context).apply { setImageDrawable(image); scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = context.getString(R.string.qr_of_page) }, LayoutParams(side, side))
        col.addView(kit.text(url, 12.5f, kit.mute, lines = 3).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
        open = StyledDialog.choices(context, kit, context.getString(R.string.qr_code), content = col, buttons = listOf(
            StyledDialog.Btn(context.getString(R.string.close_word)),
            StyledDialog.Btn(context.getString(R.string.copy_link), StyledDialog.Btn.Kind.PRIMARY) { copy(url) },
        )).also { if (private) it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    private fun copy(url: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Link", url))
        signals.toast(context.getString(R.string.link_copied))
    }
}
