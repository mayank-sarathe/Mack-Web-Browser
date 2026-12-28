package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class ProjectsCatalogTest {
    /** Throwaway keys, made for this run only. */
    private fun keys(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val owner = keys()
    private fun sign(text: String, with: KeyPair = owner) = Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run { initSign(with.private); update(text.toByteArray()); sign() })
    private fun updater(dir: File, http: FilterHttp, clock: () -> Long = System::currentTimeMillis) = ProjectsUpdater(dir, http, owner.public, clock)
    /** A server that publishes [body] with a signature by [signer]; [answer] may replace the reply for the list itself. */
    private fun server(body: () -> String, signer: KeyPair = owner, answer: ((String?) -> HttpReply)? = null) = FilterHttp { url, etag, _ ->
        if (url == ProjectsSignature.URL) reply(200, sign(body(), signer) + "\n", finalUrl = url)
        else { assertEquals(ProjectsCatalog.URL, url); answer?.invoke(etag) ?: reply(200, body()) }
    }
    /** What an earlier good download left behind. */
    private fun keep(dir: File, text: String) = File(dir, "projects.signed").writeText(sign(text) + "\n" + text)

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
        val u = updater(dir, { _, _, _ -> throw IOException() })
        val shipped = list("shipped", "\"revision\":2,")
        keep(dir, list("old", ""))
        assertEquals("shipped", u.current(shipped).single().id)
        keep(dir, list("newer", "\"revision\":3,"))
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
        val u = updater(tmpDir(), server({ fresh }) { etag -> asked++; sentEtag = etag; if (etag == null) reply(200, fresh) else reply(304, null) }, { now })
        assertEquals("mackdex", u.current(bundled)[0].id)
        assertEquals(UpdateOutcome.UPDATED, u.update()); assertEquals("newone", u.current(bundled)[0].id)
        assertEquals(UpdateOutcome.SKIPPED, u.update()); assertEquals(1, asked)
        now += ProjectsCatalog.REFRESH_MS
        assertEquals(UpdateOutcome.NOT_MODIFIED, u.update()); assertEquals("\"e1\"", sentEtag); assertEquals("newone", u.current(bundled)[0].id)
    }
    @Test fun aBadDownloadKeepsWhatWasThere() {
        val dir = tmpDir()
        val foreign = """{"version":1,"projects":[{"id":"x","name":"X","headline":"h","links":[{"label":"l","url":"https://evil.example/"}]}]}"""
        assertEquals("signed, and still not a usable list", UpdateOutcome.REJECTED, updater(dir, server({ foreign })).update(true))
        assertEquals(UpdateOutcome.REJECTED, updater(dir, { _, _, _ -> reply(200, one(), finalUrl = "https://evil.example/projects.json") }).update(true))
        assertEquals(UpdateOutcome.REJECTED, updater(dir, { _, _, _ -> reply(200, "x".repeat(70_000)) }).update(true))
        assertEquals(UpdateOutcome.FAILED, updater(dir, { _, _, _ -> reply(500, null) }).update(true))
        assertEquals(UpdateOutcome.FAILED, updater(dir, { _, _, _ -> throw IOException("offline") }).update(true))
        assertEquals("mackdex", updater(dir, { _, _, _ -> throw IOException("offline") }).current(bundled)[0].id)
    }
    @Test fun onlyTheOwnersSignatureCounts() {
        val dir = tmpDir(); val good = one(id = "good"); val bad = one(id = "bad")
        assertEquals(UpdateOutcome.UPDATED, updater(dir, server({ good })).update(true))
        fun refused(outcome: UpdateOutcome, http: FilterHttp) {
            assertEquals(outcome, updater(dir, http).update(true))
            assertEquals("good", updater(dir, http).current(bundled)[0].id)
        }
        refused(UpdateOutcome.REJECTED, server({ bad }, signer = keys()))                    // somebody else's key
        fun withSignature(signature: () -> HttpReply) = FilterHttp { url, _, _ -> if (url == ProjectsSignature.URL) signature() else reply(200, bad) }
        refused(UpdateOutcome.REJECTED, withSignature { reply(200, sign(good), finalUrl = ProjectsSignature.URL) })   // the signature of another text
        refused(UpdateOutcome.REJECTED, withSignature { reply(200, "not a signature", finalUrl = ProjectsSignature.URL) })
        refused(UpdateOutcome.REJECTED, withSignature { reply(200, "A".repeat(600), finalUrl = ProjectsSignature.URL) })
        refused(UpdateOutcome.REJECTED, withSignature { reply(200, sign(bad), finalUrl = "https://evil.example/projects.json.sig") })
        refused(UpdateOutcome.REJECTED, withSignature { reply(404, null, finalUrl = ProjectsSignature.URL) })         // published without one
        refused(UpdateOutcome.FAILED, withSignature { throw IOException("cut off") })
    }
    @Test fun theStoredListIsCheckedEveryTimeItIsRead() {
        val dir = tmpDir(); val offline = FilterHttp { _, _, _ -> throw IOException() }
        keep(dir, one(id = "kept"))
        assertEquals("kept", updater(dir, offline).current(bundled)[0].id)
        val file = File(dir, "projects.signed")
        file.writeText(file.readText().replace("\"id\":\"kept\"", "\"id\":\"edit\""))
        assertEquals("changed on disk", "mackdex", updater(dir, offline).current(bundled)[0].id)
        file.writeText(one(id = "plain"))
        assertEquals("no signature line", "mackdex", updater(dir, offline).current(bundled)[0].id)
        keep(dir, one(id = "kept"))
        assertEquals("another key in a newer app", "mackdex", ProjectsUpdater(dir, offline, keys().public).current(bundled)[0].id)
    }
    @Test fun withoutAKeyNothingIsFetchedAndOnlyTheShippedListShows() {
        val dir = tmpDir(); var asked = 0
        keep(dir, one(id = "kept"))
        File(dir, "projects.json").writeText(one(id = "unsigned"))   // what an earlier version kept
        val u = ProjectsUpdater(dir, { _, _, _ -> asked++; reply(200, one(id = "net")) }, null)
        assertEquals(UpdateOutcome.SKIPPED, u.update(true)); assertEquals(0, asked)
        assertEquals("mackdex", u.current(bundled)[0].id)
        assertFalse(File(dir, "projects.json").exists())
    }
    @Test fun anOlderDownloadNeverReplacesANewerOne() {
        fun list(id: String, rev: Int) = one(id = id).replace("\"version\":1,", "\"version\":1,\"revision\":$rev,")
        val dir = tmpDir(); var body = list("five", 5)
        val u = updater(dir, server({ body }))
        assertEquals(UpdateOutcome.UPDATED, u.update(true))
        body = list("four", 4); assertEquals(UpdateOutcome.REJECTED, u.update(true)); assertEquals("five", u.current(bundled)[0].id)
        body = one(id = "none"); assertEquals(UpdateOutcome.REJECTED, u.update(true)); assertEquals("five", u.current(bundled)[0].id)   // no revision counts as 0
        body = list("same", 5); assertEquals(UpdateOutcome.UPDATED, u.update(true)); assertEquals("same", u.current(bundled)[0].id)
        body = list("six", 6); assertEquals(UpdateOutcome.UPDATED, u.update(true)); assertEquals("six", u.current(bundled)[0].id)
        File(dir, "projects.signed").writeText("damaged")   // a damaged stored file does not block the next good download
        body = list("four", 4); assertEquals(UpdateOutcome.UPDATED, u.update(true))
    }
    @Test fun theKeyFileIsReadOrIsNoKeyAtAll() {
        val base64 = Base64.getEncoder().encodeToString(owner.public.encoded)
        assertEquals(owner.public, ProjectsSignature.publicKey("# a comment\n$base64\n"))
        val rsa = Base64.getEncoder().encodeToString(KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair().public.encoded)
        val p384 = Base64.getEncoder().encodeToString(KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp384r1")) }.generateKeyPair().public.encoded)
        for (none in listOf("", "# only a comment\n", "not base64 !", "AAAA", rsa, p384)) assertNull(none, ProjectsSignature.publicKey(none))
    }
    /** A signature made with `openssl`, as `tools/sign-projects.py` makes it. The key was thrown away. */
    @Test fun aSignatureMadeWithOpensslIsAccepted() {
        val key = ProjectsSignature.publicKey("MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAENJBnyZCLjblfQ1HSN+0JvdMeo2EYgOm/tQZv72iPGt+aM2SkDyQ+GhEsxH3EbpkPmQe3ppR9KLmdVs686S/l4g==")!!
        val list = "{\"version\":1,\"revision\":7,\"projects\":[]}\n".toByteArray()
        val sig = "MEUCIQDg2JAJfJ3qSL+ustFdSAsjpfkwvFiHfzYUCdbPL2VutwIgBgcGY32h7Kch9Ii3x7zGkUxlkYWgRA49cq3vdJxC3Dc=\n"
        assertTrue(ProjectsSignature.verify(key, list, sig))
        assertFalse(ProjectsSignature.verify(key, list + 10.toByte(), sig))
    }
    /** Once a key is in the app, a changed list must be signed again before it is committed. */
    @Test fun theCommittedListIsSignedWhenTheAppHasAKey() {
        val text = File("../ui/src/main/assets/projects.pub").readText()
        if (text.lineSequence().all { it.isBlank() || it.startsWith("#") }) return   // no key yet
        val key = ProjectsSignature.publicKey(text)
        assertNotNull("assets/projects.pub cannot be read", key)
        assertTrue("run tools/sign-projects.py sign", ProjectsSignature.verify(key!!, File("../docs/projects.json").readBytes(), File("../docs/projects.json.sig").readText()))
    }
    @Test fun bidirectionalAndZeroWidthCharactersAreRemovedFromText() {
        val p = ProjectsCatalog.parse(one(""","body":"a\u202Eb\u2066c\u200Bd\u200Fe\uFEFFf\u0085g\u2028h","points":["\u200B\u202D"]"""))!![0]
        assertEquals("abcdefg h", p.body)
        assertTrue("a point made only of invisible characters is dropped", p.points.isEmpty())
    }
}
