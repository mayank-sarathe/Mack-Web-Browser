package io.github.mackweb.browser.shields

import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptletJoinTest {
    @Test fun eachEnginesScriptletsGetABlockOfTheirOwn() {
        assertEquals("", joinScriptlets(emptyList()))
        assertEquals("try{\nclass A{}\n}catch(e){}\ntry{\nclass A{}\n}catch(e){}", joinScriptlets(listOf("class A{}", "class A{}")))
    }
}
