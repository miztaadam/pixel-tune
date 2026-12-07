package com.pixeltune.adb

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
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
        setTimeout(15, TimeUnit.SECONDS)
    }

    override fun getPrivateKey(): PrivateKey = keys.privateKey
    override fun getCertificate(): Certificate = keys.certificate
    override fun getDeviceName(): String = "Pixel Tune"

    suspend fun pairWith(host: String, port: Int, code: String) = withContext(Dispatchers.IO) {
        pair(host, port, code.trim())
    }

    suspend fun connectTo(host: String, port: Int): Boolean = withContext(Dispatchers.IO) {
        if (isConnected) runCatching { disconnect() }
        connect(host, port)
    }

    suspend fun hangUp() = withContext(Dispatchers.IO) {
        // Not close(): that destroys the private key, which must survive for the next connection.
        runCatching { disconnect() }
    }

    /** Runs [command] in the other phone's shell and returns everything it printed. */
    suspend fun shell(command: String): String = withContext(Dispatchers.IO) {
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

    companion object {
        @Volatile
        private var instance: RemoteAdb? = null

        fun get(context: Context): RemoteAdb = instance ?: synchronized(this) {
            instance ?: RemoteAdb(AdbKeys.loadOrCreate(context.applicationContext)).also { instance = it }
        }
    }
}
