package com.wc.cwtrainer.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class AprsStation(
    val call: String,
    val lat: Double,
    val lon: Double,
    val time: Long,
    val speed: Double? = null,
    val course: Double? = null,
    val alt: Double? = null,
    val comment: String = "",
    val table: String = "/",
    val symbol: String = ">",
    val path: List<String> = emptyList(),
    val dest: String = "",
    val via: String = "APRS-IS"
)

data class AprsTrackPoint(val t: Long, val lat: Double, val lon: Double)

data class AprsSnapshot(
    val connected: Boolean,
    val server: String,
    val updatedAt: Long,
    val stations: List<AprsStation>
)

data class AprsTrackResult(
    val station: AprsStation?,
    val track: List<AprsTrackPoint>
)

/** 手机端 APRS 接口封装：读取实时信标、台站轨迹、IP 兜底定位 */
object AprsApi {
    private const val TIMEOUT_MS = 8000

    private fun getJson(ctx: Context, path: String): JSONObject {
        var lastErr = "服务不可用"
        for (base in AprsUploader.serverCandidates(ctx)) {
            val conn = try {
                (URL(base + path).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    setRequestProperty("Accept", "application/json")
                }
            } catch (e: Exception) {
                lastErr = e.message ?: "地址无效"
                continue
            }
            try {
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (code !in 200..299) {
                    lastErr = "服务返回 $code"
                    continue
                }
                val obj = try {
                    JSONObject(text)
                } catch (e: Exception) {
                    lastErr = "服务返回异常"
                    continue
                }
                AprsUploader.rememberWorking(ctx, base)
                return obj
            } catch (e: Exception) {
                lastErr = e.message ?: "网络异常"
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException(lastErr)
    }

    private fun optNum(o: JSONObject, key: String): Double? {
        if (!o.has(key) || o.isNull(key)) return null
        val v = o.optDouble(key, Double.NaN)
        return if (v.isNaN()) null else v
    }

    private fun parseStation(o: JSONObject?): AprsStation? {
        if (o == null) return null
        val call = o.optString("call", "").trim()
        if (call.isEmpty()) return null
        val lat = o.optDouble("lat", Double.NaN)
        val lon = o.optDouble("lon", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return null
        val pathArr = o.optJSONArray("path")
        val pathList = ArrayList<String>()
        if (pathArr != null) {
            for (i in 0 until pathArr.length()) {
                val t = pathArr.optString(i, "").trim().uppercase()
                if (t.isNotEmpty()) pathList.add(t)
            }
        }
        return AprsStation(
            call = call.uppercase(),
            lat = lat,
            lon = lon,
            time = o.optLong("time", 0L),
            speed = optNum(o, "speed"),
            course = optNum(o, "course"),
            alt = optNum(o, "alt"),
            comment = o.optString("comment", ""),
            table = o.optString("table", "/"),
            symbol = o.optString("symbol", ">"),
            path = pathList,
            dest = o.optString("dest", ""),
            via = o.optString("via", "APRS-IS").ifBlank { "APRS-IS" }
        )
    }

    suspend fun fetchStations(ctx: Context, window: String = "10"): Result<AprsSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                val obj = getJson(ctx, "/api/aprs?window=$window")
                if (!obj.optBoolean("ok", true)) throw IllegalStateException(obj.optString("error", "服务不可用"))
                val arr = obj.optJSONArray("stations") ?: JSONArray()
                val list = ArrayList<AprsStation>()
                for (i in 0 until arr.length()) {
                    parseStation(arr.optJSONObject(i))?.let { list.add(it) }
                }
                AprsSnapshot(
                    connected = obj.optBoolean("connected", true),
                    server = obj.optString("server", ""),
                    updatedAt = obj.optLong("updatedAt", 0L),
                    stations = list
                )
            }
        }

    suspend fun fetchTrack(ctx: Context, call: String, hours: Int = 24): Result<AprsTrackResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val enc = URLEncoder.encode(call, "UTF-8")
                val obj = getJson(ctx, "/api/aprs?call=$enc&hours=$hours")
                if (!obj.optBoolean("ok", true)) throw IllegalStateException(obj.optString("error", "服务不可用"))
                val station = parseStation(obj.optJSONObject("station"))
                val arr = obj.optJSONArray("track") ?: JSONArray()
                val pts = ArrayList<AprsTrackPoint>()
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    val lat = p.optDouble("lat", Double.NaN)
                    val lon = p.optDouble("lon", Double.NaN)
                    if (lat.isNaN() || lon.isNaN()) continue
                    pts.add(AprsTrackPoint(p.optLong("t", 0L), lat, lon))
                }
                AprsTrackResult(station, pts)
            }
        }

    /**
     * 解析 APRS 地图页地址：依次尝试各服务器对应的 /aprs/ 页面，确认返回 HTML 后再使用，
     * 避免把 JSON 错误响应直接显示在 WebView 中。
     */
    suspend fun resolveMapUrl(ctx: Context): String = withContext(Dispatchers.IO) {
        val seen = LinkedHashSet<String>()
        for (base in AprsUploader.serverCandidates(ctx)) {
            val root = AprsUploader.siteBaseOf(base)
            if (root.startsWith("http://") || root.startsWith("https://")) {
                seen.add(root.trimEnd('/') + "/aprs/")
            }
        }
        seen.add("http://82.156.226.104/aprs/")
        for (url in seen) {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 2500
                    readTimeout = 2500
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "text/html")
                }
                try {
                    val code = conn.responseCode
                    val ct = conn.contentType ?: ""
                    if (code in 200..299 && ct.contains("html", true)) {
                        val head = conn.inputStream.bufferedReader(Charsets.UTF_8).use { br ->
                            val buf = CharArray(4096)
                            val n = br.read(buf)
                            if (n > 0) String(buf, 0, n) else ""
                        }
                        val low = head.trimStart().lowercase()
                        val isHtml = low.startsWith("<!doctype") || low.startsWith("<html") || low.contains("<html")
                        // 只接受真正的 APRS 地图页，避免误把其它服务的 SPA 页面当成地图
                        if (isHtml && (low.contains("aprs-standalone") || low.contains("aprs 信标"))) {
                            return@withContext url
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) { /* 尝试下一个 */ }
        }
        "http://82.156.226.104/aprs/"
    }

    /** IP 兜底定位（手机未授权定位或拿不到 GPS 时使用） */
    suspend fun fetchGeo(ctx: Context): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        runCatching {
            val obj = getJson(ctx, "/api/geo")
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) null else lat to lon
        }.getOrNull()
    }
}
