package io.github.mackdex.browser.shields

/** JNI entry to libmdxshields.so, a thin bridge to brave/adblock-rust. */
object NativeShields {
    val available: Boolean = try { System.loadLibrary("mdxshields"); true } catch (_: UnsatisfiedLinkError) { false }

    fun version(): String = if (available) nativeVersion() else "unavailable"

    external fun nativeVersion(): String
    external fun nativeNew(rules: String): Long
    external fun nativeSerialize(handle: Long): ByteArray?
    external fun nativeDeserialize(bytes: ByteArray): Long
    external fun nativeFree(handle: Long)
    external fun nativeCheck(handle: Long, url: String, source: String, type: String): Boolean
    external fun nativeCosmetic(handle: Long, url: String): String
}
