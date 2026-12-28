package io.github.mackweb.browser.engine

/** A callback that is answered once: later answers are dropped. */
class SingleAnswer<T>(private val to: (T) -> Unit) {
    var done = false
        private set

    /** True when [value] is the answer that was delivered. */
    fun answer(value: T): Boolean {
        if (done) return false
        done = true
        to(value)
        return true
    }
}

/** What [UploadFlow] needs from Android, for one file field. */
interface UploadPorts {
    /** False once the tab may not be given a file any more: it was not in front when it asked, or the private-tab lock holds it. */
    fun stillWanted(): Boolean
    fun hasCamera(): Boolean
    /** Asks for the camera permission when it is not held yet. */
    fun askCamera(done: (Boolean) -> Unit)
    /**
     * Opens the camera. False when it could not be opened. [done] gets the file's content URI, or null when nothing was taken,
     * and returns whether the page was given it: a file the page did not get is deleted.
     */
    fun capture(kind: CaptureKind, done: (String?) -> Boolean): Boolean
    fun pick(mimes: List<String>, multiple: Boolean, done: (List<String>?) -> Unit)
    fun showOptions(options: List<UploadOption>, onPick: (UploadOption) -> Unit, onDismiss: () -> Unit)
    /**
     * Asked when the camera has made a file and the tab is not [stillWanted]. True when the private-tab lock only holds the tab
     * away: [give] is then kept, with the file, and run once the tab is unlocked. False and the file is thrown away.
     */
    fun keepUntilUnlocked(give: () -> Unit): Boolean = false
    fun note(text: String)
}

/**
 * Carries an [UploadPlan] out. A page's file field waits until it is answered and stays dead if it never is, so every way through
 * here ends in exactly one answer: a file, or null.
 */
class UploadFlow {
    private var pending: SingleAnswer<List<String>?>? = null

    fun start(plan: UploadPlan, ports: UploadPorts, result: (List<String>?) -> Unit) {
        pending?.answer(null) // one field at a time: a new request ends the one before it
        val once = SingleAnswer(result).also { pending = it }
        if (!ports.stillWanted()) { once.answer(null); return }
        when {
            plan is UploadPlan.Picker || !ports.hasCamera() -> pick(plan, ports, once)
            plan is UploadPlan.Camera -> camera(plan.kind, plan, ports, once)
            plan is UploadPlan.Sheet -> ports.showOptions(plan.options, { option ->
                if (once.done) return@showOptions
                when (option) {
                    UploadOption.TAKE_PHOTO -> camera(CaptureKind.PHOTO, plan, ports, once)
                    UploadOption.RECORD_VIDEO -> camera(CaptureKind.VIDEO, plan, ports, once)
                    UploadOption.CHOOSE_FILE -> pick(plan, ports, once)
                }
            }, { once.answer(null) })
        }
    }

    private fun camera(kind: CaptureKind, plan: UploadPlan, ports: UploadPorts, once: SingleAnswer<List<String>?>) {
        ports.askCamera { granted ->
            if (once.done) return@askCamera
            if (!ports.stillWanted()) { once.answer(null); return@askCamera }
            if (!granted) { ports.note(NO_PERMISSION); pick(plan, ports, once); return@askCamera }
            val opened = ports.capture(kind) { uri ->
                when {
                    uri == null -> { once.answer(null); false }
                    once.done -> false
                    ports.stillWanted() -> once.answer(listOf(uri))
                    ports.keepUntilUnlocked { once.answer(listOf(uri)) } -> {
                        if (pending === once) pending = null // a file field elsewhere must not end this one
                        ports.note(if (kind == CaptureKind.PHOTO) KEPT_PHOTO else KEPT_VIDEO)
                        true
                    }
                    else -> { once.answer(null); false }
                }
            }
            if (!opened) { ports.note(NO_CAMERA_APP); pick(plan, ports, once) }
        }
    }

    private fun pick(plan: UploadPlan, ports: UploadPorts, once: SingleAnswer<List<String>?>) {
        if (once.done) return
        if (!ports.stillWanted()) { once.answer(null); return }
        try { ports.pick(plan.mimes, plan.multiple) { once.answer(it) } }
        catch (_: Exception) { ports.note(NO_PICKER); once.answer(null) }
    }

    companion object {
        const val NO_PERMISSION = "Camera permission is off. Choose a file instead."
        const val NO_CAMERA_APP = "The camera could not be opened. Choose a file instead."
        const val NO_PICKER = "No app on this device can choose files"
        const val KEPT_PHOTO = "Unlock your private tabs to attach the photo."
        const val KEPT_VIDEO = "Unlock your private tabs to attach the video."
        const val LOST = "The page was unloaded, so the file wasn\u2019t attached."
    }
}
