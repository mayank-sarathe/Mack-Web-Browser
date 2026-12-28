package io.github.mackweb.browser.engine

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * "Lock private tabs": the rules, with no Android in them. A passcode the user sets hides every private tab whenever Mack is left;
 * one unlock shows them all again until the next time Mack is left. Normal tabs and the Guest session are never touched, and closing
 * every private tab is always allowed without the passcode, because the browser deletes their data at that moment anyway.
 */
object PrivateLock {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 128

    const val SETTING = "Lock private tabs"
    const val SETTING_NOTE = "Your passcode hides private tabs inside Mack. Mack encrypts its saved list of tabs, but not websites\u2019 data. " +
        "If you stay signed in, cookies, site data and cached files stay on this phone, protected by Android\u2019s app isolation and device encryption. " +
        "Someone with root access or forensic tools could read them. To leave less behind, choose \u2018Keep tabs, sign out\u2019 or \u2018Delete\u2019; " +
        "clearing finishes at the latest when Mack next starts. Calls and screen shares keep running while locked; other sound stops."
    const val BIOMETRIC = "Also unlock with fingerprint or face"
    const val LOCKED_TITLE = "Private tabs are locked"
    const val LOCKED_BODY = "Unlock to see your private tabs. Your other tabs are not locked."
    const val UNLOCK = "Unlock"
    const val OTHER_TABS = "Go to other tabs"
    const val CLOSE_ALL = "Close all private tabs"
    const val FORGOT = "Forgot passcode?"
    const val SETTINGS_TITLE = "Private settings"
    const val LOCK_NOW_MENU = "Lock private tabs now"
    const val CLOSE_ALL_AREA = "Close all private tabs"
    /** All that the browser's Settings says about private tabs: not whether there is a lock, nor how it is set. */
    const val AREA_TITLE = "Private tabs"
    const val AREA_NOTE = "Set up and manage them inside Private tabs"

    /**
     * Whether the passcode is asked for before the private tabs or their settings are shown. Not when they are unlocked and there
     * are some (it was just given), nor again while the user is still in the private area ([inArea]). With no private tab nothing
     * is "locked", so without this anyone could read how the lock is set.
     */
    fun asksPasscode(on: Boolean, locked: Boolean, privateTabs: Int, inArea: Boolean) = on && (locked || (privateTabs == 0 && !inArea))
    const val TURN_OFF_NOTE = "Turning it off closes all private tabs and deletes their data."
    /** What a hidden tab is called in the strip, the side panel and the tab grid. */
    const val HIDDEN_TITLE = "Private tab (locked)"

    // ---- the user's choices ----

    const val WHEN_TITLE = "Lock when"
    const val CLOSE_TITLE = "When you close Mack"
    const val CLOSE_NOTE = "Switching to another app keeps everything, locked. Clearing happens when Mack is closed, at the latest when it next starts."
    const val CHOOSE_ON_CLOSE = "Choose what happens when you close Mack."
    const val LOCK_NOW = "Lock now"
    const val END_CALL = "End call"
    const val STOP_SHARING = "Stop sharing"

    /** What the lock screen offers for a locked tab's live meeting, without the passcode. Fixed words: they say nothing about the page. */
    fun liveActions(inCall: Boolean, sharing: Boolean): List<String> = listOfNotNull(STOP_SHARING.takeIf { sharing }, END_CALL.takeIf { inCall })

    /** When open private tabs lock. A Mack that was closed or restarted is always locked, whatever this says. */
    enum class LockWhen(val label: String, val minutes: Int = 0) {
        LEAVE("When you leave Mack"), SCREEN_OFF("When the screen turns off"),
        AFTER_1("After 1 minute away", 1), AFTER_5("After 5 minutes away", 5), AFTER_15("After 15 minutes away", 15);
        companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } ?: LEAVE }
    }

    /** Mack's window went out of sight (not for a screen Mack opened itself, see [Away]). */
    fun locksOnLeaving(w: LockWhen) = w == LockWhen.LEAVE
    fun locksOnScreenOff(w: LockWhen) = w == LockWhen.LEAVE || w == LockWhen.SCREEN_OFF
    /** Back after [awayMs] by the time since the device started. A time that makes no sense locks. */
    fun locksOnReturn(w: LockWhen, awayMs: Long) = w.minutes > 0 && awayMs !in 0 until w.minutes * 60_000L
    /** A screen Mack opened was left behind or stayed open too long ([Away]): nobody knows when the user went. */
    fun locksOnLateReturn(w: LockWhen) = w != LockWhen.SCREEN_OFF

    /** What stays on the phone when Mack is closed or killed, from the least strict to the strictest. The user picks; nothing is assumed. */
    enum class OnClose(val label: String, val note: String) {
        KEEP_SIGNED_IN("Keep tabs and stay signed in", "Stays on this phone: your private tabs, their sign-ins and site data."),
        KEEP_SIGNED_OUT("Keep tabs, sign out", "Stays on this phone: the encrypted list of your private tabs. Cookies and site data are cleared."),
        DELETE("Delete tabs and sign-ins", "Nothing stays: private tabs, cookies and site data are cleared.");

        val savesTabs: Boolean get() = this != DELETE
        val keepsSignIns: Boolean get() = this == KEEP_SIGNED_IN
        /** Changing from [old] to this removes something at once. */
        fun stricterThan(old: OnClose) = ordinal > old.ordinal
        companion object {
            /** The stored choice, or null when the user never made one. */
            fun chosen(name: String?) = entries.firstOrNull { it.name == name }
            /** With no choice on record nothing is kept. */
            fun of(name: String?) = chosen(name) ?: DELETE
        }
    }

    enum class Problem(val text: String) {
        TOO_SHORT("Use at least $MIN_LENGTH characters."),
        TOO_LONG("Use at most $MAX_LENGTH characters."),
        MISMATCH("The two passcodes are not the same."),
    }

    /** Null when [passcode] may be set. Any characters count: a PIN and a password are both fine. */
    fun problem(passcode: CharSequence, again: CharSequence): Problem? = when {
        passcode.length < MIN_LENGTH -> Problem.TOO_SHORT
        passcode.length > MAX_LENGTH -> Problem.TOO_LONG
        !sameText(passcode, again) -> Problem.MISMATCH
        else -> null
    }

    private fun sameText(a: CharSequence, b: CharSequence): Boolean {
        var diff = a.length xor b.length
        for (i in 0 until minOf(a.length, b.length)) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }

    // ---- wrong attempts ----

    /** Wrong tries that cost nothing; every one after that is followed by a wait. */
    const val FREE_TRIES = 5
    private val WAITS_MS = longArrayOf(30_000, 60_000, 5 * 60_000, 15 * 60_000, 60 * 60_000)
    val MAX_WAIT_MS = WAITS_MS.last()

    /** How long to wait after the [failures]-th wrong try in a row: nothing for the first four, then 30 s, 1, 5, 15 and 60 minutes. */
    fun waitAfter(failures: Int): Long = if (failures < FREE_TRIES) 0 else WAITS_MS[minOf(failures - FREE_TRIES, WAITS_MS.lastIndex)]

    /**
     * Wrong tries in a row and when the next try is allowed. The time is the device's time since it started (it cannot be set by
     * hand, unlike the wall clock), kept together with [bootId], the number of the start it was measured in. After a restart that
     * time begins again from zero, so the stored moment means nothing: the whole wait of the current count starts over
     * ([rebased]). Kept in the preferences, so closing Mack does not reset it.
     */
    data class Attempts(val failures: Int = 0, val retryAtMs: Long = 0, val bootId: Long = 0) {
        /** Milliseconds still to wait. Never longer than the wait this count of wrong tries earns. */
        fun waitMs(nowMs: Long, boot: Long = bootId): Long {
            val full = waitAfter(failures)
            return if (boot != bootId) full else (retryAtMs - nowMs).coerceIn(0, full)
        }
        fun canTry(nowMs: Long, boot: Long = bootId) = waitMs(nowMs, boot) == 0L
        fun failed(nowMs: Long, boot: Long = bootId): Attempts = (failures + 1).coerceAtMost(1_000_000).let { Attempts(it, nowMs + waitAfter(it), boot) }
        /** The same count, measured in this start of the device: unchanged when it already is, the full wait from now when it is not. */
        fun rebased(nowMs: Long, boot: Long): Attempts = if (boot == bootId) this else Attempts(failures, nowMs + waitAfter(failures), boot)
        /** Free tries left before the waits begin (0 once they have begun). */
        val freeLeft: Int get() = (FREE_TRIES - 1 - failures).coerceAtLeast(0)
        companion object { val NONE = Attempts() }
    }

    fun waitText(ms: Long): String {
        val s = (ms + 999) / 1000
        return when {
            s < 60 -> "$s second" + (if (s == 1L) "" else "s")
            else -> ((s + 59) / 60).let { "$it minute" + (if (it == 1L) "" else "s") }
        }
    }

    fun wrongText(a: Attempts, nowMs: Long, boot: Long = a.bootId): String {
        val wait = a.waitMs(nowMs, boot)
        return when {
            wait > 0 -> "Wrong passcode. Try again in ${waitText(wait)}."
            a.freeLeft == 1 -> "Wrong passcode. One more try before a wait."
            else -> "Wrong passcode."
        }
    }

    // ---- locked or not ----

    /**
     * True when a tab's page itself must be taken off the screen and paused. A locked private tab that is in a call or is sharing
     * the screen is the exception: its page keeps running under the lock screen (camera, sound and capture go on), and only its
     * title, icon, picture and the page area are covered.
     */
    fun hidesPage(tabIsPrivate: Boolean, locked: Boolean, inCallOrSharing: Boolean): Boolean = locked && tabIsPrivate && !inCallOrSharing

    /**
     * The state of one running browser. [locked] begins false; it turns true when Mack is left with the lock on and private tabs
     * open, and at a start that brings saved private tabs back ([PrivateSession]).
     */
    class Session {
        var locked = false
            private set

        /** Mack went to the background (Activity.onStop), or came up with private tabs already there. */
        fun onLeave(enabled: Boolean, guest: Boolean, privateTabs: Int) { if (enabled && !guest && privateTabs > 0) locked = true }
        /** Saved private tabs were brought back at a start: they are locked until the passcode. */
        fun onRestored(privateTabs: Int) { if (privateTabs > 0) locked = true }
        /** The passcode or a fingerprint was accepted: every private tab is shown until the next [onLeave]. */
        fun onUnlocked() { locked = false }
        /** The lock was turned off or reset in Settings. */
        fun onDisabled() { locked = false }
        /**
         * Call whenever the tab list changed. With no private tab left and their data deleted there is nothing to keep locked.
         * [dataLeft]: cookies or site data of the private tabs still exist (they were closed without the deletion). The lock then
         * stays, so the next private tab, which would see that data, asks for the passcode.
         */
        fun onTabs(privateTabs: Int, dataLeft: Boolean = false) { if (privateTabs == 0 && !dataLeft) locked = false }

        /** True when this tab's title, icon and thumbnail must not be shown, and its page must be covered. */
        fun hides(tabIsPrivate: Boolean) = locked && tabIsPrivate
        /** [PrivateLock.hidesPage] for this session. */
        fun hidesPage(tabIsPrivate: Boolean, inCallOrSharing: Boolean) = hidesPage(tabIsPrivate, locked, inCallOrSharing)
        /** Opening another private tab while they are locked asks for the passcode first. */
        val asksBeforeNewPrivateTab: Boolean get() = locked

        /**
         * True when the window must be kept out of screenshots and the Recents thumbnail (FLAG_SECURE): a private tab is in front,
         * locked or not, or the tab grid with unlocked private thumbnails is open. The thumbnail is taken as Mack is left, which is
         * before the lock screen can be drawn, so the flag has to be up already.
         *
         * [sharing]: the user is sharing the screen. The flag would black out their own share, so it is not set while the private
         * tabs are unlocked: showing the screen was their choice ([warnsShare] tells them once). Locked, the flag stays.
         */
        fun secureWindow(enabled: Boolean, guest: Boolean, privateInFront: Boolean, gridOpen: Boolean, privateTabs: Int, sharing: Boolean = false,
            /** True where the flag is the only way to keep titles out of Recents (before Android 13): it then stays up while private tabs are unlocked. */
            recentsByFlag: Boolean = false,
            /** "Block screenshots in private tabs": the same flag, with or without the lock ([enabled]). */
            blockShots: Boolean = false): Boolean =
            (wantsSecure(enabled || blockShots, guest, privateInFront, gridOpen, privateTabs) || (recentsByFlag && enabled && !guest && !locked && privateTabs > 0)) && !(sharing && !locked)

        private fun wantsSecure(enabled: Boolean, guest: Boolean, privateInFront: Boolean, gridOpen: Boolean, privateTabs: Int) =
            enabled && !guest && privateTabs > 0 && (privateInFront || (gridOpen && !locked))

        private var shareWarned = false

        /**
         * True once per screen share, at the moment private content first shows in it because [secureWindow] stood down: the caller
         * then says [SHARE_WARNING]. A share that ended arms it again.
         */
        fun warnsShare(enabled: Boolean, guest: Boolean, privateInFront: Boolean, gridOpen: Boolean, privateTabs: Int, sharing: Boolean, blockShots: Boolean = false): Boolean {
            if (!sharing) { shareWarned = false; return false }
            if (shareWarned || locked || !wantsSecure(enabled || blockShots, guest, privateInFront, gridOpen, privateTabs)) return false
            shareWarned = true
            return true
        }
    }

    const val SHARE_WARNING = "Private tab is visible in your screen share"

    // ---- screens Mack opens itself ----

    /**
     * Mack is "left" when its window stops, but it also stops when it opens a full screen of its own accord: the file chooser,
     * print, the camera, Android's screen-capture question, Google's sign-in. Locking then would lock the user out in the middle of
     * what they asked for. This keeps track of such a screen so that exactly one stop, right after it was opened, does not lock.
     * Whenever it cannot be sure the user is still there, it locks.
     */
    class Away {
        private var pending = false
        private var answers = false
        private var startedAt = 0L
        private var excused = false

        /** Mack opened a screen of its own at [nowMs]. [answers]: it reports back when it closes (a result), as most do; print does not. */
        fun started(nowMs: Long, answers: Boolean = true) { pending = true; this.answers = answers; startedAt = nowMs; excused = false }

        /** Activity.onStop. True: lock. False only for the one stop that follows a screen Mack opened within [START_WINDOW_MS]. */
        fun locksOnStop(nowMs: Long): Boolean {
            if (!pending || excused || nowMs - startedAt !in 0..START_WINDOW_MS) { pending = false; excused = false; return true }
            excused = true
            return false
        }

        /** The screen reported back. True: lock now, because it stayed open longer than [MAX_AWAY_MS] and nobody can say who is holding the device. */
        fun locksOnResult(nowMs: Long): Boolean {
            val late = pending && excused && nowMs - startedAt !in 0..MAX_AWAY_MS
            pending = false; excused = false
            return late
        }

        /**
         * Activity.onResume. True: lock now. Mack is in front again although the screen it opened never reported back (the user went
         * elsewhere and returned another way), or a screen that does not report back was open longer than [MAX_AWAY_MS].
         */
        fun locksOnResume(nowMs: Long): Boolean {
            if (!pending || !excused) return false
            val lock = answers || nowMs - startedAt !in 0..MAX_AWAY_MS
            pending = false; excused = false
            return lock
        }

        /** The screen went dark, or anything else that means the user is gone: the next stop locks. */
        fun left() { pending = false; excused = false }

        companion object {
            /** A screen Mack opens stops its window within a second or two. A stop later than this is the user leaving. */
            const val START_WINDOW_MS = 10_000L
            /** Longest stay on a screen Mack opened that still counts as the same sitting. */
            const val MAX_AWAY_MS = 5 * 60_000L
        }
    }

    /** The one browser window's [Away]. Every place that opens a screen of Mack's own tells it; all on the main thread. */
    val away = Away()
}

/**
 * The passcode is never kept. What is kept is `pbkdf2-sha256$iterations$salt$hash` (Base64, no padding): PBKDF2-HMAC-SHA256 over the
 * passcode's UTF-8 bytes with a random 16-byte salt, 32 bytes out. The iteration count is stored, so it can be raised later.
 */
object PasscodeHash {
    const val SCHEME = "pbkdf2-sha256"
    /** OWASP's 2023 figure for PBKDF2-HMAC-SHA256. About a second on a phone, which is why it never runs on the main thread. */
    const val ITERATIONS = 600_000
    const val SALT_BYTES = 16
    const val HASH_BYTES = 32
    /** Records with fewer rounds than this, or more than [MAX_ITERATIONS], are refused: a damaged or tampered record must not become a weak or endless check. */
    const val MIN_ITERATIONS = 100_000
    const val MAX_ITERATIONS = 10_000_000

    private val b64 = Base64.getEncoder().withoutPadding()

    fun derive(passcode: CharArray, salt: ByteArray, iterations: Int, bytes: Int = HASH_BYTES): ByteArray {
        val spec = PBEKeySpec(passcode, salt, iterations, bytes * 8)
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }

    /** A new record for [passcode]. The caller's array is not changed; clear it when done. */
    fun create(passcode: CharArray, iterations: Int = ITERATIONS, random: SecureRandom = SecureRandom()): String {
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        return encode(salt, iterations, derive(passcode, salt, iterations))
    }

    fun encode(salt: ByteArray, iterations: Int, hash: ByteArray) = "$SCHEME$$iterations$${b64.encodeToString(salt)}$${b64.encodeToString(hash)}"

    /** True when the record is one this code wrote and can check. */
    fun isValid(record: String?): Boolean = parse(record) != null

    private class Parsed(val iterations: Int, val salt: ByteArray, val hash: ByteArray)

    private fun parse(record: String?): Parsed? {
        val p = record?.split('$') ?: return null
        if (p.size != 4 || p[0] != SCHEME) return null
        val n = p[1].toIntOrNull()?.takeIf { it in MIN_ITERATIONS..MAX_ITERATIONS } ?: return null
        return try {
            val salt = Base64.getDecoder().decode(p[2]); val hash = Base64.getDecoder().decode(p[3])
            if (salt.size < 8 || hash.size < 16) null else Parsed(n, salt, hash)
        } catch (_: IllegalArgumentException) { null }
    }

    /** True for a readable record made with fewer rounds than [ITERATIONS]: after a right passcode it is written again with today's count. */
    fun needsRehash(record: String?): Boolean = parse(record)?.let { it.iterations < ITERATIONS } == true

    /** Compares in constant time. False for a record that cannot be read. */
    fun verify(passcode: CharArray, record: String?): Boolean {
        val p = parse(record) ?: return false
        val got = derive(passcode, p.salt, p.iterations, p.hash.size)
        return try { MessageDigest.isEqual(got, p.hash) } finally { got.fill(0) }
    }
}
