package com.wc.cwtrainer.core

import android.content.Context
import java.net.URLEncoder

/**
 * 主站网页（SPA）入口：电子日志 / QSL 等页面与网站共用同一套账号体系。
 * 打开前确保令牌有效，并以 ?at=&rt=&u= 引导进网页（web-auth 脚本写入 hma.auth），
 * 未登录或刷新失败时退回裸 URL，由网页自行展示登录态。
 */
object WebLinks {

    const val BASE = "https://bi1ghp.com"

    suspend fun authedUrl(context: Context, path: String): String {
        val base = BASE + if (path.startsWith("/")) path else "/$path"
        return runCatching {
            val sp = context.getSharedPreferences(AccountStore.PREFS, Context.MODE_PRIVATE)
            val endpoint = normalizeSyncEndpoint(sp.getString("server", null))
            val tokens = AccountStore.ensureFresh(context, endpoint).getOrThrow()
            val at = URLEncoder.encode(tokens.accessToken, "UTF-8")
            val rt = URLEncoder.encode(tokens.refreshToken, "UTF-8")
            val u = URLEncoder.encode(tokens.username, "UTF-8")
            "$base?at=$at&rt=$rt&u=$u"
        }.getOrDefault(base)
    }
}
