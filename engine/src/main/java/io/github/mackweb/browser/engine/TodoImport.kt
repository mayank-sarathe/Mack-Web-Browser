package io.github.mackweb.browser.engine

/**
 * The one-time move of the tasks the Material You Start Page used to keep in its own page storage into the profile's list ([TodoList]).
 * The rules, with no Android in them:
 *
 * - **Merge, never replace.** The list the browser already has is kept as it is, in its order. A task from the page is only ever added.
 * - **No doubles.** A task whose text is already in the list (after [TodoList.clean]) is not added again; if the page had it pinned, the
 *   pin is carried over. Whether the task is done stays as the browser has it, because the browser's list is the newer one.
 * - **Text, not markup.** The old page stored an edited title HTML-escaped (`&amp;`, `&lt;`, `&gt;`); [unescape] turns exactly one level
 *   of that back into the characters the user typed. The result is plain text and is only ever drawn as text.
 * - **The cap is never broken and never hides a loss.** When the list is full, the tasks that did not fit are named in [Result.left]
 *   (by their position in what the page sent) so the page keeps them and offers them again once there is room. A title longer than
 *   [TodoList.MAX_TEXT] characters is shortened and counted in [Result.cut]; the page keeps the full original in its backup copy.
 */
object TodoImport {
    /** The most tasks one message may carry: more than the list can ever hold, so a list full of doubles still gets through. */
    const val MAX_BATCH = 150
    /** The longest title read from the page before it is cleaned (a longer one is cut here and counted as shortened). */
    const val MAX_RAW = 2000

    /** One task as the old page kept it. [id] is whatever the page says (untrusted): it is only reused when it is well-formed and free. */
    data class Legacy(val id: String?, val title: String, val done: Boolean, val pinned: Boolean)

    /**
     * [added] new tasks, [same] already in the list, [empty] with no text at all, [cut] shortened to fit, [left] positions that did not
     * fit, and [pins] when a pin was carried over to a task the list already had.
     */
    data class Result(val list: List<TodoList.Item>, val added: Int, val same: Int, val empty: Int, val cut: Int, val left: List<Int>, val pins: Boolean = false) {
        val changed: Boolean get() = added > 0 || pins
    }

    private val ENTITY = Regex("&(amp|lt|gt|quot|nbsp|#39|#x27|apos);")

    /** One level of the escaping the old page applied, and nothing more: `&amp;lt;` becomes `&lt;`, never `<`. Unknown entities stay as typed. */
    fun unescape(s: String): String = ENTITY.replace(s) { m ->
        when (m.groupValues[1]) { "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "nbsp" -> " "; else -> "'" }
    }

    /** The plain text of a title from the page, and whether it had to be shortened to fit. */
    fun text(raw: String): Pair<String, Boolean> {
        val plain = unescape(raw.take(MAX_RAW))
        val whole = TodoList.clean(plain, Int.MAX_VALUE)
        return TodoList.clean(plain) to (raw.length > MAX_RAW || whole.codePointCount(0, whole.length) > TodoList.MAX_TEXT)
    }

    /**
     * Adds [legacy] to [list]. An open task goes after the last open one and a completed one at the end, the same places a task typed
     * into the list would take, so the user's own order is never disturbed.
     */
    fun merge(list: List<TodoList.Item>, legacy: List<Legacy>, now: Long): Result {
        val next = list.toMutableList()
        var added = 0; var same = 0; var empty = 0; var cut = 0; var pins = false
        val left = ArrayList<Int>()
        legacy.take(MAX_BATCH).forEachIndexed { i, l ->
            val (text, shortened) = text(l.title)
            if (text.isEmpty()) { empty++; return@forEachIndexed }
            val at = next.indexOfFirst { it.text == text }
            if (at >= 0) {
                same++
                if (l.pinned && !next[at].pinned) { next[at] = next[at].copy(pinned = true); pins = true }
                return@forEachIndexed
            }
            if (next.size >= TodoList.MAX_ITEMS) { left += i; return@forEachIndexed }
            val stamp = l.id?.takeIf(TodoList::validId)?.drop(1)?.toLongOrNull()?.takeIf { it in 1..now } ?: now
            val id = l.id?.takeIf { TodoList.validId(it) && next.none { n -> n.id == it } } ?: TodoList.newId(next, now)
            val item = TodoList.Item(id, text, l.done, stamp, l.pinned)
            if (l.done) next.add(item) else next.add(next.indexOfLast { !it.done } + 1, item)
            added++; if (shortened) cut++
        }
        for (i in MAX_BATCH until legacy.size) left += i
        return Result(next, added, same, empty, cut, left, pins)
    }
}
