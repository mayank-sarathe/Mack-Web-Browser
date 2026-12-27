package io.github.mackweb.browser.engine

/**
 * The To-Do list of a profile: the rules, with no Android in them. Both Start Pages (Classic and Material You) draw this one list and only
 * ever send a wish (`todo:add:…`, `todo:done:…`); what is stored is decided here. Text is plain text: control and direction-override characters are
 * stripped and the length is capped, so nothing a page sends can break the stored form or the way a row is drawn.
 *
 * The list is kept per profile by [NewTabPrefs.todo]. A Guest session and a private tab have no list at all ([allowed]).
 */
object TodoList {
    const val MAX_ITEMS = 100
    const val MAX_TEXT = 200
    /** How many open tasks the page payload names as "next" (the shelf widget shows the first). */
    const val NEXT = 3
    const val FULL_MESSAGE = "The list is full ($MAX_ITEMS tasks). Complete or delete one to add more."
    const val PREFIX = "todo:"

    /**
     * One task. The order of the list is the user's order. [created] is epoch milliseconds. A [pinned] task is one the user wants kept:
     * "Clear completed" leaves it in the list (the Material You page shows and sets the pin; nothing is ever removed by the calendar).
     * [due] is an optional deadline as local wall-clock text ([validDue]); it is never converted through a time zone.
     */
    data class Item(val id: String, val text: String, val done: Boolean = false, val created: Long = 0L, val pinned: Boolean = false, val due: String? = null)

    /** What was taken out last, so Undo can put it back where it was: each item with the index it had. */
    data class Removed(val items: List<Pair<Int, Item>>)

    /** The outcome of one wish: the list afterwards, whether it changed, what Undo could restore, and a message for the user (at the cap). */
    data class Result(val list: List<Item>, val changed: Boolean, val removed: Removed? = null, val message: String? = null)

    sealed interface Op
    data class Add(val text: String, val due: String? = null) : Op
    data class SetDue(val id: String, val due: String?) : Op
    data class Edit(val id: String, val text: String) : Op
    data class Done(val id: String, val done: Boolean) : Op
    data class Pin(val id: String, val pinned: Boolean) : Op
    data class Delete(val id: String) : Op
    data class Order(val ids: List<String>) : Op
    object ClearDone : Op
    object Undo : Op
    object Forget : Op

    /** Never kept for a Guest session or a private tab. */
    fun allowed(guest: Boolean, privateTab: Boolean): Boolean = !guest && !privateTab

    private val ID = Regex("t[0-9]{1,15}")
    fun validId(id: String): Boolean = ID.matches(id)

    /** ASCII digits only: Android's regex engine lets `\d` match every script's digits. */
    private val DUE = Regex("([0-9]{4})-([0-9]{2})-([0-9]{2})(T([01][0-9]|2[0-3]):[0-5][0-9])?")
    val DUE_YEARS = 2000..2100
    /**
     * A deadline: `YYYY-MM-DD` (a local calendar day) or `YYYY-MM-DDTHH:MM` (local wall-clock time), a date that exists, within
     * [DUE_YEARS]. The pages' `todo-due.js` applies the same rule.
     */
    fun validDue(s: String): Boolean {
        val m = DUE.matchEntire(s) ?: return false
        val (y, mo, d) = m.destructured
        return y.toInt() in DUE_YEARS && runCatching { java.time.LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) }.isSuccess
    }

    /**
     * Plain text only: line breaks and tabs become a space, every other control character and the direction overrides and isolates
     * (which can make a row read backwards) are dropped, runs of spaces collapse, and the result is trimmed and cut at [MAX_TEXT]
     * characters without splitting a character in two. Markup is not special here: the page draws it as text, never as HTML.
     */
    fun clean(raw: String, max: Int = MAX_TEXT): String {
        val sb = StringBuilder()
        var i = 0; var count = 0; var space = true   // leading spaces are skipped
        while (i < raw.length && count < max) {
            val cp = raw.codePointAt(i); i += Character.charCount(cp)
            val blank = cp == '\n'.code || cp == '\r'.code || cp == '\t'.code || cp == 0x2028 || cp == 0x2029 || Character.isSpaceChar(cp)
            if (blank) { if (!space) { sb.append(' '); count++; space = true }; continue }
            val type = Character.getType(cp)
            if (type == Character.CONTROL.toInt() || type == Character.SURROGATE.toInt() || type == Character.UNASSIGNED.toInt() || type == Character.PRIVATE_USE.toInt()) continue
            if (cp in 0x202A..0x202E || cp in 0x2066..0x2069 || cp == 0x200E || cp == 0x200F || cp == 0x061C || cp == 0xFEFF) continue
            sb.appendCodePoint(cp); count++; space = false
        }
        return sb.toString().trim()
    }

    /** A page message as a wish, or null when it is not a well-formed To-Do message (unknown verb, malformed id, oversized order). */
    fun parse(message: String): Op? {
        if (!message.startsWith(PREFIX)) return null
        val rest = message.removePrefix(PREFIX)
        val verb = rest.substringBefore(':'); val arg = rest.substringAfter(':', "")
        return when (verb) {
            "add" -> Add(arg.take(MAX_TEXT * 8))
            // a new task with a deadline: the deadline first, because the text may hold any character
            "addat" -> arg.substringBefore('|').takeIf(::validDue)?.let { Add(arg.substringAfter('|', "").take(MAX_TEXT * 8), it) }
            // set or change a deadline; nothing after the id's colon removes it
            "due" -> arg.substringBefore(':').takeIf { validId(it) && ':' in arg }?.let { id ->
                val due = arg.substringAfter(':')
                if (due.isEmpty()) SetDue(id, null) else due.takeIf(::validDue)?.let { SetDue(id, it) }
            }
            "edit" -> arg.substringBefore(':').takeIf(::validId)?.let { Edit(it, arg.substringAfter(':', "").take(MAX_TEXT * 8)) }
            "done" -> arg.split(':').takeIf { it.size == 2 && validId(it[0]) && (it[1] == "1" || it[1] == "0") }?.let { Done(it[0], it[1] == "1") }
            "pin" -> arg.split(':').takeIf { it.size == 2 && validId(it[0]) && (it[1] == "1" || it[1] == "0") }?.let { Pin(it[0], it[1] == "1") }
            "del" -> arg.takeIf(::validId)?.let(::Delete)
            "order" -> arg.take(MAX_ITEMS * 18).split(',').takeIf { ids -> ids.size <= MAX_ITEMS && ids.all(::validId) }?.let(::Order)
            "clear" -> ClearDone.takeIf { arg.isEmpty() }
            "undo" -> Undo.takeIf { arg.isEmpty() }
            "forget" -> Forget.takeIf { arg.isEmpty() }
            else -> null
        }
    }

    /** A new id in the form the Material You page also uses ("t" and the time), never one the list already has. */
    fun newId(list: List<Item>, now: Long): String { var n = maxOf(now, 1L); while (list.any { it.id == "t$n" }) n++; return "t$n" }

    /**
     * Applies [op] to [list]. An id the list does not have changes nothing. [undo] is what the last delete or clear took out;
     * [Undo] puts it back (as far as the cap allows) and [Forget] only drops it.
     */
    fun apply(list: List<Item>, op: Op, now: Long, undo: Removed? = null): Result = when (op) {
        is Add -> {
            val text = clean(op.text)
            when {
                text.isEmpty() -> Result(list, false)
                list.size >= MAX_ITEMS -> Result(list, false, message = FULL_MESSAGE)
                // a new task goes above the completed ones at the end, so the open tasks stay together in the order they were written
                else -> { val at = list.indexOfLast { !it.done } + 1; Result(list.toMutableList().apply { add(at, Item(newId(list, now), text, false, now, due = op.due?.takeIf(::validDue))) }, true) }
            }
        }
        is Edit -> {
            val text = clean(op.text); val cur = list.firstOrNull { it.id == op.id }
            if (cur == null || text.isEmpty() || cur.text == text) Result(list, false) else Result(list.map { if (it.id == op.id) it.copy(text = text) else it }, true)
        }
        is SetDue -> {
            val cur = list.firstOrNull { it.id == op.id }; val due = op.due?.takeIf(::validDue)
            if (cur == null || cur.due == due || (op.due != null && due == null)) Result(list, false) else Result(list.map { if (it.id == op.id) it.copy(due = due) else it }, true)
        }
        is Done -> {
            val cur = list.firstOrNull { it.id == op.id }
            if (cur == null || cur.done == op.done) Result(list, false) else Result(list.map { if (it.id == op.id) it.copy(done = op.done) else it }, true)
        }
        is Pin -> {
            val cur = list.firstOrNull { it.id == op.id }
            if (cur == null || cur.pinned == op.pinned) Result(list, false) else Result(list.map { if (it.id == op.id) it.copy(pinned = op.pinned) else it }, true)
        }
        is Delete -> {
            val i = list.indexOfFirst { it.id == op.id }
            if (i < 0) Result(list, false) else Result(list.filterIndexed { j, _ -> j != i }, true, Removed(listOf(i to list[i])))
        }
        is Order -> {
            val byId = list.associateBy { it.id }
            val known = op.ids.filter { it in byId }.distinct()
            val next = (known + list.map { it.id }.filter { it !in known }).mapNotNull { byId[it] }
            Result(next, next != list)
        }
        ClearDone -> {
            // a pinned task is kept: only a deliberate delete takes it out
            val gone = list.withIndex().filter { it.value.done && !it.value.pinned }.map { it.index to it.value }
            if (gone.isEmpty()) Result(list, false) else Result(list.filter { !it.done || it.pinned }, true, Removed(gone))
        }
        Undo -> {
            if (undo == null || undo.items.isEmpty()) Result(list, false) else {
                val next = list.toMutableList()
                for ((i, item) in undo.items.sortedBy { it.first }) if (next.size < MAX_ITEMS && next.none { it.id == item.id }) next.add(i.coerceIn(0, next.size), item)
                Result(next, next != list)
            }
        }
        Forget -> Result(list, false)
    }

    /** One line per task: id, done, created, text. The text holds no tab or line break ([clean]), so the form cannot be broken from outside. */
    fun encode(list: List<Item>): String = list.take(MAX_ITEMS).joinToString("\n") { it.id + "\t" + (if (it.done) 1 else 0) + "\t" + it.created + "\t" + clean(it.text) }

    /** Reads what [encode] wrote. A damaged line is dropped, a repeated id is kept once, and the cap holds whatever the store says. */
    fun decode(s: String?): List<Item> = s.orEmpty().split('\n').mapNotNull { line ->
        val p = line.split('\t', limit = 4)
        if (p.size != 4 || !validId(p[0]) || (p[1] != "0" && p[1] != "1")) return@mapNotNull null
        val text = clean(p[3]); if (text.isEmpty()) null else Item(p[0], text, p[1] == "1", p[2].toLongOrNull() ?: 0L)
    }.distinctBy { it.id }.take(MAX_ITEMS)

    /**
     * The pins, kept beside the list and not inside its lines: the list keeps the form every earlier version reads, so a task is never
     * lost to an older build that does not know about pins. A comma-separated list of ids.
     */
    fun encodePins(list: List<Item>): String = list.take(MAX_ITEMS).filter { it.pinned }.joinToString(",") { it.id }
    fun decodePins(s: String?): Set<String> = s.orEmpty().take(MAX_ITEMS * 18).split(',').filter(::validId).toSet()

    /**
     * The deadlines, kept beside the list like the pins, for the same reason: an older build reads the list unchanged and loses no
     * task. `id=deadline` pairs, comma separated; a damaged pair is dropped on its own.
     */
    fun encodeDues(list: List<Item>): String = list.take(MAX_ITEMS).filter { it.due != null }.joinToString(",") { it.id + "=" + it.due }
    fun decodeDues(s: String?): Map<String, String> = s.orEmpty().take(MAX_ITEMS * 40).split(',').mapNotNull { pair ->
        val id = pair.substringBefore('='); val due = pair.substringAfter('=', "")
        if (validId(id) && validDue(due)) id to due else null
    }.toMap()

    fun left(list: List<Item>): Int = list.count { !it.done }
    /** How many tasks "Clear completed" would take out (done and not pinned). */
    fun clearable(list: List<Item>): Int = list.count { it.done && !it.pinned }
}
