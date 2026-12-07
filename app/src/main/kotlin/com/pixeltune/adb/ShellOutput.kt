package com.pixeltune.adb

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.random.Random

/**
 * Reads a command's output up to an end marker it prints, instead of waiting for the stream to end.
 *
 * libadb-android 3.1.1 can't be trusted with the end of a stream. If the phone's "finished"
 * signal arrives once the output has been read, the next read throws "Stream closed." instead of
 * returning -1. If it arrives while output is still queued, the stream is only marked as closing,
 * and the read after the last of the output waits for ever. A phone talking to itself answers so
 * fast that both happen. So each command ends by printing a marker, and reading stops there.
 */
object ShellOutput {

    /** [command], followed by printing [marker] once it's done, however it went. */
    fun withMarker(command: String, marker: String): String =
        // A new line, not ";", so a command ending in "&" or a comment still works.
        "$command\necho $marker"

    fun newMarker(): String = "ATUNEUP-END-" + Random.nextLong(1_000_000_000L, 9_999_999_999L)

    /**
     * Everything [input] prints before [marker]. If the stream ends without the marker, the
     * command didn't finish (e.g. the connection dropped), so that's an [IOException].
     */
    fun readUntil(input: InputStream, marker: String): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val text = out.toString(Charsets.UTF_8.name())
            val at = text.indexOf(marker)
            if (at >= 0) return text.substring(0, at)
            val n = try {
                input.read(buffer)
            } catch (e: IOException) {
                if (e.message == STREAM_CLOSED) -1 else throw e
            }
            if (n < 0) throw IOException("The phone stopped before the command finished")
            out.write(buffer, 0, n)
        }
    }

    /** How libadb-android says a stream has ended. */
    private const val STREAM_CLOSED = "Stream closed."
}
