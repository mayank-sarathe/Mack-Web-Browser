package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.TabStateFiles
import io.github.mackweb.browser.engine.TabStateKeeper
import io.github.mackweb.browser.engine.TabStates
import java.io.File
import java.util.concurrent.Executors

/**
 * Where the Back history of open tabs is kept: app-private and left out of every backup, one folder per profile. The folders' objects and
 * the writer thread live as long as the process, so an activity that was rebuilt reads behind the writes of the one before.
 */
object TabStateStore {
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "mdx-tab-state").apply { isDaemon = true } }
    private val folders = HashMap<String, TabStateFiles>()

    @Synchronized private fun files(context: Context, suffix: String) =
        folders.getOrPut(suffix) { TabStateFiles(File(context.noBackupFilesDir, "tabstate/profile$suffix")) }

    fun keeper(context: Context, profiles: ProfileRepository): TabStates {
        val app = context.applicationContext
        return TabStateKeeper({ files(app, it) }, { profiles.suffix() }, { profiles.isGuest }, writer)
    }
}
