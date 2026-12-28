package io.github.mackweb.browser.ui

import android.content.Context
import androidx.core.content.edit
import io.github.mackweb.browser.engine.SavedPage
import io.github.mackweb.browser.engine.SavedPages
import java.io.File

/** One profile's saved pages: the files in the app's private storage and the index of them. [suffix] is the profile's. */
class SavedPageStore(private val context: Context, private val suffix: String) {
    private val prefs get() = context.getSharedPreferences("saved_pages$suffix", Context.MODE_PRIVATE)
    private val folder get() = File(context.filesDir, "saved_pages$suffix")

    fun all(): List<SavedPage> = SavedPages.decode(prefs.getString(INDEX, null))
    fun file(id: String): File = File(folder.apply { mkdirs() }, SavedPages.fileName(id))

    /** False when the list is full. The copy this one replaces is deleted. */
    fun add(page: SavedPage): Boolean {
        val before = all()
        val after = SavedPages.add(before, page) ?: return false
        write(after)
        before.filter { old -> after.none { it.id == old.id } }.forEach { file(it.id).delete() }
        return true
    }

    fun remove(id: String) {
        write(all().filter { it.id != id })
        file(id).delete()
    }

    /** Deletes files left over from saves that never finished. */
    fun sweep(now: Long = System.currentTimeMillis()) {
        val files = folder.listFiles().orEmpty().associate { it.name to it.lastModified() }
        SavedPages.leftovers(files, all(), now).forEach { File(folder, it).delete() }
    }

    /** The profile is deleted or its data cleared. */
    fun wipe() {
        folder.deleteRecursively()
        context.deleteSharedPreferences("saved_pages$suffix")
    }

    private fun write(pages: List<SavedPage>) = prefs.edit { putString(INDEX, SavedPages.encode(pages)) }

    private companion object { const val INDEX = "index" }
}
