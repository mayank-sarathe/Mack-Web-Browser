package io.github.mackweb.browser.screenshare

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Asks Android's screen-capture question from a task of its own. Asked from the browser's task, picking the browser itself as
 * "a single app" relaunches its singleTask activity, which clears the picker above it before it can answer.
 */
class CaptureRequestActivity : Activity() {
    private var id = 0
    private var left = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getIntExtra(ID, 0)
        val question = ask
        // Recreated after the process died: nobody is waiting, and an invisible activity must not stay behind.
        if (question == null || done == null) finishAndRemoveTask()
        else if (savedInstanceState == null) { shown = this; startActivityForResult(question, 1) }
    }

    override fun onStart() { super.onStart(); left = false }
    override fun onStop() { left = true; super.onStop() }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) = answer(resultCode, data)

    override fun onDestroy() {
        if (isFinishing) answer(RESULT_CANCELED, null)
        if (shown === this) shown = null
        super.onDestroy()
    }

    /** Only the newest request is answered, and only once. */
    private fun answer(resultCode: Int, data: Intent?) {
        if (id != current) return
        val answer = done ?: return
        done = null; ask = null
        finishAndRemoveTask()
        answer(resultCode, data)
    }

    companion object {
        private const val ID = "request"
        private var ask: Intent? = null
        private var done: ((Int, Intent?) -> Unit)? = null
        private var current = 0
        private var shown: CaptureRequestActivity? = null

        /** A second request replaces the first. [result] gets the result code and data of Android's question. */
        fun request(from: Activity, intent: Intent, result: (Int, Intent?) -> Unit) {
            done?.invoke(RESULT_CANCELED, null)
            ask = intent; done = result; current++
            from.startActivity(Intent(from, CaptureRequestActivity::class.java).putExtra(ID, current)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
        }

        /** The browser is in front again while the question sits out of sight: treat it as dismissed. */
        fun dropIfLeft() { shown?.takeIf { it.left }?.answer(RESULT_CANCELED, null) }
    }
}
