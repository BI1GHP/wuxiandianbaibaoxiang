package com.wc.cwtrainer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wc.cwtrainer.AppState
import com.wc.cwtrainer.BuildConfig
import com.wc.cwtrainer.core.AccountStore
import com.wc.cwtrainer.core.DayStat
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Green
import com.wc.cwtrainer.ui.Line
import com.wc.cwtrainer.ui.NameplateCard
import com.wc.cwtrainer.ui.Pill
import com.wc.cwtrainer.ui.ScreenHeader
import com.wc.cwtrainer.ui.SectionCard
import com.wc.cwtrainer.ui.SectionTitle
import com.wc.cwtrainer.ui.Surface1
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain

/** 我的 Tab：账号、训练统计、同步与设置，取代原先分散在三处的入口 */
@Composable
fun MineScreen(
    app: AppState,
    onOpenAccount: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenMember: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenCallsign: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val ctx = LocalContext.current
    val account = AccountStore.load(ctx)
    val loggedIn = account.accessToken.isNotBlank()
    val callsign = app.prefs.data.callsign

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = "我的", subtitle = "MY STATION")
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            NameplateCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (loggedIn) "ONLINE" else "OFFLINE",
                        color = if (loggedIn) Green else TextDim,
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 2.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(if (loggedIn) Green else Line)
                    )
                    Text(
                        text = BuildConfig.VERSION_NAME,
                        color = TextDim,
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = callsign.ifBlank { "未设置呼号" },
                    color = TextMain,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 2.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(if (loggedIn) "个人中心" else "登录 / 注册", false) {
                        if (loggedIn) onOpenProfile() else onOpenAccount()
                    }
                    Pill("会员", false) { onOpenMember() }
                    Pill("呼号牌", false) { onOpenCallsign() }
                }
            }

            Spacer(Modifier.height(12.dp))
            StatsOverviewCard(app)

            Spacer(Modifier.height(10.dp))
            SectionCard {
                SectionTitle("数据与同步")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("进度同步", false) { onOpenSync() }
                    Pill("账号云同步", false) { onOpenAccount() }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "进度同步把本机记录传到自建服务；账号云同步在设备与网页端之间搬运同一份备份。",
                    color = TextDim,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
            }

            Spacer(Modifier.height(10.dp))
            SectionCard {
                SectionTitle("更多")
                Spacer(Modifier.height(4.dp))
                MenuRow("设置", "训练预设 · 电码与音频 · 主题") { onOpenSettings() }
                MenuRow("导出 / 导入备份", "换机或重装后恢复全部记录") { onOpenSettings() }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun MenuRow(title: String, desc: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                text = desc,
                color = TextDim,
                fontSize = 10.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Text(text = "›", color = Amber, fontSize = 20.sp)
    }
}

/** 训练历史：连续天数 + 7 日训练量曲线 + 最易混字符 Top 5 */
@Composable
private fun StatsOverviewCard(app: AppState) {
    val days = app.stats.last7Days()
    val streak = app.stats.streakDays()
    val confused = app.stats.topConfused()
    val today = days.lastOrNull()

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "训练历史",
                color = TextDim,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = if (streak > 0) "连续 $streak 天" else "今天还没练",
                color = if (streak > 0) Amber else TextDim,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Spacer(Modifier.height(10.dp))
        WeekBars(days)
        Spacer(Modifier.height(10.dp))
        Text(
            text = "今日 ${today?.totalCount ?: 0} 次 · 7 日合计 ${days.sumOf { it.totalCount }} 次",
            color = TextDim,
            fontSize = 11.sp
        )
        Text(
            text = "背码 ${today?.learnCount ?: 0} · 听抄 ${today?.copyCount ?: 0} · 赛事 ${today?.contestCount ?: 0}",
            color = TextDim,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(top = 2.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "最易混字符 Top 5",
            color = TextDim,
            fontSize = 11.sp,
            letterSpacing = 1.sp
        )
        Spacer(Modifier.height(6.dp))
        if (confused.isEmpty()) {
            Text(
                text = "积累一些听抄 / 背码记录后，这里会列出你最常听错的字符。",
                color = TextDim,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                confused.forEach { (c, miss) ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Surface1)
                            .border(1.dp, Line, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = c.toString(),
                            color = Amber,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = " ×$miss",
                            color = TextDim,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekBars(days: List<DayStat>) {
    val max = days.maxOfOrNull { it.totalCount }?.coerceAtLeast(1) ?: 1
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(66.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        days.forEach { d ->
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    val h = if (d.totalCount > 0) (44f * d.totalCount / max).coerceAtLeast(5f) else 2f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(h.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (d.totalCount > 0) Amber else Line)
                    )
                }
                Text(
                    text = d.date.substring(5).replace("-", "/"),
                    color = TextDim,
                    fontSize = 8.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}
