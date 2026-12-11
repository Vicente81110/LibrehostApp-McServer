package com.librehost.app

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        window.statusBarColor = 0xFF161B22.toInt()
        window.navigationBarColor = 0xFF0D1117.toInt()

        web = WebView(this)
        web.setBackgroundColor(0xFF0D1117.toInt())
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(applicationContext), "Android")
        setContentView(web)
        web.loadUrl("file:///android_asset/setup.html")
    }

    class Bridge(private val ctx: Context) {
        @JavascriptInterface
        fun getState(): String = RuntimeState.toJson()

        @JavascriptInterface
        fun start() {
            if (RuntimeState.running) return
            RuntimeState.running = true
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, RuntimeService::class.java))
            } catch (e: Exception) {
                RuntimeState.running = false
                RuntimeState.error = "No se pudo iniciar el servicio: ${e.message}"
            }
        }

        @JavascriptInterface
        fun reset() {
            if (RuntimeState.running) return
            Thread { RuntimeInstaller.reset(ctx) }.start()
        }

        @JavascriptInterface
        fun setCompat(v: Boolean) {
            RuntimeState.compat = v
        }

        @JavascriptInterface
        fun copyLog() {
            Handler(Looper.getMainLooper()).post {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("librehost-log", RuntimeState.fullLog()))
            }
        }
    }
}
