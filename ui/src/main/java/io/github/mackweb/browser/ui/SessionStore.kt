package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.NoTabStates
import io.github.mackweb.browser.engine.TabStates
import io.github.mackweb.browser.engine.TabFlagsCodec
import io.github.mackweb.browser.engine.TabTitlesCodec
import io.github.mackweb.browser.engine.UrlPolicy

/** Saves the open tabs (and their groups) per profile, and brings them back. A guest session leaves nothing behind. */
class SessionStore(
    private val prefs: SharedPreferences, private val model: TabsModel, private val profiles: ProfileRepository,
    private val states: TabStates = NoTabStates,
) {
    private fun sk(base: String) = base + profiles.suffix()
    private fun ok(u: String) = InternalPage.isInternal(u) || (UrlPolicy.isNavigable(u) && u != UrlPolicy.BLANK)
    private fun restorable(t: EngineTab) = !t.isPrivate && ok(t.url)

    /** Set by the composition root: runs with every save, for the private session the lock keeps. */
    var alsoSave: () -> Unit = {}
    /** The tab to come back to after a restart: never a locked one. */
    var front: () -> EngineTab? = { model.current }

    /** Tabs brought back asleep because they showed a PDF: they still count as one until they load. */
    private val asleepPdf = HashSet<Int>()
    private fun showsPdf(t: EngineTab) = t is PdfTab || (t.isSleeping && t.id in asleepPdf)

    /**
     * [open] gets [pdf] true for a tab that showed a PDF. That one must come back without loading: loading it behind another tab would
     * ask to download the file at every start, or save it again without asking. [title] is the one the tab had, empty if none was saved.
     */
    fun restore(open: (url: String, pdf: Boolean, title: String) -> EngineTab?) {
        val urls = prefs.getString(sk(PrefKeys.SESSION), "").orEmpty().split("\n")
        val gs = prefs.getString(sk(PrefKeys.GROUPS), "").orEmpty().split("\n")
        model.groups.load(prefs.getString(sk(PrefKeys.TGROUPS), "[]"))
        val tg = prefs.getString(sk(PrefKeys.TGROUP_OF), "").orEmpty().split("\n")
        val pins = TabFlagsCodec.decode(prefs.getString(sk(PrefKeys.PINNED), null), urls.size)
        val mutes = TabFlagsCodec.decode(prefs.getString(sk(PrefKeys.MUTED), null), urls.size)
        val pdfs = TabFlagsCodec.decode(prefs.getString(sk(PrefKeys.PDF_TABS), null), urls.size)
        val titles = TabTitlesCodec.decode(prefs.getString(sk(PrefKeys.TITLES), null), urls.size)
        val keys = prefs.getString(sk(PrefKeys.SESSION_STATE), "").orEmpty().split("\n")
        urls.forEachIndexed { i, u ->
            if (ok(u)) open(u, pdfs[i], titles[i])?.let { t ->
                keys.getOrNull(i)?.let { states.adopt(t, it) }
                if (pdfs[i]) asleepPdf += t.id
                if (pins[i]) model.pin(t)
                if (mutes[i]) t.setMuted(true)
                gs.getOrNull(i)?.takeIf { it in Workspaces.NAMES }?.let { g -> model.workspaces[t.id] = g }
                tg.getOrNull(i)?.toIntOrNull()?.let { model.groups.assign(t.id, it) }
            }
        }
    }

    /** The group that was being shown, null for all tabs. */
    fun savedGroup(): Int? = prefs.getInt(sk(PrefKeys.TGROUP_SHOWN), 0).takeIf { it > 0 }

    /** Index of the tab that was in front, to select after [restore]. */
    fun savedIndex(count: Int) = prefs.getInt(sk(PrefKeys.INDEX), 0).coerceIn(0, (count - 1).coerceAtLeast(0))

    companion object {
        /**
         * Where the front tab sits among the tabs that are actually saved. [restorable] says, for every open tab in order, whether it is
         * written to the session (Start Page and private tabs are not); [current] is the front tab's position among all of them. The saved
         * list is shorter than the open list, so counting every tab pointed at the wrong one after a restart. When the front tab itself is
         * not saved, the saved tab just before it is chosen.
         */
        fun frontIndex(restorable: List<Boolean>, current: Int): Int {
            val saved = restorable.count { it }
            if (saved == 0 || current < 0) return 0
            val before = restorable.take(current).count { it }
            val i = if (restorable.getOrElse(current) { false }) before else before - 1
            return i.coerceIn(0, saved - 1)
        }
    }

    fun save() {
        alsoSave()
        if (profiles.isGuest) return
        val tabs = model.tabs
        val keys = tabs.filter { restorable(it) }.map { states.keyFor(it) }
        prefs.edit {
            putString(sk(PrefKeys.SESSION_STATE), keys.joinToString("\n"))
            putString(sk(PrefKeys.SESSION), tabs.filter { !it.isPrivate }.map { it.url }.filter { ok(it) }.joinToString("\n"))
            putString(sk(PrefKeys.TITLES), TabTitlesCodec.encode(tabs.filter { restorable(it) }.map { it.title }))
            putString(sk(PrefKeys.GROUPS), tabs.filter { restorable(it) }.joinToString("\n") { model.workspaces[it.id].orEmpty() })
            // Empty groups are kept. A group of private tabs alone is not: it would leave its name here in plain text.
            putString(sk(PrefKeys.TGROUPS), model.groups.toJson(only = model.groups.savedIds()))
            putInt(sk(PrefKeys.TGROUP_SHOWN), model.activeGroup?.takeIf { it in model.groups.savedIds() } ?: 0)
            putString(sk(PrefKeys.TGROUP_OF), tabs.filter { restorable(it) }.joinToString("\n") { model.groups.groupOf(it.id)?.toString().orEmpty() })
            putString(sk(PrefKeys.PINNED), TabFlagsCodec.encode(tabs.filter { restorable(it) }.map { model.isPinned(it) }))
            putString(sk(PrefKeys.MUTED), TabFlagsCodec.encode(tabs.filter { restorable(it) }.map { it.isMuted }))
            putString(sk(PrefKeys.PDF_TABS), TabFlagsCodec.encode(tabs.filter { restorable(it) }.map { showsPdf(it) }))
            putInt(sk(PrefKeys.INDEX), frontIndex(tabs.map { restorable(it) }, tabs.indexOf(front())))
        }
        states.retain(keys.toSet())
    }
}

/**
 * Coalesces bursts of "the tabs changed" into one save [delayMs] later, so a tab opened, closed or navigated is on disk within a fraction of a second
 * (the session used to be written only when the activity paused, so a process killed while in front lost the newest tab). [flush] saves immediately.
 */
class SaveCoalescer(private val delayMs: Long, private val post: (Runnable, Long) -> Unit, private val cancel: (Runnable) -> Unit, private val save: () -> Unit) {
    private val job = Runnable { save() }
    fun touch() { cancel(job); post(job, delayMs) }
    fun flush() { cancel(job); save() }
    fun drop() { cancel(job) }
}
