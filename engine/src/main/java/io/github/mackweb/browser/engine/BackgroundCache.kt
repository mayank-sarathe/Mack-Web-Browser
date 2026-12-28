package io.github.mackweb.browser.engine

/**
 * Values that are costly to build, built away from the thread that asks and kept for the last [capacity] keys. The asking thread never
 * waits. [get] and what [deliver] runs belong to one thread (the main one); [background] runs the build elsewhere.
 */
class BackgroundCache<K : Any, V : Any>(
    private val capacity: Int,
    /** What a key gets when its build throws, so it is not tried again and again. */
    private val fallback: V,
    private val background: (Runnable) -> Unit,
    private val deliver: (Runnable) -> Unit,
) {
    private val ready = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > capacity
    }
    private val waiting = HashMap<K, LinkedHashMap<Any, () -> Unit>>()

    /**
     * The value for [key], or null while it is being built: then [onReady] is called once it is there, and should ask again (the key
     * may be another by then). One [onReady] per [who]: asking again before the value is there replaces the earlier one.
     */
    fun get(key: K, who: Any, build: () -> V, onReady: () -> Unit): V? {
        ready[key]?.let { return it }
        waiting[key]?.let { it[who] = onReady; return null }
        waiting[key] = linkedMapOf(who to onReady)
        background(Runnable {
            val value = try { build() } catch (_: Throwable) { fallback }
            deliver(Runnable {
                ready[key] = value
                waiting.remove(key)?.values?.forEach { it() }
            })
        })
        return null
    }
}
