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
        name(context, kit, context.getString(R.string.new_folder), "", context.getString(R.string.create)) { n ->
            if (store.addFolder(n, parent) == null) toast(context.getString(R.string.no_room_for_folder, BookmarkFolders.MAX_FOLDERS, BookmarkFolders.MAX_DEPTH))
            done()
        }

    fun renameFolder(context: Context, kit: Kit, store: BrowserStore, folder: BookmarkFolder, done: () -> Unit) =
        name(context, kit, context.getString(R.string.rename_folder), folder.name, context.getString(R.string.rename)) { n -> store.renameFolder(folder.id, n); done() }

    private fun name(context: Context, kit: Kit, title: String, initial: String, ok: String, got: (String) -> Unit): Dialog {
        val field = StyledDialog.field(context, kit, context.getString(R.string.folder_name), initial)
        return StyledDialog.show(context, kit, title, content = field, positive = ok) { got(field.text.toString()) }
    }

    /** Deleting a folder deletes what is in it, so it says how much that is. */
    fun deleteFolder(context: Context, kit: Kit, store: BrowserStore, folder: BookmarkFolder, done: () -> Unit) {
        val gone = BookmarkFolders.subtree(store.folders(), folder.id)
        val n = store.bookmarks().count { it.folder in gone }
        val inside = gone.size - 1
        val what = context.resources.getQuantityString(R.plurals.n_bookmarks, n, n).let { marks ->
            if (inside > 0) context.getString(R.string.and_folders, marks, context.resources.getQuantityString(R.plurals.n_folders, inside, inside)) else marks
        }
        StyledDialog.show(context, kit, context.getString(R.string.delete_named_question, folder.name), context.getString(R.string.delete_folder_message, what), positive = context.getString(R.string.delete), danger = true) {
            store.deleteFolder(folder.id); done()
        }
    }

    /** The folder tree as a list to choose from. [allowed] leaves out places the thing cannot go; "" is the top level. */
    fun moveTo(context: Context, kit: Kit, folders: List<BookmarkFolder>, title: String, current: String, allowed: (String) -> Boolean, picked: (String) -> Unit) {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var dialog: Dialog? = null
        val places = listOf(Triple("", context.getString(R.string.top_level), 0)) + BookmarkFolders.flatten(folders).map { Triple(it.first.id, it.first.name, it.second + 1) }
        places.filter { it.first != current && allowed(it.first) }.forEach { (id, label, level) ->
            col.addView(kit.row(kit.icon("folder", kit.mute), label) { dialog?.dismiss(); picked(id) }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(16 * level.coerceAtMost(5)) })
        }
        if (col.childCount == 0) col.addView(kit.text(context.getString(R.string.no_other_folder), 14f, kit.mute))
        dialog = StyledDialog.choices(context, kit, title, content = col, buttons = listOf(StyledDialog.Btn(context.getString(R.string.cancel))))
    }
}
