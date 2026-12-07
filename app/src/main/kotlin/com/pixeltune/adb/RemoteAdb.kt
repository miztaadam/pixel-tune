package com.pixeltune.adb

import android.content.Context
import android.os.Build
import android.os.SystemClock
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.concurrent.TimeUnit

/**
 * One wireless-debugging connection to the other phone, built on libadb-android.
 *
 * libadb-android's own discovery only finds the phone it runs on, so the other phone's address
 * comes from [Discovery] and is passed in explicitly.
 */
class RemoteAdb private constructor(private val keys: AdbKeys) : AbsAdbConnectionManager() {

    init {
        // Wireless debugging only exists from Android 11, so speak at least that protocol version.
        setApi(maxOf(Build.VERSION.SDK_INT, Build.VERSION_CODES.R))
        setTimeout(LIBRARY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    override fun getPrivateKey(): PrivateKey = keys.privateKey
    override fun getCertificate(): Certificate = keys.certificate
    override fun getDeviceName(): String = "aTuneup"

    suspend fun pairWith(host: String, port: Int, code: String) = withContext(Dispatchers.IO) {
        pair(host, port, code.trim())
    }

    /**
     * Connects to [host]:[port], giving up after [timeoutMs]. libadb waits for its answers while
     * holding its own lock, so every wait here can be interrupted: a phone that stops answering
     * can't leave the app stuck.
     */
    suspend fun connectTo(host: String, port: Int, timeoutMs: Long = CONNECT_TIMEOUT_MS): Boolean =
        bounded("The connection", timeoutMs) {
            // Also drops a half-made connection left by an earlier attempt that timed out.
            runCatching { disconnect() }
            connect(host, port)
        }

    suspend fun hangUp() {
        // Not close(): that destroys the private key, which must survive for the next connection.
        withTimeoutOrNull(HANG_UP_TIMEOUT_MS) { runInterruptible(Dispatchers.IO) { runCatching { disconnect() } } }
    }

    /**
     * Runs [command] in the other phone's shell and returns everything it printed. With
     * [timeoutMs], a phone that doesn't finish answering in time is hung up on.
     */
    suspend fun shell(command: String, timeoutMs: Long? = null): String {
        val read = {
            openStream("shell:$command").use { stream ->
                val out = ByteArrayOutputStream()
                stream.openInputStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
                out.toString(Charsets.UTF_8.name())
            }
        }
        return if (timeoutMs == null) runInterruptible(Dispatchers.IO) { read() }
        else bounded("The phone", timeoutMs) { read() }
    }

    /** Runs a blocking libadb call, interrupting it and hanging up if it takes longer than [timeoutMs]. */
    private suspend fun <T> bounded(what: String, timeoutMs: Long, block: () -> T): T {
        val started = SystemClock.elapsedRealtime()
        try {
            return withTimeout(timeoutMs) { runInterruptible(Dispatchers.IO) { block() } }
        } catch (t: Throwable) {
            // An interrupted wait can surface as libadb's own exception rather than a timeout.
            if (t is TimeoutCancellationException || SystemClock.elapsedRealtime() - started >= timeoutMs) {
                hangUp()
                throw NoAnswer(what, timeoutMs, t)
            }
            throw t
        }
    }

    /** The phone stopped answering part-way, and was hung up on. */
    class NoAnswer(what: String, timeoutMs: Long, cause: Throwable?) :
        IOException("$what didn't answer within ${timeoutMs / 1000} seconds", cause)

    companion object {
        private const val LIBRARY_TIMEOUT_SECONDS = 10L
        const val CONNECT_TIMEOUT_MS = 12_000L
        private const val HANG_UP_TIMEOUT_MS = 3_000L

        @Volatile
        private var instance: RemoteAdb? = null

        fun get(context: Context): RemoteAdb = instance ?: synchronized(this) {
            instance ?: RemoteAdb(AdbKeys.loadOrCreate(context.applicationContext)).also { instance = it }
        }
    }
}
