package com.ana.privateminer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.IBinder
import android.os.PowerManager
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class MiningService : Service() {
    companion object {
        const val START = "start"
        const val PAUSE = "pause"
        const val STOP = "stop"
        @Volatile var status = "DETENIDA"
        @Volatile var live = JSONObject()
        val log = ArrayDeque<String>()
        fun addLog(line: String) = synchronized(log) { log.addLast(line); while (log.size > 40) log.removeFirst() }
    }

    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var process: Process? = null
    private var userPaused = false
    private var hot = false
    private var port = 0
    private var token = ""
    private var startedAt = 0L
    private var retryAt = 0L
    private var lastTick = 0L
    private var activeConfig = ""
    private lateinit var wakeLock: PowerManager.WakeLock
    // Despierta la revisión cuando cambia la batería, la temperatura o el cargador, también con la pantalla apagada
    private val powerEvents = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            runCatching { worker.execute { runCatching { tick() } } }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "miner:run")
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("mining", "Minería", NotificationManager.IMPORTANCE_LOW))
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(powerEvents, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(powerEvents, filter)
        worker.scheduleWithFixedDelay({ runCatching { tick() }.onFailure { addLog("Error: ${it.message}") } }, 1, 3, TimeUnit.SECONDS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification("Preparando…"))
        when (intent?.action) {
            START -> worker.execute { userPaused = false; retryAt = 0; runCatching { tick() } }
            PAUSE -> worker.execute { userPaused = true; kill(); if (wakeLock.isHeld) wakeLock.release(); setStatus("PAUSADA") }
            else -> { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(powerEvents) }
        worker.shutdownNow()
        worker.awaitTermination(5, TimeUnit.SECONDS)
        kill()
        if (wakeLock.isHeld) wakeLock.release()
        status = "DETENIDA"
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, MiningService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val toggle = PendingIntent.getService(this, 2, Intent(this, MiningService::class.java)
            .setAction(if (userPaused) START else PAUSE), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "mining").setSmallIcon(R.drawable.icon).setContentTitle("Private Miner")
            .setContentText(text).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, if (userPaused) "Reanudar" else "Pausar", toggle).build())
            .addAction(Notification.Action.Builder(null, "Detener", stop).build()).build()
    }

    private fun setStatus(s: String) {
        if (status != s) getSystemService(NotificationManager::class.java).notify(1, notification(s))
        status = s
    }

    private fun tick() {
        val store = Store.get(this)
        val c = store.config()
        val now = System.currentTimeMillis()
        val elapsed = ((now - lastTick) / 1000.0).coerceIn(0.0, 10.0)
        lastTick = now

        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))!!
        val temp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val thermal = getSystemService(PowerManager::class.java).currentThermalStatus
        val limit = c.getInt("maxTemp")
        if (temp >= limit || thermal >= PowerManager.THERMAL_STATUS_SEVERE) hot = true
        else if (temp <= limit - 3 && thermal <= PowerManager.THERMAL_STATUS_LIGHT) hot = false

        val blocked = when {
            userPaused -> "PAUSADA"
            hot -> "PAUSADA: TEMPERATURA"
            c.getBoolean("onlyCharging") && !plugged -> "PAUSADA: CONECTA EL CARGADOR"
            !plugged && level < c.getInt("minBattery") -> "PAUSADA: BATERÍA BAJA"
            else -> null
        }
        if (blocked != null) {
            kill(); setStatus(blocked)
            // En pausa no se mantiene la CPU despierta; los cambios de batería o cargador reactivan la revisión
            if (wakeLock.isHeld) wakeLock.release()
            return
        }
        wakeLock.acquire(10 * 60 * 1000L)

        if (process != null && engineKey(c) != activeConfig) kill()
        if (process?.isAlive == false) {
            addLog("El motor se cerró (código ${process?.exitValue()}). Reintento en 30 s.")
            process = null; live = JSONObject(); retryAt = now + 30_000
        }
        if (process == null) {
            setStatus("CONECTANDO")
            if (now >= retryAt) launch(c)
            return
        }

        val summary = runCatching {
            val h = URL("http://127.0.0.1:$port/2/summary").openConnection() as HttpURLConnection
            h.setRequestProperty("Authorization", "Bearer $token")
            h.connectTimeout = 2000; h.readTimeout = 2000
            try { JSONObject(h.inputStream.bufferedReader().use { it.readText() }) } finally { h.disconnect() }
        }.getOrNull()
        if (summary == null) { live = JSONObject(); setStatus("CONECTANDO"); return }

        val results = summary.getJSONObject("results")
        val rates = summary.getJSONObject("hashrate").getJSONArray("total")
        val hr = (0 until rates.length()).firstOrNull { !rates.isNull(it) }?.let { rates.getDouble(it) } ?: 0.0
        val connected = (summary.optJSONObject("connection")?.optLong("uptime") ?: 0) > 0
        live = JSONObject().put("hr", hr).put("accepted", results.optInt("shares_good"))
            .put("rejected", results.optInt("shares_total") - results.optInt("shares_good"))
            .put("uptime", (now - startedAt) / 1000)
        setStatus(if (connected && hr > 0) "ACTIVA" else "CONECTANDO")
        if (status == "ACTIVA") {
            store.sample(elapsed, hr, temp)
            getSystemService(NotificationManager::class.java).notify(1, notification("ACTIVA · ${hr.roundToInt()} H/s · ${temp} °C"))
        }
    }

    // Solo los ajustes que cambian el motor lo reinician; temperatura y batería se leen en cada revisión
    private fun engineKey(c: JSONObject) = listOf("address", "pool", "cpu", "mode").joinToString("|") { c.get(it).toString() }

    private fun launch(c: JSONObject) {
        val binary = File(applicationInfo.nativeLibraryDir, "libxmrig.so")
        if (!binary.exists() || c.getString("address").isEmpty()) {
            addLog(if (binary.exists()) "Falta tu dirección de wallet" else "Este APK no incluye el motor XMRig")
            retryAt = System.currentTimeMillis() + 30_000
            return
        }
        port = ServerSocket(0).use { it.localPort }
        token = UUID.randomUUID().toString()
        val cores = Runtime.getRuntime().availableProcessors()
        val threads = (cores * c.getInt("cpu") / 100).coerceAtLeast(1)
        process = ProcessBuilder(
            binary.absolutePath, "-o", c.getString("pool"), "-u", c.getString("address"), "-p", "android",
            "--coin", "monero", "--threads", "$threads", "--randomx-mode", c.getString("mode"),
            "--cpu-priority", "1", "--donate-level", "1", "--no-color",
            "--http-host", "127.0.0.1", "--http-port", "$port", "--http-access-token", token
        ).redirectErrorStream(true).directory(filesDir).start().also { p ->
            thread(isDaemon = true) { runCatching { p.inputStream.bufferedReader().forEachLine { addLog(it) } } }
        }
        activeConfig = engineKey(c)
        startedAt = System.currentTimeMillis()
    }

    private fun kill() {
        process?.let { it.destroy(); if (!it.waitFor(3, TimeUnit.SECONDS)) it.destroyForcibly() }
        process = null
        live = JSONObject()
    }
}
