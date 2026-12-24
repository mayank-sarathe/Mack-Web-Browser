package io.github.mackdex.browser.shields

import android.content.Context
import io.github.mackdex.browser.engine.RequestFilter
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Per-site protection level. */
enum class ShieldsMode(val label: String) {
    STANDARD("Standard"), STRICT("Strict"), MAXIMUM("Maximum"), OFF("Off");

    /** Strict and Maximum share the Strict behaviours (third-party cookies, social widgets); Maximum adds the aggressive host list. */
    val strictLike: Boolean get() = this == STRICT || this == MAXIMUM

    companion object { fun parse(v: String?) = values().firstOrNull { it.name == v } ?: STANDARD }
}
