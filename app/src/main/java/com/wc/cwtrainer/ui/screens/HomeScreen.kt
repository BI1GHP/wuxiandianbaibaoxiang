package com.wc.cwtrainer.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.wc.cwtrainer.AppScreen
import com.wc.cwtrainer.AppState
import com.wc.cwtrainer.R
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.FrogCream
import com.wc.cwtrainer.ui.FrogInk
import com.wc.cwtrainer.ui.FrogOrange
import com.wc.cwtrainer.ui.FrogPaper
import com.wc.cwtrainer.ui.IsFrogTheme
import com.wc.cwtrainer.ui.Cyan
import com.wc.cwtrainer.ui.Green
import com.wc.cwtrainer.ui.Line
import com.wc.cwtrainer.ui.NameplateCard
import com.wc.cwtrainer.ui.NoticeBanner
import com.wc.cwtrainer.ui.Pill
import com.wc.cwtrainer.ui.SectionCard
import com.wc.cwtrainer.ui.Surface1
import com.wc.cwtrainer.ui.Surface2
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain
import com.wc.cwtrainer.ui.WeekBars

/**
 * 首页：① 铭牌 ② 状态速览 ③ 继续训练 CTA ④ 训练三宫格（带今日反馈）
 *      ⑤ 工具横滑 ⑥ 训练趋势 ⑦ UTC 双时区时钟
 * 首屏可见核心状态与快捷入口，滚动后查看趋势与守听时钟。
 */
@Composable
fun HomeScreen(
    app: AppState,
    onOpen: (AppScreen) -> Unit,
    onOpenWeb: (title: String, url: String) -> Unit
) {
    val s = app.prefs.data
    val today = app.stats.last7Days().lastOrNull()
    val classTag = if (s.opClass in listOf("A", "B", "C")) "  ·  ${s.opClass} 级" else ""
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    /** 打开主站网页功能（电子日志 / QSL），自动带登录令牌 */
    fun openWeb(title: String, path: String) {
        scope.launch {
            onOpenWeb(title, com.wc.cwtrainer.core.WebLinks.authedUrl(context, path))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(14.dp))

        // ⓪ 站点公告（后台发布，含会员公告）
        NoticeBanner()
        Spacer(Modifier.height(12.dp))

        // ① 铭牌：名称 + 呼号 + 操作证等级 + 设置
        NameplateCard(
            modifier = Modifier.clickable { onOpen(AppScreen.CALLSIGN) }
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (IsFrogTheme) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(50))
                            .background(FrogOrange)
                            .border(2.dp, FrogInk, RoundedCornerShape(50)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "蛤",
                            color = FrogInk,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "蛤蟆HAM宝典",
                        color = if (IsFrogTheme) FrogCream else TextMain,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "${com.wc.cwtrainer.BuildConfig.VERSION_NAME}  ·  " +
                            s.callsign.ifBlank { "未设置呼号" } + classTag,
                        color = if (IsFrogTheme) FrogOrange else Amber,
                        fontSize = 10.sp,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
                if (IsFrogTheme) {
                    Image(
                        painter = painterResource(R.drawable.frog_logo),
                        contentDescription = "蛤蟆电台",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(2.dp, FrogOrange, RoundedCornerShape(10.dp))
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Pill("设置", false) { onOpen(AppScreen.SETTINGS) }
            }
        }

        // ② 状态速览：连续天数 · 今日次数 · 掌握进度 · 正确率
        Spacer(Modifier.height(12.dp))
        StateOverviewRow(app) { onOpen(AppScreen.MINE) }

        // ③ 主 CTA：继续上次训练 + 今日计划
        Spacer(Modifier.height(12.dp))
        PlanCtaCard(app) { onOpen(it) }

        // ④ 训练三宫格（带今日练习反馈）
        Spacer(Modifier.height(14.dp))
        Text(text = "训练科目", color = TextDim, fontSize = 12.sp, letterSpacing = 2.sp)
        Spacer(Modifier.height(8.dp))
        val copyCount = today?.copyCount ?: 0
        val learnCount = today?.learnCount ?: 0
        val contestCount = today?.contestCount ?: 0
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TrainTile(
                "01", "听抄练习", "随机字母 / 数字 / 呼号，听音抄收自动判分", Amber,
                badge = if (copyCount > 0) "×$copyCount" else null,
                modifier = Modifier.weight(1f)
            ) { onOpen(AppScreen.COPY) }
            TrainTile(
                "02", "背码训练", "码表速查与听音辨码，间隔重复记牢", Green,
                badge = if (learnCount > 0) "×$learnCount" else null,
                modifier = Modifier.weight(1f)
            ) { onOpen(AppScreen.LEARN) }
            TrainTile(
                "03", "赛事听抄", "CW / SSB 盲听竞赛，判呼号与序号", Cyan,
                badge = if (contestCount > 0) "×$contestCount" else null,
                modifier = Modifier.weight(1f)
            ) { onOpen(AppScreen.CONTEST) }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AdvTile(
                "04", "AI 教练", "按成绩定位短板，生成今日 3 条训练建议", Cyan,
                modifier = Modifier.weight(1f)
            ) { onOpen(AppScreen.COACH) }
            AdvTile(
                "05", "口音适应", "15 国母语音色，呼号听辨与逐国命中率", Green,
                modifier = Modifier.weight(1f)
            ) { onOpen(AppScreen.ACCENT) }
        }

        // ⑤ 工具网格：三列平分；卫星 / 太阳系 / HF 传播预测 同处一行
        Spacer(Modifier.height(14.dp))
        Text(text = "工具", color = TextDim, fontSize = 12.sp, letterSpacing = 2.sp)
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ToolChip("解码器", "DeepCW 解码", Cyan, Modifier.weight(1f)) {
                onOpen(AppScreen.TRANSLATOR)
            }
            ToolChip("手册", "Q 短语速查", Green, Modifier.weight(1f)) {
                onOpen(AppScreen.HANDBOOK)
            }
            ToolChip("考试", "A/B/C 题库", Cyan, Modifier.weight(1f)) {
                onOpen(AppScreen.EXAM)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ToolChip("卫星", "过境 · APRS", Amber, Modifier.weight(1f)) {
                onOpen(AppScreen.SATELLITE)
            }
            ToolChip("星图", "太阳系 3D", Green, Modifier.weight(1f)) {
                onOpen(AppScreen.SOLAR)
            }
            ToolChip("传播", "VOACAP 预报", Color(0xFF2DD4BF), Modifier.weight(1f)) {
                onOpen(AppScreen.PROPAGATION)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ToolChip("APRS", "信标 · 轨迹", Amber, Modifier.weight(1f)) {
                onOpen(AppScreen.APRS)
            }
            ToolChip("日志", "电子日志 · 地图", Color(0xFFD97A22), Modifier.weight(1f)) {
                openWeb("电子日志", "/log")
            }
            ToolChip("QSL", "卡片 · 交换", Green, Modifier.weight(1f)) {
                openWeb("QSL 卡片", "/qsl")
            }
        }

        // ⑥ 训练趋势：7 日柱状图 + 今日完成 + 最易混字符
        Spacer(Modifier.height(14.dp))
        TrainingTrendCard(
            app,
            onOpenLearn = { onOpen(AppScreen.LEARN) },
            onOpenMine = { onOpen(AppScreen.MINE) }
        )

        // ⑦ UTC 双时区时钟（独立常显，守听高频刚需）
        Spacer(Modifier.height(12.dp))
        UtcBjClockCard()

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

/** ② 状态速览条：连续 / 今日 / 掌握 / 正确率，点击进「我的」 */
@Composable
private fun StateOverviewRow(app: AppState, onClick: () -> Unit) {
    val today = app.stats.last7Days().lastOrNull()
    val streak = app.stats.streakDays()
    val todayCount = today?.totalCount ?: 0
    val mastered = app.srs.masteredCount()
    val pool = app.srs.poolSize
    val accText = when {
        app.stats.learnTotal > 0 -> "${app.stats.learnCorrect * 100 / app.stats.learnTotal}%"
        app.stats.copyBest > 0f -> "${(app.stats.copyBest * 100).toInt()}%"
        else -> "—"
    }
    SectionCard(modifier = Modifier.clickable { onClick() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatChip("连续", "$streak 天", if (streak > 0) Amber else TextDim, Modifier.weight(1f))
            StatChip("今日", "$todayCount 次", Amber, Modifier.weight(1f))
            StatChip("掌握", "$mastered/$pool", Green, Modifier.weight(1f))
            StatChip("正确率", accText, Cyan, Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatChip(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            color = valueColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = label,
            color = TextDim,
            fontSize = 9.sp,
            letterSpacing = 1.sp,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

/** AppScreen → 中文科目名，用于「上次训练」 */
private fun screenLabel(s: AppScreen): String = when (s) {
    AppScreen.COPY -> "听抄"
    AppScreen.LEARN -> "背码"
    AppScreen.CONTEST -> "赛事"
    AppScreen.ACCENT -> "口音适应"
    AppScreen.COACH -> "AI 教练"
    AppScreen.TRANSLATOR -> "解码器"
    AppScreen.HANDBOOK -> "手册"
    AppScreen.EXAM -> "考试"
    else -> s.name
}

/** ③ 主 CTA 卡片：继续上次训练 + 今日计划进度，点击直达下一组未完成任务 */
@Composable
private fun PlanCtaCard(app: AppState, onOpen: (AppScreen) -> Unit) {
    val today = app.stats.last7Days().lastOrNull()
    val due = app.srs.dueCount()
    val copyDone = (today?.copyCount ?: 0) > 0
    val contestDone = (today?.contestCount ?: 0) > 0
    val dueDone = due == 0
    val last = app.prefs.lastScreen?.let { runCatching { AppScreen.valueOf(it) }.getOrNull() }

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
    val accent = if (IsFrogTheme) FrogOrange else if (allDone) Green else Amber
    val cur = if (allDone) total else doneCount + 1
    val cardModifier = if (IsFrogTheme) {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(FrogPaper)
            .border(2.dp, FrogInk, RoundedCornerShape(18.dp))
            .clickable { onOpen(next?.first ?: AppScreen.MINE) }
            .padding(horizontal = 16.dp, vertical = 13.dp)
    } else {
        Modifier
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
    }

    Column(modifier = cardModifier) {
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
        if (last != null) {
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpen(last) }
                    .padding(vertical = 2.dp)
            ) {
                Text("上次训练", color = TextDim, fontSize = 10.sp, letterSpacing = 1.sp)
                Spacer(Modifier.width(6.dp))
                Text(
                    screenLabel(last),
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.weight(1f))
                Text("继续 ›", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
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

/** ⑥ 训练趋势：7 日柱状图 + 今日完成 + 最易混字符 Top3 */
@Composable
private fun TrainingTrendCard(app: AppState, onOpenLearn: () -> Unit, onOpenMine: () -> Unit) {
    val days = app.stats.last7Days()
    val today = days.lastOrNull()
    val confused = app.stats.topConfused(3)
    val streak = app.stats.streakDays()

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "训练趋势",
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onOpenMine() }
                .padding(vertical = 2.dp)
        ) {
            Text("今日完成", color = TextDim, fontSize = 10.sp, letterSpacing = 1.sp)
            Spacer(Modifier.width(10.dp))
            TodayDot("听抄", (today?.copyCount ?: 0) > 0)
            Spacer(Modifier.width(12.dp))
            TodayDot("背码", (today?.learnCount ?: 0) > 0)
            Spacer(Modifier.width(12.dp))
            TodayDot("赛事", (today?.contestCount ?: 0) > 0)
            Spacer(Modifier.weight(1f))
            Text("统计 ›", color = Amber, fontSize = 11.sp)
        }
        if (confused.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Line.copy(alpha = 0.4f))
            )
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onOpenLearn() }
                    .padding(vertical = 2.dp)
            ) {
                Text("易混字符", color = TextDim, fontSize = 10.sp, letterSpacing = 1.sp)
                Spacer(Modifier.width(8.dp))
                confused.forEach { (c, miss) ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(Surface2)
                            .border(1.dp, Line, RoundedCornerShape(7.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = c.toString(),
                            color = Amber,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "×$miss",
                            color = TextDim,
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(start = 2.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Spacer(Modifier.weight(1f))
                Text("复习 ›", color = Cyan, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun TodayDot(label: String, done: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (done) Green else Line.copy(alpha = 0.6f))
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = if (done) TextMain else TextDim,
            fontSize = 10.sp
        )
    }
}

/** ⑦ 首页醒目时钟：UTC 与北京时间每秒刷新 */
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
            .clip(RoundedCornerShape(if (IsFrogTheme) 18.dp else 16.dp))
            .then(
                if (IsFrogTheme) Modifier.background(FrogPaper)
                else Modifier.background(Brush.horizontalGradient(listOf(Amber.copy(alpha = 0.16f), Surface1)))
            )
            .border(
                if (IsFrogTheme) 2.dp else 1.dp,
                if (IsFrogTheme) FrogInk else Amber.copy(alpha = 0.35f),
                RoundedCornerShape(if (IsFrogTheme) 18.dp else 16.dp)
            )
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

/** 蛤蟆电台主题：深棕描边 + 电台橙偏移投影卡片 */
@Composable
private fun FrogTileBox(
    dark: Boolean,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues,
    onClick: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(modifier) {
        Box(
            Modifier
                .matchParentSize()
                .padding(start = 3.dp, top = 3.dp)
                .clip(shape)
                .background(FrogOrange)
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(end = 3.dp, bottom = 3.dp)
                .clip(shape)
                .background(if (dark) FrogInk else FrogPaper)
                .border(2.dp, FrogInk, shape)
                .clickable { onClick() }
                .padding(contentPadding),
            content = content
        )
    }
}

/** 训练科目小卡片：三列排布，首屏即可点；badge 显示今日练习次数 */
@Composable
private fun TrainTile(
    index: String,
    title: String,
    desc: String,
    accent: Color,
    badge: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val dark = IsFrogTheme && index == "02"
    val labelColor = if (IsFrogTheme) FrogOrange else accent
    val titleColor = if (dark) FrogCream else TextMain
    val descColor = if (dark) Color(0xFFD8C3A5) else TextDim
    val body: @Composable ColumnScope.() -> Unit = {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .width(16.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(labelColor)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = index,
                color = labelColor,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
            Spacer(Modifier.weight(1f))
            if (badge != null) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (dark) Color(0xFF3D2A18) else labelColor.copy(alpha = 0.16f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = badge,
                        color = labelColor,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = title,
            color = titleColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = desc,
            color = descColor,
            fontSize = 10.5.sp,
            lineHeight = 15.sp,
            maxLines = 3
        )
    }
    if (IsFrogTheme) {
        FrogTileBox(
            dark = dark,
            shape = RoundedCornerShape(18.dp),
            modifier = modifier.fillMaxHeight().heightIn(min = 126.dp),
            contentPadding = PaddingValues(12.dp),
            onClick = onClick,
            content = body
        )
    } else {
        Column(
            modifier = modifier
                .fillMaxHeight()
                .heightIn(min = 126.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(accent.copy(alpha = 0.16f), Surface1)
                    )
                )
                .border(1.dp, accent.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
                .clickable { onClick() }
                .padding(12.dp),
            content = body
        )
    }
}

/** 进阶训练科目卡：标题 + 简介，自适应高度避免大字号遮挡 */
@Composable
private fun AdvTile(
    index: String,
    title: String,
    desc: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val dark = IsFrogTheme && (index == "04" || index == "06")
    val labelColor = if (IsFrogTheme) FrogOrange else accent
    val titleColor = if (dark) FrogCream else TextMain
    val descColor = if (dark) Color(0xFFD8C3A5) else TextDim
    val body: @Composable ColumnScope.() -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = index,
                color = labelColor,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                color = titleColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            Text("›", color = labelColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = desc,
            color = descColor,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            maxLines = 3
        )
    }
    if (IsFrogTheme) {
        FrogTileBox(
            dark = dark,
            shape = RoundedCornerShape(16.dp),
            modifier = modifier.fillMaxHeight().heightIn(min = 92.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            onClick = onClick,
            content = body
        )
    } else {
        Column(
            modifier = modifier
                .fillMaxHeight()
                .heightIn(min = 92.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Brush.linearGradient(
                        listOf(accent.copy(alpha = 0.12f), Surface1)
                    )
                )
                .border(1.dp, accent.copy(alpha = 0.2f), RoundedCornerShape(16.dp))
                .clickable { onClick() }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            content = body
        )
    }
}

/** 工具网格卡：解码器 / 卫星 / 星图 / 手册 / 考试 / APRS */
@Composable
private fun ToolChip(
    title: String,
    desc: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val titleColor = if (IsFrogTheme) FrogOrange else accent
    val body: @Composable ColumnScope.() -> Unit = {
        Text(text = title, color = titleColor, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.weight(1f))
        Text(text = desc, color = TextDim, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 2)
    }
    val base = modifier.height(78.dp)
    if (IsFrogTheme) {
        FrogTileBox(
            dark = false,
            shape = RoundedCornerShape(16.dp),
            modifier = base,
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 10.dp),
            onClick = onClick,
            content = body
        )
    } else {
        Column(
            modifier = base
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Brush.linearGradient(listOf(accent.copy(alpha = 0.12f), Surface1))
                )
                .border(1.dp, accent.copy(alpha = 0.18f), RoundedCornerShape(16.dp))
                .clickable { onClick() }
                .padding(horizontal = 11.dp, vertical = 10.dp),
            content = body
        )
    }
}
