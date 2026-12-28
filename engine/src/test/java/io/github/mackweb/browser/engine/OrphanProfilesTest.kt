package io.github.mackweb.browser.engine

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File

class OrphanProfilesTest {
    private lateinit var root: File
    private val data get() = File(root, "data")
    private val files get() = File(root, "data/files")
    private val noBackup get() = File(root, "data/no_backup")
    private val none = OrphanProfiles.Keys(emptySet(), emptySet(), emptySet(), emptySet())
    private val empty = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map />\n"
    private val gone = "0a1b2c3d"
    private val list = """{"v":2,"active":"default","profiles":[{"id":"default","n":"Personal","c":1},{"id":"11111111","n":"Work","c":2}]}"""

    @Before fun make() {
        root = File.createTempFile("orphan", "").let { it.delete(); it.mkdirs(); it }
        for (d in listOf(files, noBackup, File(data, "databases"), File(data, "shared_prefs"))) d.mkdirs()
        write("shared_prefs/browser_data_$gone.xml", empty)
    }
    @After fun remove() { root.deleteRecursively() }

    private fun write(path: String, text: String = "x") = File(data, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun find(known: Set<String>? = OrphanProfiles.knownIds(list, null), keys: OrphanProfiles.Keys = none) = OrphanProfiles.find(data, files, noBackup, known, keys)

    @Test fun whatADeletedProfileLeftIsFound() {
        assertEquals(listOf(gone), find())
        // Left behind by the old delete, and no reason to keep anything: tab titles, a picture, an empty folder.
        write("files/newtab/bg_$gone.jpg"); File(files, "saved_pages_$gone").mkdirs()
        assertEquals(listOf(gone), find(keys = OrphanProfiles.Keys(setOf("session_titles_$gone", "session_pinned_$gone"), emptySet(), setOf("nt_clock_$gone"), emptySet())))
    }

    @Test fun aProfileThatExistsIsNeverTouched() {
        for (id in listOf("11111111", "default")) write("shared_prefs/browser_data_$id.xml", empty)
        write("shared_prefs/browser_data.xml", empty)
        write("shared_prefs/browser_data__guest.xml", empty)
        assertEquals(listOf(gone), find())
        assertEquals("named by the list", emptyList<String>(), find(known = setOf("default", "11111111", gone)))
        val backup = list.replace("11111111", gone)
        assertEquals("named by the backup only", emptyList<String>(), find(known = OrphanProfiles.knownIds(list, backup)))
    }

    @Test fun aListThatCannotBeReliedOnRemovesNothing() {
        for (bad in listOf(null, "", "{", "[]", "{}", """{"profiles":[]}""", """{"profiles":[{"n":"x"}]}""", """{"profiles":[{"id":"11111111"}]}"""))
            assertNull(bad.toString(), OrphanProfiles.knownIds(bad, list))
        assertNull("a damaged backup is what a lost list leaves", OrphanProfiles.knownIds(list, "{half"))
        assertEquals(emptyList<String>(), find(known = null))
    }

    @Test fun aLostListKeepsEveryProfileThatHoldsData() {
        val only = OrphanProfiles.knownIds("""{"v":2,"profiles":[{"id":"default"}]}""", null)
        write("shared_prefs/browser_data_22222222.xml", "<?xml version='1.0' ?>\n<map>\n    <string name=\"bookmarks\">[]</string>\n</map>\n")
        write("shared_prefs/browser_data_33333333.xml", "not readable")
        write("shared_prefs/browser_data_44444444.xml", "")
        write("shared_prefs/browser_data_55555555.xml", empty); write("shared_prefs/browser_data_55555555.xml.bak")
        write("shared_prefs/history_66666666.xml", empty)   // no bookmark store at all
        assertEquals(listOf(gone), find(known = only))
    }

    @Test fun anySignOfLifeInFilesKeepsTheData() {
        val signs = listOf("databases/history_$gone.db", "databases/history_$gone.db-wal", "shared_prefs/site_settings_$gone.xml",
            "shared_prefs/shields_$gone.xml", "shared_prefs/shields_$gone.xml.bak", "shared_prefs/saved_pages_$gone.xml",
            "files/saved_pages_$gone/page.mht", "no_backup/tabstate/profile_$gone/1.state", "no_backup/private_tabs_$gone.bin", "no_backup/private_tabs_$gone.bin.new")
        for (sign in signs) {
            val file = write(sign)
            assertEquals(sign, emptyList<String>(), find())
            file.delete()
            assertEquals("after $sign", listOf(gone), find())
        }
        write("databases/history.db"); write("databases/history_11111111.db"); write("no_backup/private_tabs.bin")
        assertEquals("another profile's files say nothing", listOf(gone), find())
    }

    @Test fun anySignOfLifeInPreferencesKeepsTheData() {
        fun keys(browser: String? = null, account: String? = null, newTab: String? = null, sync: String? = null) =
            OrphanProfiles.Keys(setOfNotNull(browser), setOfNotNull(account), setOfNotNull(newTab), setOfNotNull(sync))
        val signs = listOf("session_urls_", "session_index_", "session_groups_", "close_clears_history_", "close_clears_tabs_", "close_clears_cookies_", "drive_sync_", "link_offer_declined_")
            .map { keys(browser = it + gone) } +
            keys(account = "web_accounts_$gone") + listOf("palette", "bg", "shortcuts", "todo").map { keys(newTab = "nt_${it}_$gone") } + keys(sync = "$gone.key")
        for (k in signs) assertEquals((k.browser + k.webAccounts + k.newTab + k.deviceSync).toString(), emptyList<String>(), find(keys = k))
        assertEquals(listOf(gone), find(keys = keys("session_urls", "web_accounts_11111111", "nt_todo_11111111", "11111111.key")))
    }
}
