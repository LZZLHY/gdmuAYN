package cn.gdmuayn.campus

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

internal const val UTILITY_ACTION = "cn.gdmuayn.campus.UTILITY"
internal const val MAX_SAMPLE_AGE = 45 * 60L
internal data class MeterPoint(val at: Long, val power: BigDecimal, val water: BigDecimal)
internal data class UtilitySnapshot(val label: String, val time: Long, val history: List<MeterPoint>, val project: String, val pending: Boolean = false) {
    val hasPower get() = project.contains("电")
    val hasWater get() = project.contains("水")
}
internal data class RoomChoice(val id: String, val name: String, val campus: String, val project: String)
internal data class RoomBinding(val key: String, val label: String)
internal data class Thresholds(val power: String = "", val water: String = "") {
    val enabled get() = power.isNotBlank() || water.isNotBlank()
    fun valid() = listOf(power, water).all { it.isEmpty() || it.matches(Regex("[0-9]{1,6}(\\.[0-9]{1,3})?")) }
}
internal data class MeterAlert(val low: Boolean, val notify: Boolean)
internal fun meterAlert(value: BigDecimal, threshold: String, sent: Boolean): MeterAlert {
    val low = threshold.toBigDecimalOrNull()?.let { value <= it } == true
    return MeterAlert(low, low && !sent)
}
internal fun usablePoint(at: Long, server: Long, previous: Long) =
    at > 0 && at >= previous && server >= at && server - at <= MAX_SAMPLE_AGE

internal fun UtilitySnapshot.rechargeHint(limits: Thresholds, now: Long): String? {
    val point = history.firstOrNull() ?: return null
    if (pending || !usablePoint(point.at, time, 0) || !usablePoint(point.at, now, 0)) return null
    val power = hasPower && (point.power.signum() <= 0 || meterAlert(point.power, limits.power, false).low)
    val water = hasWater && (point.water.signum() <= 0 || meterAlert(point.water, limits.water, false).low)
    return when {
        power && water -> "余电和余水偏低，请及时充值"
        power -> "余电偏低，请及时充值"
        water -> "余水偏低，请及时充值"
        else -> null
    }
}

internal class UtilityProblem(message: String) : Exception(message)
private const val CHANNEL = "dorm-utilities"
private const val TASK = "dorm-balance-alerts"
private const val NOTICE = 235

private fun parseSnapshot(raw: String, maxRows: Int = 48): UtilitySnapshot {
    val obj = JSONObject(raw)
    val label = obj.getString("label").also { require(it.isNotBlank()) }
    val server = obj.getLong("serverTime")
    val list = obj.getJSONArray("history")
    require(list.length() <= maxRows && server > 0)
    fun amount(v: String): BigDecimal {
        require(v.matches(Regex("-?[0-9]{1,9}(\\.[0-9]{1,6})?")))
        return v.toBigDecimal()
    }
    val points = List(list.length()) { i ->
        val row = list.getJSONObject(i)
        MeterPoint(row.getLong("at"), amount(row.getString("power")), amount(row.getString("water")))
    }
    require(points.all { it.at in 1..server } && points.zipWithNext().all { (a,b) -> a.at > b.at })
    val project = obj.optString("project", label.substringAfterLast(" · "))
    require(project.contains("电") || project.contains("水"))
    return UtilitySnapshot(label, server, points, project, obj.optBoolean("pending", false))
}

private fun requestUtility(path: String, body: JSONObject): String {
    val base = BuildConfig.CAMPUS_API
    if (!base.startsWith("https://") && !(BuildConfig.DEBUG && base == "http://127.0.0.1:18781"))
        throw UtilityProblem("这个安装包尚未配置水电服务。")
    val bytes = body.toString().toByteArray()
    val conn = URL("$base/v1/utilities/$path").openConnection() as HttpURLConnection
    try {
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 8000
        conn.readTimeout = 10000
        conn.setFixedLengthStreamingMode(bytes.size)
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(bytes) }
        when (conn.responseCode) {
            200 -> Unit
            404 -> throw UtilityProblem("云端暂时找不到该房间，请确认服务已开通或重新选择宿舍。")
            429 -> throw UtilityProblem("查询较频繁，稍等一分钟再试。")
            else -> throw UtilityProblem("水电服务暂不可用，请稍后重试。")
        }
        return conn.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(out.size() + n <= 1_048_576)
                out.write(buffer, 0, n)
            }
            out.toString("UTF-8")
        }
    } finally {
        conn.disconnect()
    }
}

internal object UtilityStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("dorm_utilities", Context.MODE_PRIVATE)
    fun binding(ctx: Context): RoomBinding? {
        val p = prefs(ctx)
        return p.getString("key", null)?.let { RoomBinding(it, p.getString("label", "").orEmpty()) }
    }
    fun limits(ctx: Context) = prefs(ctx).let { Thresholds(it.getString("power","").orEmpty(), it.getString("water","").orEmpty()) }
    fun cached(ctx: Context) = prefs(ctx).getString("cache", null)?.let { runCatching { parseSnapshot(it) }.getOrNull() }
    fun notificationsAvailable(ctx: Context): Boolean {
        val channel = ctx.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)
        return AgendaRefresh.canNotify(ctx) && channel?.importance != NotificationManager.IMPORTANCE_NONE
    }
    suspend fun directory(building: String = "") = withContext(Dispatchers.IO) {
        val body = JSONObject()
        if (building.isNotEmpty()) body.put("building", building)
        val a = JSONArray(requestUtility("directory", body))
        List(a.length()) { index ->
            val row = a.getJSONObject(index)
            RoomChoice(row.getString("id"), row.getString("name"), row.optString("campus"), row.optString("project"))
                .also { require(it.id.toLong() > 0 && it.name.isNotBlank() && (building.isNotBlank() || it.campus.isNotBlank())) }
        }
    }
    suspend fun bind(id: String) = withContext(Dispatchers.IO) {
        val obj = JSONObject(requestUtility("bind", JSONObject().put("room", id)))
        RoomBinding(obj.getString("binding"), obj.getString("label")).also {
            require(it.label.isNotBlank() && java.util.UUID.fromString(it.key).toString() == it.key)
        }
    }

    @Synchronized fun select(ctx: Context, room: RoomBinding?) {
        if (room == binding(ctx)) return
        val edit = prefs(ctx).edit().clear()
        if (room != null) edit.putString("key", room.key).putString("label", room.label)
        edit.apply()
        ctx.getSystemService(NotificationManager::class.java).cancel(NOTICE)
        WorkManager.getInstance(ctx).cancelUniqueWork(TASK)
        CampusWidgets.refresh(ctx,CardKind.Meters,manageWorker=true)
    }

    @Synchronized fun configure(ctx: Context, key: String, next: Thresholds) {
        if (binding(ctx)?.key != key || !next.valid()) return
        val old = limits(ctx)
        val edit = prefs(ctx).edit().putString("power", next.power).putString("water", next.water)
        if (old.power != next.power) edit.remove("sentPower")
        if (old.water != next.water) edit.remove("sentWater")
        edit.apply()
        if (old != next) ctx.getSystemService(NotificationManager::class.java).cancel(NOTICE)
        schedule(ctx,CampusWidgets.hasMeters(ctx))
        CampusWidgets.refresh(ctx,CardKind.Meters)
    }

    @Synchronized fun schedule(ctx:Context,widget:Boolean) {
        val wm = WorkManager.getInstance(ctx)
        if (binding(ctx)==null || (!limits(ctx).enabled && !widget)) {
            wm.cancelUniqueWork(TASK)
            return
        }
        val work = PeriodicWorkRequestBuilder<UtilityWorker>(30, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(30, TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(TASK, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    suspend fun history(key: String, days: Int) = withContext(Dispatchers.IO) {
        require(days == 7 || days == 30)
        val raw = requestUtility("read", JSONObject().put("binding", key).put("days", days))
        parseSnapshot(raw, days * 48).history
    }

    suspend fun refresh(ctx: Context, key: String) = withContext(Dispatchers.IO) {
        val raw = requestUtility("read", JSONObject().put("binding", key))
        val data = parseSnapshot(raw)
        accept(ctx, key, raw, data)
    }

    // Apply the room check, write and alert decision together. A late response
    // from a previous binding must not populate this room or deliver a notice.
    @Synchronized private fun accept(ctx: Context, key: String, raw: String, data: UtilitySnapshot): UtilitySnapshot? {
        if (binding(ctx)?.key != key) return null
        val old = cached(ctx)
        val previous = old?.history?.firstOrNull()?.at ?: 0
        val latest = data.history.firstOrNull()
        if (latest == null && previous > 0) throw UtilityProblem("云端没有新读数，已保留上次记录。")
        if (latest == null) return data
        if (latest.at < previous || data.time < (old?.time ?: 0)) return old
        val p = prefs(ctx)
        p.edit().putString("cache", raw).apply()
        CampusWidgets.refresh(ctx,CardKind.Meters)
        if (data.pending || !usablePoint(latest.at, data.time, previous)) return data
        val configured = limits(ctx)
        val limits = Thresholds(if (data.hasPower) configured.power else "", if (data.hasWater) configured.water else "")
        if (!limits.enabled) return data
        // A missed normal reading between two lows re-arms the relevant meter.
        val recovered = data.history.filter { it.at > previous && it.at < latest.at }
        val power = meterAlert(latest.power, limits.power, p.getBoolean("sentPower",false) &&
            recovered.none { !meterAlert(it.power, limits.power, false).low })
        val water = meterAlert(latest.water, limits.water, p.getBoolean("sentWater",false) &&
            recovered.none { !meterAlert(it.water, limits.water, false).low })
        val lines = buildList {
            if (power.low) add("余电 " + latest.power.toPlainString() + " 度")
            if (water.low) add("余水 " + latest.water.toPlainString() + " 吨")
        }
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val sent = if (lines.isEmpty()) {
            manager.cancel(NOTICE)
            false
        } else if (power.notify || water.notify) notify(ctx, manager, lines.joinToString("  ·  ")) else false
        p.edit().putBoolean("sentPower", power.low && (!power.notify || sent))
            .putBoolean("sentWater", water.low && (!water.notify || sent)).apply()
        return data
    }

    @SuppressLint("MissingPermission")
    private fun notify(ctx: Context, manager: NotificationManager, text: String): Boolean {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "宿舍水电余量", NotificationManager.IMPORTANCE_DEFAULT))
        if (!notificationsAvailable(ctx)) return false
        val intent = Intent(ctx, MainActivity::class.java).setAction(UTILITY_ACTION)
        val open = PendingIntent.getActivity(ctx, NOTICE, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val note = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.campus_icon)
            .setContentTitle("宿舍水电余量偏低，请及时充值").setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text + "\n请在微信「广东医缴费」核对宿舍和缴费项目后充值。"))
            .setAutoCancel(true)
            .setContentIntent(open).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        return runCatching { manager.notify(NOTICE, note) }.isSuccess
    }
}

class UtilityWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val key = UtilityStore.binding(applicationContext)?.key ?: return Result.success()
        if (!UtilityStore.limits(applicationContext).enabled && !CampusWidgets.hasMeters(applicationContext)) return Result.success()
        return try {
            UtilityStore.refresh(applicationContext, key)
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep the periodic schedule; a failed read cannot create a warning.
            CampusWidgets.updateMeters(applicationContext)
            Result.success()
        }
    }
}
