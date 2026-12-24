package io.github.mackweb.browser.screenshare

import java.io.ByteArrayOutputStream

/**
 * Splits a raw H.264 Annex-B byte stream (what `screenrecord --output-format=h264` writes) into access units
 * that WebCodecs can decode: one [AccessUnit] per frame, key frames prefixed with the latest SPS and PPS.
 *
 * Pure JVM and unit-tested. Thread-safety is the caller's job (the reader thread and its idle timer share one lock).
 * Assumes one frame per access unit; slices of the same frame (first_mb_in_slice != 0) are appended to it.
 */
class AnnexBParser(
    private val onConfig: (codec: String) -> Unit,
    private val onAccessUnit: (AccessUnit) -> Unit,
) {
    class AccessUnit(val data: ByteArray, val isKey: Boolean)

    private var buf = ByteArray(1 shl 16)
    private var len = 0
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var pending: ByteArrayOutputStream? = null
    private var pendingKey = false

    val hasBufferedData: Boolean get() = len > 0 || pending != null

    fun feed(data: ByteArray, off: Int, n: Int) {
        if (len + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + n))
        System.arraycopy(data, off, buf, len, n)
        len += n
        drain(final = false)
    }

    /** No more bytes for a while: whatever is buffered is complete. Emits the pending frame. */
    fun flushIdle() {
        drain(final = true)
        flushPending()
    }

    private fun drain(final: Boolean) {
        var consumed = 0
        var nalStart = -1
        var i = 0
        while (i + 2 < len) {
            if (buf[i].toInt() == 0 && buf[i + 1].toInt() == 0 && buf[i + 2].toInt() == 1) {
                if (nalStart >= 0) handleNal(nalStart, trimEnd(nalStart, i))
                nalStart = i + 3
                consumed = i
                i += 3
            } else i++
        }
        if (final && nalStart >= 0 && nalStart < len) {
            handleNal(nalStart, trimEnd(nalStart, len))
            consumed = len
        } else if (nalStart < 0) {
            // No start code seen: keep only a tail that could still become one.
            consumed = maxOf(0, len - 2)
        }
        if (consumed > 0) {
            System.arraycopy(buf, consumed, buf, 0, len - consumed)
            len -= consumed
        }
    }

    private fun trimEnd(start: Int, end: Int): Int {
        var e = end
        while (e > start && buf[e - 1].toInt() == 0) e--
        return e
    }

    private fun handleNal(start: Int, end: Int) {
        if (end <= start) return
        val type = buf[start].toInt() and 0x1F
        val nal = buf.copyOfRange(start, end)
        when (type) {
            7 -> if (sps?.contentEquals(nal) != true) { sps = nal; onConfig(codecString(nal)) }
            8 -> pps = nal
            1, 5 -> {
                val firstSlice = nal.size > 1 && (nal[1].toInt() and 0x80) != 0 // first_mb_in_slice == 0
                if (firstSlice) {
                    flushPending()
                    pending = ByteArrayOutputStream(nal.size + 64)
                    pendingKey = type == 5
                    if (pendingKey) { sps?.let { put(it) }; pps?.let { put(it) } }
                }
                if (pending != null) put(nal)
            }
        }
    }

    private fun put(nal: ByteArray) {
        pending!!.write(START_CODE)
        pending!!.write(nal)
    }

    private fun flushPending() {
        val p = pending ?: return
        pending = null
        onAccessUnit(AccessUnit(p.toByteArray(), pendingKey))
    }

    companion object {
        private val START_CODE = byteArrayOf(0, 0, 0, 1)

        /** WebCodecs codec string from an SPS NAL: avc1.PPCCLL (profile, constraint flags, level). */
        fun codecString(sps: ByteArray): String =
            if (sps.size < 4) "avc1.640028"
            else "avc1." + "%02X%02X%02X".format(sps[1].toInt() and 0xFF, sps[2].toInt() and 0xFF, sps[3].toInt() and 0xFF)
    }
}
