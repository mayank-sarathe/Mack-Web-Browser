package io.github.mackweb.browser.screenshare

/** Where screen frames come from: H.264 Annex-B, one encoder output buffer at a time. */
interface FrameSource {
    interface Listener {
        fun onOpened(width: Int, height: Int)
        /** A whole encoder output (parameter sets or one frame). Called on the encoder's thread. */
        fun onData(bytes: ByteArray)
        fun onDenied()
        /** Android's prompt was accepted. */
        fun onGranted() {}
        /** The captured content left the screen: only a single shared app does that while the screen is on. */
        fun onContentHidden() {}
        fun onEnded(reason: Int)
        fun onUnavailable(reason: String)
    }

    /** Starts the source. Exactly one of the [Listener] callbacks follows. */
    fun open(width: Int = 1280, height: Int = 800, bitrate: Int = 3_000_000)
    /** True once Android's prompt was accepted and the capture is being started. */
    val started: Boolean get() = false
    /** Asks the encoder for a key frame: the page's decoder lost its place. */
    fun requestKeyFrame() {}
    /** Forgets the source without stopping the capture service: a newer source has taken it over. */
    fun detach() {}
    /** Stops the source and releases everything it holds. Safe to call at any time, and more than once. */
    fun close()

    companion object {
        const val END_CLOSED = 1
        const val END_CAPTURE_FAILED = 2
    }
}
