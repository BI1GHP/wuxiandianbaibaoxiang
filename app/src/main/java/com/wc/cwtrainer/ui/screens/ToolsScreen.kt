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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.wc.cwtrainer.AppScreen
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Cyan
import com.wc.cwtrainer.ui.Green
import com.wc.cwtrainer.ui.Line
import com.wc.cwtrainer.ui.ScreenHeader
import com.wc.cwtrainer.ui.SectionCard
import com.wc.cwtrainer.ui.SectionTitle
import com.wc.cwtrainer.ui.Surface1
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain

/** 工具 Tab：收发电码、卫星、手册、考试，与训练科目分开 */
@Composable
fun ToolsScreen(
    onOpen: (AppScreen) -> Unit,
    onOpenWeb: (title: String, url: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun openWeb(title: String, path: String) {
        scope.launch {
            onOpenWeb(title, com.wc.cwtrainer.core.WebLinks.authedUrl(context, path))
        }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = "工具", subtitle = "TOOLS · REFERENCE")
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolTile(
                    glyph = "RX",
                    title = "CW 解码器",
                    desc = "DeepCW 神经网络解码\n麦克风 / 文件 / SDR",
                    accent = Color(0xFF7ED4FF),
                    modifier = Modifier.weight(1f)
                ) { onOpen(AppScreen.TRANSLATOR) }
                ToolTile(
                    glyph = "SAT",
                    title = "卫星追踪",
                    desc = "天宫轨迹 · 3D 地球\n过境预报",
                    accent = Amber,
                    modifier = Modifier.weight(1f)
                ) { onOpen(AppScreen.SATELLITE) }
            }

            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolTile(
                    glyph = "LOG",
                    title = "通联手册",
                    desc = "UV / 短波规范\nQ 短语全文检索",
                    accent = Color(0xFF6BE3B0),
                    modifier = Modifier.weight(1f)
                ) { onOpen(AppScreen.HANDBOOK) }
                ToolTile(
                    glyph = "EXAM",
                    title = "业余无线电考试",
                    desc = "A / B / C 题库\n错题本 · 模拟考",
                    accent = Color(0xFFB388FF),
                    modifier = Modifier.weight(1f)
                ) { onOpen(AppScreen.EXAM) }
            }

            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolTile(
                    glyph = "APRS",
                    title = "APRS 信标",
                    desc = "实时信标 · 车队 · 轨迹\n蓝牙 / 音频接入",
                    accent = Color(0xFFFFB86B),
                    modifier = Modifier.weight(1f)
                ) { onOpen(AppScreen.APRS) }
                ToolTile(
                    glyph = "SOLAR",
                    title = "太阳系星图",
                    desc = "八大行星实时位置\n可缩放到高德卫星影像",
                    accent = Cyan,
                    modifier = Modifier.weight(1f)
                ) { onOpen(AppScreen.SOLAR) }
            }

            Spacer(Modifier.height(10.dp))

            // 通联服务：与网站同源的电子日志 / QSL 电子卡片
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolTile(
                    glyph = "LOG",
                    title = "电子日志",
                    desc = "QSO 记录 · 世界地图\n云同步 · CSV 导出",
                    accent = Color(0xFFD97A22),
                    modifier = Modifier.weight(1f)
                ) { openWeb("电子日志", "/log") }
                ToolTile(
                    glyph = "QSL",
                    title = "QSL 卡片",
                    desc = "电子卡片设计\n呼号查询 · 通联交换",
                    accent = Green,
                    modifier = Modifier.weight(1f)
                ) { openWeb("QSL 卡片", "/qsl") }
            }

            Spacer(Modifier.height(10.dp))

            ToolTile(
                glyph = "PROP",
                title = "HF 传播预测",
                desc = "VOACAP 级 MUF / 可靠性 · 24 小时波段预报\n实时空间天气（SFI / Kp）与大圆路径",
                accent = Color(0xFF2DD4BF),
                modifier = Modifier.fillMaxWidth()
            ) { onOpen(AppScreen.PROPAGATION) }

            Spacer(Modifier.height(18.dp))

            SectionCard {
                SectionTitle("使用提示")
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "解码器需要麦克风权限；把「检测频率」设成电台实际侧音频率（默认 700 Hz）识别率最高。卫星追踪与太阳系星图均与网页端同源，联网时数据最新。",
                    color = TextDim,
                    fontSize = 11.sp,
                    lineHeight = 17.sp
                )
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun ToolTile(
    glyph: String,
    title: String,
    desc: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .height(126.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.16f), Surface1)
                )
            )
            .border(1.dp, accent.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(14.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(accent.copy(alpha = 0.18f))
                .padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Text(
                text = glyph,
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
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Text(
            text = desc,
            color = TextDim,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}
