package io.github.mackweb.browser.screenshare

/** Where screen frames come from: a pipe of H.264 Annex-B bytes. */
interface FrameSource {
    interface Listener {
        fun onOpened(pipe: android.os.ParcelFileDescriptor, width: Int, height: Int)
        fun onDenied()
        fun onEnded(reason: Int)
        fun onUnavailable(reason: String)
    }

    /** Starts the source. Exactly one of the [Listener] callbacks follows. */
    fun open(width: Int = 1280, height: Int = 800, bitrate: Int = 3_000_000)
    /** True once Android's prompt was accepted and the capture is being started. */
    val started: Boolean get() = false
    /** Forgets the source without stopping the capture service: a newer source has taken it over. */
    fun detach() {}
    /** Stops the source and releases everything it holds. Safe to call at any time, and more than once. */
    fun close()

    companion object {
        const val END_CLOSED = 1
        const val END_CAPTURE_FAILED = 2
    }
}
