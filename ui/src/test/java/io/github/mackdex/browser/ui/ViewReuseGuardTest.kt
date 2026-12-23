package io.github.mackdex.browser.ui

import java.io.File
import org.junit.Test
import org.junit.Assert.assertTrue

/**
 * Regression guard for "The specified child already has a parent" crashes (TaskManager.open() re-added its cached list and summary
 * to a new card and killed the browser on the second open). A class-level View field may only be passed to addView(...) inside a
 * function if that function also detaches it (`removeView(field)` or `field.parent`), unless the call site is on the reviewed list
 * below (each entry was read: the field is rebuilt from scratch, added once at construction, or its old parent is cleared first).
 */
class ViewReuseGuardTest {
    private val reviewed = setOf(
        "BrowserView.kt:wire", "BrowserView.kt:arrangeChromeNow",      // one-time wiring; arrangeChromeNow starts with removeAllViews() on the same parent
        "Sidebar.kt:restyle", "Sidebar.kt:restylePage",                // both start with root.removeAllViews() / column.removeAllViews() and detach body and scroll
        "Toolbar.kt:dock", "Toolbar.kt:setSplit",                      // dock() detaches every moved view in a forEach first; setSplit removes profileSlot
        "Popovers.kt:show",                                            // MenuPopover is created fresh for every open (MainMenu.kt)
        "Kit.kt:row",                                                  // `col` there is a local built inside the function
    )

    private val field = Regex("""^    (?:private |internal |lateinit )*(?:val|var) (\w+)(?:: [\w.]+)? *(?:=|$)""")
    private val fn = Regex("""^    (?:private |internal )?fun (\w+)""")

    @Test fun cachedViewFieldsAreDetachedBeforeTheyAreAddedAgain() {
        val dir = listOf("src/main/java/io/github/mackdex/browser/ui", "ui/src/main/java/io/github/mackdex/browser/ui").map(::File).first { it.isDirectory }
        val problems = mutableListOf<String>()
        for (f in dir.listFiles { x -> x.name.endsWith(".kt") }!!.sortedBy { it.name }) {
            val lines = f.readLines()
            val fields = lines.mapNotNull { field.find(it)?.groupValues?.get(1) }.toSet()
            var current: String? = null
            val body = mutableMapOf<String, MutableList<String>>()
            for (l in lines) {
                fn.find(l)?.let { current = it.groupValues[1] }
                if (field.containsMatchIn(l)) current = null
                current?.let { body.getOrPut(it) { mutableListOf() }.add(l) }
            }
            for ((name, text) in body) {
                val joined = text.joinToString("\n")
                for (v in fields) {
                    val adds = Regex("""(?<![\w])addView\(\s*$v\b(?![\w(.])""").containsMatchIn(joined)
                    if (!adds) continue
                    val detaches = Regex("""removeView\(\s*$v\b""").containsMatchIn(joined) || Regex("""\b$v\.parent\b""").containsMatchIn(joined)
                    if (!detaches && "${f.name}:$name" !in reviewed) problems += "${f.name}: fun $name adds cached field '$v' without detaching it first"
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
