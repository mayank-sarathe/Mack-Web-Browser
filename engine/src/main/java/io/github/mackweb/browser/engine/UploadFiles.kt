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

    /**
     * Deletes the files of tabs that are no longer in [open]. Private ones are judged only when [includePrivate]: while the lock
     * holds private tabs they are missing from the list although they are still there.
     */
    fun dropClosed(open: Set<Int>, includePrivate: Boolean) {
        owners.entries.filter { (includePrivate || !it.value.private) && it.value.tab !in open }.map { it.key }.forEach { discard(it) }
    }
}
