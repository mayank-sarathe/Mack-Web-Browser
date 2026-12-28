package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class GeoScriptTest {
    /** In a real V8 (node, when the machine has it): what reaches the system's geolocation for what a page passed. */
    @Test fun highAccuracyIsAskedForOnlyWhenThePageDidNotSay() {
        val node = System.getenv("PATH").orEmpty().split(':').plus(System.getenv("HOME").orEmpty() + "/.nvm/versions/node").map { File(it) }
            .flatMap { dir -> if (dir.name == "node") dir.listFiles().orEmpty().map { File(it, "bin/node") } else listOf(File(dir, "node")) }
            .firstOrNull { it.canExecute() }
        assumeTrue("node is not installed", node != null)
        val js = File.createTempFile("geo", ".js").apply {
            deleteOnExit()
            writeText(
                "const seen=[];const geo={getCurrentPosition(s,e,o){seen.push(o.enableHighAccuracy)},watchPosition(s,e,o){seen.push(o.enableHighAccuracy)}};\n" +
                    "Object.defineProperty(globalThis,'navigator',{value:{geolocation:geo},configurable:true});\n" +
                    GeoScript.JS + "\n" +
                    "for(const f of ['getCurrentPosition','watchPosition']){geo[f](0,0);geo[f](0,0,{});geo[f](0,0,{timeout:5});geo[f](0,0,{enableHighAccuracy:false});geo[f](0,0,{enableHighAccuracy:true})}\n" +
                    "process.stdout.write(seen.join(','))"
            )
        }
        val process = ProcessBuilder(node!!.path, js.path).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        assertEquals(out, 0, process.waitFor())
        assertTrue(out, out == "true,true,true,false,true,true,true,true,false,true")
    }
}
