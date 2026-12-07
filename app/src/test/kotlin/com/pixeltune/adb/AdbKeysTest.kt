package com.pixeltune.adb

import android.app.Application
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.security.Signature
import java.security.cert.X509Certificate

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AdbKeysTest {

    @Test
    fun createsAKeyThatMatchesItsCertificateAndSurvivesARestart() {
        val context = RuntimeEnvironment.getApplication()
        val first = AdbKeys.loadOrCreate(context)
        val cert = first.certificate as X509Certificate
        assertEquals("CN=Pixel Tune", cert.subjectX500Principal.name)
        cert.checkValidity()

        // The private key signs what the certificate's public key verifies.
        val data = "pair".toByteArray()
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(first.privateKey); update(data); sign()
        }
        val ok = Signature.getInstance("SHA256withRSA").run {
            initVerify(cert.publicKey); update(data); verify(signature)
        }
        assertEquals(true, ok)

        // Loading again returns the same key, so his phone keeps recognising this one.
        val second = AdbKeys.loadOrCreate(context)
        assertArrayEquals(first.privateKey.encoded, second.privateKey.encoded)
        assertArrayEquals(first.certificate.encoded, second.certificate.encoded)
    }
}
