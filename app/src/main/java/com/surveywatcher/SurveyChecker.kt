package com.surveywatcher

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class SurveyChecker(private val context: Context) {

    private val prefs = context.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private val checking = AtomicBoolean(false)
    private var timeoutRunnable: Runnable? = null
    private var resultDelivered = false

    private val durationRegex = Regex("""\b\d+\s*mins?\b""", RegexOption.IGNORE_CASE)
    private val balanceRegex = Regex("""(US\$|P|L|£|€|\$)\s*\d+[.,]\d{2}""")

    @SuppressLint("SetJavaScriptEnabled")
    fun runCheck() {
        if (!checking.compareAndSet(false, true)) return
        resultDelivered = false

        handler.post {
            val bridge = object {
                @JavascriptInterface
                fun onContentReady(text: String) {
                    if (resultDelivered) return
                    resultDelivered = true
                    timeoutRunnable?.let { handler.removeCallbacks(it) }
                    handler.post { processText(text) }
                }

                @JavascriptInterface
                fun onContentTimeout() {
                    if (resultDelivered) return
                    resultDelivered = true
                    timeoutRunnable?.let { handler.removeCallbacks(it) }
                    handler.post { finishWithStatus("timeout") }
                }
            }

            val wv = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(bridge, "AndroidBridge")

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        CookieManager.getInstance().flush()
                        injectPollingScript()
                    }
                }
            }
            webView = wv

            timeoutRunnable = Runnable {
                if (!resultDelivered) {
                    resultDelivered = true
                    finishWithStatus("timeout")
                }
            }
            handler.postDelayed(timeoutRunnable!!, 45_000L)

            wv.loadUrl(WatcherService.URL)
        }
    }

    private fun injectPollingScript() {
        val js = """
            (function() {
                var attempts = 0;
                var maxAttempts = 80;
                var timer = setInterval(function() {
                    attempts++;
                    try {
                        var text = (document.body && document.body.innerText) ? document.body.innerText : "";
                        var trimmed = text.trim();
                        var stillLoading = trimmed.length < 50 || trimmed.toLowerCase().indexOf("loading") === 0;
                        if (!stillLoading) {
                            clearInterval(timer);
                            window.AndroidBridge.onContentReady(text);
                            return;
                        }
                    } catch (e) {}
                    if (attempts >= maxAttempts) {
                        clearInterval(timer);
                        try { window.AndroidBridge.onContentTimeout(); } catch (e) {}
                    }
                }, 500);
            })();
        """.trimIndent()

        handler.postDelayed({
            webView?.evaluateJavascript(js, null)
        }, 1500L)
    }

    private fun processText(text: String) {
        val trimmed = text.trim()
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        prefs.edit().putString(MainActivity.KEY_LAST_CHECK, now).apply()

        if (trimmed.length < 50) {
            finishWithStatus("loading")
            return
        }

        val lines = trimmed.lines()
        val durationLines = lines.filter {
            durationRegex.containsMatchIn(it) && !balanceRegex.containsMatchIn(it)
        }

        if (durationLines.isEmpty()) {
            val lower = trimmed.lowercase()
            val loggedOut = lower.contains("sign in") || lower.contains("log in") || lower.contains("login")
            if (loggedOut) {
                handleLoggedOut()
            } else {
                finishWithStatus("no surveys found")
            }
            return
        }

        val signatures = durationLines
            .map { it.replace(Regex("\\s+"), " ").trim().lowercase() }
            .sorted()

        val previous = prefs.getString(MainActivity.KEY_SNAPSHOT, "") ?: ""
        val newSnapshot = signatures.joinToString("\n")

        if (newSnapshot != previous) {
            prefs.edit().putString(MainActivity.KEY_SNAPSHOT, newSnapshot).apply()
            if (previous.isNotEmpty()) {
                fireNewSurveyAlert(signatures)
            } else {
                prefs.edit().putString(MainActivity.KEY_LAST_ALERT, "baseline set at $now").apply()
            }
        }

        prefs.edit().putString(
            MainActivity.KEY_LAST_MATCH,
            signatures.joinToString("; ").take(200)
        ).apply()
        finishWithStatus("matched ${signatures.size} entries")
    }

    private fun handleLoggedOut() {
        val alerted = prefs.getBoolean(MainActivity.KEY_LOGGED_OUT_ALERTED, false)
        if (!alerted) {
            prefs.edit().putBoolean(MainActivity.KEY_LOGGED_OUT_ALERTED, true).apply()
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notification = NotificationCompat.Builder(context, MainActivity.NOTIF_CHANNEL_LOW)
                .setContentTitle("Session expired")
                .setContentText("Sign in again in SurveyWatcher")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            nm.notify(MainActivity.NOTIF_ID_LOGGED_OUT, notification)
        }
        finishWithStatus("logged out")
    }

    private fun fireNewSurveyAlert(signatures: List<String>) {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        prefs.edit().putString(
            MainActivity.KEY_LAST_ALERT,
            "alert at $now (${signatures.size} entries)"
        ).apply()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openIntent = PendingIntent.getActivity(
            context, 0,
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse(WatcherService.URL)),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, MainActivity.NOTIF_CHANNEL_HIGH)
            .setContentTitle("New survey available!")
            .setContentText(signatures.first().take(80))
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .build()
        nm.notify(MainActivity.NOTIF_ID_ALERT, notification)
    }

    private fun finishWithStatus(status: String) {
        prefs.edit().putString(
            MainActivity.KEY_LAST_CHECK,
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()) + " ($status)"
        ).apply()
        CookieManager.getInstance().flush()
        cleanup()
        checking.set(false)
    }

    private fun cleanup() {
        handler.post {
            webView?.let { wv ->
                wv.loadUrl("about:blank")
                wv.stopLoading()
                wv.setWebViewClient(null)
                wv.destroy()
            }
            webView = null
        }
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        cleanup()
        checking.set(false)
    }
}
