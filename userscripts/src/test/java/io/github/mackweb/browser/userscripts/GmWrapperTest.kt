package io.github.mackweb.browser.userscripts

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class GmWrapperTest {
    private val source = """
        // ==UserScript==
        // @name Probe
        // @match https://page.test/*
        // ==/UserScript==
        window.result = []
        result.push(GM_getValue('saved').n, GM_getValue('none', 'fallback'), GM_listValues()[0], GM_info.script.name, typeof GM_openInTab)
        document.querySelector('x')
        GM_setValue('k', { a: ['b', 2, null] })
        GM_addStyle('body{color:red}')
        GM_xmlhttpRequest({ url: 'https://api.test.org/x', headers: { 'X-Key': 'secret-key' }, responseType: 'json',
            onload: function (r) { result.push(r.status, r.response.private); document.querySelector('y') } })
    """.trimIndent()

    private val script = Userscript(1, "Probe", listOf("https://page.test/*"), source,
        grants = listOf("GM_getValue", "GM_setValue", "GM_listValues", ScriptRules.XHR), connects = listOf("test.org"))

    @Test fun theTokenIsNotInTheScriptsOwnFunction() {
        val js = GmWrapper.build(script, "BRIDGE", "SECRET-TOKEN")
        assertEquals(1, js.split("SECRET-TOKEN").size - 1)
        assertTrue(js.indexOf("'use strict'") < js.indexOf("SECRET-TOKEN"))
        assertTrue(js.indexOf("SECRET-TOKEN") < js.indexOf("(function(__take)"))
        // A placeholder written in a script stays as written.
        assertTrue(GmWrapper.build(script.copy(source = "x('__TOKEN__')"), "BRIDGE", "SECRET-TOKEN").contains("x('__TOKEN__')"))
    }

    /** In a real V8 (node, when the machine has it): the GM calls work, and hooks set by the page afterwards learn nothing. */
    @Test fun aPageCannotGetTheTokenTheFunctionsOrTheAnswers() {
        val node = System.getenv("PATH").orEmpty().split(':').plus(System.getenv("HOME").orEmpty() + "/.nvm/versions/node").map { File(it) }
            .flatMap { dir -> if (dir.name == "node") dir.listFiles().orEmpty().map { File(it, "bin/node") } else listOf(File(dir, "node")) }
            .firstOrNull { it.isFile && it.canExecute() }
        assumeTrue("node is not installed", node != null)
        val js = File.createTempFile("wrapper", ".js").apply { writeText(GmWrapper.build(script, "BRIDGE", "SECRET-TOKEN")); deleteOnExit() }
        val harness = File("src/test/resources/gm-harness.js").absolutePath
        val process = ProcessBuilder(node!!.path, harness, js.path).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        assertEquals(text, 0, process.waitFor())
        val out = JSONObject(text)
        assertEquals("[1,\"fallback\",\"saved\",\"Probe\",\"undefined\",200,true]", out.getJSONArray("result").toString())
        val calls = out.getJSONArray("calls").let { a -> (0 until a.length()).map { a.getJSONArray(it) } }
        assertEquals("{\"a\":[\"b\",2,null]}", calls.first { it.getString(1) == "set" }.getString(3))
        val request = JSONObject(calls.first { it.getString(1) == "xhr" }.getString(2))
        assertEquals("secret-key", request.getJSONObject("headers").getString("X-Key"))
        val seen = out.getJSONArray("seen").toString()
        for (bad in listOf("toJSON", "stolen", "set ", "stringify", "parse", "apply", "String", "bridge", "got the api")) assertFalse("$bad in $seen", seen.contains(bad))
        val leaked = out.getString("leaked")
        assertTrue("the hook ran and reached the script's function", leaked.contains("GM_getValue('saved')"))
        assertFalse(leaked.contains("SECRET-TOKEN"))
        assertFalse(leaked.contains("call(TOKEN"))
    }
}
