package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.HttpAuthPolicy

/**
 * The name and password a site asks for itself (HTTP Basic and Digest). One question at a time; what is typed is handed to the waiting
 * requests and never written anywhere. The title is the host, and the site's own words are only ever shown quoted.
 */
class HttpAuthPrompt(private val context: Context, private val kit: () -> Kit) {
    private class Ask(val tab: EngineTab, val challenge: HttpAuthPolicy.Challenge) {
        val waiting = ArrayList<(HttpAuthPolicy.Login?) -> Unit>()
        var dialog: Dialog? = null
        var done = false
    }
    private var open: Ask? = null

    /** [mayStillAsk] is checked again when the user presses Sign in: the tab may have been locked or left in the meantime. */
    fun ask(tab: EngineTab, challenge: HttpAuthPolicy.Challenge, mayStillAsk: () -> Boolean, answer: (HttpAuthPolicy.Login?) -> Unit) {
        open?.let { a ->
            // More requests of the same page for the same area wait for the same answer; anything else is refused.
            if (a.tab === tab && a.challenge.host == challenge.host && a.challenge.realm == challenge.realm) a.waiting += answer else answer(null)
            return
        }
        val a = Ask(tab, challenge).also { it.waiting += answer; open = it }
        val k = kit()
        val name = StyledDialog.field(context, k, context.getString(R.string.name)).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; setAutofillHints(View.AUTOFILL_HINT_USERNAME); imeOptions = EditorInfo.IME_ACTION_NEXT }
        val password = StyledDialog.field(context, k, context.getString(R.string.password_word)).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; setAutofillHints(View.AUTOFILL_HINT_PASSWORD); imeOptions = EditorInfo.IME_ACTION_DONE }
        if (tab.isPrivate) listOf<EditText>(name, password).forEach { it.imeOptions = it.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
        val fields = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(name)
            addView(password, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = k.dp(8) })
        }
        var signIn: View? = null
        a.dialog = StyledDialog.show(context, k, challenge.host, context.authMessage(HttpAuthPolicy.message(challenge)), content = fields, positive = context.getString(R.string.sign_in_word),
            guardMs = 500, onDecline = { finish(a, null) }, positiveView = { signIn = it }) {
            finish(a, if (mayStillAsk()) HttpAuthPolicy.Login(name.text.toString(), password.text.toString()) else null)
        }.apply {
            setCanceledOnTouchOutside(false)
            if (tab.isPrivate) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        password.setOnEditorActionListener { _, action, _ -> if (action == EditorInfo.IME_ACTION_DONE) { signIn?.performClick(); true } else false }
    }

    /** The private tabs are being locked: their question goes, unanswered. */
    fun dismissPrivate() {
        val a = open?.takeIf { it.tab.isPrivate } ?: return
        finish(a, null)
        a.dialog?.dismiss()
    }

    private fun finish(a: Ask, login: HttpAuthPolicy.Login?) {
        if (a.done) return
        a.done = true
        if (open === a) open = null
        a.waiting.forEach { it(login) }
        a.waiting.clear()
    }
}
