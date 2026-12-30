package com.wc.cwtrainer.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

data class AppNotice(
    val id: String,
    val level: String, // info / important / warning
    val scope: String, // site / member
    val text: String,
    val createdAt: Long
)

/** 站点公告：网站公告公开；登录会员额外返回会员公告（由调用方带 Bearer） */
object NoticeClient {

    suspend fun fetch(context: Context): List<AppNotice> = withContext(Dispatchers.IO) {
        val sp = context.getSharedPreferences(AccountStore.PREFS, Context.MODE_PRIVATE)
        val endpoint = normalizeSyncEndpoint(sp.getString("server", null))
        // 尽量带有效令牌以取会员公告；未登录/刷新失败时降级为公开公告
        val token = runCatching {
            AccountStore.ensureFresh(context, endpoint).getOrNull()?.accessToken.orEmpty()
        }.getOrDefault("")

        val conn = java.net.URL("$endpoint/api/notices").openConnection() as java.net.HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("accept", "application/json")
        if (token.isNotBlank()) conn.setRequestProperty("authorization", "Bearer $token")
        val status = conn.responseCode
        val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        if (status !in 200..299) return@withContext emptyList()

        val obj = org.json.JSONObject(text)
        if (!obj.optBoolean("ok")) return@withContext emptyList()
        val list = mutableListOf<AppNotice>()
        obj.optJSONArray("site")?.let { addAll(list, it) }
        if (obj.optBoolean("isMember")) obj.optJSONArray("member")?.let { addAll(list, it) }
        list.sortedByDescending { it.createdAt }
    }

    private fun addAll(out: MutableList<AppNotice>, arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").ifBlank { "n$i" }
            val text = o.optString("text").trim()
            if (text.isBlank()) continue
            out.add(
                AppNotice(
                    id = id,
                    level = o.optString("level", "info"),
                    scope = o.optString("scope", "site"),
                    text = text,
                    createdAt = o.optLong("createdAt")
                )
            )
        }
    }
}
