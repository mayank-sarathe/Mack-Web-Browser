package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.ExternalLaunch
import io.github.mackweb.browser.engine.PrivateLock

// What the private-tab lock and "Open in another app?" say, in the user's language. The rules stay in the engine.

internal fun PrivateLock.LockWhen.words(context: Context): String = context.getString(when (this) {
    PrivateLock.LockWhen.LEAVE -> R.string.lock_when_leave
    PrivateLock.LockWhen.SCREEN_OFF -> R.string.lock_when_screen_off
    PrivateLock.LockWhen.AFTER_1 -> R.string.lock_when_1
    PrivateLock.LockWhen.AFTER_5 -> R.string.lock_when_5
    PrivateLock.LockWhen.AFTER_15 -> R.string.lock_when_15
})

internal fun PrivateLock.OnClose.words(context: Context): String = context.getString(when (this) {
    PrivateLock.OnClose.KEEP_SIGNED_IN -> R.string.on_close_keep
    PrivateLock.OnClose.KEEP_SIGNED_OUT -> R.string.on_close_sign_out
    PrivateLock.OnClose.DELETE -> R.string.on_close_delete
})

internal fun PrivateLock.OnClose.noteWords(context: Context): String = context.getString(when (this) {
    PrivateLock.OnClose.KEEP_SIGNED_IN -> R.string.on_close_keep_note
    PrivateLock.OnClose.KEEP_SIGNED_OUT -> R.string.on_close_sign_out_note
    PrivateLock.OnClose.DELETE -> R.string.on_close_delete_note
})

internal fun PrivateLock.Problem.words(context: Context): String = when (this) {
    PrivateLock.Problem.TOO_SHORT -> context.getString(R.string.passcode_too_short, PrivateLock.MIN_LENGTH)
    PrivateLock.Problem.TOO_LONG -> context.getString(R.string.passcode_too_long, PrivateLock.MAX_LENGTH)
    PrivateLock.Problem.MISMATCH -> context.getString(R.string.passcode_mismatch)
}

/** [PrivateLock.waitText] in the user's language. */
internal fun Context.waitWords(ms: Long): String {
    val s = ((ms + 999) / 1000).coerceAtLeast(1)
    return if (s < 60) resources.getQuantityString(R.plurals.n_seconds, s.toInt(), s.toInt())
    else ((s + 59) / 60).toInt().let { resources.getQuantityString(R.plurals.n_minutes, it, it) }
}

/** [PrivateLock.wrongText] in the user's language. */
internal fun Context.wrongPasscode(a: PrivateLock.Attempts, nowMs: Long): String {
    val wait = a.waitMs(nowMs, a.bootId)
    return when {
        wait > 0 -> getString(R.string.wrong_passcode_wait, waitWords(wait))
        a.freeLeft == 1 -> getString(R.string.wrong_passcode_last)
        else -> getString(R.string.wrong_passcode)
    }
}

/** The label of a button from [PrivateLock.liveActions], which stays the engine's word for code that compares it. */
internal fun Context.liveAction(label: String): String = when (label) {
    PrivateLock.END_CALL -> getString(R.string.end_call)
    PrivateLock.STOP_SHARING -> getString(R.string.stop_sharing)
    else -> label
}

/** [ExternalLaunch.question] in the user's language. */
internal fun Context.launchQuestion(site: String, data: String?, action: String?, app: String?): String {
    val what = getString(when (data.orEmpty().substringBefore(':', "").lowercase()) {
        "tel" -> R.string.launch_call
        "sms", "smsto", "mms" -> R.string.launch_sms
        "mailto" -> R.string.launch_email
        "geo" -> R.string.launch_map
        "upi" -> R.string.launch_upi
        "market" -> R.string.launch_store
        "whatsapp" -> R.string.launch_whatsapp
        "tg" -> R.string.launch_telegram
        else -> R.string.launch_app
    })
    val to = if (app.isNullOrBlank()) getString(R.string.launch_to_other) else getString(R.string.launch_to_named, ExternalLaunch.clean(app))
    val shown = data?.takeIf { it.isNotBlank() } ?: "action: ${action.orEmpty()}"
    return getString(R.string.launch_question, site, what, to) + "\n\n" + ExternalLaunch.clean(shown)
}
