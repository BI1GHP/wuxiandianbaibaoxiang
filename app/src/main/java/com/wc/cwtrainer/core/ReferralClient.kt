package com.wc.cwtrainer.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 邀请分享与会员兑换（预留）。
 *
 * 分享链接走统一下载地址并带上邀请码，服务端记录来源；
 * 会员兑换接口已预留，服务端未开放时返回「兑换暂未开放」。
 */
object ReferralClient {

    data class Status(
        val shares: Int = 0,
        val installs: Int = 0,
        val required: Int = 3,
        val rewardDays: Int = 30,
        val enabled: Boolean = false
    )

    /** 邀请码：安装 ID 去横线取前 8 位，便于口头转述 */
    fun inviteCode(context: Context): String =
        Telemetry.installId(context).replace("-", "").take(8).uppercase()

    fun shareUrl(context: Context): String =
        "${base(context)}/download/latest?src=app_share&ref=${inviteCode(context)}"

    suspend fun fetchStatus(context: Context, code: String): Status = withContext(Dispatchers.IO) {
        val root = JSONObject(request(context, "GET", "/api/referral/status?code=$code"))
        Status(
            shares = root.optInt("shares", 0),
            installs = root.optInt("installs", 0),
            required = root.optInt("required", 3),
            rewardDays = root.optInt("rewardDays", 30),
            enabled = root.optBoolean("enabled", false)
        )
    }

    /** 记录一次分享（失败不影响分享动作本身） */
    suspend fun reportShare(context: Context, code: String) {
        withContext(Dispatchers.IO) {
            runCatching { request(context, "POST", "/api/referral/share", """{"code":"$code"}""") }
        }
    }

    /** 预留：邀请满员后兑换会员，服务端未开放时返回失败 */
    suspend fun redeem(context: Context, code: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val root = JSONObject(request(context, "POST", "/api/referral/redeem", """{"code":"$code"}"""))
            if (!root.optBoolean("ok", false)) {
                throw IllegalStateException(root.optString("error", "兑换暂未开放"))
            }
            root.optString("message", "兑换成功")
        }
    }

    private fun base(context: Context): String {
        val configured = context.getSharedPreferences("wc_account", Context.MODE_PRIVATE)
            .getString("server", null)?.takeIf { it.isNotBlank() }
        return (configured ?: DEFAULT_SYNC_SERVER).trimEnd('/')
    }

    private fun request(context: Context, method: String, path: String, body: String? = null): String {
        val conn = (URL(base(context) + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 4000
            readTimeout = 4000
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toByteArray()) }
            val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (conn.responseCode !in 200..299) {
                val msg = runCatching { JSONObject(text).optString("error") }.getOrNull()
                throw IllegalStateException(msg?.ifBlank { null } ?: "HTTP ${conn.responseCode}")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }
}
