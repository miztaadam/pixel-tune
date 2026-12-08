package com.pixeltune.adb

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Date
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * Runs [AdbClient] over [TlsSocketTransport] against a stand-in for wireless debugging's adbd on
 * a real local socket: CNXN, then STLS and a TLS 1.3 handshake that checks this phone's
 * certificate against the paired ones, then CNXN and commands inside TLS.
 */
class TlsConnectionTest {

    private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun certificate(keys: KeyPair, name: String): X509Certificate {
        val subject = X500Name("CN=$name")
        val now = System.currentTimeMillis()
        val holder = JcaX509v3CertificateBuilder(
            subject, BigInteger.valueOf(now), Date(now - 86_400_000L), Date(now + 86_400_000L), subject, keys.public
        ).build(JcaContentSignerBuilder("SHA256withRSA").build(keys.private))
        return JcaX509CertificateConverter().getCertificate(holder)
    }

    private val ours = keyPair()
    private val ourCert = certificate(ours, "aTuneup")
    private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
    private val failures = LinkedBlockingQueue<Throwable>()

    @After
    fun tearDown() {
        server.close()
    }

    /** adbd, as far as this test needs it. [paired]: the client keys it accepts. */
    private fun fakeAdbd(paired: Set<PublicKey>, shell: (String) -> String) = thread(isDaemon = true) {
        try {
            server.accept().use { plain -> serve(plain, paired, shell) }
        } catch (t: Throwable) {
            failures.add(t)
        }
    }

    private class Wire(var input: InputStream, var output: OutputStream) {
        private val parser = AdbWire.Parser()
        private val ready = ArrayDeque<AdbWire.Message>()
        private val buffer = ByteArray(16 * 1024)

        fun next(): AdbWire.Message {
            while (ready.isEmpty()) {
                val n = input.read(buffer)
                if (n < 0) error("Client went away")
                parser.feed(buffer, n) { ready.addLast(it) }
            }
            return ready.removeFirst()
        }

        fun send(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)) {
            output.write(AdbWire.header(command, arg0, arg1, payload) + payload)
            output.flush()
        }
    }

    private fun serve(plain: Socket, paired: Set<PublicKey>, shell: (String) -> String) {
        val wire = Wire(plain.getInputStream(), plain.getOutputStream())
        assertEquals(AdbWire.A_CNXN, wire.next().command)
        wire.send(AdbWire.A_STLS, AdbWire.STLS_VERSION, 0)
        val reply = wire.next()
        assertEquals(AdbWire.A_STLS, reply.command)
        assertEquals(AdbWire.STLS_VERSION, reply.arg0)

        val serverKeys = keyPair()
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null)
            setKeyEntry("adbd", serverKeys.private, CharArray(0), arrayOf(certificate(serverKeys, "adbd")))
        }
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(store, CharArray(0)) }.keyManagers
        val onlyPaired = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String?) {
                if (chain.first().publicKey !in paired) throw java.security.cert.CertificateException("Not paired")
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLSv1.3").apply { init(keyManagers, arrayOf(onlyPaired), null) }
        val tls = context.socketFactory.createSocket(plain, null, plain.port, true) as SSLSocket
        tls.useClientMode = false
        tls.needClientAuth = true
        tls.enabledProtocols = arrayOf("TLSv1.3")
        tls.startHandshake()

        wire.input = tls.inputStream
        wire.output = tls.outputStream
        wire.send(AdbWire.A_CNXN, AdbWire.VERSION, 1024 * 1024, "device::ro.product.model=Fake;\u0000".toByteArray())
        var nextId = 500
        while (true) {
            val m = wire.next()
            when (m.command) {
                AdbWire.A_OPEN -> {
                    val command = m.payload.toString(Charsets.UTF_8).trimEnd('\u0000').removePrefix("shell:")
                    val id = nextId++
                    wire.send(AdbWire.A_OKAY, id, m.arg0)
                    val out = shell(command).toByteArray()
                    // Output in two writes, with "finished" straight behind: what tripped libadb up.
                    val half = out.size / 2
                    wire.send(AdbWire.A_WRTE, id, m.arg0, out.copyOfRange(0, half))
                    wire.send(AdbWire.A_WRTE, id, m.arg0, out.copyOfRange(half, out.size))
                    wire.send(AdbWire.A_CLSE, id, m.arg0)
                }
                else -> Unit // OKAY and CLSE from the client
            }
        }
    }

    private fun transport() =
        TlsSocketTransport.open(server.inetAddress.hostAddress!!, server.localPort, ours.private, ourCert, 5_000)

    private fun client(): AdbClient = AdbClient(transport(), ours.private, ourCert.publicKey as RSAPublicKey)

    @Test
    fun `switches to TLS with this phone's certificate and runs commands`() = runBlocking {
        val big = "x".repeat(300_000)
        fakeAdbd(paired = setOf(ours.public)) { command -> if (command == "big") "$big\n" else "ran: $command\n" }
        val adb = client()
        assertTrue(adb.connect(5_000).contains("Fake"))
        assertTrue(adb.isConnected)
        assertEquals("ran: echo aTuneup-ok\n", adb.shell("echo aTuneup-ok", 5_000))
        // Many quick commands in a row, as the health check sends: none lost or stuck.
        repeat(25) { i -> assertEquals("ran: part $i\n", adb.shell("part $i", 5_000)) }
        assertEquals("$big\n", adb.shell("big", 10_000))
        adb.close()
    }

    /**
     * Stands in for Android's rule that the main thread may not use the network (it throws
     * NetworkOnMainThreadException there; a plain JVM doesn't, which is how 1.6.0 shipped with it).
     */
    private class NoNetworkOn(private val forbidden: Thread, private val real: AdbClient.TlsTransport) :
        AdbClient.TlsTransport {
        private fun check(what: String) {
            if (Thread.currentThread() === forbidden) throw IllegalStateException("$what on the main thread")
        }
        override fun write(bytes: ByteArray) { check("write"); real.write(bytes) }
        override fun flush() { check("flush"); real.flush() }
        override fun read(buffer: ByteArray): Int { check("read"); return real.read(buffer) }
        override fun close() { check("close"); real.close() }
        override fun startTls() { check("startTls"); real.startTls() }
    }

    @Test
    fun `connecting and running commands from the main thread keeps the network off it`() {
        fakeAdbd(paired = setOf(ours.public)) { command -> "ran: $command\n" }
        val main = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main") }
        try {
            val mainThread = main.submit(Callable { Thread.currentThread() }).get()
            val adb = AdbClient(NoNetworkOn(mainThread, transport()), ours.private, ourCert.publicKey as RSAPublicKey)
            runBlocking(main.asCoroutineDispatcher()) {
                assertTrue(adb.connect(5_000).contains("Fake"))
                assertEquals("ran: echo aTuneup-ok\n", adb.shell("echo aTuneup-ok", 5_000))
            }
            adb.close()
        } finally {
            main.shutdownNow()
        }
    }

    @Test
    fun `a phone that has forgotten the pairing turns the certificate away`() = runBlocking {
        fakeAdbd(paired = setOf(keyPair().public)) { "never" }
        val adb = client()
        try {
            adb.connect(5_000)
            fail("Connected without being paired")
        } catch (e: AdbClient.CertificateRejected) {
            // However the phone says it (a TLS alert, or hanging up), RemoteAdb turns this into "pair again".
        }
        assertTrue(!adb.isConnected)
    }
}
