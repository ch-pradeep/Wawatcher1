package com.surveywatcher

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import kotlin.random.Random

class WatcherService : Service() {

    companion object {
        const val ACTION_START = "com.surveywatcher.START"
        const val ACTION_STOP = "com.surveywatcher.STOP"
        const val ACTION_CHECK_NOW = "com.surveywatcher.CHECK_NOW"
        const val ACTION_ALARM_CHECK = "com.surveywatcher.ALARM_CHECK"
        const val ALARM_REQUEST_CODE = 2001
        const val URL = "https://earn.attapoll.app/#projects"
    }

    private var checker: SurveyChecker? = null

    override fun onCreate() {
        super.onCreate()
        checker = SurveyChecker(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startForegroundCompat()
                scheduleNextCheck()
            }
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_CHECK_NOW -> {
                startForegroundCompat()
                checker?.runCheck()
            }
            ACTION_ALARM_CHECK -> {
                startForegroundCompat()
                checker?.runCheck()
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val notification = buildForegroundNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                MainActivity.NOTIF_ID_FOREGROUND,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(MainActivity.NOTIF_ID_FOREGROUND, notification)
        }
    }

    private fun buildForegroundNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, MainActivity.NOTIF_CHANNEL_LOW)
            .setContentTitle("SurveyWatcher running")
            .setContentText("Monitoring AttaPoll for new surveys")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun scheduleNextCheck() {
        val prefs = getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
        val minMs = prefs.getLong(MainActivity.KEY_MIN_SECONDS, 180L) * 1000L
        val maxMs = prefs.getLong(MainActivity.KEY_MAX_SECONDS, 300L) * 1000L
        val delay = Random.nextLong(minMs, maxMs + 1L)

        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, WatcherService::class.java).apply {
            action = ACTION_ALARM_CHECK
        }
        val pendingIntent = PendingIntent.getService(
            this, ALARM_REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val triggerAt = SystemClock.elapsedRealtime() + delay

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent)
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent)
        }
    }

    override fun onDestroy() {
        checker?.destroy()
        checker = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
