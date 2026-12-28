package io.github.mackweb.browser.shields

import io.github.mackweb.browser.engine.MiniJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** The record of where the bundled ad-blocking pieces come from matches them (`tools/record-filter-sources.py` writes it). */
class FilterSourcesTest {
    private val record = MiniJson.parse(File("filter-sources.json").readText()) as Map<*, *>
    private fun at(vararg path: String) = path.fold(record as Any?) { node, key -> (node as Map<*, *>)[key] } as String

    @Test fun everyBundledFileIsTheRecordedOne() {
        val files = File("src/main/assets/filters").listFiles()!!.associate { f ->
            f.name to MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        }
        assertEquals("run tools/record-filter-sources.py", record["sha256"], files)
    }

    @Test fun theLibraryRevisionsAreTheOnesBuiltAndNamed() {
        val lock = File("rust/Cargo.lock").readText().substringAfter("name = \"adblock\"\n").substringBefore("[[package]]")
        assertTrue(lock.contains("version = \"${at("adblock_rust", "version")}\""))
        assertTrue(lock.contains("checksum = \"${at("adblock_rust", "crate_sha256")}\""))
        val commit = at("ublock", "commit")
        assertTrue("the full commit", commit.matches(Regex("[0-9a-f]{40}")))
        assertTrue("NOTICE names the same source", File("../NOTICE").readText().contains(commit))
    }
}
