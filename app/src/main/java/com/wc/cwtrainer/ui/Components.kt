package com.wc.cwtrainer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wc.cwtrainer.core.DayStat
import com.wc.cwtrainer.core.UiSounds

/**
 * 设备铭牌底板：面板色 + 描边 + 四角螺钉。
 * 用于页头与首页品牌区，统一「这台机器」的视觉语言。
 */
@Composable
fun NameplateCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    if (IsFrogTheme) {
        Box(modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .matchParentSize()
                    .padding(start = 4.dp, top = 4.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(FrogOrange)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp, bottom = 4.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(FrogInk)
                    .border(2.dp, FrogInk, RoundedCornerShape(22.dp))
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                content = content
            )
        }
        return
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(
                        Amber.copy(alpha = 0.14f),
                        Surface1.copy(alpha = 0.96f),
                        Surface2.copy(alpha = 0.96f)
                    )
                )
            )
            .border(1.dp, Line, RoundedCornerShape(18.dp))
    ) {
        // 顶部高光细线：玻璃面板质感
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                        listOf(Color.Transparent, Amber.copy(alpha = 0.55f), Color.Transparent)
                    )
                )
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 13.dp),
            content = content
        )
    }
}

/**
 * 统一页头：铭牌样式，左侧返回键 + 标题/副标题，右侧电源指示灯 + 状态。
 * 各训练页无需改动调用方式，仅按需补 subtitle / status。
 */
@Composable
fun ScreenHeader(
    title: String,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    status: String = "READY"
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Surface1)
                    .border(1.dp, Line, CircleShape)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Text(text = "‹", color = TextMain, fontSize = 22.sp)
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = TextMain,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
            subtitle?.let {
                Text(
                    text = it.uppercase(),
                    color = TextDim,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.6.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Green.copy(alpha = 0.10f))
                .border(1.dp, Green.copy(alpha = 0.28f), RoundedCornerShape(999.dp))
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(Green)
            )
            Text(
                text = status,
                color = Green,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp,
                modifier = Modifier.padding(start = 5.dp)
            )
        }
    }
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    if (IsFrogTheme) {
        Box(modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .matchParentSize()
                    .padding(start = 4.dp, top = 4.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(FrogOrange)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp, bottom = 4.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(FrogPaper)
                    .border(2.dp, FrogInk, RoundedCornerShape(18.dp))
                    .padding(16.dp),
                content = content
            )
        }
        return
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Surface1)
            .border(1.dp, Line, RoundedCornerShape(16.dp))
            .padding(16.dp),
        content = content
    )
}

@Composable
fun SectionTitle(text: String, trailing: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            color = TextDim,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        if (trailing != null) {
            Text(
                text = trailing,
                color = Amber,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
fun Pill(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (IsFrogTheme) {
                    if (selected) FrogInk else FrogPaper
                } else {
                    if (selected) Amber.copy(alpha = 0.16f) else Surface1
                }
            )
            .border(
                if (IsFrogTheme) 2.dp else 1.dp,
                if (selected && IsFrogTheme) FrogInk else if (selected) Amber else Line,
                RoundedCornerShape(50)
            )
            .clickable {
                UiSounds.tick()
                onClick()
            }
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            color = if (selected) (if (IsFrogTheme) FrogCream else Amber) else TextDim,
            fontSize = 14.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    steps: Int = 0,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, color = TextDim, fontSize = 13.sp)
            Text(
                text = valueText,
                color = Amber,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** 紧凑码速调节条：- 按钮 + 数值 + + 按钮，5~120 WPM */
@Composable
fun WpmAdjuster(
    wpm: Int,
    onWpm: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "码速"
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Surface2)
            .border(1.dp, Line, RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = TextDim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 28.dp, minHeight = 28.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Surface1)
                .border(1.dp, Line, RoundedCornerShape(6.dp))
                .clickable {
                    if (wpm > 5) {
                        UiSounds.tick()
                        onWpm(wpm - 1)
                    }
                }
                .padding(horizontal = 4.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) { Text("−", color = Amber, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        Text(
            text = "$wpm",
            color = Amber, fontSize = 14.sp,
            fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 28.dp, minHeight = 28.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Surface1)
                .border(1.dp, Line, RoundedCornerShape(6.dp))
                .clickable {
                    if (wpm < 120) {
                        UiSounds.tick()
                        onWpm(wpm + 1)
                    }
                }
                .padding(horizontal = 4.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center
        ) { Text("+", color = Amber, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        Text("WPM", color = TextDim, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(start = 4.dp))
    }
}

/** 点/划按键，支持多指独立按下抬起（每个 Keypad 只跟踪按下本按钮的 pointerId） */
@Composable
fun Keypad(
    label: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keypadKey: Int = 0,
    onDown: () -> Unit,
    onUp: () -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (pressed) accent.copy(alpha = 0.32f) else accent.copy(alpha = 0.10f))
            .border(
                1.dp,
                accent.copy(alpha = if (pressed) 0.95f else 0.42f),
                RoundedCornerShape(18.dp)
            )
            // 每个 Keypad 用独立 key → Compose 创建独立 gesture detector，互不干扰
            .pointerInput(enabled, keypadKey) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    // 按下：requireUnconsumed=false 让多个 Keypad 都能收到同一次多指点按
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val myPointerId = down.id  // 记住按下本按钮的那个手指 ID
                    pressed = true
                    onDown()
                    // 等待 **我们的那个手指** 释放，忽略其他手指的事件
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        val myChange = ev.changes.firstOrNull { it.id == myPointerId }
                        if (myChange != null && !myChange.pressed) break
                    }
                    pressed = false
                    onUp()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = label,
                color = if (enabled) accent else TextDim,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold
            )
            if (sub.isNotEmpty()) {
                Text(
                    text = sub,
                    color = TextDim,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}

@Composable
fun InfoRow(label: String, value: String, valueColor: Color = TextMain) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, color = TextDim, fontSize = 13.sp)
        Text(text = value, color = valueColor, fontSize = 13.sp)
    }
}

@Composable
fun DotDashText(code: String, color: Color = Amber, size: Int = 13) {
    Text(
        text = code,
        color = color,
        fontSize = size.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium
    )
}

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) Amber else Surface2)
            .clickable(enabled = enabled) {
                UiSounds.click()
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (enabled) Color(0xFF1A1200) else TextDim,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun GhostButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Surface2)
            .border(1.dp, Line, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled) {
                UiSounds.tick()
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (enabled) TextMain else TextDim,
            fontSize = 14.sp
        )
    }
}

@Composable
fun Tag(text: String, color: Color = Amber) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(text = text, color = color, fontSize = 12.sp)
    }
}

@Composable
fun MonoLabel(text: String, size: Int = 13, color: Color = TextDim) {
    Text(
        text = text,
        color = color,
        fontSize = size.sp,
        fontFamily = FontFamily.Monospace
    )
}

@Composable
fun DividerLine() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .background(Line.copy(alpha = 0.4f))
            .padding(top = 1.dp)
    )
}

/**
 * 最近 7 天训练量柱状图：柱高=当日训练总次数，无训练日画浅色占位。
 * 首页与「我的」共用同一图表，视觉保持一致。
 */
@Composable
fun WeekBars(days: List<DayStat>, modifier: Modifier = Modifier) {
    val max = days.maxOfOrNull { it.totalCount }?.coerceAtLeast(1) ?: 1
    Row(
        modifier = modifier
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

/** 播放期间保持屏幕常亮：避免长报文/赛事听抄听到一半熄屏断音 */
@Composable
fun KeepScreenOn(active: Boolean) {
    val view = LocalView.current
    DisposableEffect(active) {
        if (active) view.keepScreenOn = true
        onDispose { if (active) view.keepScreenOn = false }
    }
}

/**
 * 呼号/代码显示：数字用琥珀色加粗、字母保持原色，避免数字 0 与字母 O 混淆。
 * 用于抄收选项、呼号输入、复盘等需要逐字符辨认的位置。
 */
fun digitHighlighted(
    text: String,
    letterColor: Color,
    digitColor: Color = Amber
): AnnotatedString = buildAnnotatedString {
    text.forEach { ch ->
        val style = if (ch.isDigit()) {
            SpanStyle(color = digitColor, fontWeight = FontWeight.Bold)
        } else {
            SpanStyle(color = letterColor)
        }
        withStyle(style) { append(ch) }
    }
}

/** BasicTextField 用：把输入里的数字染成琥珀色，和字母 O 区分开 */
class DigitHighlightTransformation(
    private val letterColor: Color,
    private val digitColor: Color = Amber
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText =
        TransformedText(digitHighlighted(text.text, letterColor, digitColor), OffsetMapping.Identity)
}

/** 主 Tab：训练 / 工具 / 我的 */
enum class MainTab(val label: String, val glyph: String) {
    TRAIN("训练", "◈"),
    TOOLS("工具", "◇"),
    MINE("我的", "○")
}

/**
 * 底部三 Tab 导航。
 * 只在三个一级页面显示；进入二级页面后隐藏，返回键回到所属 Tab。
 */
@Composable
fun BottomNav(current: MainTab, onSelect: (MainTab) -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(if (IsFrogTheme) FrogPaper else Surface1.copy(alpha = 0.92f))
                .border(if (IsFrogTheme) 2.dp else 1.dp, if (IsFrogTheme) FrogInk else Line, RoundedCornerShape(24.dp))
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MainTab.values().forEach { tab ->
                val active = tab == current
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            if (IsFrogTheme) {
                                if (active) FrogInk else Color.Transparent
                            } else {
                                if (active) Amber.copy(alpha = 0.14f) else Color.Transparent
                            }
                        )
                        .clickable { onSelect(tab) }
                        .padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val tint = when {
                        IsFrogTheme && active -> FrogCream
                        active -> Amber
                        else -> TextDim
                    }
                    NavIcon(tab, tint, active)
                    Text(
                        text = tab.label,
                        color = tint,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
            }
        }
    }
}

/** 底部导航线性图标：统一 18dp 画布、圆头描边 */
@Composable
private fun NavIcon(tab: MainTab, tint: Color, active: Boolean) {
    Canvas(Modifier.size(18.dp)) {
        val w = 1.7.dp.toPx()
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        when (tab) {
            MainTab.TRAIN -> {
                // 电波脉冲：折线波形
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(1.dp.toPx(), size.height * 0.55f)
                    lineTo(size.width * 0.28f, size.height * 0.55f)
                    lineTo(size.width * 0.42f, size.height * 0.18f)
                    lineTo(size.width * 0.6f, size.height * 0.84f)
                    lineTo(size.width * 0.74f, size.height * 0.5f)
                    lineTo(size.width - 1.dp.toPx(), size.height * 0.5f)
                }
                drawPath(path, tint, style = stroke)
            }
            MainTab.TOOLS -> {
                // 四宫格
                val gap = 2.2.dp.toPx()
                val cell = (size.width - gap) / 2f
                val r = androidx.compose.ui.geometry.CornerRadius(2.5.dp.toPx())
                for (i in 0..1) for (j in 0..1) {
                    drawRoundRect(
                        color = tint,
                        topLeft = androidx.compose.ui.geometry.Offset(i * (cell + gap), j * (cell + gap)),
                        size = androidx.compose.ui.geometry.Size(cell, cell),
                        cornerRadius = r,
                        style = stroke
                    )
                }
            }
            MainTab.MINE -> {
                // 人像：头部圆 + 肩部弧线
                drawCircle(tint, radius = size.width * 0.2f, center = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * 0.3f), style = stroke)
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(size.width * 0.14f, size.height * 0.9f)
                    cubicTo(
                        size.width * 0.14f, size.height * 0.62f,
                        size.width * 0.86f, size.height * 0.62f,
                        size.width * 0.86f, size.height * 0.9f
                    )
                }
                drawPath(path, tint, style = stroke)
            }
        }
    }
}
