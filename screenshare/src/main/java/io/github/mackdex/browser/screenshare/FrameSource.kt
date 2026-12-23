package io.github.mackdex.browser.screenshare

/** Where screen frames come from. Both sources hand the page the same thing: a pipe of H.264 Annex-B bytes. */
interface FrameSource {
    interface Listener {
        fun onOpened(pipe: android.os.ParcelFileDescriptor, width: Int, height: Int)
        fun onDenied(reason: Int)
        fun onEnded(reason: Int)
        fun onUnavailable(reason: String)
    }

    /** Starts the source. Exactly one of the [Listener] callbacks follows. */
    fun open(width: Int = 1280, height: Int = 800, bitrate: Int = 3_000_000)
    /** Stops the source and releases everything it holds. Safe to call at any time, and more than once. */
    fun close()
}

enum class SourceKind { MACKDEX, STANDALONE }
