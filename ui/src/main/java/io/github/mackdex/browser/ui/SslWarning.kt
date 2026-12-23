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
        val b = AlertDialog.Builder(context, if (theme.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
        fun goBack() { if (tab.canGoBack) tab.goBack() else if (model.size > 1) tabs.closeTab(tab) }
        when {
            issue.kind == SslKind.PROTOCOL -> {
                b.setTitle("Secure connection not possible")
                b.setMessage("${issue.host}\n\n${issue.reason}\n\n${issue.code}\n\nTrying HTTP sends everything unencrypted, and only works if the site still serves plain HTTP.")
                b.setPositiveButton("Go back") { _, _ -> goBack() }
                b.setNeutralButton("Retry") { _, _ -> tab.reload() }
                if (issue.httpUrl != null) b.setNegativeButton("Try HTTP (not secure)") { _, _ -> tab.tryHttp() }
            }
            issue.bypassed -> {
                b.setTitle("Certificate error ignored")
                b.setMessage("${issue.host}\n\n${issue.reason}\n(${issue.code})\n\nYou chose to open this site anyway for this session. Attackers on this network could read or change what you send to it.")
                b.setPositiveButton("Remove exception") { _, _ -> tab.revokeSslException() }
                b.setNegativeButton("Keep for now", null)
            }
            else -> {
                b.setTitle("Your connection is not private")
                b.setMessage("${issue.host}\n\n${issue.reason}\n(${issue.code})\n\nAttackers on this network could read or alter data sent to this site, such as passwords or card numbers.")
                b.setPositiveButton("Go back (recommended)") { _, _ -> goBack() }
                b.setNegativeButton("Proceed anyway (unsafe)") { _, _ -> tab.proceedAnyway() }
            }
        }
        b.show()
    }
}
