package com.wc.cwtrainer.ui.screens

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 业余无线电 CQ / ITU 分区数据（资产文件 assets/aprs_zones.json）。
 * 每个分区：[编号, 标签纬度, 标签经度, [纬度1, 经度1, 纬度2, 经度2, ...]]
 */
object AprsZones {

    data class Zone(
        val num: Int,
        val labelLat: Double,
        val labelLng: Double,
        val pts: DoubleArray,
        val minLat: Double,
        val maxLat: Double,
        val minLng: Double,
        val maxLng: Double
    )

    data class Data(val cq: List<Zone>, val itu: List<Zone>) {
        fun zonesAt(lat: Double, lon: Double): Pair<Int?, Int?> =
            Pair(numberAt(lat, lon, cq), numberAt(lat, lon, itu))

        private fun numberAt(lat: Double, lon: Double, list: List<Zone>): Int? {
            for (z in list) {
                if (lat < z.minLat - 0.001 || lat > z.maxLat + 0.001) continue
                val lons = doubleArrayOf(lon, lon + 360.0, lon - 360.0)
                for (l in lons) {
                    if (l < z.minLng - 0.001 || l > z.maxLng + 0.001) continue
                    if (pointIn(lat, l, z.pts)) return z.num
                }
            }
            return null
        }

        private fun pointIn(lat: Double, lon: Double, flat: DoubleArray): Boolean {
            var inside = false
            val n = flat.size / 2
            var j = n - 1
            var i = 0
            while (i < n) {
                val yi = flat[i * 2]
                val xi = flat[i * 2 + 1]
                val yj = flat[j * 2]
                val xj = flat[j * 2 + 1]
                if (((yi > lat) != (yj > lat)) &&
                    (lon < (xj - xi) * (lat - yi) / (yj - yi) + xi)
                ) {
                    inside = !inside
                }
                j = i
                i++
            }
            return inside
        }
    }

    @Volatile
    private var cached: Data? = null

    fun get(context: Context): Data {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val text = context.applicationContext.assets
                .open("aprs_zones.json")
                .bufferedReader()
                .use { it.readText() }
            val root = JSONObject(text)
            val data = Data(parse(root.optJSONArray("cq")), parse(root.optJSONArray("itu")))
            cached = data
            return data
        }
    }

    private fun parse(arr: JSONArray?): List<Zone> {
        val out = ArrayList<Zone>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val a = arr.optJSONArray(i) ?: continue
            val flatArr = a.optJSONArray(3) ?: continue
            if (flatArr.length() < 6) continue
            val pts = DoubleArray(flatArr.length()) { flatArr.optDouble(it) }
            var minLat = 90.0
            var maxLat = -90.0
            var minLng = 999.0
            var maxLng = -999.0
            var k = 0
            while (k + 1 < pts.size) {
                val la = pts[k]
                val lo = pts[k + 1]
                if (la < minLat) minLat = la
                if (la > maxLat) maxLat = la
                if (lo < minLng) minLng = lo
                if (lo > maxLng) maxLng = lo
                k += 2
            }
            out.add(
                Zone(
                    num = a.optInt(0),
                    labelLat = a.optDouble(1),
                    labelLng = a.optDouble(2),
                    pts = pts,
                    minLat = minLat,
                    maxLat = maxLat,
                    minLng = minLng,
                    maxLng = maxLng
                )
            )
        }
        return out
    }
}
