package com.pixeltune.adb

import com.pixeltune.adb.AdbWire.A_AUTH
import com.pixeltune.adb.AdbWire.A_CLSE
import com.pixeltune.adb.AdbWire.A_CNXN
import com.pixeltune.adb.AdbWire.A_OKAY
import com.pixeltune.adb.AdbWire.A_OPEN
import com.pixeltune.adb.AdbWire.A_STLS
import com.pixeltune.adb.AdbWire.A_WRTE
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.PrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A minimal ADB host: connects, authenticates with an RSA key, and runs shell commands. It only
 * needs a byte pipe to the phone, so the same code runs over USB on a phone and over an in-memory
 * pipe in tests.
 */
class AdbClient(
    private val transport: Transport,
    private val privateKey: PrivateKey,
    private val publicKey: RSAPublicKey,
    private val keyName: String = "Pixel Tune"
) {
    /** A raw, ordered byte pipe to the phone's adbd. */
    interface Transport {
        /** Sends one ADB transfer (a header, or a payload). */
        fun write(bytes: ByteArray)

        /** Blocks for the next bytes; returns how many, or -1 once the pipe is gone. */
        fun read(buffer: ByteArray): Int

        fun close()
    }

    /** Called when the phone asks its owner to allow this key: "Allow USB debugging?". */
    @Volatile
    var onAwaitingApproval: (() -> Unit)? = null

    @Volatile
    var isConnected = false
        private set

    /** The phone's `device::...` banner, e.g. `ro.product.model=Pixel 8 Pro;...`. */
    @Volatile
    var banner: String = ""
        private set

    @Volatile
    private var maxData = 4096

    @Volatile
    private var closed = false
    private var sentSignature = false
    private var sentPublicKey = false
    private val connected = CompletableDeferred<String>()
    private val streams = ConcurrentHashMap<Int, ShellStream>()
    private val nextId = AtomicInteger(1)
    private val writeLock = Any()

    private class ShellStream(val localId: Int) {
        @Volatile
        var remoteId = 0
        val output = ByteArrayOutputStream()
        val done = CompletableDeferred<Unit>()
    }

    /** Connects and authenticates. Returns the phone's banner. */
    suspend fun connect(timeoutMs: Long): String {
        thread(name = "adb-reader", isDaemon = true) { readLoop() }
        send(A_CNXN, AdbWire.VERSION, AdbWire.MAX_PAYLOAD, "host::\u0000".toByteArray())
        return try {
            withTimeout(timeoutMs) { connected.await() }
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    /** Runs [command] in the phone's shell and returns everything it printed. */
    suspend fun shell(command: String, timeoutMs: Long = 5 * 60_000L): String {
        if (!isConnected) throw IOException("Not connected")
        val destination = "shell:$command\u0000".toByteArray()
        if (destination.size > maxData) throw IOException("Command too long for the phone (${destination.size} bytes)")
        val stream = ShellStream(nextId.getAndIncrement())
        streams[stream.localId] = stream
        send(A_OPEN, stream.localId, 0, destination)
        try {
            withTimeout(timeoutMs) { stream.done.await() }
        } catch (t: TimeoutCancellationException) {
            streams.remove(stream.localId)
            if (stream.remoteId != 0) runCatching { send(A_CLSE, stream.localId, stream.remoteId) }
            throw IOException("The phone took too long to answer", t)
        }
        return synchronized(stream.output) { stream.output.toString(Charsets.UTF_8.name()) }
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { transport.close() }
        onClosed(IOException("Disconnected"))
    }

    private fun readLoop() {
        val parser = AdbWire.Parser()
        val buffer = ByteArray(16 * 1024)
        var failure: Throwable = IOException("The cable was unplugged or the phone stopped answering")
        try {
            while (!closed) {
                val n = transport.read(buffer)
                if (n < 0) break
                if (n > 0) parser.feed(buffer, n, ::handle)
            }
        } catch (t: Throwable) {
            failure = t
        }
        onClosed(failure)
    }

    private fun handle(message: AdbWire.Message) {
        when (message.command) {
            A_AUTH -> if (message.arg0 == AdbWire.AUTH_TOKEN) {
                if (!sentSignature) {
                    sentSignature = true
                    send(A_AUTH, AdbWire.AUTH_SIGNATURE, 0, AdbWire.sign(privateKey, message.payload))
                } else if (!sentPublicKey) {
                    // It didn't know our key: offer it, which shows "Allow USB debugging?" on the phone.
                    sentPublicKey = true
                    send(A_AUTH, AdbWire.AUTH_RSAPUBLICKEY, 0, AdbWire.encodePublicKey(publicKey, keyName))
                    onAwaitingApproval?.invoke()
                }
            }
            A_CNXN -> {
                maxData = message.arg1.coerceIn(4096, AdbWire.MAX_PAYLOAD)
                banner = message.payload.toString(Charsets.UTF_8).trimEnd('\u0000')
                isConnected = true
                connected.complete(banner)
            }
            A_STLS -> throw AdbWire.ProtocolException("The phone asked for an encrypted connection, which USB doesn't use")
            A_OKAY -> streams[message.arg1]?.let { if (it.remoteId == 0) it.remoteId = message.arg0 }
            A_WRTE -> {
                val stream = streams[message.arg1]
                if (stream != null) {
                    synchronized(stream.output) { stream.output.write(message.payload) }
                    send(A_OKAY, stream.localId, message.arg0)
                } else {
                    // Data for a stream we gave up on: close it on their side.
                    send(A_CLSE, message.arg1, message.arg0)
                }
            }
            A_CLSE -> streams.remove(message.arg1)?.let { stream ->
                if (stream.remoteId != 0) {
                    send(A_CLSE, stream.localId, stream.remoteId)
                    stream.done.complete(Unit)
                } else {
                    stream.done.completeExceptionally(IOException("The phone refused to run the command"))
                }
            }
        }
    }

    private fun onClosed(cause: Throwable) {
        isConnected = false
        connected.completeExceptionally(cause)
        streams.values.forEach { it.done.completeExceptionally(cause) }
        streams.clear()
    }

    private fun send(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)) {
        synchronized(writeLock) {
            transport.write(AdbWire.header(command, arg0, arg1, payload))
            if (payload.isNotEmpty()) transport.write(payload)
        }
    }
}
