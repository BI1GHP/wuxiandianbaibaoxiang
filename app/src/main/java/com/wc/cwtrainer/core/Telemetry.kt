package com.wc.cwtrainer.core

import android.content.Context
import android.os.Build
import android.util.Log
import com.wc.cwtrainer.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

/**
 * 匿名使用统计：只上报随机安装 ID、版本号、机型、系统版本和事件名，
 * 不含账号、呼号、训练内容。后台未部署对应接口时静默失败，不影响正常使用。
 */
object Telemetry {

    private const val TAG = "Telemetry"
    private const val PREFS = "wc_analytics"
    private const val TIMEOUT_MS = 3000

    private val pool = Executors.newSingleThreadExecutor { r ->
        Thread(r, "wc-telemetry").apply { isDaemon = true }
    }

    /** 当前安装 ID（邀请码 / 统计共用），首次调用时生成 */
    fun installId(context: Context): String {
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = sp.getString("installId", null)
        if (!existing.isNullOrBlank()) return existing
        val id = UUID.randomUUID().toString()
        sp.edit()
            .putString("installId", id)
            .putLong("firstTs", System.currentTimeMillis())
            .apply()
        return id
    }

    /** 冷启动调用一次：补报版本更新事件，再上报 app_start */
    fun onAppStart(context: Context) {
        val ctx = context.applicationContext
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var installId = sp.getString("installId", null)
        if (installId.isNullOrBlank()) {
            installId = UUID.randomUUID().toString()
            sp.edit()
                .putString("installId", installId)
                .putLong("firstTs", System.currentTimeMillis())
                .apply()
        }
        val lastCode = sp.getInt("lastVersionCode", 0)
        val currentCode = BuildConfig.VERSION_CODE
        if (lastCode != 0 && lastCode != currentCode) {
            send(ctx, installId, "update_installed") { put("fromVersion", lastCode) }
        }
        send(ctx, installId, "app_start") {
            put("firstLaunch", lastCode == 0)
            put("versionName", BuildConfig.VERSION_NAME)
        }
        sp.edit().putInt("lastVersionCode", currentCode).apply()
    }

    /** 打开训练功能时上报（用于功能使用频率分析） */
    fun featureOpen(context: Context, feature: String) {
        val ctx = context.applicationContext
        val installId = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("installId", null) ?: return
        send(ctx, installId, "feature_open") { put("feature", feature) }
    }

    /** 离开功能时上报停留时长与有效时长（ms） */
    fun featureClose(context: Context, feature: String, durationMs: Long, activeMs: Long) {
        val ctx = context.applicationContext
        val installId = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("installId", null) ?: return
        send(ctx, installId, "feature_close") {
            put("feature", feature)
            put("durationMs", durationMs)
            put("activeMs", activeMs)
        }
    }

    /** 更新包下载完成时上报 */
    fun updateDownloaded(context: Context, versionName: String) {
        val ctx = context.applicationContext
        val installId = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("installId", null) ?: return
        send(ctx, installId, "update_downloaded") { put("toVersion", versionName) }
    }

    /** 退到后台时上报本次使用时长（activeMs 为有交互的有效时长） */
    fun sessionEnd(context: Context, durationMs: Long, activeMs: Long = 0L) {
        if (durationMs < 3000L) return
        val ctx = context.applicationContext
        val installId = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("installId", null) ?: return
        send(ctx, installId, "session_end") {
            put("durationMs", durationMs)
            put("activeMs", activeMs)
        }
    }

    private fun send(
        ctx: Context,
        installId: String,
        event: String,
        fill: JSONObject.() -> Unit
    ) {
        val base = normalizeSyncEndpoint(
            ctx.getSharedPreferences("wc_account", Context.MODE_PRIVATE).getString("server", null)
        )
        val payload = JSONObject().apply {
            put("installId", installId)
            put("event", event)
            put("ts", System.currentTimeMillis())
            put("versionCode", BuildConfig.VERSION_CODE)
            put("versionName", BuildConfig.VERSION_NAME)
            put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("os", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        }
        payload.fill()
        pool.execute {
            runCatching {
                val conn = (URL(base.trimEnd('/') + "/api/telemetry").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    doOutput = true
                    setRequestProperty("content-type", "application/json; charset=utf-8")
                }
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                conn.responseCode
                conn.disconnect()
            }.onFailure {
                Log.d(TAG, "上报失败 $event: ${it.message}")
            }
        }
    }
}
