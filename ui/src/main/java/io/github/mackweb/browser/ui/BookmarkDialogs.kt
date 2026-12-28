package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import io.github.mackweb.browser.engine.BookmarkFolder
import io.github.mackweb.browser.engine.BookmarkFolders

/** The folder dialogs the Bookmarks page and the bookmarks bar share. [done] runs after the store changed. */
internal object BookmarkDialogs {
    fun newFolder(context: Context, kit: Kit, store: BrowserStore, parent: String, toast: (String) -> Unit, done: () -> Unit) =
        name(context, kit, "New folder", "", "Create") { n ->
            if (store.addFolder(n, parent) == null) toast("No room for another folder here (${BookmarkFolders.MAX_FOLDERS} folders, ${BookmarkFolders.MAX_DEPTH} levels)")
            done()
        }

    fun renameFolder(context: Context, kit: Kit, store: BrowserStore, folder: BookmarkFolder, done: () -> Unit) =
        name(context, kit, "Rename folder", folder.name, "Rename") { n -> store.renameFolder(folder.id, n); done() }

    private fun name(context: Context, kit: Kit, title: String, initial: String, ok: String, got: (String) -> Unit): Dialog {
        val field = StyledDialog.field(context, kit, "Folder name", initial)
        return StyledDialog.show(context, kit, title, content = field, positive = ok) { got(field.text.toString()) }
    }

    /** Deleting a folder deletes what is in it, so it says how much that is. */
    fun deleteFolder(context: Context, kit: Kit, store: BrowserStore, folder: BookmarkFolder, done: () -> Unit) {
        val gone = BookmarkFolders.subtree(store.folders(), folder.id)
        val n = store.bookmarks().count { it.folder in gone }
        val inside = gone.size - 1
        val what = "$n ${if (n == 1) "bookmark" else "bookmarks"}" + if (inside > 0) " and $inside ${if (inside == 1) "folder" else "folders"}" else ""
        StyledDialog.show(context, kit, "Delete ${folder.name}?", "The folder and everything in it ($what) will be deleted. This cannot be undone.", positive = "Delete", danger = true) {
            store.deleteFolder(folder.id); done()
        }
    }

    /** The folder tree as a list to choose from. [allowed] leaves out places the thing cannot go; "" is the top level. */
    fun moveTo(context: Context, kit: Kit, folders: List<BookmarkFolder>, title: String, current: String, allowed: (String) -> Boolean, picked: (String) -> Unit) {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var dialog: Dialog? = null
        val places = listOf(Triple("", "Top level", 0)) + BookmarkFolders.flatten(folders).map { Triple(it.first.id, it.first.name, it.second + 1) }
        places.filter { it.first != current && allowed(it.first) }.forEach { (id, label, level) ->
            col.addView(kit.row(kit.icon("folder", kit.mute), label) { dialog?.dismiss(); picked(id) }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(16 * level.coerceAtMost(5)) })
        }
        if (col.childCount == 0) col.addView(kit.text("There is no other folder yet.", 14f, kit.mute))
        dialog = StyledDialog.choices(context, kit, title, content = col, buttons = listOf(StyledDialog.Btn("Cancel")))
    }
}
