package io.github.muntashirakon.adb

import com.pixeltune.adb.AdbWire
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import kotlin.random.Random

/**
 * Checks Pixel Tune's own USB wire format against libadb-android, whose code is used with real
 * phones over Wi-Fi: same headers, same key format, same signatures. Lives in libadb's package to
 * reach its internal helpers.
 */
class WireCompatibilityTest {

    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    @Test
    fun headersMatch() {
        val payload = "shell:getprop ro.product.model\u0000".toByteArray()
        val theirs = AdbProtocol.generateMessage(AdbProtocol.A_OPEN, 3, 0, payload)
        assertArrayEquals(theirs.copyOfRange(0, 24), AdbWire.header(AdbWire.A_OPEN, 3, 0, payload))
        val connect = AdbProtocol.generateMessage(AdbProtocol.A_CNXN, 0x01000001, 256 * 1024, AdbProtocol.SYSTEM_IDENTITY_STRING_HOST)
        assertArrayEquals(
            connect.copyOfRange(0, 24),
            AdbWire.header(AdbWire.A_CNXN, AdbWire.VERSION, AdbWire.MAX_PAYLOAD, "host::\u0000".toByteArray())
        )
    }

    @Test
    fun publicKeyFormatMatches() {
        val pub = keys.public as RSAPublicKey
        assertArrayEquals(AndroidPubkey.encodeWithName(pub, "Pixel Tune"), AdbWire.encodePublicKey(pub, "Pixel Tune"))
        // And libadb decodes ours back to the same key.
        val base64 = AdbWire.encodePublicKey(pub, "x").toString(Charsets.UTF_8).substringBefore(' ')
        val decoded = AndroidPubkey.decode(org.bouncycastle.util.encoders.Base64.decode(base64))
        assertArrayEquals(pub.modulus.toByteArray(), decoded.modulus.toByteArray())
    }

    @Test
    fun signaturesMatch() {
        repeat(5) {
            val token = Random.nextBytes(20)
            assertArrayEquals(AndroidPubkey.adbAuthSign(keys.private, token), AdbWire.sign(keys.private, token))
        }
    }
}
