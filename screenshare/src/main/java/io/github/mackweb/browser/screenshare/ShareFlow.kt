package io.github.mackweb.browser.screenshare

/**
 * Which [FrameSource] serves one `getDisplayMedia` request, as a plain state machine (no Android, unit-tested).
 * MackDex's frame service is preferred (no extra prompt). If MackDex is absent, signed with another key, switched off in
 * Work Mode, or does not answer, the share moves once to the standalone MediaProjection source instead.
 */
class ShareFlow {
    enum class Phase { IDLE, ASKING, OPENING, SHARING }
    enum class Next { FALLBACK, FAIL }

    var phase = Phase.IDLE; private set
    var source: SourceKind? = null; private set
    var fellBack = false; private set

    /** A page asked. False when a share is already running or being set up. */
    fun asked(): Boolean { if (phase != Phase.IDLE) return false; phase = Phase.ASKING; return true }

    /** The user said "Not now". */
    fun declined() { reset() }

    /** The user agreed: pick the first source. */
    fun consented(mackdexInstalled: Boolean, mackdexTrusted: Boolean): SourceKind {
        phase = Phase.OPENING
        return SourcePolicy.first(mackdexInstalled, mackdexTrusted).also { source = it }
    }

    /** The source said no. FALLBACK means: start [SourceKind.STANDALONE] now; FAIL means: tell the page. */
    fun onDenied(reason: Int): Next = if (source == SourceKind.MACKDEX && SourcePolicy.fallbackAfterDeny(reason)) fallBack() else fail()

    /** The source could not be reached at all (not installed, bind refused, no answer). */
    fun onUnavailable(): Next = if (source == SourceKind.MACKDEX) fallBack() else fail()

    fun opened() { phase = Phase.SHARING }

    /** The page stopped, the banner was tapped, the tab went away or the source ended. */
    fun end() { reset() }

    private fun fallBack(): Next { fellBack = true; source = SourceKind.STANDALONE; phase = Phase.OPENING; return Next.FALLBACK }
    private fun fail(): Next { reset(); return Next.FAIL }
    private fun reset() { phase = Phase.IDLE; source = null; fellBack = false }
}

object SourcePolicy {
    fun first(mackdexInstalled: Boolean, mackdexTrusted: Boolean) = if (mackdexInstalled && mackdexTrusted) SourceKind.MACKDEX else SourceKind.STANDALONE

    /** MackDex refused for a reason the user cannot fix from this browser: wrong key, Work Mode off, helper missing. */
    fun fallbackAfterDeny(reason: Int) = reason == FrameClient.DENY_CALLER || reason == FrameClient.DENY_SWITCH_OFF || reason == FrameClient.DENY_HELPER
}
