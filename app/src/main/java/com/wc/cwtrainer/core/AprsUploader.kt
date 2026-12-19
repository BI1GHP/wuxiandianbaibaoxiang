package com.wc.cwtrainer.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 把 APP 解调 / 蓝牙读取到的 APRS 信标上传到服务端（/api/aprs/ingest），
 * 服务端会写入实时地图数据；配置了 APRS_PASSCODE 时可同时 IGATE 上传到 APRS-IS。
 */
object AprsUploader {

    private const val TIMEOUT_MS = 8000

    fun serverBase(ctx: Context): String {
        val sp = ctx.getSharedPreferences("wc_account", Context.MODE_PRIVATE)
        val configured = sp.getString("server", null)?.takeIf { it.isNotBlank() }
        return (configured ?: DEFAULT_SYNC_SERVER).trimEnd('/')
    }

    suspend fun upload(
        ctx: Context,
        pos: AprsPosition,
        rawPacket: String? = null,
        source: String = "app",
        igate: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val base = serverBase(ctx)
            val url = URL("$base/api/aprs/ingest")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            val body = JSONObject().apply {
                put("source", source)
                put("igate", igate)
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
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try { JSONObject(text).optString("error", "上传失败") } catch (e: Exception) { "上传失败($code)" }
                throw IllegalStateException(msg)
            }
            val obj = JSONObject(text)
            if (!obj.optBoolean("ok")) throw IllegalStateException(obj.optString("error", "上传失败"))
            val ig = obj.optJSONObject("igate")
            if (igate && ig != null && !ig.optBoolean("ok")) {
                "已上传地图（IGATE：${ig.optString("reason", "未转发")}）"
            } else {
                "已上传"
            }
        }
    }
}
