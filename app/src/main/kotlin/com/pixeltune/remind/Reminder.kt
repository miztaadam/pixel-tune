package com.pixeltune.remind

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.pixeltune.R
import com.pixeltune.tune.History
import com.pixeltune.tune.ReminderRule
import com.pixeltune.ui.MainActivity
import com.pixeltune.ui.ThisDevice
import java.util.concurrent.TimeUnit

/**
 * An optional nudge, once a month, to tune this phone up again. Checked about once a day; the
 * notification opens aTuneup ready to tune this phone.
 */
object Reminder {

    private const val PREFS = "reminder"
    private const val WORK = "monthly-reminder"
    private const val CHANNEL = "reminder"
    private const val NOTIFICATION_ID = 2

    fun isOn(context: Context): Boolean = prefs(context).getBoolean("on", false)

    fun set(context: Context, on: Boolean) {
        val work = WorkManager.getInstance(context)
        if (on) {
            prefs(context).edit().putBoolean("on", true).putLong("enabled_at", System.currentTimeMillis()).apply()
            val check = PeriodicWorkRequestBuilder<CheckWorker>(1, TimeUnit.DAYS).build()
            work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, check)
        } else {
            prefs(context).edit().putBoolean("on", false).apply()
            work.cancelUniqueWork(WORK)
        }
    }

    /** Whether notifications can be shown at all; Android 13 and newer ask first. */
    fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    internal fun checkNow(context: Context) {
        val prefs = prefs(context)
        if (!prefs.getBoolean("on", false)) return
        val history = History.decode(context.getSharedPreferences("history", Context.MODE_PRIVATE).getString("items", null))
        val lastSelf = history.firstOrNull { it.self }?.atMs
        val now = System.currentTimeMillis()
        val lastReminded = prefs.getLong("last_reminded", 0L).takeIf { it > 0 }
        if (!ReminderRule.due(now, lastSelf, prefs.getLong("enabled_at", now), lastReminded)) return
        if (!canNotify(context)) return
        notify(context)
        prefs.edit().putLong("last_reminded", now).apply()
    }

    private fun notify(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Monthly tune-up reminder", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TUNE_SELF, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_tune)
            .setContentTitle("Time for a tune-up")
            .setContentText("It's been a month. A quick tune-up keeps this ${ThisDevice.form(context).noun} quick.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    class CheckWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
        override fun doWork(): Result {
            checkNow(applicationContext)
            return Result.success()
        }
    }
}
