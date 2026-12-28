package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class TranslateModelsTest {
    /** The catalogue the app ships. */
    private val shipped = TranslateModels.parse(File("../ui/src/main/assets/translate/catalogue.json").readText())
    private val hello = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"

    @Test fun theShippedCatalogueIsWhole() {
        assertEquals(114, shipped.models.size)
        assertEquals(58, shipped.languages.size)
        for (code in listOf("de", "en", "es", "hi", "ja", "zh-Hans", "zh-Hant")) assertTrue(code, code in shipped.languages)
        for (file in shipped.models.flatMap { it.files }) assertTrue(file.name, TranslateModels.allowed(TranslateModels.url(file)))
    }

    @Test fun otherLanguagesGoThroughEnglish() {
        assertEquals(listOf("es>en"), shipped.plan("es", "en")!!.map { it.key })
        assertEquals(listOf("en>de"), shipped.plan("en", "de")!!.map { it.key })
        assertEquals(listOf("es>en", "en>de"), shipped.plan("es", "de")!!.map { it.key })
        assertNull(shipped.plan("de", "de"))
        assertNull(shipped.plan("la", "de"))
        assertNull(shipped.plan("de", "xx"))
    }

    private fun entry(location: String, sha: String = hello, name: String = "a.bin") = """{"models":[{"from":"es","to":"en","files":[""" +
        listOf("model", "lex", "vocab").joinToString(",") {
            """{"type":"$it","name":"$it$name","location":"$location","size":5,"sha256":"$sha","rawSize":5,"rawSha256":"$sha"}"""
        } + "]}]}"

    @Test fun anythingUnexpectedInAnEntryDropsTheModel() {
        val good = "main-workspace/translations-models-v2/x.zst"
        assertEquals(1, TranslateModels.parse(entry(good)).models.size)
        for (bad in listOf(entry("https://evil.example/x.zst"), entry("main-workspace/translations-models-v2/../x.zst"),
            entry(good, sha = "abc"), entry(good, name = "/../b"), "not json"))
            assertTrue(bad, TranslateModels.parse(bad).models.isEmpty())
    }

    @Test fun modelsComeOnlyFromMozillaOverHttps() {
        val host = TranslateModels.HOST
        assertTrue(TranslateModels.allowed("https://$host/main-workspace/translations-models-v2/x.zst"))
        for (url in listOf("http://$host/x", "https://$host.evil.example/x", "https://user@$host/x", "https://$host:8443/x",
            "https://evil.example/$host", "https://$host/x?y=1", "https://$host/../x", "file:///x", "not a url"))
            assertFalse(url, TranslateModels.allowed(url))
    }

    @Test fun aDownloadMustMatchItsSizeAndChecksum() {
        fun copy(text: String, size: Long, sha: String) = TranslateModels.copyVerified(text.byteInputStream(), ByteArrayOutputStream(), size, sha)
        assertTrue(copy("hello", 5, hello))
        assertFalse(copy("hellO", 5, hello))
        assertFalse(copy("hell", 5, hello))
        assertFalse(copy("hello!", 5, hello))
        assertFalse(TranslateModels.copyVerified("hello".byteInputStream(), ByteArrayOutputStream(), 5, hello, stopped = { true }))
    }

    @Test fun theTranslatorPageGetsOnlyItsOwnFilesAndKnownModels() {
        val origin = TranslateModels.ORIGIN
        val name = shipped.model("es-en")!!.files.first().name
        assertEquals(TranslateModels.Served.Asset("page.js"), TranslateModels.served("$origin/translate/page.js", shipped))
        assertEquals(TranslateModels.Served.Downloaded("es-en", name), TranslateModels.served("$origin/models/es-en/$name", shipped))
        for (url in listOf("https://example.com/translate/page.js", "$origin/translate/catalogue.json", "$origin/translate/../x",
            "$origin/models/es-en/other", "$origin/models/xx-en/$name", "$origin/models/../es-en/$name", "$origin/"))
            assertNull(url, TranslateModels.served(url, shipped))
    }
}
