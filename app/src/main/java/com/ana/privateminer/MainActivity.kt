package com.ana.privateminer

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var web: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.setBackgroundColor(0xFF030504.toInt())
        web.settings.javaScriptEnabled = true
        // El panel es local: se bloquea cualquier navegación
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
        }
        web.addJavascriptInterface(Bridge(), "App")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onDestroy() { web.destroy(); super.onDestroy() }

    inner class Bridge {
        private val store = Store.get(this@MainActivity)

        @JavascriptInterface
        fun state(): String {
            Thread { runCatching { store.pollPool() } }.start()
            val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))!!
            val memory = ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
            return store.history()
                .put("status", MiningService.status).put("live", MiningService.live).put("pool", store.pool)
                .put("cfg", store.config())
                .put("temp", battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0)
                .put("battery", battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
                .put("charging", battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
                .put("cores", Runtime.getRuntime().availableProcessors())
                .put("ramGb", memory.totalMem / 1e9)
                .put("log", synchronized(MiningService.log) { JSONArray(MiningService.log.toList()) })
                .toString()
        }

        @JavascriptInterface
        fun save(json: String): String = try {
            store.save(JSONObject(json)); ""
        } catch (e: Exception) { e.message ?: "Datos no válidos" }

        @JavascriptInterface
        fun command(action: String): String {
            if (action == MiningService.START && !store.config().getBoolean("consent")) return "Acepta primero el aviso de minería"
            if (action == MiningService.START && store.config().getString("address").isEmpty()) return "Guarda primero tu dirección en Wallet"
            if (action != MiningService.START && MiningService.status == "DETENIDA") return ""
            val intent = Intent(this@MainActivity, MiningService::class.java).setAction(action)
            startForegroundService(intent)
            return ""
        }

        @JavascriptInterface
        fun batterySettings() {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        @JavascriptInterface
        fun openTx(hash: String) {
            if (Regex("^[0-9a-fA-F]{64}$").matches(hash))
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://xmrchain.net/tx/$hash")))
        }
    }
}
