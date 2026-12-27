package io.github.mackweb.browser.engine

/** A bookmark folder. [parent] is the id of the folder it is in (empty = top level); [time] is when it was made, renamed or moved. */
data class BookmarkFolder(val id: String, val name: String, val parent: String = "", val time: Long = 0L)

/**
 * The rules of the bookmark folder tree. Folders arrive from storage and from other devices, so [normalize] repairs whatever it is given:
 * a folder whose parent is gone goes to the top level, a cycle is cut, nothing is deeper than [MAX_DEPTH] and there are at most
 * [MAX_FOLDERS]. The same input in any order gives the same tree, so two devices agree. Pure logic, no I/O.
 */
object BookmarkFolders {
    const val MAX_FOLDERS = 200
    /** A top-level folder has depth 1. */
    const val MAX_DEPTH = 8
    const val MAX_NAME = 120

    fun cleanName(name: String) = name.trim().take(MAX_NAME).ifBlank { "Folder" }

    fun normalize(folders: List<BookmarkFolder>): List<BookmarkFolder> {
        val kept = folders.filter { it.id.isNotBlank() }.sortedWith(compareByDescending<BookmarkFolder> { it.time }.thenBy { it.id }.thenBy { it.name }.thenBy { it.parent })
            .distinctBy { it.id }.take(MAX_FOLDERS).sortedBy { it.id }
        val ids = kept.mapTo(HashSet()) { it.id }
        val map = LinkedHashMap<String, BookmarkFolder>()
        kept.forEach { map[it.id] = if (it.parent in ids && it.parent != it.id) it else it.copy(parent = "") }
        // Cut cycles: walking in id order, the first member met loses its parent.
        for (id in map.keys.toList()) {
            val seen = HashSet<String>()
            var p = map.getValue(id).parent
            while (p.isNotEmpty() && p != id && seen.add(p)) p = map.getValue(p).parent
            if (p == id) map[id] = map.getValue(id).copy(parent = "")
        }
        // Too deep: hang it under the ancestor one level above the limit.
        val flattened = map.values.map { f ->
            val up = ancestors(map, f.id)
            if (up.size >= MAX_DEPTH) f.copy(parent = up[MAX_DEPTH - 2].id) else f
        }
        return flattened.sortedWith(order)
    }

    private val order = compareBy<BookmarkFolder, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id }

    /** The folders above [id], outermost first. Safe on a broken tree. */
    private fun ancestors(map: Map<String, BookmarkFolder>, id: String): List<BookmarkFolder> {
        val out = ArrayList<BookmarkFolder>(); val seen = hashSetOf(id)
        var p = map[id]?.parent.orEmpty()
        while (p.isNotEmpty() && seen.add(p)) { val f = map[p] ?: break; out.add(f); p = f.parent }
        return out.asReversed()
    }

    /** The folder a bookmark really shows in: one that no longer exists means the top level. */
    fun resolve(folders: List<BookmarkFolder>, id: String) = if (folders.any { it.id == id }) id else ""

    fun children(folders: List<BookmarkFolder>, parent: String) = folders.filter { it.parent == parent }.sortedWith(order)

    /** From the top level down to [id], [id] included; empty for the top level. */
    fun path(folders: List<BookmarkFolder>, id: String): List<BookmarkFolder> {
        val map = folders.associateBy { it.id }
        val self = map[id] ?: return emptyList()
        return ancestors(map, id) + self
    }

    fun depth(folders: List<BookmarkFolder>, id: String) = path(folders, id).size

    /** [id] and every folder inside it. */
    fun subtree(folders: List<BookmarkFolder>, id: String): Set<String> {
        val out = linkedSetOf(id)
        var grew = true
        while (grew) { grew = false; folders.forEach { if (it.parent in out && out.add(it.id)) grew = true } }
        return out
    }

    /** Every folder depth first, with how far it is indented (0 = top level). */
    fun flatten(folders: List<BookmarkFolder>): List<Pair<BookmarkFolder, Int>> {
        val out = ArrayList<Pair<BookmarkFolder, Int>>()
        fun walk(parent: String, level: Int) { children(folders, parent).forEach { out.add(it to level); if (level < MAX_DEPTH) walk(it.id, level + 1) } }
        walk("", 0)
        return out
    }

    fun canCreate(folders: List<BookmarkFolder>, parent: String) =
        folders.size < MAX_FOLDERS && (parent.isEmpty() || (folders.any { it.id == parent } && depth(folders, parent) < MAX_DEPTH))

    /** A folder may not move into itself or its own contents, and its whole subtree must still fit. */
    fun canMove(folders: List<BookmarkFolder>, id: String, newParent: String): Boolean {
        if (folders.none { it.id == id }) return false
        if (newParent.isEmpty()) return true
        if (folders.none { it.id == newParent }) return false
        val inside = subtree(folders, id)
        if (newParent in inside) return false
        val height = inside.maxOf { depth(folders, it) } - depth(folders, id) + 1
        return depth(folders, newParent) + height <= MAX_DEPTH
    }

    /** [folders] is the tree after the import; [ids] is the folder id for each path asked for, in the same order. */
    data class Plan(val folders: List<BookmarkFolder>, val ids: List<String>)

    /**
     * Finds or makes the folders an imported file names. A folder with the same name in the same place is used again, so importing
     * twice makes no copies. Past the depth or folder limit, the bookmark goes to the deepest folder that fits.
     */
    fun planImport(folders: List<BookmarkFolder>, paths: List<List<String>>, newId: () -> String, now: Long): Plan {
        val all = folders.toMutableList()
        val byPlace = HashMap<Pair<String, String>, String>()
        all.forEach { byPlace[it.parent to it.name] = it.id }
        val ids = paths.map { path ->
            var parent = ""
            var level = 0
            for (raw in path) {
                if (level >= MAX_DEPTH) break
                val name = cleanName(raw)
                val id = byPlace[parent to name] ?: if (all.size < MAX_FOLDERS) newId().also { all.add(BookmarkFolder(it, name, parent, now)); byPlace[parent to name] = it } else break
                parent = id; level++
            }
            parent
        }
        return Plan(all, ids)
    }
}
