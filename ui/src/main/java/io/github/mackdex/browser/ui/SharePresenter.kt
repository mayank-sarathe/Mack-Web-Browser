package io.github.mackdex.browser.ui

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
import io.github.mackdex.browser.screenshare.ScreenShareController

/** The screen-share consent dialog and the red "you are sharing" banner. The share logic itself lives in [ScreenShareController]. */
class SharePresenter(private val context: Context, private val theme: ChromeTheme) : ScreenShareController.Presenter {
    private fun dp(v: Int) = context.dpPx(v)
    /** Called when the user taps Stop sharing. Wired once by the composition root, because the controller needs this presenter first. */
    var onStop: () -> Unit = {}
    /** Wired by the composition root to the host activity: launches Android's screen-capture prompt. */
    var projection: (android.content.Intent, (Int, android.content.Intent?) -> Unit) -> Unit = { _, r -> r(android.app.Activity.RESULT_CANCELED, null) }
    override fun requestProjection(intent: android.content.Intent, result: (Int, android.content.Intent?) -> Unit) = projection(intent, result)

    private val bannerText = TextView(context).apply { setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
    /** Red on purpose in both themes: it has to read as an alert. */
    val banner = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(4), dp(8), dp(4)); isVisible = false
        addView(bannerText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(Button(context).apply { text = "Stop sharing"; isAllCaps = false; setOnClickListener { onStop() } }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)))
    }

    fun restyle() {
        val k = theme.kit
        banner.setBackgroundColor(k.danger)
        (banner.getChildAt(1) as Button).apply { setTextColor(k.danger); setBackgroundColor(Color.WHITE) }
    }

    private var consentDialog: AlertDialog? = null

    override fun dismissConsent() { consentDialog?.let { consentDialog = null; if (it.isShowing) it.dismiss() } }

    override fun askConsent(origin: String, decision: (Boolean) -> Unit) {
        dismissConsent()
        var answered = false
        fun answer(v: Boolean) { if (!answered) { answered = true; decision(v) } }
        val dialog = AlertDialog.Builder(context)
            .setTitle("Share your screen?")
            .setMessage("$origin wants to show your whole screen to the meeting. Everything visible, including notifications, can be seen until you stop sharing.")
            .setNegativeButton("Not now") { _, _ -> answer(false) }
            .setPositiveButton("Share screen", null) // wired below so early taps can be ignored
            .setOnCancelListener { answer(false) }
            .setOnDismissListener { consentDialog = null; answer(false) }
            .create()
        dialog.setCanceledOnTouchOutside(false) // a stray tap must not decide for the user
        dialog.setOnShowListener {
            val shownAt = android.os.SystemClock.uptimeMillis()
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()   // default focus on "Not now"
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val age = android.os.SystemClock.uptimeMillis() - shownAt
                if (age < CONSENT_GUARD_MS) { android.util.Log.i("MackDexShare", "consent tap ignored by guard at ${age} ms"); return@setOnClickListener } // ignore taps that were meant for the page
                android.util.Log.i("MackDexShare", "consent tap accepted at ${age} ms")
                answer(true); dialog.dismiss()
            }
        }
        consentDialog = dialog
        dialog.show()
    }

    override fun showBanner(origin: String) {
        bannerText.text = "Sharing your screen with ${Uri.parse(origin).host ?: origin}"
        banner.isVisible = true
    }

    override fun hideBanner() { banner.isVisible = false }
    override fun notify(message: String) { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }

    private companion object { const val CONSENT_GUARD_MS = 700L }
}
