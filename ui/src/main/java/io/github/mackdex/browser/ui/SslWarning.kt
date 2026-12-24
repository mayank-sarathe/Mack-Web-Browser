package io.github.mackdex.browser.ui

import android.app.AlertDialog
import android.content.Context
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.SslKind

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
            issue.kind == SslKind.PROTOCOL -> StyledDialog.choices(context, k, "Secure connection not possible",
                "${issue.host}\n\n${issue.reason}\n\n${issue.code}\n\nTrying HTTP sends everything unencrypted, and only works if the site still serves plain HTTP.",
                buttons = listOfNotNull(StyledDialog.Btn("Go back", StyledDialog.Btn.Kind.PRIMARY) { goBack() }, StyledDialog.Btn("Retry") { tab.reload() },
                    issue.httpUrl?.let { StyledDialog.Btn("Try HTTP (not secure)", StyledDialog.Btn.Kind.DANGER) { tab.tryHttp() } }))
            issue.bypassed -> StyledDialog.choices(context, k, "Certificate error ignored",
                "${issue.host}\n\n${issue.reason}\n(${issue.code})\n\nYou chose to open this site anyway for this session. Attackers on this network could read or change what you send to it.",
                buttons = listOf(StyledDialog.Btn("Keep for now"), StyledDialog.Btn("Remove exception", StyledDialog.Btn.Kind.PRIMARY) { tab.revokeSslException() }))
            else -> StyledDialog.choices(context, k, "Your connection is not private",
                "${issue.host}\n\n${issue.reason}\n(${issue.code})\n\nAttackers on this network could read or alter data sent to this site, such as passwords or card numbers.",
                buttons = listOf(StyledDialog.Btn("Go back (recommended)", StyledDialog.Btn.Kind.PRIMARY) { goBack() }, StyledDialog.Btn("Proceed anyway (unsafe)", StyledDialog.Btn.Kind.DANGER) { tab.proceedAnyway() }))
        }
    }
}
