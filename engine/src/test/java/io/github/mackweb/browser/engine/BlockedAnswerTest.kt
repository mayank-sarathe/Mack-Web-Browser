package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlockedAnswerTest {
    @Test fun aCrossOriginCallIsAnsweredForTheOriginThatAsked() {
        val h = BlockedAnswer.headers("POST", mapOf("origin" to "https://www.dailymotion.com"))
        assertEquals("https://www.dailymotion.com", h["Access-Control-Allow-Origin"])
        assertEquals("true", h["Access-Control-Allow-Credentials"])
        assertEquals("no-store", h["Cache-Control"])
    }

    @Test fun aRequestWithoutAnOriginGetsTheOpenAnswer() {
        val h = BlockedAnswer.headers("GET", emptyMap())
        assertEquals("*", h["Access-Control-Allow-Origin"])
        assertNull(h["Access-Control-Allow-Credentials"])
    }

    @Test fun aPreflightIsToldWhatItAskedFor() {
        val h = BlockedAnswer.headers("OPTIONS", mapOf("Origin" to "https://a.example", "Access-Control-Request-Headers" to "content-type"))
        assertEquals("content-type", h["Access-Control-Allow-Headers"])
    }

    @Test fun aLineBreakNeverReachesAHeader() {
        assertEquals("*", BlockedAnswer.headers("GET", mapOf("Origin" to "https://a.example\r\nSet-Cookie: x=1"))["Access-Control-Allow-Origin"])
    }
}
