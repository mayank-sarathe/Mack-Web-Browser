package io.github.mackweb.browser.engine

import java.io.File

/**
 * The photos and videos taken for file fields. A page reads its file only when it uploads it, which can be long after the camera
 * closed, so a file lives as long as the tab that asked for it. Those of private tabs are kept apart. Main thread only.
 */
class UploadFiles(private val root: File) {
    private class Owner(val tab: Int, val private: Boolean)
    private val owners = HashMap<File, Owner>()
    private val privateDir get() = File(root, "private")
    private val normalDir get() = File(root, "tabs")

    /** Everything, also what an earlier run of the app left behind. */
    fun clear() { owners.clear(); root.deleteRecursively() }

    /** Where the camera is to write. The name is made here; nothing of it comes from the page. */
    fun create(tab: Int, private: Boolean, kind: CaptureKind, nowMs: Long): File {
        val dir = (if (private) privateDir else normalDir).also { it.mkdirs() }
        var n = 0
        var f = File(dir, "${kind.prefix}-$nowMs.${kind.extension}")
        while (f in owners || f.exists()) f = File(dir, "${kind.prefix}-$nowMs-${++n}.${kind.extension}")
        owners[f] = Owner(tab, private)
        return f
    }

    fun discard(file: File) { owners.remove(file); file.delete() }

    fun clearPrivate() { owners.values.removeAll { it.private }; privateDir.deleteRecursively() }

    /** The tab's page is gone for good: nothing can read its files any more. */
    fun dropTab(tab: Int) { owners.filterValues { it.tab == tab }.keys.toList().forEach(::discard) }

    /**
     * Deletes the files of tabs that are no longer in [open]. Private ones are judged only when [includePrivate]: while the lock
     * holds private tabs they are missing from the list although they are still there.
     */
    fun dropClosed(open: Set<Int>, includePrivate: Boolean) {
        owners.entries.filter { (includePrivate || !it.value.private) && it.value.tab !in open }.map { it.key }.forEach { discard(it) }
    }
}

/**
 * The one image "Share image" keeps in the cache, and the tab it was taken from. [current] goes up with every new share and every
 * removal, so a fetch begun before is known to be stale. Changed on the main thread only; a worker reads [current].
 */
class SharedImage(private val root: File) {
    private var tab: Int? = null
    private var private = false
    @Volatile var current = 0
        private set

    /** Removes what was there and returns the number of the new share, whose files go into [folder]. */
    fun begin(tab: Int, private: Boolean): Int { clear(); this.tab = tab; this.private = private; return current }
    fun folder(share: Int) = File(root, "$share")
    /** Stops a fetch in progress without touching a file another app may still be reading. */
    fun stop() { current++ }
    /** The image goes, also one a fetch of an earlier run left behind. */
    fun clear() { current++; tab = null; private = false; root.deleteRecursively() }
    fun tabClosed(tab: Int) { if (tab == this.tab) clear() }
    fun privateSessionEnded() { if (private) clear() }
    /** The window is going. A private image never outlives it; [closing]: Mack itself is being closed, and then none does. */
    fun windowGone(closing: Boolean) { if (private || closing) clear() else stop() }
}
