package io.github.mackweb.browser.ui

import android.graphics.drawable.ColorDrawable
import io.github.mackweb.browser.engine.Contrast
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import io.github.mackweb.browser.screenshare.ScreenShareController

/** The screen-share consent dialog and the red "you are sharing" banner. The share logic itself lives in [ScreenShareController]. */
class SharePresenter(private val context: Context, private val theme: ChromeTheme) : ScreenShareController.Presenter {
    private fun dp(v: Int) = context.dpPx(v)
    /** Called when the user taps Stop sharing. Wired once by the composition root, because the controller needs this presenter first. */
    var onStop: () -> Unit = {}
    /** A share started or ended (the banner appeared or went): the Start Page redraws its sharing state. */
    var onLiveChange: () -> Unit = {}
    /** Wired by the composition root to the host activity: launches Android's screen-capture prompt. */
    var projection: (android.content.Intent, (Int, android.content.Intent?) -> Unit) -> Unit = { _, r -> r(android.app.Activity.RESULT_CANCELED, null) }
    var inFront: () -> Boolean = { true }
    var float: () -> Unit = {}
    override fun isInFront() = inFront()
    override fun floatWindow() = float()
    override fun requestProjection(intent: android.content.Intent, result: (Int, android.content.Intent?) -> Unit) = projection(intent, result)

    private var sharedWith: String? = null
    private val bannerText = TextView(context).apply { setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
    /** Red on purpose in both themes: it has to read as an alert. */
    val banner = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(dp(14), dp(4), dp(8), dp(4)); isVisible = false
        addView(bannerText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(Button(context).apply { text = context.getString(R.string.stop_sharing); isAllCaps = false; setOnClickListener { onStop() } }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
    }

    fun restyle() {
        val k = theme.kit
        banner.setBackgroundColor(k.danger)
        (banner.getChildAt(1) as Button).text = context.getString(R.string.stop_sharing)
        sharedWith?.let { bannerText.text = context.getString(R.string.sharing_with, it) }
        val on = Contrast.on(k.danger) // white on the light theme's red, near-black on the paler red of the dark theme
        bannerText.setTextColor(on)
        (banner.getChildAt(1) as Button).apply { setTextColor(k.danger); insetBackground(ColorDrawable(on), dp(6)); setPadding(dp(14), 0, dp(14), 0) }
    }

    private var consentDialog: android.app.Dialog? = null

    override fun dismissConsent() { consentDialog?.let { consentDialog = null; if (it.isShowing) it.dismiss() } }

    override fun askConsent(origin: String, decision: (Boolean) -> Unit) {
        dismissConsent()
        var answered = false
        fun answer(v: Boolean) { if (!answered) { answered = true; decision(v) } }
        val dialog = StyledDialog.show(context, theme.kit, context.getString(R.string.share_screen_title),
            context.getString(R.string.share_screen_message, origin),
            positive = context.getString(R.string.share_screen), negative = context.getString(R.string.not_now), guardMs = CONSENT_GUARD_MS, consent = true,
            onDecline = { consentDialog = null; answer(false) }, onPositive = { answer(true) })
        consentDialog = dialog
        dialog.show()
    }

    override fun showBanner(origin: String) {
        sharedWith = Uri.parse(origin).host ?: origin
        bannerText.text = context.getString(R.string.sharing_with, sharedWith)
        banner.isVisible = true
        onLiveChange()
    }

    override fun hideBanner() { banner.isVisible = false; onLiveChange() }
    override fun notify(message: String) { Toast.makeText(context, context.said(message), Toast.LENGTH_LONG).show() }

    private companion object { const val CONSENT_GUARD_MS = 700L }
}
