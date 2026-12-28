package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class ProjectsCatalogTest {
    private fun one(extra: String = "", url: String = "https://github.com/mayank-sarathe/MackDex", id: String = "mackdex") =
        """{"version":1,"projects":[{"id":"$id","name":"MackDex","headline":"A desktop.","links":[{"label":"Open","url":"$url"}]$extra}]}"""

    @Test fun theListThatShipsWithTheAppIsValid() {
        val shipped = File("../docs/projects.json").readText()
        val list = ProjectsCatalog.parse(shipped)!!
        assertEquals(listOf("mackdex", "mack-web-browser", "vantage-monitor", "visionpath"), list.map { it.id })
        assertEquals(listOf("mackdex", "mack", "vantage", "visionpath"), list.map { it.art })
        assertEquals("only this browser is marked installed", listOf("mack-web-browser"), list.filter { it.installed }.map { it.id })
        assertEquals("On this device", list[1].tag)
        assertTrue(list[3].note!!.contains("not been tested with blind or low-vision people"))
        assertEquals("https://github.com/mayank-sarathe/VisionPath-Showcase", list[3].links[0].url)   // the public showcase, never the private repository
        assertEquals("the copy inside the app must be the same file", shipped, File("../ui/src/main/assets/projects.json").readText())
    }
    @Test fun aDownloadedListOlderThanTheShippedOneDoesNotHideIt() {
        val dir = createTempDir()
        fun list(id: String, rev: String) = one(id = id).replace("\"version\":1,", "\"version\":1,$rev")
        val u = ProjectsUpdater(dir, { _, _, _ -> throw IOException() })
        val shipped = list("shipped", "\"revision\":2,")
        File(dir, "projects.json").writeText(list("old", ""))
        assertEquals("shipped", u.current(shipped).single().id)
        File(dir, "projects.json").writeText(list("newer", "\"revision\":3,"))
        assertEquals("newer", u.current(shipped).single().id)
        dir.deleteRecursively()
    }
    @Test fun linksMayOnlyGoToTheDevelopersOwnGitHub() {
        assertNotNull(ProjectsCatalog.parse(one()))
        assertNotNull(ProjectsCatalog.parse(one(url = "https://github.com/mayank-sarathe/MackDex/releases")))
        for (bad in listOf("https://github.com/someone-else/x", "http://github.com/mayank-sarathe/x", "https://github.com.evil.example/mayank-sarathe/x",
            "https://evil.example/?https://github.com/mayank-sarathe/x", "javascript:alert(1)", "https://github.com/mayank-sarathe/x?next=https://evil.example",
            "https://github.com/mayank-sarathe-evil/x", "intent://x#Intent;end", "https://github.com/mayank-sarathe/x\" onclick=\"y"))
            assertNull(bad, ProjectsCatalog.parse(one(url = bad.replace("\"", "\\\""))))   // a project with no valid link is dropped, and an empty list is no list
    }
    @Test fun aBadOrForeignListIsNoListAtAll() {
        for (bad in listOf("", "not json", "[]", """{"version":2,"projects":[]}""", """{"version":1,"projects":[]}""", """{"version":1}""", "x".repeat(70_000)))
            assertNull(ProjectsCatalog.parse(bad))
        assertNull(ProjectsCatalog.parse(one(id = "Bad Id")))
    }
    @Test fun textIsCappedCleanedAndKeptAsPlainText() {
        val p = ProjectsCatalog.parse(one(""","body":"line one\nline\ttwo   <script>alert(1)</script>","tag":"${"T".repeat(100)}","points":["a","","b"],"note":"","art":"../../etc","accent":"red""""))!![0]
        assertEquals("line one line two <script>alert(1)</script>", p.body)   // unchanged text: the pages show it with textContent / TextView, never as HTML
        assertEquals(32, p.tag.length); assertEquals(listOf("a", "b"), p.points); assertNull(p.note)
        assertNull("only drawings bundled in the app can be named", p.art); assertEquals("blue", p.accent)
    }
    @Test fun atMostEightProjectsAndNoDuplicateIds() {
        val many = (1..12).joinToString(",") { """{"id":"p$it","name":"P$it","headline":"h","links":[{"label":"l","url":"https://github.com/mayank-sarathe/p$it"}]}""" }
        assertEquals(8, ProjectsCatalog.parse("""{"version":1,"projects":[$many]}""")!!.size)
        val dup = """{"id":"a","name":"A","headline":"h","links":[{"label":"l","url":"https://github.com/mayank-sarathe/a"}]}"""
        assertEquals(1, ProjectsCatalog.parse("""{"version":1,"projects":[$dup,$dup]}""")!!.size)
    }

    private fun tmpDir() = File.createTempFile("proj", "").let { it.delete(); it.mkdirs(); it.deleteOnExit(); it }
    private fun reply(status: Int, body: String?, finalUrl: String = ProjectsCatalog.URL, etag: String? = "\"e1\"") =
        HttpReply(status, finalUrl, etag, null, body?.toByteArray()?.size?.toLong() ?: -1, body?.let { ByteArrayInputStream(it.toByteArray()) })
    private val bundled = one()

    @Test fun aValidDownloadReplacesTheBundledListAndIsNotFetchedAgainForADay() {
        var now = 1_000_000L; var asked = 0; var sentEtag: String? = null
        val fresh = one(id = "newone").replace("MackDex\",\"headline", "Fresh\",\"headline")
        val u = ProjectsUpdater(tmpDir(), { url, etag, _ -> asked++; sentEtag = etag; assertEquals(ProjectsCatalog.URL, url); if (etag == null) reply(200, fresh) else reply(304, null) }, { now })
        assertEquals("mackdex", u.current(bundled)[0].id)
        assertEquals(UpdateOutcome.UPDATED, u.update()); assertEquals("newone", u.current(bundled)[0].id)
        assertEquals(UpdateOutcome.SKIPPED, u.update()); assertEquals(1, asked)
        now += ProjectsCatalog.REFRESH_MS
        assertEquals(UpdateOutcome.NOT_MODIFIED, u.update()); assertEquals("\"e1\"", sentEtag); assertEquals("newone", u.current(bundled)[0].id)
    }
    @Test fun aBadDownloadKeepsWhatWasThere() {
        val dir = tmpDir()
        assertEquals(UpdateOutcome.REJECTED, ProjectsUpdater(dir, { _, _, _ -> reply(200, """{"version":1,"projects":[{"id":"x","name":"X","headline":"h","links":[{"label":"l","url":"https://evil.example/"}]}]}""") }).update(true))
        assertEquals(UpdateOutcome.REJECTED, ProjectsUpdater(dir, { _, _, _ -> reply(200, one(), finalUrl = "https://evil.example/projects.json") }).update(true))
        assertEquals(UpdateOutcome.REJECTED, ProjectsUpdater(dir, { _, _, _ -> reply(200, "x".repeat(70_000)) }).update(true))
        assertEquals(UpdateOutcome.FAILED, ProjectsUpdater(dir, { _, _, _ -> reply(500, null) }).update(true))
        assertEquals(UpdateOutcome.FAILED, ProjectsUpdater(dir, { _, _, _ -> throw IOException("offline") }).update(true))
        assertEquals("mackdex", ProjectsUpdater(dir, { _, _, _ -> throw IOException("offline") }).current(bundled)[0].id)
    }
    @Test fun anOlderDownloadNeverReplacesANewerOne() {
        fun list(id: String, rev: Int) = one(id = id).replace("\"version\":1,", "\"version\":1,\"revision\":$rev,")
        val dir = tmpDir(); var body = list("five", 5)
        val u = ProjectsUpdater(dir, { _, _, _ -> reply(200, body) })
        assertEquals(UpdateOutcome.UPDATED, u.update(true))
        body = list("four", 4); assertEquals(UpdateOutcome.REJECTED, u.update(true)); assertEquals("five", u.current(bundled)[0].id)
        body = one(id = "none"); assertEquals(UpdateOutcome.REJECTED, u.update(true)); assertEquals("five", u.current(bundled)[0].id)   // no revision counts as 0
        body = list("same", 5); assertEquals(UpdateOutcome.UPDATED, u.update(true)); assertEquals("same", u.current(bundled)[0].id)
        body = list("six", 6); assertEquals(UpdateOutcome.UPDATED, u.update(true)); assertEquals("six", u.current(bundled)[0].id)
        File(dir, "projects.json").writeText("damaged")   // a damaged stored file does not block the next good download
        body = list("four", 4); assertEquals(UpdateOutcome.UPDATED, u.update(true))
    }
    @Test fun bidirectionalAndZeroWidthCharactersAreRemovedFromText() {
        val p = ProjectsCatalog.parse(one(""","body":"a\u202Eb\u2066c\u200Bd\u200Fe\uFEFFf\u0085g\u2028h","points":["\u200B\u202D"]"""))!![0]
        assertEquals("abcdefg h", p.body)
        assertTrue("a point made only of invisible characters is dropped", p.points.isEmpty())
    }
}
