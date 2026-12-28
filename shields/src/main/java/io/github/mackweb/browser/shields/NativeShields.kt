package io.github.mackweb.browser.shields

/** JNI entry to libmdxshields.so, a thin bridge to brave/adblock-rust. */
object NativeShields {
    val available: Boolean = try { System.loadLibrary("mdxshields"); true } catch (_: UnsatisfiedLinkError) { false }

    fun version(): String = if (available) nativeVersion() else "unavailable"

    external fun nativeVersion(): String
    external fun nativeNew(rules: String): Long
    /** As [nativeNew], with the permission the trusted click scriptlet asks for. Only for [io.github.mackweb.browser.engine.CookieClicks]. */
    external fun nativeNewTrusted(rules: String): Long
    external fun nativeSerialize(handle: Long): ByteArray?
    external fun nativeDeserialize(bytes: ByteArray): Long
    external fun nativeFree(handle: Long)
    external fun nativeCheck(handle: Long, url: String, source: String, type: String): Boolean
    external fun nativeCosmetic(handle: Long, url: String): String
    /** Loads the scriptlet / redirect resource list (JSON). Resources are not in a snapshot, so call after every new or deserialize. Count, or -1. */
    external fun nativeUseResources(handle: Long, json: String): Int
    /** null = allow, "!" = block, otherwise a `data:` URL replacement body (a `$redirect` rule matched). */
    external fun nativeCheckEx(handle: Long, url: String, source: String, type: String): String?
    /** Scriptlet JavaScript for [url] (empty when none). */
    external fun nativeScriptlets(handle: Long, url: String): String
    /** Generic selectors (one per line) that apply to a page of [url] with these classes and ids (one per line). */
    external fun nativeClassId(handle: Long, url: String, classes: String, ids: String): String
    /** `selector<TAB>style` per line for the `:style()` rules of [url]. */
    external fun nativeStyleRules(handle: Long, url: String): String
}
