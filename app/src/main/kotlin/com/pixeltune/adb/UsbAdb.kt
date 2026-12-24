package com.pixeltune.adb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeoutException
import kotlin.coroutines.resume

/**
 * ADB over a USB cable, with this phone as the USB host and the other phone as the device. Uses the
 * same RSA key as wireless debugging; over USB the other phone shows "Allow USB debugging?" instead of
 * asking for a pairing code.
 */
class UsbAdb(context: Context) {
    private val app = context.applicationContext
    private val usb = app.getSystemService(UsbManager::class.java)
    private val keys by lazy { AdbKeys.loadOrCreate(app) }

    @Volatile
    private var client: AdbClient? = null

    val isConnected: Boolean get() = client?.isConnected == true

    /** A phone plugged in with USB debugging on, if any. */
    fun findPhone(): UsbDevice? = usb?.deviceList?.values?.firstOrNull { adbInterface(it) != null }

    /** Whether anything at all is plugged in, to tell "no cable" from "USB debugging is off". */
    fun anythingPlugged(): Boolean = usb?.deviceList?.isNotEmpty() == true

    fun hasPermission(device: UsbDevice) = usb?.hasPermission(device) == true

    /** Shows "Allow aTuneup to access …?" on this phone. Returns whether it was allowed. */
    suspend fun requestPermission(device: UsbDevice): Boolean {
        if (hasPermission(device)) return true
        val manager = usb ?: return false
        return suspendCancellableCoroutine { cont ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    runCatching { app.unregisterReceiver(this) }
                    if (cont.isActive) cont.resume(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                }
            }
            ContextCompat.registerReceiver(app, receiver, IntentFilter(ACTION_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED)
            cont.invokeOnCancellation { runCatching { app.unregisterReceiver(receiver) } }
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val intent = PendingIntent.getBroadcast(app, 0, Intent(ACTION_PERMISSION).setPackage(app.packageName), flags)
            manager.requestPermission(device, intent)
        }
    }

    /**
     * Opens the cable connection and authenticates. [onAwaitingApproval] runs if the other phone is
     * showing "Allow USB debugging?", so the screen can tell you to look at it.
     */
    suspend fun connect(device: UsbDevice, onAwaitingApproval: () -> Unit): String = withContext(Dispatchers.IO) {
        hangUpNow()
        val manager = usb ?: throw IOException("This device can't be in charge of a USB cable")
        val intf = adbInterface(device) ?: throw IOException("USB debugging isn't on on the other device")
        val connection = manager.openDevice(device) ?: throw IOException("Couldn't open the USB connection")
        if (!connection.claimInterface(intf, true)) {
            connection.close()
            throw IOException("Another app is using the USB connection")
        }
        val transport = UsbTransport(connection, intf)
        val newClient = AdbClient(transport, keys.privateKey, keys.certificate.publicKey as RSAPublicKey)
        newClient.onAwaitingApproval = onAwaitingApproval
        client = newClient
        // Long enough to find the phone and tap Allow.
        newClient.connect(timeoutMs = 90_000)
    }

    suspend fun shell(command: String, timeoutMs: Long = 5 * 60_000L): String =
        (client ?: throw IOException("Not connected")).shell(command, timeoutMs)

    suspend fun hangUp() = withContext(Dispatchers.IO) { hangUpNow() }

    private fun hangUpNow() {
        client?.close()
        client = null
    }

    /** The ADB interface: vendor class 0xFF, subclass 0x42, protocol 1, with bulk in and out. */
    private fun adbInterface(device: UsbDevice): UsbInterface? =
        (0 until device.interfaceCount).map(device::getInterface).firstOrNull {
            it.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC && it.interfaceSubclass == 0x42 &&
                it.interfaceProtocol == 1 && bulk(it, UsbConstants.USB_DIR_IN) != null &&
                bulk(it, UsbConstants.USB_DIR_OUT) != null
        }

    private class UsbTransport(private val connection: UsbDeviceConnection, private val intf: UsbInterface) :
        AdbClient.Transport {
        private val outEndpoint = bulk(intf, UsbConstants.USB_DIR_OUT)!!
        private val inEndpoint = bulk(intf, UsbConstants.USB_DIR_IN)!!
        private val request = UsbRequest().apply { initialize(connection, inEndpoint) }
        private val inBuffer = ByteBuffer.allocate(MAX_TRANSFER)

        @Volatile
        private var closed = false

        override fun write(bytes: ByteArray) {
            var offset = 0
            while (offset < bytes.size) {
                val length = minOf(MAX_TRANSFER, bytes.size - offset)
                val sent = connection.bulkTransfer(outEndpoint, bytes, offset, length, WRITE_TIMEOUT_MS)
                if (sent < 0) throw IOException("Couldn't send to the device over USB")
                offset += sent
            }
            // A transfer that fills whole packets needs an empty one after it to mark its end.
            if (bytes.isNotEmpty() && bytes.size % outEndpoint.maxPacketSize == 0) {
                connection.bulkTransfer(outEndpoint, ByteArray(0), 0, WRITE_TIMEOUT_MS)
            }
        }

        override fun read(buffer: ByteArray): Int {
            inBuffer.clear()
            if (!request.queue(inBuffer)) return -1
            while (true) {
                if (closed) { request.cancel(); return -1 }
                val done = try {
                    connection.requestWait(500)
                } catch (_: TimeoutException) {
                    continue
                } catch (_: Exception) {
                    return -1
                } ?: return -1
                if (done !== request) continue
                val n = minOf(inBuffer.position(), buffer.size)
                inBuffer.flip()
                inBuffer.get(buffer, 0, n)
                return n
            }
        }

        override fun close() {
            closed = true
            runCatching { connection.releaseInterface(intf) }
            runCatching { connection.close() }
        }
    }

    companion object {
        private const val ACTION_PERMISSION = "com.pixeltune.USB_PERMISSION"
        private const val MAX_TRANSFER = 16 * 1024
        private const val WRITE_TIMEOUT_MS = 5_000

        private fun bulk(intf: UsbInterface, direction: Int): UsbEndpoint? =
            (0 until intf.endpointCount).map(intf::getEndpoint)
                .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == direction }

        @Volatile
        private var instance: UsbAdb? = null

        fun get(context: Context): UsbAdb = instance ?: synchronized(this) {
            instance ?: UsbAdb(context).also { instance = it }
        }
    }
}
