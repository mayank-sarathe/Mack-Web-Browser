package io.github.mackdex.browser.shields

import android.content.Context
import io.github.mackdex.browser.engine.RequestFilter
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Per-site protection level. */
enum class ShieldsMode(val label: String) {
    STANDARD("Standard"), STRICT("Strict"), OFF("Off");

    companion object { fun parse(v: String?) = values().firstOrNull { it.name == v } ?: STANDARD }
}
