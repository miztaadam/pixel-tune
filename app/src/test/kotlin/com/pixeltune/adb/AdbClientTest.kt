package com.pixeltune.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Runs [AdbClient] against a stand-in for the phone's adbd that follows protocol.txt: auth with a
 * token, "Allow USB debugging?" for unknown keys, OKAY-paced writes, and CLSE. The pipe between
 * them splits and merges transfers at random, as USB can.
 */
class AdbClientTest {

    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    /** Bytes in flight in one direction, chopped into random-sized reads. */
    private class Pipe(private val random: Random) {
        private val queue = LinkedBlockingQueue<ByteArray>()
        private var pending = ByteArray(0)
        @Volatile var closed = false

        fun write(bytes: ByteArray) { if (!closed) queue.put(bytes.copyOf()) }

        fun read(buffer: ByteArray): Int {
            while (pending.isEmpty()) {
                if (closed && queue.isEmpty()) return -1
                val next = queue.poll(50, TimeUnit.MILLISECONDS) ?: continue
                pending = next
                // Sometimes deliver two transfers together, as one USB read can.
                queue.poll()?.let { pending += it }
            }
            val n = minOf(buffer.size, pending.size, 1 + random.nextInt(64))
            System.arraycopy(pending, 0, buffer, 0, n)
            pending = pending.copyOfRange(n, pending.size)
            return n
        }
    }

    private inner class FakeAdbd(
        val known: MutableSet<PublicKey> = mutableSetOf(),
        val approves: Boolean = true,
        val shell: (String) -> String = { "ran: $it\n" }
    ) {
        val random = Random(7)
        val toDevice = Pipe(random)
        val toHost = Pipe(random)
        var dialogsShown = 0
        val commands = mutableListOf<String>()
        private var token = ByteArray(20)
        private var nextId = 100
        private val okays = java.util.concurrent.ConcurrentHashMap<Int, LinkedBlockingQueue<Int>>()
        private val sendLock = Any()

        val hostSide = object : AdbClient.Transport {
            override fun write(bytes: ByteArray) = toDevice.write(bytes)
            override fun read(buffer: ByteArray) = toHost.read(buffer)
            override fun close() { toDevice.closed = true; toHost.closed = true }
        }

        fun start() = Thread {
            val parser = AdbWire.Parser()
            val buffer = ByteArray(4096)
            while (true) {
                val n = toDevice.read(buffer)
                if (n < 0) break
                parser.feed(buffer, n, ::handle)
            }
        }.apply { isDaemon = true; start() }

        private fun send(command: Int, a0: Int, a1: Int, payload: ByteArray = ByteArray(0)) = synchronized(sendLock) {
            toHost.write(AdbWire.header(command, a0, a1, payload))
            if (payload.isNotEmpty()) toHost.write(payload)
        }

        private fun newToken() { token = Random.nextBytes(20); send(AdbWire.A_AUTH, AdbWire.AUTH_TOKEN, 0, token) }

        private fun handle(m: AdbWire.Message) {
            when (m.command) {
                AdbWire.A_CNXN -> {
                    assertEquals(AdbWire.VERSION, m.arg0)
                    assertEquals("host::\u0000", m.payload.toString(Charsets.UTF_8))
                    newToken()
                }
                AdbWire.A_AUTH -> when (m.arg0) {
                    AdbWire.AUTH_SIGNATURE ->
                        if (known.any { AdbWire.verify(it, token, m.payload) }) connected() else newToken()
                    AdbWire.AUTH_RSAPUBLICKEY -> {
                        dialogsShown++
                        if (approves) { known += AdbWire.decodePublicKey(m.payload); connected() }
                    }
                }
                AdbWire.A_OPEN -> {
                    val dest = m.payload.toString(Charsets.UTF_8)
                    assertTrue(dest.endsWith("\u0000"))
                    val command = dest.removePrefix("shell:").trimEnd('\u0000')
                    commands += command
                    val local = nextId++
                    val acks = LinkedBlockingQueue<Int>().also { okays[local] = it }
                    send(AdbWire.A_OKAY, local, m.arg0)
                    // Answer on another thread so OKAYs from the host can arrive while we write.
                    Thread {
                        val out = shell(command).toByteArray()
                        out.toList().chunked(1000).forEach { chunk ->
                            send(AdbWire.A_WRTE, local, m.arg0, chunk.toByteArray())
                            // adbd waits for the host's OKAY before writing more.
                            assertEquals(m.arg0, acks.poll(5, TimeUnit.SECONDS))
                        }
                        send(AdbWire.A_CLSE, local, m.arg0)
                    }.start()
                }
                AdbWire.A_OKAY -> okays[m.arg1]?.put(m.arg0)
                AdbWire.A_CLSE -> Unit
            }
        }

        fun connected() = send(
            AdbWire.A_CNXN, AdbWire.VERSION, 1024 * 1024,
            "device::ro.product.name=husky;ro.product.model=Pixel 8 Pro;ro.product.device=husky;\u0000".toByteArray()
        )
    }

    private fun client(adbd: FakeAdbd) = AdbClient(adbd.hostSide, keys.private, keys.public as RSAPublicKey)

    @Test
    fun firstTimeAsksHimToAllowThenRunsCommands() = runBlocking {
        val adbd = FakeAdbd().also { it.start() }
        val client = client(adbd)
        var askedToApprove = false
        client.onAwaitingApproval = { askedToApprove = true }
        val banner = client.connect(5_000)
        assertTrue(banner.contains("ro.product.model=Pixel 8 Pro"))
        assertTrue(askedToApprove)
        assertEquals(1, adbd.dialogsShown)

        assertEquals("ran: getprop ro.product.model\n", client.shell("getprop ro.product.model"))
        // Long output arrives in many writes, each acknowledged.
        val long = (1..400).joinToString("\n") { "line $it of a long dumpsys" }
        val adbd2 = FakeAdbd(known = adbd.known, shell = { long }).also { it.start() }
        val second = client(adbd2)
        second.onAwaitingApproval = { fail("A key he already allowed shouldn't ask again") }
        second.connect(5_000)
        assertEquals(0, adbd2.dialogsShown)
        assertEquals(long, second.shell("dumpsys battery"))
        assertEquals(listOf("dumpsys battery"), adbd2.commands)
    }

    @Test
    fun runsSeveralCommandsAtOnce() = runBlocking {
        val adbd = FakeAdbd().also { it.start() }
        val client = client(adbd)
        client.connect(5_000)
        val results = (1..5).map { i ->
            async(Dispatchers.IO) { client.shell("echo $i") }
        }.map { it.await() }
        assertEquals((1..5).map { "ran: echo $it\n" }, results)
    }

    @Test
    fun timesOutIfHeNeverTapsAllow() = runBlocking {
        val adbd = FakeAdbd(approves = false).also { it.start() }
        val client = client(adbd)
        try {
            client.connect(1_000)
            fail("Should have timed out")
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        }
        assertEquals(1, adbd.dialogsShown)
        assertFalse(client.isConnected)
    }

    @Test
    fun unpluggingFailsWhatsRunning() = runBlocking {
        val adbd = FakeAdbd(shell = { Thread.sleep(10_000); "" }).also { it.start() }
        val client = client(adbd)
        client.connect(5_000)
        val job = async(Dispatchers.IO) {
            runCatching { client.shell("sleep 10") }
        }
        Thread.sleep(300)
        adbd.toHost.closed = true
        val result = job.await()
        assertTrue(result.exceptionOrNull() is IOException)
        assertFalse(client.isConnected)
    }
}
