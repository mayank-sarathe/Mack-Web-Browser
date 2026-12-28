package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test
import java.io.InputStream

class SponsorBlockReplyTest {
    @Test fun aReplyIsReadUpToTheLimitAndNoFurther() {
        assertEquals("[]", SponsorBlock.readReply("[]".byteInputStream()))
        assertEquals(SponsorBlock.MAX_REPLY_BYTES, SponsorBlock.readReply(ByteArray(SponsorBlock.MAX_REPLY_BYTES) { ' '.code.toByte() }.inputStream())!!.length)
        var served = 0L
        val endless = object : InputStream() {
            override fun read(): Int = ' '.code
            override fun read(b: ByteArray, off: Int, len: Int): Int { served += len; return len }
        }
        assertNull(SponsorBlock.readReply(endless))
        assertTrue("stopped reading: $served", served <= SponsorBlock.MAX_REPLY_BYTES + 64 * 1024)
    }
}
