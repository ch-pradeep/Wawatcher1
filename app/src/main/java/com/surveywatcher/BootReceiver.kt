package com.surveywatcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = context.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
            if (prefs.getBoolean(MainActivity.KEY_ENABLED, false)) {
                val serviceIntent = Intent(context, WatcherService::class.java).apply {
                    action = WatcherService.ACTION_START
                }
                context.startForegroundService(serviceIntent)
            }
        }
    }
}
