package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.RequestFilter
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Answers "is this sub-resource a tracker or ad?". adblock-rust implements this over compiled filter lists. */
interface FilterEngine {
    val name: String
    fun matches(url: String, host: String, pageHost: String, thirdParty: Boolean, strict: Boolean): Boolean
    /** Mode-aware form; engines that know Maximum override it. */
    fun matches(url: String, host: String, pageHost: String, thirdParty: Boolean, mode: ShieldsMode): Boolean = matches(url, host, pageHost, thirdParty, mode.strictLike)
}
