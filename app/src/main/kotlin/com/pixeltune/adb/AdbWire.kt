package com.pixeltune.adb

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.PrivateKey
import java.security.PublicKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher

/**
 * The ADB wire format: 24-byte little-endian headers, payloads, and the RSA authentication used
 * over USB. Kept free of Android classes so it can be tested on the desktop.
 *
 * Reference: AOSP `packages/modules/adb/protocol.txt`.
 */
object AdbWire {
    const val A_CNXN = 0x4e584e43
    const val A_AUTH = 0x48545541
    const val A_OPEN = 0x4e45504f
    const val A_OKAY = 0x59414b4f
    const val A_CLSE = 0x45534c43
    const val A_WRTE = 0x45545257
    const val A_STLS = 0x534c5453

    /** The only version of the switch to TLS there is so far. */
    const val STLS_VERSION = 0x01000000

    /** Protocol version that lets either side skip payload checksums. We still send them. */
    const val VERSION = 0x01000001
    const val MAX_PAYLOAD = 256 * 1024
    const val HEADER_SIZE = 24

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    class Message(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray) {
        override fun toString() = "${name(command)}($arg0, $arg1, ${payload.size} bytes)"
    }

    fun name(command: Int): String =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(command).array().toString(Charsets.US_ASCII)

    fun header(command: Int, arg0: Int, arg1: Int, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(payload.size)
            .putInt(payload.fold(0) { sum, b -> sum + (b.toInt() and 0xFF) })
            .putInt(command.inv())
            .array()

    /**
     * Reassembles messages from a byte stream that may arrive in any split: a header and its
     * payload in separate USB transfers, several messages in one, or a message across several.
     */
    class Parser(private val maxPayload: Int = 1024 * 1024) {
        private var buffer = ByteArray(32 * 1024)
        private var size = 0

        fun feed(data: ByteArray, length: Int, onMessage: (Message) -> Unit) {
            if (size + length > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + length))
            System.arraycopy(data, 0, buffer, size, length)
            size += length
            var start = 0
            while (size - start >= HEADER_SIZE) {
                val h = ByteBuffer.wrap(buffer, start, HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
                val command = h.int
                val arg0 = h.int
                val arg1 = h.int
                val length = h.int
                h.int // checksum: optional from VERSION on, so not checked
                val magic = h.int
                if (magic != command.inv()) throw ProtocolException("Bad message from the device (${name(command)})")
                if (length < 0 || length > maxPayload) throw ProtocolException("Message too large: $length bytes")
                if (size - start < HEADER_SIZE + length) break
                val payload = buffer.copyOfRange(start + HEADER_SIZE, start + HEADER_SIZE + length)
                start += HEADER_SIZE + length
                onMessage(Message(command, arg0, arg1, payload))
            }
            if (start > 0) {
                System.arraycopy(buffer, start, buffer, 0, size - start)
                size -= start
            }
        }
    }

    class ProtocolException(message: String) : java.io.IOException(message)

    /** PKCS#1 v1.5 padding for a SHA-1 digest in a 2048-bit block, as adbd expects (`RSA_verify(NID_sha1)`). */
    private val SIGNATURE_PADDING: ByteArray = run {
        val digestInfo = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )
        val ffCount = 256 - 3 - digestInfo.size - 20
        byteArrayOf(0x00, 0x01) + ByteArray(ffCount) { 0xFF.toByte() } + byteArrayOf(0x00) + digestInfo
    }

    /** Signs the 20-byte token the phone sends, treating it as a SHA-1 digest. */
    fun sign(privateKey: PrivateKey, token: ByteArray): ByteArray {
        require(token.size == 20) { "Auth token must be 20 bytes, was ${token.size}" }
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, privateKey)
        return cipher.doFinal(SIGNATURE_PADDING + token)
    }

    /** Checks a signature made by [sign]. Used by tests standing in for the phone. */
    fun verify(publicKey: PublicKey, token: ByteArray, signature: ByteArray): Boolean = runCatching {
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, publicKey)
        cipher.doFinal(signature).contentEquals(SIGNATURE_PADDING + token)
    }.getOrDefault(false)

    private const val MODULUS_BYTES = 256

    /**
     * The public key in Android's own format (`android_pubkey_encode`), base64, then " name" and a
     * NUL: what the phone stores in its list of allowed computers.
     */
    fun encodePublicKey(key: RSAPublicKey, name: String): ByteArray {
        val n = key.modulus
        require(n.bitLength() <= MODULUS_BYTES * 8) { "Only 2048-bit keys are supported" }
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = r32.subtract(n.mod(r32).modInverse(r32)).mod(r32)
        val rr = BigInteger.ONE.shiftLeft(MODULUS_BYTES * 8 * 2).mod(n)
        val struct = ByteBuffer.allocate(4 + 4 + MODULUS_BYTES * 2 + 4).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(MODULUS_BYTES / 4)
            .putInt(n0inv.toInt())
            .put(littleEndian(n))
            .put(littleEndian(rr))
            .putInt(key.publicExponent.toInt())
            .array()
        return (Base64.getEncoder().encodeToString(struct) + " " + name + "\u0000").toByteArray(Charsets.UTF_8)
    }

    /** Reads back what [encodePublicKey] wrote. Used by tests standing in for the phone. */
    fun decodePublicKey(encoded: ByteArray): RSAPublicKey {
        val text = encoded.toString(Charsets.UTF_8).trimEnd('\u0000').substringBefore(' ')
        val b = ByteBuffer.wrap(Base64.getDecoder().decode(text)).order(ByteOrder.LITTLE_ENDIAN)
        require(b.int == MODULUS_BYTES / 4)
        b.int
        val modulus = ByteArray(MODULUS_BYTES).also { b.get(it) }
        b.position(b.position() + MODULUS_BYTES)
        val exponent = b.int
        val spec = java.security.spec.RSAPublicKeySpec(BigInteger(1, modulus.reversedArray()), BigInteger.valueOf(exponent.toLong()))
        return java.security.KeyFactory.getInstance("RSA").generatePublic(spec) as RSAPublicKey
    }

    private fun littleEndian(value: BigInteger): ByteArray {
        val big = value.toByteArray().let { if (it.size > MODULUS_BYTES) it.copyOfRange(it.size - MODULUS_BYTES, it.size) else it }
        val out = ByteArray(MODULUS_BYTES)
        for (i in big.indices) out[i] = big[big.size - 1 - i]
        return out
    }
}
