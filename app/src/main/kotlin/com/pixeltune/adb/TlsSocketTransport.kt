package com.pixeltune.adb

import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/**
 * A TCP connection to a phone's wireless debugging that switches to TLS 1.3 when the phone asks.
 * This phone shows its own certificate, the one the other phone stored when they paired, and
 * accepts the other phone's without checking: adbd's certificates are self-signed, and it's the
 * pairing that vouches for who is who.
 */
class TlsSocketTransport private constructor(
    private var socket: Socket,
    private val host: String,
    private val port: Int,
    private val privateKey: PrivateKey,
    private val certificate: X509Certificate,
    private val handshakeTimeoutMs: Int
) : AdbClient.TlsTransport {

    @Volatile private var input: InputStream = socket.getInputStream()
    @Volatile private var output: OutputStream = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)

    override fun write(bytes: ByteArray) = output.write(bytes)
    override fun flush() = output.flush()
    override fun read(buffer: ByteArray): Int = input.read(buffer)
    override fun close() = socket.close()

    override fun startTls() {
        val context = SSLContext.getInstance("TLSv1.3").apply {
            init(arrayOf(OwnKey(privateKey, certificate)), arrayOf(TrustAnyServer), SecureRandom())
        }
        val tls = context.socketFactory.createSocket(socket, host, port, true) as SSLSocket
        tls.useClientMode = true
        tls.enabledProtocols = arrayOf("TLSv1.3")
        tls.soTimeout = handshakeTimeoutMs
        tls.startHandshake()
        tls.soTimeout = 0
        socket = tls
        input = tls.inputStream
        output = BufferedOutputStream(tls.outputStream, 64 * 1024)
    }

    companion object {
        /** Opens the TCP connection; TLS starts later, when the phone sends STLS. */
        fun open(
            host: String,
            port: Int,
            privateKey: PrivateKey,
            certificate: X509Certificate,
            timeoutMs: Int
        ): TlsSocketTransport {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                socket.tcpNoDelay = true
            } catch (t: Throwable) {
                runCatching { socket.close() }
                throw t
            }
            return TlsSocketTransport(socket, host, port, privateKey, certificate, timeoutMs)
        }
    }

    /** Always offers this phone's one key and certificate. */
    private class OwnKey(private val key: PrivateKey, private val cert: X509Certificate) : X509ExtendedKeyManager() {
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
        override fun getCertificateChain(alias: String?) = arrayOf(cert)
        override fun getPrivateKey(alias: String?) = key
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = null

        private companion object {
            const val ALIAS = "atuneup"
        }
    }

    /** adbd's certificate is self-signed; pairing, not a certificate authority, is what's trusted. */
    private object TrustAnyServer : X509ExtendedTrustManager() {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
