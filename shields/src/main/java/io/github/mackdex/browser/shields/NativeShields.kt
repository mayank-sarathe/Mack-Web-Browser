package io.github.mackdex.browser.shields

/** JNI entry to the native shields library (adblock-rust goes behind this). */
object NativeShields {
    private val loaded: Boolean = try { System.loadLibrary("mdxshields"); true } catch (_: UnsatisfiedLinkError) { false }

    fun version(): String = if (loaded) nativeVersion() else "unavailable"

    private external fun nativeVersion(): String
}
