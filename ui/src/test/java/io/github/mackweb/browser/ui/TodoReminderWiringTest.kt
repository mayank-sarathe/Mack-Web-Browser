package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.KeyValue
import io.github.mackweb.browser.engine.NewTabPrefs
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoReminderWiringTest {
    private fun read(path: String) = listOf(path, "../$path").map(::File).first { it.exists() }.readText()
    private val manifest = read("app/src/main/AndroidManifest.xml")
    private val center = read("ui/src/main/java/io/github/mackweb/browser/ui/TodoReminderCenter.kt")
    private val controller = read("ui/src/main/java/io/github/mackweb/browser/ui/NewTabController.kt")

    @Test fun theManifestKeepsTheReceiverAndTheEntryPrivate() {
        for (name in listOf(".TodoEntry", "io.github.mackweb.browser.ui.TodoReminderReceiver"))
            assertTrue(name, Regex("android:name=\"${Regex.escape(name)}\"[^>]*android:exported=\"false\"").containsMatchIn(manifest))
        for (a in listOf("BOOT_COMPLETED", "MY_PACKAGE_REPLACED", "TIME_SET", "TIMEZONE_CHANGED")) assertTrue(a, manifest.contains("android.intent.action.$a"))
        assertTrue(manifest.contains("android.permission.RECEIVE_BOOT_COMPLETED"))
        assertFalse(manifest.contains("EXACT_ALARM"))
        assertEquals("io.github.mackweb.browser.TodoEntry", TodoReminderCenter.ENTRY)
    }

    @Test fun notificationsAreImmutableRedactedAndTheReceiverStartsNoPage() {
        assertEquals(Regex("PendingIntent\\.get(Activity|Broadcast)\\(").findAll(center).count(), Regex("PendingIntent\\.FLAG_IMMUTABLE").findAll(center).count())
        assertTrue(center.contains("VISIBILITY_PRIVATE") && center.contains("setPublicVersion"))
        assertTrue(center.contains("setAndAllowWhileIdle") && !center.contains("setExact"))
        assertFalse(center.contains("WebView"))
    }

    @Test fun thePermissionIsAskedOnlyWhereADeadlineIsSetOrTheUserTapsAllow() {
        assertEquals(1, Regex("requestPermissions\\(").findAll(controller).count())
        assertEquals(2, Regex("askForReminders\\(tab\\)").findAll(controller).count()) // the Allow button, and a deadline being set
    }

    private class Mem : KeyValue { val m = HashMap<String, String>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value } }

    @Test fun thePagesAreToldAboutRemindersOnlyWhereThereIsAList() {
        val b = TodoBridge(NewTabPrefs(Mem())) { JSONObject().put("on", true).put("blocked", false) }
        assertTrue(b.json("a", true).has("rem"))
        assertFalse(b.json("a", false).has("rem"))
    }

    @Test fun bothPagesDrawTheLineAndOpenTheirPanel() {
        for (f in listOf("ui/src/main/res/raw/home.html", "ui/src/main/assets/material-you/scripts/todo-list.js")) {
            val s = read(f); assertTrue(f, s.contains("todo:remindfix") && s.contains("todo:remind:"))
        }
        for (f in listOf("ui/src/main/res/raw/home.html", "ui/src/main/assets/material-you/scripts/my-mackdex.js")) assertTrue(f, read(f).contains("todo:opened"))
        assertTrue(read("ui/src/main/assets/material-you/scripts/my-shim.js").contains("\"openTodo\""))
    }
}
