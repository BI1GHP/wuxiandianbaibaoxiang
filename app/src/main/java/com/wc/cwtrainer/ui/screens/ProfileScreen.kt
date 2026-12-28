package com.wc.cwtrainer.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wc.cwtrainer.AppState
import com.wc.cwtrainer.core.AccountStore
import com.wc.cwtrainer.core.MemberClient
import com.wc.cwtrainer.core.normalizeSyncEndpoint
import kotlinx.coroutines.launch
import java.net.URLEncoder
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Bg
import com.wc.cwtrainer.ui.Green
import com.wc.cwtrainer.ui.Pill
import com.wc.cwtrainer.ui.ScreenHeader
import com.wc.cwtrainer.ui.SectionCard
import com.wc.cwtrainer.ui.SectionTitle
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatMemberDate(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(ms))

/** 个人中心：账号、会员状态与会员中心入口（不展示同步服务器地址） */
@Composable
fun ProfileScreen(
    app: AppState,
    onBack: () -> Unit,
    onOpenMember: () -> Unit,
    onLoggedOut: () -> Unit,
    onOpenChangePassword: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sp = ctx.getSharedPreferences(AccountStore.PREFS, Context.MODE_PRIVATE)
    val username = sp.getString("username", "") ?: ""
    val email = sp.getString("email", "") ?: ""
    val callsign = app.prefs.data.callsign
    val member = app.member

    // 进入个人中心时拉一次会员开关，后台开通后无需重启 App 即可看到最新状态
    LaunchedEffect(Unit) {
        val server = normalizeSyncEndpoint(sp.getString("server", null))
        MemberClient.config(server).onSuccess { cfg ->
            app.member.save(cfg.enabled, cfg.price, app.member.memberUntil)
        }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        ScreenHeader("个人中心", onBack, subtitle = "PROFILE · MEMBER")

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            SectionCard {
                SectionTitle("账号")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = username.ifBlank { "未登录" },
                        color = TextMain,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (member.active) "PLUS" else "FREE",
                        color = if (member.active) Amber else TextDim,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.sp
                    )
                }
                if (email.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(email, color = TextDim, fontSize = 11.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "呼号  ${callsign.ifBlank { "未设置" }}",
                    color = Amber,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(Modifier.height(10.dp))

            SectionCard {
                SectionTitle("会员")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (member.active) "PLUS 会员" else "免费版",
                        color = if (member.active) Green else TextMain,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "¥${member.price} / 月",
                        color = Amber,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (member.active) {
                        "有效期至 ${formatMemberDate(member.memberUntil)}"
                    } else {
                        "会员功能默认暂未开放，当前全部训练功能免费使用。"
                    },
                    color = TextDim,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("进入会员中心", false) { onOpenMember() }
                }
            }

            Spacer(Modifier.height(10.dp))

            SectionCard {
                SectionTitle("账号操作")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("修改密码", false) {
                        // 先确保令牌有效，再把令牌引导进网页专用改密页；失败则以未登录态打开
                        scope.launch {
                            val server = normalizeSyncEndpoint(sp.getString("server", null))
                            val fallback = "https://bi1ghp.com/cw-sync/change-password.html"
                            AccountStore.ensureFresh(ctx, server)
                                .onSuccess { tokens ->
                                    val user = tokens.username.ifBlank { username }
                                    val url = fallback +
                                        "?at=" + URLEncoder.encode(tokens.accessToken, "UTF-8") +
                                        "&rt=" + URLEncoder.encode(tokens.refreshToken, "UTF-8") +
                                        "&u=" + URLEncoder.encode(user, "UTF-8")
                                    onOpenChangePassword(url)
                                }
                                .onFailure { onOpenChangePassword(fallback) }
                        }
                    }
                    Pill("退出登录", false) {
                        AccountStore.clear(ctx)
                        sp.edit().remove("username").remove("email").apply()
                        onLoggedOut()
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}
