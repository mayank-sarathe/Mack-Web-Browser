package io.github.mackweb.browser.engine

import java.io.File
import java.io.IOException

/**
 * What a profile deleted by an earlier version of Mack left behind, and whether it may be removed now.
 *
 * Removing somebody's data by mistake is the worst this could do, and a profile missing from the list proves little: a damaged list is
 * replaced by one that has only Personal, with every other profile's data still on the device. So an id is picked only when all of
 * this holds, and any doubt keeps the data:
 *  - the saved list, and its backup where there is one, can be read, and neither names the id;
 *  - its store of bookmarks is there and empty, which is what deleting a profile leaves (it empties that store and keeps the file);
 *  - nothing that deleting a profile removes is still there: history, open tabs, site settings, saved pages, sign-ins and so on.
 */
object OrphanProfiles {
    private val ID = Regex("[0-9a-f]{8}")
    private val EMPTY_PREFERENCES = Regex("\\s*(<\\?xml[^>]*\\?>)?\\s*(<map\\s*/>|<map>\\s*</map>)\\s*")
    private val BOOKMARK_STORE = Regex("browser_data_(.+)\\.xml")

    /** The keys of the preference files that deleting a profile clears. */
    class Keys(val browser: Set<String>, val webAccounts: Set<String>, val newTab: Set<String>, val deviceSync: Set<String>)

    /**
     * The ids the profile list [list] and its [backup] name, or null when they cannot be relied on: no list, one that does not parse
     * or has no Personal profile, or a backup that is damaged (the trace a lost list leaves).
     */
    fun knownIds(list: String?, backup: String?): Set<String>? {
        fun read(text: String): Set<String>? {
            val root = try { MiniJson.parse(text) } catch (_: Throwable) { return null } as? Map<*, *> ?: return null
            val profiles = root["profiles"] as? List<*> ?: return null
            val ids = profiles.map { (it as? Map<*, *>)?.get("id") as? String ?: return null }
            return ids.toSet().takeIf { "default" in it }
        }
        val now = read(list ?: return null) ?: return null
        if (backup == null) return now
        return now + (read(backup) ?: return null)
    }

    /**
     * The ids whose leftovers may be removed. [dataDir] holds `shared_prefs` and `databases`; [filesDir] and [noBackupDir] are the
     * app's own folders. [known] is [knownIds]; null gives nothing.
     */
    fun find(dataDir: File, filesDir: File, noBackupDir: File, known: Set<String>?, keys: Keys): List<String> {
        if (known == null) return emptyList()
        val prefs = File(dataDir, "shared_prefs")
        return prefs.list().orEmpty().mapNotNull { BOOKMARK_STORE.matchEntire(it)?.groupValues?.get(1) }
            .filter { ID.matches(it) && it !in known }
            .filter { isEmptyPreferences(File(prefs, "browser_data_$it.xml")) && !hasSignsOfLife(it, dataDir, filesDir, noBackupDir, keys) }
            .sorted()
    }

    /** True only for a preference file that was read and holds nothing. */
    private fun isEmptyPreferences(file: File): Boolean = try {
        file.isFile && file.length() in 1..512 && EMPTY_PREFERENCES.matches(file.readText()) && !File(file.path + ".bak").exists()
    } catch (_: IOException) { false }

    private fun hasSignsOfLife(id: String, dataDir: File, filesDir: File, noBackupDir: File, keys: Keys): Boolean {
        val suffix = "_$id"
        // A folder that cannot be listed counts as one with something in it.
        fun holdsSomething(dir: File) = dir.exists() && dir.list()?.isEmpty() != true
        val databases = File(dataDir, "databases")
        if (databases.exists() && (databases.list() ?: return true).any { it.startsWith("history$suffix.") }) return true
        val prefs = File(dataDir, "shared_prefs")
        for (name in listOf("site_settings$suffix", "shields$suffix", "saved_pages$suffix")) {
            val file = File(prefs, "$name.xml")
            if ((file.exists() && !isEmptyPreferences(file)) || File(prefs, "$name.xml.bak").exists()) return true
        }
        if (holdsSomething(File(filesDir, "saved_pages$suffix")) || holdsSomething(File(noBackupDir, "tabstate/profile$suffix"))) return true
        if (noBackupDir.exists() && (noBackupDir.list() ?: return true).any { it.startsWith("private_tabs$suffix.bin") }) return true
        val browser = listOf("session_urls", "session_index", "session_groups", "close_clears_history", "close_clears_tabs", "close_clears_cookies")
        return browser.any { it + suffix in keys.browser } || "drive_sync_$id" in keys.browser || "link_offer_declined_$id" in keys.browser ||
            "web_accounts_$id" in keys.webAccounts ||
            listOf("palette", "bg", "shortcuts", "todo").any { "nt_${it}_$id" in keys.newTab } ||
            keys.deviceSync.any { it.startsWith("$id.") }
    }
}
