package com.pixeltune.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream

class ShellOutputTest {

    /** Hands out [chunks] one read at a time, then does what libadb does at the end: [atEnd]. */
    private class FakeStream(chunks: List<String>, private val atEnd: () -> Int) : InputStream() {
        private val left = ArrayDeque(chunks.map { it.toByteArray() })
        override fun read(): Int = error("not used")
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val next = left.removeFirstOrNull() ?: return atEnd()
            next.copyInto(b, off)
            return next.size
        }
    }

    private val marker = "ATUNEUP-END-1234567890"

    @Test
    fun `stops at the marker without reading on, so a stream that would wait for ever doesn't`() {
        val input = FakeStream(listOf("aTuneup-ok\n", "$marker\n")) { error("read past the marker: would hang") }
        assertEquals("aTuneup-ok\n", ShellOutput.readUntil(input, marker))
    }

    @Test
    fun `finds a marker split across reads, or straight after output with no new line`() {
        val input = FakeStream(listOf("1.0", "ATUNEUP-END-12", "34567890\n")) { error("read past the marker") }
        assertEquals("1.0", ShellOutput.readUntil(input, marker))
    }

    @Test
    fun `a stream that says Stream closed before the marker means the command didn't finish`() {
        val input = FakeStream(listOf("partial")) { throw IOException("Stream closed.") }
        val e = assertThrows(IOException::class.java) { ShellOutput.readUntil(input, marker) }
        assertTrue(e.message!!.contains("stopped before the command finished"))
    }

    @Test
    fun `other read errors are passed on`() {
        val input = FakeStream(emptyList()) { throw IOException("Connection reset") }
        val e = assertThrows(IOException::class.java) { ShellOutput.readUntil(input, marker) }
        assertEquals("Connection reset", e.message)
    }

    @Test
    fun `the marker goes on its own line, so commands ending in & or a comment still work`() {
        assertEquals("sh run.sh &\necho $marker", ShellOutput.withMarker("sh run.sh &", marker))
        assertTrue(ShellOutput.newMarker().matches(Regex("ATUNEUP-END-\\d{10}")))
    }
}
