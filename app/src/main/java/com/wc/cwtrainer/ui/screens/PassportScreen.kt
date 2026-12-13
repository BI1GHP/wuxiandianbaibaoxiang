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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wc.cwtrainer.AppState
import com.wc.cwtrainer.core.DayStat
import com.wc.cwtrainer.core.PassportRank
import com.wc.cwtrainer.core.nextRankOf
import com.wc.cwtrainer.core.rankOf
import com.wc.cwtrainer.core.rankProgress
import com.wc.cwtrainer.core.trainingPoints
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Bg
import com.wc.cwtrainer.ui.Green
import com.wc.cwtrainer.ui.ScreenHeader
import com.wc.cwtrainer.ui.SectionCard
import com.wc.cwtrainer.ui.SectionTitle
import com.wc.cwtrainer.ui.Surface2
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.shareCardImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// —— 训练护照：与 QSL 成绩单同一套纸感，独立于 App 主题 ——
private val PptPaper = Color(0xFFFAF4E6)
private val PptInk = Color(0xFF2B2620)
private val PptLine = Color(0xFFD8CBB4)
private val PptAmber = Color(0xFFB07C1F)
private val PptGreen = Color(0xFF2F7D5B)
private val PptDim = Color(0xFF8A7E6B)

private fun nowText(pattern: String): String =
    SimpleDateFormat(pattern, Locale.CHINA).format(Date())

private fun pctText(v: Float): String =
    if (v <= 0f) "—" else "${(v * 100).toInt()}%"

/**
 * 训练护照：把连续天数、段位、签到、背码 / 听抄 / 赛事 / 口音成绩
 * 汇总为一张可分享的纸感卡片，分享时裁切为 PNG。
 */
@Composable
fun PassportScreen(app: AppState, onBack: () -> Unit) {
    val s = app.prefs.data
    val context = LocalContext.current
    val view = LocalView.current
    var cardBounds by remember { mutableStateOf<Rect?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val points = trainingPoints(app.stats, app.checkIn.totalPoints)
    val rank = rankOf(points)
    val next = nextRankOf(points)
    val progress = rankProgress(points)
    val passedLevels = listOf(
        "A" to app.exam.historyA,
        "B" to app.exam.historyB,
        "C" to app.exam.historyC
    ).filter { (_, history) -> history.any { it.passed } }
        .joinToString(" / ") { it.first }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
    ) {
        ScreenHeader("训练护照", onBack, subtitle = "PASSPORT · TRAINING")

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "把训练成绩收进护照：连续天数、段位、签到与各项最佳成绩，可一键生成图片分享。",
                color = TextDim,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )

            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { cardBounds = it.boundsInWindow() }
            ) {
                PassportCard(
                    callsign = s.callsign.ifBlank { "BI1GHP" },
                    opClass = s.opClass,
                    motto = s.motto,
                    rank = rank,
                    points = points,
                    streak = app.stats.streakDays(),
                    checkInStreak = app.checkIn.currentStreak(),
                    learnTotal = app.stats.learnTotal,
                    learnCorrect = app.stats.learnCorrect,
                    copyBest = app.stats.copyBest,
                    contestRate = app.stats.contestRate,
                    hasContest = app.stats.contestTotal > 0,
                    accentBest = app.accent.best.values.maxOrNull() ?: 0f,
                    passedLevels = passedLevels,
                    days = app.stats.last7Days()
                )
            }

            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Amber)
                    .clickable {
                        shareCardImage(context, view, cardBounds, "分享训练护照")
                            .onFailure { message = "分享失败：${it.message}" }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "分享训练护照",
                    color = Color(0xFF1A1200),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            message?.let {
                Text(
                    text = it,
                    color = TextDim,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            Spacer(Modifier.height(12.dp))
            SectionCard {
                SectionTitle("段位进度", trailing = "$points 分")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = rank.name,
                        color = Amber,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = next?.let { "下一段位 ${it.name}" } ?: "已达最高段位",
                        color = if (next == null) Green else TextDim,
                        fontSize = 10.sp
                    )
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Surface2)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Amber)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = next?.let {
                        "再获得 ${it.minPoints - points} 积分晋升「${it.name}」；积分来自背码、听抄、赛事与每日签到。"
                    } ?: "你已抵达最高段位「${rank.name}」，继续刷新自己的赛事成绩吧。",
                    color = TextDim,
                    fontSize = 10.sp,
                    lineHeight = 15.sp
                )
            }

            Text(
                text = "护照数据全部来自本机训练记录，不上传服务器；分享图为本地生成的 PNG。",
                color = TextDim,
                fontSize = 10.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 10.dp, bottom = 20.dp)
            )
        }
    }
}

@Composable
private fun PassportCard(
    callsign: String,
    opClass: String,
    motto: String,
    rank: PassportRank,
    points: Int,
    streak: Int,
    checkInStreak: Int,
    learnTotal: Int,
    learnCorrect: Int,
    copyBest: Float,
    contestRate: Float,
    hasContest: Boolean,
    accentBest: Float,
    passedLevels: String,
    days: List<DayStat>
) {
    val learnRate = if (learnTotal <= 0) 0f else learnCorrect.toFloat() / learnTotal

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(PptPaper)
            .border(1.6.dp, PptInk, RoundedCornerShape(8.dp))
            .padding(5.dp)
            .border(0.8.dp, PptLine, RoundedCornerShape(4.dp))
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "TRAINING PASSPORT",
                        color = PptDim,
                        fontSize = 7.sp,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.8.sp
                    )
                    Text(
                        text = "训练护照",
                        color = PptAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "NO. WC-${nowText("yyyyMMdd")}",
                        color = PptDim,
                        fontSize = 7.sp,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "蛤蟆HAM宝典",
                        color = PptDim,
                        fontSize = 7.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = callsign,
                        color = PptInk,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 2.sp
                    )
                    Text(
                        text = "OP · ${if (opClass == "NONE") "未考证" else opClass}  ·  ${motto.ifBlank { "73" }}",
                        color = PptDim,
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .rotate(-6f)
                        .border(2.dp, PptAmber, RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = rank.name,
                            color = PptAmber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = rank.en,
                            color = PptAmber.copy(alpha = 0.75f),
                            fontSize = 6.sp,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.2.sp
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(PptInk.copy(alpha = 0.5f)))
            Spacer(Modifier.height(10.dp))

            Row(Modifier.fillMaxWidth()) {
                PassportStat(Modifier.weight(1f), "连续训练", "$streak 天")
                PassportStat(Modifier.weight(1f), "连续签到", "$checkInStreak 天")
            }
            Spacer(Modifier.height(9.dp))
            Row(Modifier.fillMaxWidth()) {
                PassportStat(Modifier.weight(1f), "背码题数", "$learnTotal")
                PassportStat(Modifier.weight(1f), "背码正确率", pctText(learnRate))
            }
            Spacer(Modifier.height(9.dp))
            Row(Modifier.fillMaxWidth()) {
                PassportStat(Modifier.weight(1f), "听抄最佳", pctText(copyBest))
                PassportStat(
                    Modifier.weight(1f),
                    "赛事正确率",
                    if (hasContest) pctText(contestRate) else "—"
                )
            }
            Spacer(Modifier.height(9.dp))
            Row(Modifier.fillMaxWidth()) {
                PassportStat(Modifier.weight(1f), "口音最佳", pctText(accentBest))
                PassportStat(Modifier.weight(1f), "训练积分", "$points")
            }

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "近 7 日训练",
                    color = PptDim,
                    fontSize = 7.sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.2.sp,
                    modifier = Modifier.width(64.dp)
                )
                WeekBars(
                    days = days,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "模拟考通过  ${passedLevels.ifBlank { "—" }}",
                    color = PptGreen,
                    fontSize = 8.sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "73 DE $callsign",
                    color = PptDim,
                    fontSize = 7.sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.1.sp
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "·−·−·  ·−··  ···−  ·",
                    color = PptAmber.copy(alpha = 0.7f),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.sp
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = nowText("yyyy.MM.dd"),
                    color = PptDim,
                    fontSize = 7.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun PassportStat(modifier: Modifier, label: String, value: String) {
    Column(modifier) {
        Text(
            text = value,
            color = PptInk,
            fontSize = 15.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = label,
            color = PptDim,
            fontSize = 7.sp,
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(top = 1.dp)
        )
    }
}

@Composable
private fun WeekBars(days: List<DayStat>, modifier: Modifier = Modifier) {
    val max = days.maxOfOrNull { it.totalCount }?.coerceAtLeast(1) ?: 1
    Row(
        modifier = modifier.height(26.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        days.forEach { d ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height((5f + 21f * d.totalCount / max).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (d.totalCount > 0) PptAmber else PptLine)
            )
        }
    }
}
