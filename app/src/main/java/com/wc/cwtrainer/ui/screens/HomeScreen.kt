package com.wc.cwtrainer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.delay
import com.wc.cwtrainer.AppScreen
import com.wc.cwtrainer.AppState
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Cyan
import com.wc.cwtrainer.ui.Green
import com.wc.cwtrainer.ui.Line
import com.wc.cwtrainer.ui.NameplateCard
import com.wc.cwtrainer.ui.Pill
import com.wc.cwtrainer.ui.SectionCard
import com.wc.cwtrainer.ui.Surface1
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain

/**
 * 首页：① 压缩铭牌 ② 主 CTA（继续 + 今日计划合并）③ 三宫格 ④ 工具横滑 ⑤ 折叠弱化区
 * 首屏即可触达全部科目，滚动长度约为旧版一半。
 */
@Composable
fun HomeScreen(app: AppState, onOpen: (AppScreen) -> Unit) {
    val s = app.prefs.data
    var weakOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(14.dp))

        // ① 铭牌：高度减半，仅保留名称 + 呼号 + 设置
        NameplateCard(
            modifier = Modifier.clickable { onOpen(AppScreen.CALLSIGN) }
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "蛤蟆HAM宝典",
                        color = TextMain,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "${com.wc.cwtrainer.BuildConfig.VERSION_NAME}  ·  " +
                            s.callsign.ifBlank { "未设置呼号" },
                        color = Amber,
                        fontSize = 10.sp,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
                Pill("设置", false) { onOpen(AppScreen.SETTINGS) }
            }
        }

        // ② 主 CTA：继续上次训练与今日计划合并为一张
        Spacer(Modifier.height(12.dp))
        PlanCtaCard(app) { onOpen(it) }

        // ③ 训练三宫格
        Spacer(Modifier.height(14.dp))
        Text(
            text = "训练科目",
            color = TextDim,
            fontSize = 12.sp,
            letterSpacing = 2.sp
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TrainTile("01", "听抄", "听音抄收\n自动判分", Amber, Modifier.weight(1f)) {
                onOpen(AppScreen.COPY)
            }
            TrainTile("02", "背码", "码表速查\n听辨复习", Green, Modifier.weight(1f)) {
                onOpen(AppScreen.LEARN)
            }
            TrainTile("03", "赛事", "CW / SSB\n盲听判分", Cyan, Modifier.weight(1f)) {
                onOpen(AppScreen.CONTEST)
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "进阶", color = TextDim, fontSize = 10.sp, letterSpacing = 1.sp)
            Spacer(Modifier.width(4.dp))
            MiniLink("AI 教练") { onOpen(AppScreen.COACH) }
            Spacer(Modifier.width(6.dp))
            MiniLink("口音适应") { onOpen(AppScreen.ACCENT) }
        }

        // ④ 工具横滑
        Spacer(Modifier.height(14.dp))
        Text(
            text = "工具",
            color = TextDim,
            fontSize = 12.sp,
            letterSpacing = 2.sp
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ToolChip("翻译器", "SDR 解码 · 文本转 CW", Cyan) {
                onOpen(AppScreen.TRANSLATOR)
            }
            ToolChip("卫星", "过境预报 · APRS", Amber) { onOpen(AppScreen.SATELLITE) }
            ToolChip("手册", "Q 短语速查", Green) { onOpen(AppScreen.HANDBOOK) }
            ToolChip("考试", "A/B/C 题库", Cyan) { onOpen(AppScreen.EXAM) }
        }

        // ⑤ 弱化区：UTC 时钟与统计默认折叠
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Surface1)
                .border(1.dp, Line, RoundedCornerShape(12.dp))
                .clickable { weakOpen = !weakOpen }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "UTC 时钟 · 训练统计",
                color = TextDim,
                fontSize = 11.sp,
                letterSpacing = 1.sp
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = if (weakOpen) "收起 ⌃" else "展开 ⌄",
                color = TextDim,
                fontSize = 11.sp
            )
        }
        if (weakOpen) {
            Spacer(Modifier.height(8.dp))
            UtcBjClockCard()
            Spacer(Modifier.height(8.dp))
            StatsSummaryRow(app) { onOpen(AppScreen.MINE) }
        }

        Spacer(Modifier.height(14.dp))
        Text(
            text = "提示：听抄与发码请使用有线耳机或外放，避免扬声器回授到麦克风。",
            color = TextDim,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Spacer(Modifier.height(24.dp))
    }
}

/** 主 CTA 卡片：展示今日计划进度，点击直达下一组未完成任务 */
@Composable
private fun PlanCtaCard(app: AppState, onOpen: (AppScreen) -> Unit) {
    val today = app.stats.last7Days().lastOrNull()
    val due = app.srs.dueCount()
    val copyDone = (today?.copyCount ?: 0) > 0
    val contestDone = (today?.contestCount ?: 0) > 0
    val dueDone = due == 0

    val items = listOf(
        Triple(
            AppScreen.LEARN,
            if (dueDone) "今日字符复习已完成" else "复习 $due 个到期字符",
            "间隔重复 · 约 5 分钟"
        ) to dueDone,
        Triple(
            AppScreen.COPY,
            if (copyDone) "今日听抄已完成" else "听抄 5 组字符",
            "随机字母 / 数字，听后判分 · 约 7 分钟"
        ) to copyDone,
        Triple(
            AppScreen.CONTEST,
            if (contestDone) "今日赛事已完成" else "赛事听抄 1 轮",
            "CW / SSB 盲听与判分 · 约 3 分钟"
        ) to contestDone
    )
    val total = items.size
    val doneCount = items.count { it.second }
    val allDone = doneCount == total
    val next = items.firstOrNull { !it.second }?.first
    val accent = if (allDone) Green else Amber
    val cur = if (allDone) total else doneCount + 1

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.linearGradient(
                    listOf(accent.copy(alpha = if (allDone) 0.10f else 0.20f), Surface1)
                )
            )
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .clickable { onOpen(next?.first ?: AppScreen.MINE) }
            .padding(horizontal = 16.dp, vertical = 13.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "继续 · 今日计划",
                color = accent,
                fontSize = 11.sp,
                letterSpacing = 2.sp
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "第 $cur/$total 组",
                color = TextDim,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Spacer(Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = next?.second ?: "今日计划已完成",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = next?.third ?: "已完成 $doneCount/$total · 明日继续保持",
                    color = TextDim,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Text(
                text = if (allDone) "查看 ›" else "开始 ›",
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(9.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Line)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(doneCount.toFloat() / total)
                    .height(4.dp)
                    .background(accent)
            )
        }
    }
}

/** 进阶入口小链接：AI 教练 / 口音适应，占用一行文本高度 */
@Composable
private fun MiniLink(label: String, onClick: () -> Unit) {
    Text(
        text = "$label ›",
        color = Cyan,
        fontSize = 11.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 4.dp, vertical = 2.dp)
    )
}

/** 首页醒目时钟：UTC 与北京时间每秒刷新 */
@Composable
private fun UtcBjClockCard() {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val instant = Instant.ofEpochMilli(now)
    val utc = instant.atZone(ZoneOffset.UTC)
    val bj = instant.atZone(ZoneId.of("Asia/Shanghai"))
    fun two(v: Int) = if (v < 10) "0$v" else "$v"
    val week = "日一二三四五六"[bj.dayOfWeek.value % 7]
    val dateText = "${bj.year}-${two(bj.monthValue)}-${two(bj.dayOfMonth)} 周$week"

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(listOf(Amber.copy(alpha = 0.16f), Surface1)))
            .border(1.dp, Amber.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("UTC 时间", color = TextDim, fontSize = 10.sp, letterSpacing = 2.sp)
                Text(
                    text = "${two(utc.hour)}:${two(utc.minute)}:${two(utc.second)}",
                    color = Amber,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
            Box(Modifier.width(1.dp).height(40.dp).background(Line))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("北京时间", color = TextDim, fontSize = 10.sp, letterSpacing = 2.sp)
                Text(
                    text = "${two(bj.hour)}:${two(bj.minute)}:${two(bj.second)}",
                    color = Amber,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = dateText,
            color = TextDim,
            fontSize = 11.sp,
            letterSpacing = 1.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** 训练科目小卡片：三列排布，首屏即可点 */
@Composable
private fun TrainTile(
    index: String,
    title: String,
    desc: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .height(100.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.16f), Surface1)
                )
            )
            .border(1.dp, accent.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(18.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(accent)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = index,
                color = accent,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = title,
            color = TextMain,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Text(
            text = desc,
            color = TextDim,
            fontSize = 9.sp,
            lineHeight = 12.sp,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

/** 工具横滑卡：翻译器 / 卫星 / 手册 / 考试 */
@Composable
private fun ToolChip(title: String, desc: String, accent: Color, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(152.dp)
            .height(76.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.linearGradient(listOf(accent.copy(alpha = 0.12f), Surface1))
            )
            .border(1.dp, accent.copy(alpha = 0.18f), RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(text = title, color = accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        Text(text = desc, color = TextDim, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 2)
    }
}

/** 首页只留一行统计摘要，明细统一到「我的」 */
@Composable
private fun StatsSummaryRow(app: AppState, onClick: () -> Unit) {
    val today = app.stats.last7Days().lastOrNull()
    SectionCard(modifier = Modifier.clickable { onClick() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(text = "训练统计", color = TextDim, fontSize = 11.sp)
                Text(
                    text = "连续 ${app.stats.streakDays()} 天 · 今日 ${today?.totalCount ?: 0} 次",
                    color = TextMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            Text(text = "查看 ›", color = Amber, fontSize = 12.sp)
        }
    }
}
