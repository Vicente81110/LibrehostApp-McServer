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
        web.addJavascriptInterface(Bridge(applicationContext) { runOnUiThread { loadUi() } }, "Android")
        setContentView(web)
        loadUi()
    }

    /** Interfaz incluida en el APK, o (modo desarrollo) un HTML descargado de una URL. */
    private fun loadUi() {
        val url = getSharedPreferences("lh", MODE_PRIVATE).getString("devUrl", "") ?: ""
        if (url.isEmpty()) {
            web.loadUrl("file:///android_asset/setup.html")
            return
        }
        Thread {
            try {
                val html = RuntimeInstaller.httpText(url)
                runOnUiThread { web.loadDataWithBaseURL("https://librehost.local/", html, "text/html", "utf-8", null) }
            } catch (e: Exception) {
                runOnUiThread { web.loadUrl("file:///android_asset/setup.html") }
            }
        }.start()
    }

    class Bridge(private val ctx: Context, private val reload: () -> Unit) {
        // ---------------- instalación
        @JavascriptInterface
        fun getState(): String {
            RuntimeState.refreshFromDisk(ctx)
            return RuntimeState.toJson()
        }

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
            if (RuntimeState.running || ServerManager.status != "stopped") return
            Thread { RuntimeInstaller.reset(ctx) }.start()
        }

        @JavascriptInterface
        fun setCompat(v: Boolean) { RuntimeState.compat = v }

        @JavascriptInterface
        fun copyLog() = copyText(RuntimeState.fullLog())

        @JavascriptInterface
        fun copyText(t: String) {
            Handler(Looper.getMainLooper()).post {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("librehost", t))
            }
        }

        // ---------------- servidor
        @JavascriptInterface fun srvState(): String = ServerManager.toJson(ctx)
        @JavascriptInterface fun srvVersions() = ServerManager.loadVersions()
        @JavascriptInterface fun srvDownload(v: String) = ServerManager.download(ctx, v)
        @JavascriptInterface fun srvEula(v: Boolean) = ServerManager.setEula(ctx, v)
        @JavascriptInterface fun srvStart(ram: Int) = ServerManager.start(ctx, ram)
        @JavascriptInterface fun srvStop() = ServerManager.stop()
        @JavascriptInterface fun srvKill() = ServerManager.kill()
        @JavascriptInterface fun srvCmd(c: String) = ServerManager.command(c)

        // ---------------- modo desarrollo (interfaz desde una URL, sin recompilar)
        @JavascriptInterface
        fun devGet(): String =
            ctx.getSharedPreferences("lh", Context.MODE_PRIVATE).getString("devUrl", "") ?: ""

        @JavascriptInterface
        fun devSet(url: String) {
            ctx.getSharedPreferences("lh", Context.MODE_PRIVATE).edit().putString("devUrl", url.trim()).apply()
            reload()
        }

        @JavascriptInterface
        fun reloadUi() = reload()
    }
}
