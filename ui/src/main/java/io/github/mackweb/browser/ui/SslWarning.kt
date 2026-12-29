package io.github.mackweb.browser.ui

import android.app.AlertDialog
import android.content.Context
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.SslKind

/**
 * What the red unlocked icon opens. A certificate error offers "Go back" first and "Proceed anyway (unsafe)" second, which allows that one
 * host for this session only; once allowed, the same dialog lets the user take the exception back. A blocked protocol cannot be bypassed
 * over HTTPS, so it only explains and offers Retry and an explicit plain-HTTP attempt.
 */
class SslWarning(private val context: Context, private val theme: ChromeTheme, private val tabs: TabController, private val model: TabsModel) {
    fun show(tab: EngineTab) {
        val issue = tab.securityIssue ?: return
        fun goBack() { if (tab.canGoBack) tab.goBack() else if (model.size > 1) tabs.closeTab(tab) }
        val k = theme.kit
        when {
            issue.kind == SslKind.PROTOCOL -> StyledDialog.choices(context, k, context.getString(R.string.ssl_not_possible_title),
                context.getString(R.string.ssl_protocol_message, issue.host, context.sslReason(issue.reason), issue.code),
                buttons = listOfNotNull(StyledDialog.Btn(context.getString(R.string.go_back), StyledDialog.Btn.Kind.PRIMARY) { goBack() }, StyledDialog.Btn(context.getString(R.string.retry)) { tab.reload() },
                    issue.httpUrl?.let { StyledDialog.Btn(context.getString(R.string.try_http), StyledDialog.Btn.Kind.DANGER) { tab.tryHttp() } }))
            issue.bypassed -> StyledDialog.choices(context, k, context.getString(R.string.ssl_ignored_title),
                context.getString(R.string.ssl_ignored_message, issue.host, context.sslReason(issue.reason), issue.code),
                buttons = listOf(StyledDialog.Btn(context.getString(R.string.keep_for_now)), StyledDialog.Btn(context.getString(R.string.remove_exception), StyledDialog.Btn.Kind.PRIMARY) { tab.revokeSslException() }))
            else -> StyledDialog.choices(context, k, context.getString(R.string.ssl_not_private_title),
                context.getString(R.string.ssl_not_private_message, issue.host, context.sslReason(issue.reason), issue.code),
                buttons = listOf(StyledDialog.Btn(context.getString(R.string.go_back_recommended), StyledDialog.Btn.Kind.PRIMARY) { goBack() }, StyledDialog.Btn(context.getString(R.string.proceed_unsafe), StyledDialog.Btn.Kind.DANGER) { tab.proceedAnyway() }))
        }
    }
}

/** [io.github.mackweb.browser.engine.SslPolicy]'s reason, which it writes in English, in the user's language. */
private fun Context.sslReason(english: String): String {
    val words = when {
    english.startsWith("The certificate is not valid yet") -> R.string.ssl_not_yet_valid
    english == "The certificate has expired." -> R.string.ssl_expired
    english.startsWith("The certificate is for a different") -> R.string.ssl_wrong_name
    english.startsWith("The certificate was not issued") -> R.string.ssl_untrusted
    english.startsWith("The certificate has expired or") -> R.string.ssl_date
    english.startsWith("The certificate is not valid") -> R.string.ssl_invalid
    english.startsWith("This site did not answer") -> R.string.ssl_no_https
    english.startsWith("This site uses an outdated") -> R.string.ssl_outdated
    else -> return english
    }
    return getString(words)
}
