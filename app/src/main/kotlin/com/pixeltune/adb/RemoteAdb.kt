package com.pixeltune.adb

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * One wireless-debugging connection: to another phone on the Wi-Fi, or to this phone itself.
 *
 * The connection is aTuneup's own [AdbClient], the same code as over USB, switched to TLS the
 * way wireless debugging asks. libadb-android is used only for pairing: its connections lose or
 * hang on the end of a command's output, which a phone talking to itself hits every time.
 */
class RemoteAdb private constructor(private val keys: AdbKeys) : AbsAdbConnectionManager() {

    init {
        // Pairing only. Wireless debugging only exists from Android 11, so speak at least that version.
        setApi(maxOf(Build.VERSION.SDK_INT, Build.VERSION_CODES.R))
        setTimeout(PAIR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    override fun getPrivateKey(): PrivateKey = keys.privateKey
    override fun getCertificate(): Certificate = keys.certificate
    override fun getDeviceName(): String = "aTuneup"

    suspend fun pairWith(host: String, port: Int, code: String) = withContext(Dispatchers.IO) {
        pair(host, port, code.trim())
    }

    @Volatile
    private var client: AdbClient? = null

    /** Connected and able to run commands. */
    val connected: Boolean get() = client?.isConnected == true

    /**
     * Connects to [host]:[port], giving up after [timeoutMs]. Throws [PairingNeeded] if the phone
     * turned this phone's certificate away, which means it has forgotten the pairing. Runs on the
     * IO dispatcher, so callers on the main thread are fine.
     */
    suspend fun connectTo(host: String, port: Int, timeoutMs: Long = CONNECT_TIMEOUT_MS): Boolean = withContext(Dispatchers.IO) {
        hangUpNow()
        val transport = runInterruptible(Dispatchers.IO) {
            TlsSocketTransport.open(host, port, keys.privateKey, keys.certificate as X509Certificate, timeoutMs.toInt())
        }
        val next = AdbClient(transport, keys.privateKey, keys.certificate.publicKey as RSAPublicKey)
        try {
            next.connect(timeoutMs)
        } catch (c: CancellationException) {
            next.close()
            // connect() turns its own time limit into this: say so plainly.
            if (c is kotlinx.coroutines.TimeoutCancellationException) throw NoAnswer("The connection", timeoutMs, c)
            throw c
        } catch (e: AdbClient.CertificateRejected) {
            next.close()
            throw PairingNeeded(e)
        } catch (e: SSLException) {
            next.close()
            throw PairingNeeded(e)
        }
        client = next
        true
    }

    /** Closing a TLS connection sends a goodbye to the phone, which is network use: kept off main. */
    suspend fun hangUp() = withContext(Dispatchers.IO) { hangUpNow() }

    private fun hangUpNow() {
        client?.close()
        client = null
    }

    /**
     * Runs [command] in the phone's shell and returns everything it printed. A phone that doesn't
     * finish answering within [timeoutMs] is hung up on, unless [hangUpOnTimeout] is false.
     */
    suspend fun shell(command: String, timeoutMs: Long? = null, hangUpOnTimeout: Boolean = true): String {
        val c = client ?: throw IOException("Not connected")
        val limit = timeoutMs ?: LONGEST_COMMAND_MS
        return try {
            c.shell(command, limit)
        } catch (e: AdbClient.TooSlow) {
            if (hangUpOnTimeout) hangUp()
            throw NoAnswer("The device", limit, e)
        }
    }

    /** Checks the phone runs commands at all. Throws [NoCommands] with what happened if not. */
    suspend fun ping(timeoutMs: Long = PING_TIMEOUT_MS) {
        val answer = try {
            shell("echo aTuneup-ok", timeoutMs, hangUpOnTimeout = false)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            throw NoCommands(listOf(t.message ?: t.javaClass.simpleName))
        }
        if (!answer.contains("aTuneup-ok")) throw NoCommands(listOf("it said \"${answer.trim().take(60)}\""))
    }

    /** The phone stopped answering part-way. */
    class NoAnswer(what: String, timeoutMs: Long, cause: Throwable?) :
        IOException("$what didn't answer within ${timeoutMs / 1000} seconds", cause)

    /** Connected, but the phone ran no command: [tried] says what happened. */
    class NoCommands(val tried: List<String>) : IOException("no command ran: ${tried.joinToString("; ")}")

    /** The phone turned this phone's certificate away: it has forgotten the pairing. */
    class PairingNeeded(cause: Throwable) : IOException("The device needs pairing again (${cause.message})", cause)

    companion object {
        private const val PAIR_TIMEOUT_SECONDS = 10L
        const val CONNECT_TIMEOUT_MS = 12_000L
        private const val PING_TIMEOUT_MS = 8_000L

        /** Clearing every app's cache can take a few minutes on a full phone. */
        private const val LONGEST_COMMAND_MS = 10 * 60_000L

        @Volatile
        private var instance: RemoteAdb? = null

        fun get(context: Context): RemoteAdb = instance ?: synchronized(this) {
            instance ?: RemoteAdb(AdbKeys.loadOrCreate(context.applicationContext)).also { instance = it }
        }
    }
}
