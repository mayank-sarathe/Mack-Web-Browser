package io.github.mackdex.browser.shields

import io.github.mackdex.browser.engine.RequestFilter

/**
 * Per-site shield state and request blocking. Allows everything until the adblock-rust engine is wired in;
 * the engine will answer [shouldBlock] from compiled filter lists.
 */
class ShieldsRequestFilter : RequestFilter {
    override fun shouldBlock(url: String, sourceUrl: String?, isMainFrame: Boolean): Boolean = false
}
