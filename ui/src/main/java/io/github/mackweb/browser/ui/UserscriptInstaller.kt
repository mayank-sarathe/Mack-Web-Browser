package io.github.mackweb.browser.ui

import android.content.Context
import android.widget.LinearLayout
import android.widget.ScrollView
import io.github.mackweb.browser.userscripts.ScriptInstall
import io.github.mackweb.browser.userscripts.ScriptRules
import io.github.mackweb.browser.userscripts.Userscript
import io.github.mackweb.browser.userscripts.UserscriptStore
import java.io.IOException

/**
 * Installing and updating userscripts. A script that asks for any power, or comes from a link, is saved only from the review screen,
 * which shows where it will run and what it will be able to do.
 */
class UserscriptInstaller(private val context: Context, private val theme: ChromeTheme, private val store: UserscriptStore, private val signals: UiSignals) {
    private val install = ScriptInstall()
    private var busy = false
    private val kit get() = theme.kit
    private fun toast(t: String) = signals.toast(t)

    private fun <T> background(work: () -> T, done: (T) -> Unit) {
        busy = true
        Thread { val result = runCatching(work); signals.ui.post { busy = false; result.onSuccess(done).onFailure { toast("The script could not be checked.") } } }.apply { isDaemon = true }.start()
    }

    fun fromLink(url: String, saved: () -> Unit = {}) {
        if (busy) return
        toast("Downloading the script…")
        background({ install.fromLink(url, System.currentTimeMillis()) }) { draft ->
            val script = draft.script
            if (script == null) toast(draft.error.orEmpty())
            else ScriptInstall.sameAs(store.all(), script).let { s -> review(s, if (s.id == script.id) "Install userscript?" else "Replace installed userscript?", "From $url", saved) }
        }
    }

    /** A script typed or pasted in. Returns an error to show on the form, or null when the form is done with. */
    fun fromText(name: String, patterns: String, source: String, saved: () -> Unit): String? {
        if (busy) return "Still working on the last script."
        val draft = UserscriptStore.draft(System.currentTimeMillis(), name, patterns, source)
        val script = draft.script ?: return draft.error
        // Nothing to approve: saved at once, as it always was.
        if (script.grants.isEmpty() && script.meta.requires.isEmpty()) return store.install(script).also { if (it == null) saved() }
        background({ install.withRequires(script) }) { d -> d.script?.let { review(it, "Install userscript?", "Pasted script", saved) } ?: toast(d.error.orEmpty()) }
        return null
    }

    /** "Check for updates": only on the user's tap. An update that adds sites or powers goes through the review screen again. */
    fun checkUpdates(changed: () -> Unit) {
        if (busy) return
        val installed = store.all().filter { it.sourceUrl.isNotEmpty() }
        toast("Checking for updates…")
        background({
            var failed = 0
            val found = installed.mapNotNull { old -> try { install.update(old) } catch (_: IOException) { failed++; null } }
            found to failed
        }) { (found, failed) ->
            if (failed > 0) toast("$failed script${if (failed == 1) "" else "s"} could not be checked.")
            else if (found.isEmpty()) toast("All scripts are up to date.")
            offer(found, changed)
        }
    }

    /** One dialog at a time: the next opens when this one is closed either way. */
    private fun offer(updates: List<ScriptInstall.Update>, changed: () -> Unit) {
        val u = updates.firstOrNull() ?: return
        val next = { offer(updates.drop(1), changed) }
        val version = u.script.meta.version.take(30).let { if (it.isEmpty()) "" else " to version $it" }
        if (u.added.isEmpty()) StyledDialog.show(context, kit, "Update ${u.script.name}?", "A newer copy$version is on the server. It adds no sites or powers.", positive = "Update", onDecline = next) {
            apply(u.script, changed); next()
        } else review(u.script, "Update adds sites or powers", "Update of ${u.script.name}$version", changed, listOf(ScriptRules.Section("New in this update", u.added)), next)
    }

    private fun apply(script: Userscript, saved: () -> Unit) {
        val error = store.install(script)
        if (error != null) toast(error) else { toast("Saved ${script.name}"); saved() }
    }

    private fun review(script: Userscript, title: String, from: String, saved: () -> Unit, first: List<ScriptRules.Section> = emptyList(), after: () -> Unit = {}) {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun line(text: String, size: Float, color: Int, bold: Boolean = false, top: Int = 2) =
            box.addView(kit.text(text, size, color, bold), LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(top) })
        line(script.name, 16f, kit.ink, true, 0)
        script.meta.description.take(200).takeIf { it.isNotBlank() }?.let { line(it, 13f, kit.mute) }
        line(from.take(200), 12f, kit.faint)
        for (section in first + ScriptRules.review(script)) {
            line(section.title, 13f, kit.ink, true, 12)
            // Every line: a site left off here would be one the user approved without seeing. The script rules bound the number.
            section.lines.forEach { line(it, 13f, kit.mute) }
        }
        val scroll = ScrollView(context).apply { addView(box) }
        StyledDialog.show(context, kit, title, content = scroll, positive = "Install", guardMs = 800, consent = true, onDecline = after) {
            apply(script, saved); after()
        }
    }
}
