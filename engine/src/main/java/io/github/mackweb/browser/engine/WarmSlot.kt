package io.github.mackweb.browser.engine

/**
 * Holds at most one pre-built engine view for ONE profile, so a new tab can skip the creation cost. Pure bookkeeping (the view type is
 * generic) so the privacy rules are unit-tested:
 * - never for the private/guest profile (nothing of a throwaway session is kept warm),
 * - a view built for one profile is never handed out for another (it is destroyed instead),
 * - memory pressure, a profile switch or sign-out empties the slot.
 */
class WarmSlot<T : Any>(private val create: (profile: String) -> T, private val destroy: (T) -> Unit, private val allowed: () -> Boolean = { true }) {
    private var held: T? = null
    var heldProfile: String? = null
        private set
    val isHolding: Boolean get() = held != null

    /** Builds the warm view for [profile] unless one is already held for it. Returns true when a view is held afterwards. */
    fun fill(profile: String): Boolean {
        if (Profiles.isPrivate(profile) || profile.isBlank() || !allowed()) { clear(); return false }
        if (held != null && heldProfile == profile) return true
        clear()
        held = create(profile); heldProfile = profile
        return true
    }

    /** The warm view if it was built for exactly [profile]; otherwise null (and a view for another profile is destroyed). */
    fun take(profile: String): T? {
        val h = held ?: return null
        if (heldProfile != profile || Profiles.isPrivate(profile)) { clear(); return null }
        held = null; heldProfile = null
        return h
    }

    fun clear() { held?.let(destroy); held = null; heldProfile = null }

    /** Empties the slot without destroying: for a view whose process died, which the caller destroys once its callbacks have run. */
    fun drop(): T? { val h = held; held = null; heldProfile = null; return h }

    /** Android `onTrimMemory`: any level from RUNNING_MODERATE (5) up means the system wants memory back. */
    fun trim(level: Int) { if (WarmTrim.evicts(level)) clear() }
}

object WarmTrim {
    const val RUNNING_MODERATE = 5
    fun evicts(level: Int) = level >= RUNNING_MODERATE
}
