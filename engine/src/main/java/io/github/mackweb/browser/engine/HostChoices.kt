package io.github.mackweb.browser.engine

import java.util.concurrent.ConcurrentHashMap

/**
 * Per-host choices in two layers: [saved], which the owner writes to disk, and a memory-only one that only private tabs read and write.
 * A private tab starts from the saved choice; what it changes never reaches [saved], and so never a normal tab.
 */
class HostChoices<V : Any> {
    val saved = ConcurrentHashMap<String, V>()
    private val memory = ConcurrentHashMap<String, V>()

    fun get(host: String, private: Boolean): V? = (if (private) memory[host] else null) ?: saved[host]

    /** [fallback] applies to a host with no choice. A choice that only repeats what applies without it is dropped. */
    fun set(host: String, value: V, fallback: V, private: Boolean) {
        val layer = if (private) memory else saved
        val under = if (private) saved[host] ?: fallback else fallback
        if (value == under) layer.remove(host) else layer[host] = value
    }

    /** Every choice as a normal or private tab has to see it. */
    fun all(private: Boolean): Map<String, V> = if (private) saved + memory else HashMap(saved)

    /** Hosts with a choice in either layer. */
    fun hosts(): Set<String> = saved.keys + memory.keys
    fun values(): List<V> = saved.values + memory.values
    fun remove(host: String) { saved.remove(host); memory.remove(host) }
    fun clear() { saved.clear(); memory.clear() }
}
