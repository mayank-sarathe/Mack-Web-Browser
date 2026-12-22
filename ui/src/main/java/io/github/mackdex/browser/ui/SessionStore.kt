package io.github.mackdex.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.InternalPage
import io.github.mackdex.browser.engine.TabFlagsCodec
import io.github.mackdex.browser.engine.UrlPolicy

/** Saves the open tabs (and their groups) per profile, and brings them back. A guest session leaves nothing behind. */
class SessionStore(private val prefs: SharedPreferences, private val model: TabsModel, private val profiles: ProfileRepository) {
    private fun sk(base: String) = base + profiles.suffix()
    private fun ok(u: String) = InternalPage.isInternal(u) || (UrlPolicy.isNavigable(u) && u != UrlPolicy.BLANK)
    private fun restorable(t: EngineTab) = !t.isPrivate && ok(t.url)

    fun restore(open: (url: String) -> EngineTab?) {
        val urls = prefs.getString(sk(PrefKeys.SESSION), "").orEmpty().split("\n")
        val gs = prefs.getString(sk(PrefKeys.GROUPS), "").orEmpty().split("\n")
        model.groups.load(prefs.getString(sk(PrefKeys.TGROUPS), "[]"))
        val tg = prefs.getString(sk(PrefKeys.TGROUP_OF), "").orEmpty().split("\n")
        val pins = TabFlagsCodec.decode(prefs.getString(sk(PrefKeys.PINNED), null), urls.size)
        val mutes = TabFlagsCodec.decode(prefs.getString(sk(PrefKeys.MUTED), null), urls.size)
        urls.forEachIndexed { i, u ->
            if (ok(u)) open(u)?.let { t ->
                if (pins[i]) model.pin(t)
                if (mutes[i]) t.setMuted(true)
                gs.getOrNull(i)?.takeIf { it in Workspaces.NAMES }?.let { g -> model.workspaces[t.id] = g }
                tg.getOrNull(i)?.toIntOrNull()?.let { model.groups.assign(t.id, it) }
            }
        }
    }

    /** Index of the tab that was in front, to select after [restore]. */
    fun savedIndex(count: Int) = prefs.getInt(sk(PrefKeys.INDEX), 0).coerceIn(0, (count - 1).coerceAtLeast(0))

    fun save() {
        if (profiles.isGuest) return
        val tabs = model.tabs
        prefs.edit {
            putString(sk(PrefKeys.SESSION), tabs.filter { !it.isPrivate }.map { it.url }.filter { ok(it) }.joinToString("\n"))
            putString(sk(PrefKeys.GROUPS), tabs.filter { restorable(it) }.joinToString("\n") { model.workspaces[it.id].orEmpty() })
            putString(sk(PrefKeys.TGROUPS), model.groups.toJson())
            putString(sk(PrefKeys.TGROUP_OF), tabs.filter { restorable(it) }.joinToString("\n") { model.groups.groupOf(it.id)?.toString().orEmpty() })
            putString(sk(PrefKeys.PINNED), TabFlagsCodec.encode(tabs.filter { restorable(it) }.map { model.isPinned(it) }))
            putString(sk(PrefKeys.MUTED), TabFlagsCodec.encode(tabs.filter { restorable(it) }.map { it.isMuted }))
            putInt(sk(PrefKeys.INDEX), tabs.filter { !it.isPrivate }.indexOf(model.current).coerceAtLeast(0))
        }
    }
}
