package com.pixeltune.self

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.pixeltune.R
import com.pixeltune.adb.Discovery
import com.pixeltune.adb.FoundService
import com.pixeltune.adb.RemoteAdb
import com.pixeltune.ui.MainActivity
import com.pixeltune.ui.ThisDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pairs this phone with itself, for a self tune-up. Android only shows the pairing code while its
 * "Pair device with pairing code" pop-up is open, and that closes if the user switches apps. So
 * this runs in the background while they're in Settings, finds the pairing service, and lets them
 * type the code straight into a notification.
 */
class SelfPairService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var discovery: Discovery? = null
    private var watch: Job? = null
    private var timeout: Job? = null
    private var pairingPort: Int? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CODE -> {
                val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString()
                    ?.filter(Char::isDigit).orEmpty()
                val port = intent.getIntExtra(EXTRA_PORT, 0)
                if (code.length == 6 && port > 0) pair(port, code)
                else show(askForCode(port, "Type the 6-digit code shown on screen."))
            }
            ACTION_STOP -> finish()
            else -> begin()
        }
        return START_NOT_STICKY
    }

    private fun begin() {
        createChannel()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, waiting(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        )
        if (discovery == null) {
            val d = Discovery(this, ownOnly = true).also { discovery = it }
            d.start()
            watch = scope.launch {
                d.found.collect { found ->
                    val pairing = found.firstOrNull { it.kind == FoundService.Kind.PAIRING }
                    if (pairing?.port != pairingPort) {
                        pairingPort = pairing?.port
                        show(if (pairing != null) askForCode(pairing.port, null) else waiting())
                    }
                }
            }
        }
        // Don't wait around for ever if they never get to the pairing screen.
        timeout?.cancel()
        timeout = scope.launch {
            delay(TIMEOUT_MS)
            finish()
        }
    }

    private fun pair(port: Int, code: String) {
        show(progress("Pairing…"))
        scope.launch {
            val result = runCatching { RemoteAdb.get(this@SelfPairService).pairWith(Discovery.LOCALHOST, port, code) }
            result.exceptionOrNull()?.let { Log.w(TAG, "Pairing failed", it) }
            if (result.isSuccess) {
                SelfPairing.setPaired(this@SelfPairService, true)
                stopLooking()
                val done = base()
                    .setContentTitle("Paired")
                    .setContentText("Go back to aTuneup to start the tune-up.")
                    .setContentIntent(openApp())
                    .setAutoCancel(true)
                    .setOngoing(false)
                    .build()
                ServiceCompat.stopForeground(this@SelfPairService, ServiceCompat.STOP_FOREGROUND_DETACH)
                show(done)
                stopSelf()
            } else {
                show(askForCode(port, "That code didn't work. Check it's still on screen and try again."))
            }
        }
    }

    private fun stopLooking() {
        watch?.cancel()
        timeout?.cancel()
        discovery?.stop()
        discovery = null
    }

    private fun finish() {
        stopLooking()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopLooking()
        scope.cancel()
        super.onDestroy()
    }

    // ---- Notifications ----

    private fun base() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_tune)
        .setColor(0xFF30D158.toInt())
        .setCategory(NotificationCompat.CATEGORY_STATUS)
        .setOnlyAlertOnce(true)

    private fun waiting(): Notification = base()
        .setContentTitle("Waiting for a pairing code")
        .setContentText("In Wireless debugging, tap Pair device with pairing code.")
        .setStyle(
            NotificationCompat.BigTextStyle().bigText(
                "In Developer options → Wireless debugging, tap Pair device with pairing code. " +
                    "Then type the code here, without leaving that screen."
            )
        )
        .setOngoing(true)
        .setContentIntent(openApp())
        .addAction(0, "Cancel", service(ACTION_STOP, 0, mutable = false))
        .build()

    private fun askForCode(port: Int, problem: String?): Notification {
        val input = RemoteInput.Builder(KEY_CODE).setLabel("6-digit code").build()
        val action = NotificationCompat.Action.Builder(0, "Enter code", service(ACTION_CODE, port, mutable = true))
            .addRemoteInput(input)
            .setAllowGeneratedReplies(false)
            .build()
        return base()
            .setContentTitle(problem?.let { "Try the code again" } ?: "Enter the pairing code")
            .setContentText(problem ?: "Tap Enter code and type the 6 digits shown on screen.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .addAction(action)
            .addAction(0, "Cancel", service(ACTION_STOP, 0, mutable = false))
            .build()
    }

    private fun progress(text: String): Notification = base()
        .setContentTitle(text)
        .setProgress(0, 0, true)
        .setOngoing(true)
        .build()

    private fun show(notification: Notification) {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification) }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun service(action: String, port: Int, mutable: Boolean): PendingIntent = PendingIntent.getService(
        this, action.hashCode(),
        Intent(this, SelfPairService::class.java).setAction(action).putExtra(EXTRA_PORT, port),
        // Typed replies are added to the intent, so that one has to be mutable.
        (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE) or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL, "Pairing with this ${ThisDevice.form(this).noun}", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Where to type the wireless debugging pairing code"
            setSound(null, null)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "aTuneupPair"
        private const val CHANNEL = "pairing"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_CODE = "com.pixeltune.PAIR_CODE"
        private const val ACTION_STOP = "com.pixeltune.PAIR_STOP"
        private const val KEY_CODE = "code"
        private const val EXTRA_PORT = "port"
        private const val TIMEOUT_MS = 10 * 60_000L

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, SelfPairService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, SelfPairService::class.java).setAction(ACTION_STOP))
        }
    }
}

/** Whether this phone has paired with itself, so reconnecting needs only Wireless debugging on. */
object SelfPairing {
    private const val KEY = "self_paired"
    private fun prefs(context: Context) = context.getSharedPreferences("devices", Context.MODE_PRIVATE)
    fun isPaired(context: Context) = prefs(context).getBoolean(KEY, false)
    fun setPaired(context: Context, paired: Boolean) = prefs(context).edit().putBoolean(KEY, paired).apply()
}
