package com.ana.privateminer

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Ajustes, historial local y consulta del pool. Nada sale del teléfono salvo las llamadas al pool. */
class Store private constructor(private val ctx: Context) : SQLiteOpenHelper(ctx, "history.db", null, 1) {
    companion object {
        @Volatile private var instance: Store? = null
        fun get(c: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(c.applicationContext).also { instance = it }
        }
    }

    @Volatile var pool: JSONObject = JSONObject().put("ok", false).put("error", "Sin consultar")
    @Volatile private var lastPoll = 0L
    private val prefs get() = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE samples(ts INTEGER, secs REAL, hr REAL, temp REAL)")
        db.execSQL("CREATE TABLE snaps(ts INTEGER, addr TEXT, total REAL)")
        db.execSQL("CREATE TABLE payments(hash TEXT PRIMARY KEY, addr TEXT, ts INTEGER, amount REAL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}

    fun config(): JSONObject {
        val d = JSONObject("""{"address":"","pool":"pool.supportxmr.com:3333","cpu":50,"maxTemp":43,
            "minBattery":30,"onlyCharging":true,"mode":"auto","consent":false}""")
        val saved = JSONObject(prefs.getString("json", "{}")!!)
        saved.keys().forEach { d.put(it, saved.get(it)) }
        return d
    }

    fun save(new: JSONObject) {
        val c = config()
        new.keys().forEach { if (c.has(it)) c.put(it, new.get(it)) }
        val address = c.getString("address").trim()
        require(address.isEmpty() || Regex("^[48][1-9A-HJ-NP-Za-km-z]{94}([1-9A-HJ-NP-Za-km-z]{11})?$").matches(address)) { "Dirección Monero no válida" }
        require(Regex("^[A-Za-z0-9][A-Za-z0-9.-]*:\\d{1,5}$").matches(c.getString("pool"))) { "Pool: usa servidor:puerto" }
        require(c.getString("mode") in listOf("auto", "light", "fast")) { "Modo no válido" }
        c.put("address", address)
        c.put("cpu", c.getInt("cpu").coerceIn(10, 100))
        c.put("maxTemp", c.getInt("maxTemp").coerceIn(34, 48))
        c.put("minBattery", c.getInt("minBattery").coerceIn(15, 90))
        prefs.edit().putString("json", c.toString()).apply()
        pool = JSONObject().put("ok", false).put("error", "Actualizando")
        lastPoll = 0
    }

    fun sample(secs: Double, hr: Double, temp: Double) {
        writableDatabase.insert("samples", null, ContentValues().apply {
            put("ts", System.currentTimeMillis() / 1000); put("secs", secs); put("hr", hr); put("temp", temp)
        })
    }

    private fun http(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        try { return c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    @Synchronized
    fun pollPool() {
        val now = System.currentTimeMillis()
        if (now - lastPoll < 120_000) return
        lastPoll = now
        val c = config()
        val addr = c.getString("address")
        if (addr.isEmpty() || !c.getString("pool").substringBefore(':').endsWith("supportxmr.com")) {
            pool = JSONObject().put("ok", false).put("error", "Sin datos: guarda tu dirección y usa SupportXMR")
            return
        }
        try {
            val base = "https://supportxmr.com/api"
            val s = JSONObject(http("$base/miner/$addr/stats"))
            val paid = s.getDouble("amtPaid") / 1e12
            val due = s.getDouble("amtDue") / 1e12
            val result = JSONObject().put("ok", true).put("paid", paid).put("due", due)
            runCatching { result.put("threshold", JSONObject(http("$base/user/$addr")).getDouble("payout_threshold") / 1e12) }
            writableDatabase.insert("snaps", null, ContentValues().apply {
                put("ts", now / 1000); put("addr", addr); put("total", paid + due)
            })
            runCatching {
                val list = JSONArray(http("$base/miner/$addr/payments"))
                for (i in 0 until list.length()) {
                    val p = list.getJSONObject(i)
                    val hash = p.optString("txnHash")
                    if (!Regex("^[0-9a-fA-F]{64}$").matches(hash)) continue
                    var ts = p.optLong("ts")
                    if (ts > 100_000_000_000L) ts /= 1000
                    writableDatabase.insertWithOnConflict("payments", null, ContentValues().apply {
                        put("hash", hash); put("addr", addr); put("ts", ts); put("amount", p.optDouble("amount", 0.0) / 1e12)
                    }, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            pool = result
        } catch (e: Exception) {
            pool = JSONObject().put("ok", false).put("error", "Pool no disponible (${e.javaClass.simpleName})")
        }
    }

    private fun rows(sql: String, vararg args: String): List<List<String?>> =
        readableDatabase.rawQuery(sql, args).use { c ->
            val out = mutableListOf<List<String?>>()
            while (c.moveToNext()) out.add((0 until c.columnCount).map { c.getString(it) })
            out
        }

    fun history(): JSONObject {
        val now = System.currentTimeMillis() / 1000
        val addr = config().getString("address")
        val periods = JSONObject()
        for ((name, span) in listOf("day" to 86400L, "week" to 604800L, "month" to 2592000L, "all" to now)) {
            val since = (now - span).toString()
            val r = rows("SELECT SUM(secs), SUM(hr*secs), MAX(temp) FROM samples WHERE ts>?", since)[0]
            val secs = r[0]?.toDouble() ?: 0.0
            val snaps = rows("SELECT total FROM snaps WHERE addr=? AND ts>? ORDER BY ts", addr, since)
            val o = JSONObject().put("hours", secs / 3600).put("hr", if (secs > 0) r[1]!!.toDouble() / secs else 0.0)
            if (snaps.size > 1) o.put("earned", maxOf(0.0, snaps.last()[0]!!.toDouble() - snaps.first()[0]!!.toDouble()))
            periods.put(name, o)
        }
        val chart = JSONArray()
        rows("SELECT ts/300*300 AS b, AVG(hr) FROM samples WHERE ts>? GROUP BY b ORDER BY b", (now - 86400).toString())
            .forEach { chart.put(JSONArray().put(it[0]!!.toLong()).put(it[1]!!.toDouble())) }
        val payments = JSONArray()
        rows("SELECT hash, ts, amount FROM payments WHERE addr=? ORDER BY ts DESC LIMIT 50", addr).forEach {
            payments.put(JSONObject().put("hash", it[0]).put("ts", it[1]!!.toLong()).put("amount", it[2]!!.toDouble()))
        }
        return JSONObject().put("periods", periods).put("chart", chart).put("payments", payments)
    }
}
