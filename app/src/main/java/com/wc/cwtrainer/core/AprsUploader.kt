package com.wc.cwtrainer.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 把 APP 解调 / 蓝牙读取 / 手机定位得到的 APRS 信标上传到服务端（/api/aprs/ingest），
 * 服务端会写入实时地图数据；配置了 APRS_PASSCODE 时可同时 IGATE 上传到 APRS-IS。
 *
 * 服务器地址按优先级自动尝试：APRS 上次可用地址 → 账号配置 → 进度同步配置 → 默认地址 → 备用地址，
 * 避免用户配置了旧服务器或域名不可用时提示“没有接口”。
 */
object AprsUploader {

    private const val TIMEOUT_MS = 8000
    private const val FALLBACK_SERVER = "http://82.156.226.104/cw-sync"

    fun serverCandidates(ctx: Context): List<String> {
        val out = ArrayList<String>()
        fun add(v: String?) {
            val s = normalizeSyncEndpoint(v).trimEnd('/')
            if (s.isNotBlank() && !out.contains(s)) out.add(s)
        }
        val aprs = ctx.getSharedPreferences("wc_aprs", Context.MODE_PRIVATE)
        val acc = ctx.getSharedPreferences("wc_account", Context.MODE_PRIVATE)
        val sync = ctx.getSharedPreferences("wc_sync", Context.MODE_PRIVATE)
        add(aprs.getString("workingServer", null))
        add(acc.getString("server", null))
        add(sync.getString("server", null))
        add(DEFAULT_SYNC_SERVER)
        add(FALLBACK_SERVER)
        return out
    }

    fun serverBase(ctx: Context): String = serverCandidates(ctx).first()

    /** 从同步服务地址推导站点根地址（去掉 /cw-sync 及其后路径，仅保留 scheme://host[:port]） */
    fun siteBaseOf(base: String): String {
        val b = base.trim().trimEnd('/')
        val idx = b.indexOf("/cw-sync")
        if (idx >= 0) return b.substring(0, idx).trimEnd('/')
        val schemeEnd = b.indexOf("://")
        if (schemeEnd >= 0) {
            val pathStart = b.indexOf('/', schemeEnd + 3)
            if (pathStart >= 0) return b.substring(0, pathStart).trimEnd('/')
        }
        return b.trimEnd('/')
    }

    /** 站点根地址（去掉 /cw-sync 后缀），用于加载 /aprs/ 地图页 */
    fun siteBase(ctx: Context): String = siteBaseOf(serverBase(ctx))

    /** APRS 地图页地址：直接由当前服务地址推导，避免预检请求阻塞导致一直显示“正在加载” */
    fun mapUrl(ctx: Context): String = siteBase(ctx).trimEnd('/') + "/aprs/"

    fun rememberWorking(ctx: Context, base: String) {
        try {
            ctx.getSharedPreferences("wc_aprs", Context.MODE_PRIVATE)
                .edit().putString("workingServer", base.trimEnd('/')).apply()
        } catch (e: Exception) { /* ignore */ }
    }

    private fun buildBody(
        pos: AprsPosition,
        rawPacket: String?,
        source: String,
        igate: Boolean,
        passcode: String?
    ): String {
        val body = JSONObject().apply {
            put("source", source)
            put("igate", igate)
            if (!passcode.isNullOrBlank()) put("passcode", passcode.trim())
            if (!rawPacket.isNullOrBlank()) {
                put("packets", JSONArray().put(rawPacket))
            }
            put("station", JSONObject().apply {
                put("call", pos.call)
                put("lat", pos.lat)
                put("lon", pos.lon)
                put("speed", pos.speedKmh ?: JSONObject.NULL)
                put("course", pos.course ?: JSONObject.NULL)
                put("alt", pos.altM ?: JSONObject.NULL)
                put("comment", pos.comment)
                put("table", pos.table)
                put("symbol", pos.symbol)
                put("time", pos.time)
            })
        }
        return body.toString()
    }

    private fun postOnce(base: String, json: String, igate: Boolean): String {
        val url = URL("$base/api/aprs/ingest")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val obj = try {
                JSONObject(text)
            } catch (e: Exception) {
                throw IllegalStateException("服务返回异常（HTTP $code）")
            }
            if (code !in 200..299 || !obj.optBoolean("ok")) {
                throw IllegalStateException(obj.optString("error", "上传失败（HTTP $code）"))
            }
            val ig = obj.optJSONObject("igate")
            return if (igate && ig != null && !ig.optBoolean("ok")) {
                "已上传地图（APRS-IS：${ig.optString("reason", "未转发")}）"
            } else if (igate && ig != null) {
                "已上传并转发 APRS-IS（${ig.optInt("forwarded", 0)} 包）"
            } else {
                "已上传"
            }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun upload(
        ctx: Context,
        pos: AprsPosition,
        rawPacket: String? = null,
        source: String = "app",
        igate: Boolean = false,
        passcode: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val json = buildBody(pos, rawPacket, source, igate, passcode)
            var lastErr = "上传失败"
            for (base in serverCandidates(ctx)) {
                try {
                    val msg = postOnce(base, json, igate)
                    rememberWorking(ctx, base)
                    return@runCatching msg
                } catch (e: Exception) {
                    lastErr = e.message ?: "上传失败"
                }
            }
            throw IllegalStateException(lastErr)
        }
    }
}
