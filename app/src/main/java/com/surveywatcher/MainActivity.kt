package com.surveywatcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var statusLog: TextView
    private lateinit var btnToggle: Button
    private lateinit var btnCheckNow: Button
    private lateinit var btnSignIn: Button
    private lateinit var etMinSeconds: EditText
    private lateinit var etMaxSeconds: EditText
    private lateinit var etPostLoadDelay: EditText
    private var previewMode = false

    companion object {
        const val PREFS = "survey_watcher_prefs"
        const val KEY_ENABLED = "enabled"
        const val KEY_MIN_SECONDS = "min_seconds"
        const val KEY_MAX_SECONDS = "max_seconds"
        const val KEY_POST_LOAD_DELAY = "post_load_delay"
        const val KEY_LAST_CHECK = "last_check"
        const val KEY_LAST_MATCH = "last_match"
        const val KEY_LAST_ALERT = "last_alert"
        const val KEY_SNAPSHOT = "snapshot"
        const val KEY_LOGGED_OUT_ALERTED = "logged_out_alerted"
        const val NOTIF_CHANNEL_LOW = "watcher_low"
        const val NOTIF_CHANNEL_HIGH = "watcher_high"
        const val NOTIF_ID_FOREGROUND = 1001
        const val NOTIF_ID_ALERT = 1002
        const val NOTIF_ID_LOGGED_OUT = 1003
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        scroll.addView(root)

        val tvTitle = TextView(this).apply {
            text = "SurveyWatcher"
            textSize = 22f
            setPadding(0, 0, 0, 16)
        }
        root.addView(tvTitle)

        btnSignIn = Button(this).apply {
            text = "Sign In / Preview"
            setOnClickListener { togglePreviewMode() }
        }
        root.addView(btnSignIn)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    CookieManager.getInstance().flush()
                    if (previewMode) {
                        appendLog("Preview loaded: ${url ?: "unknown"}")
                    }
                }
            }
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                600
            )
        }
        root.addView(webView)

        btnToggle = Button(this).apply {
            text = if (isEnabled()) "Stop Monitoring" else "Start Monitoring"
            setOnClickListener { toggleMonitoring() }
        }
        root.addView(btnToggle)

        btnCheckNow = Button(this).apply {
            text = "Check Now"
            setOnClickListener {
                if (!isEnabled()) {
                    appendLog("Start monitoring first.")
                } else {
                    val intent = Intent(this@MainActivity, WatcherService::class.java).apply {
                        action = WatcherService.ACTION_CHECK_NOW
                    }
                    startForegroundService(intent)
                }
            }
        }
        root.addView(btnCheckNow)

        root.addView(TextView(this).apply { text = "Min interval (seconds)" })
        etMinSeconds = EditText(this).apply {
            hint = "180"
            setText(getPrefs().getLong(KEY_MIN_SECONDS, 180L).toString())
        }
        root.addView(etMinSeconds)

        root.addView(TextView(this).apply { text = "Max interval (seconds)" })
        etMaxSeconds = EditText(this).apply {
            hint = "300"
            setText(getPrefs().getLong(KEY_MAX_SECONDS, 300L).toString())
        }
        root.addView(etMaxSeconds)

        root.addView(TextView(this).apply { text = "Post-load wait (seconds)" })
        etPostLoadDelay = EditText(this).apply {
            hint = "10"
            setText(getPrefs().getLong(KEY_POST_LOAD_DELAY, 10L).toString())
        }
        root.addView(etPostLoadDelay)

        val btnSaveSettings = Button(this).apply {
            text = "Save Settings"
            setOnClickListener {
                val min = etMinSeconds.text.toString().toLongOrNull() ?: 180L
                val max = etMaxSeconds.text.toString().toLongOrNull() ?: 300L
                val delay = etPostLoadDelay.text.toString().toLongOrNull() ?: 10L
                getPrefs().edit()
                    .putLong(KEY_MIN_SECONDS, min.coerceAtLeast(60L))
                    .putLong(KEY_MAX_SECONDS, max.coerceAtLeast(min.coerceAtLeast(60L)))
                    .putLong(KEY_POST_LOAD_DELAY, delay.coerceAtLeast(1L))
                    .apply()
                appendLog("Settings saved: min=${min}s max=${max}s delay=${delay}s")
            }
        }
        root.addView(btnSaveSettings)

        val btnPermissions = Button(this).apply {
            text = "Request Permissions"
            setOnClickListener { requestAllPermissions() }
        }
        root.addView(btnPermissions)

        val btnBattery = Button(this).apply {
            text = "Request Battery Exemption"
            setOnClickListener { requestBatteryExemption() }
        }
        root.addView(btnBattery)

        statusLog = TextView(this).apply {
            text = buildStatusText()
            textSize = 12f
            setPadding(0, 16, 0, 0)
        }
        root.addView(statusLog)

        setContentView(scroll)
        createNotificationChannels()
    }

    private fun getPrefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun isEnabled() = getPrefs().getBoolean(KEY_ENABLED, false)

    private fun buildStatusText(): String {
        val prefs = getPrefs()
        val lastCheck = prefs.getString(KEY_LAST_CHECK, "never")
        val lastMatch = prefs.getString(KEY_LAST_MATCH, "—")
        val lastAlert = prefs.getString(KEY_LAST_ALERT, "—")
        return """
            Status:
            Last check: $lastCheck
            Last match: $lastMatch
            Last alert: $lastAlert
        """.trimIndent()
    }

    private fun appendLog(msg: String) {
        val prefs = getPrefs()
        val log = prefs.getString("log", "") ?: ""
        val newLog = "$msg\n$log".take(2000)
        prefs.edit().putString("log", newLog).apply()
        statusLog.text = "$msg\n\n${buildStatusText()}"
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun togglePreviewMode() {
        previewMode = !previewMode
        if (previewMode) {
            webView.visibility = View.VISIBLE
            btnSignIn.text = "Hide Preview"
            webView.loadUrl("https://earn.attapoll.app/#projects")
            appendLog("Preview opened. Log in manually, then hide preview.")
        } else {
            webView.visibility = View.GONE
            btnSignIn.text = "Sign In / Preview"
            CookieManager.getInstance().flush()
            appendLog("Preview hidden. Cookies flushed.")
        }
    }

    private fun toggleMonitoring() {
        val enabled = isEnabled()
        if (!enabled) {
            getPrefs().edit().putBoolean(KEY_ENABLED, true).apply()
            btnToggle.text = "Stop Monitoring"
            val intent = Intent(this, WatcherService::class.java).apply {
                action = WatcherService.ACTION_START
            }
            startForegroundService(intent)
            appendLog("Monitoring started.")
        } else {
            getPrefs().edit().putBoolean(KEY_ENABLED, false).apply()
            btnToggle.text = "Start Monitoring"
            val intent = Intent(this, WatcherService::class.java).apply {
                action = WatcherService.ACTION_STOP
            }
            startService(intent)
            appendLog("Monitoring stopped.")
        }
    }

    private fun requestAllPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                100
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!am.canScheduleExactAlarms()) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
            }
        }
    }

    private fun requestBatteryExemption() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            }
        }
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val low = android.app.NotificationChannel(
                NOTIF_CHANNEL_LOW,
                "Watcher Status",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(low)

            val high = android.app.NotificationChannel(
                NOTIF_CHANNEL_HIGH,
                "Survey Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
                enableLights(true)
            }
            nm.createNotificationChannel(high)
        }
    }

    override fun onResume() {
        super.onResume()
        btnToggle.text = if (isEnabled()) "Stop Monitoring" else "Start Monitoring"
        statusLog.text = buildStatusText()
    }
}
