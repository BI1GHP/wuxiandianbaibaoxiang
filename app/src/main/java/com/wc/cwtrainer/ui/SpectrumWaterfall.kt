package com.wc.cwtrainer.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wc.cwtrainer.core.CwChannelState
import com.wc.cwtrainer.core.CwSpectrumFrame
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val WF_BINS = 256
private const val WF_ROWS = 48

/**
 * CW Skimmer 风格频谱 + 瀑布。
 *
 * 上半：实时功率谱（自适应 dB 范围、噪声基线、峰值点、解码通道竖线）。
 * 下半：瀑布历史（逐行下移，蓝→绿→黄→红热力图）。
 * 点击任意位置把该频率交给 onSelectFreq（相对中心频率的偏移 Hz）。
 */
@Composable
fun SpectrumWaterfall(
    frame: CwSpectrumFrame?,
    channels: List<CwChannelState>,
    channelBwHz: Double = 400.0,
    modifier: Modifier = Modifier,
    onSelectFreq: (Double) -> Unit = {}
) {
    val bitmap = remember { Bitmap.createBitmap(WF_BINS, WF_ROWS, Bitmap.Config.ARGB_8888) }
    val wfImage = remember { bitmap.asImageBitmap() }
    val pixels = remember { IntArray(WF_BINS * WF_ROWS) }
    var lastSeq by remember { mutableLongStateOf(0L) }

    val textPaint = remember {
        Paint().apply {
            textSize = 24f
            typeface = Typeface.MONOSPACE
            isAntiAlias = true
        }
    }

    LaunchedEffect(frame) {
        val f = frame ?: return@LaunchedEffect
        val maxDb = f.db.maxOrNull() ?: 0f
        val minDb = max(f.noiseDb - 4f, maxDb - 55f)
        val hiDb = maxDb + 2f
        System.arraycopy(pixels, 0, pixels, WF_BINS, pixels.size - WF_BINS)
        for (x in 0 until WF_BINS) {
            val j = (x.toLong() * (f.db.size - 1) / (WF_BINS - 1)).toInt()
            val t = ((f.db[j] - minDb) / (hiDb - minDb)).coerceIn(0f, 1f)
            pixels[x] = heatColor(t)
        }
        bitmap.setPixels(pixels, 0, WF_BINS, 0, 0, WF_BINS, WF_ROWS)
        lastSeq = f.seq
    }

    BoxWithConstraints(
        modifier.clip(RoundedCornerShape(12.dp)).background(Surface2)
            .border(1.dp, Line, RoundedCornerShape(12.dp))
    ) {
        // 高度随可用宽度自适应：约为宽度的 92%，钳制在 200~320dp，
        // 窄屏自动变矮、大屏/平板自动加高，避免固定 300dp 留白或拥挤。
        val plotH = (maxWidth * 0.92f).coerceIn(200.dp, 320.dp)
        if (frame == null) {
            Box(Modifier.fillMaxWidth().height(plotH), contentAlignment = Alignment.Center) {
                Text("等待 I/Q 频谱数据…", color = TextDim, fontSize = 11.sp)
            }
        } else {
            Canvas(
                modifier = Modifier.fillMaxWidth().height(plotH)
                    .pointerInput(frame.outputRate) {
                        detectTapGestures { pos ->
                            val f = ((pos.x / size.width) - 0.5f) * frame.outputRate
                            onSelectFreq(f.toDouble())
                        }
                    }
            ) {
                val w = size.width
                val specH = size.height * 0.55f
                val wfTop = specH + 6f
                val db = frame.db
                val n = db.size

                val maxDb = db.maxOrNull() ?: 0f
                val topDb = max(maxDb + 3f, frame.noiseDb + 25f)
                val bottomDb = min(frame.noiseDb - 4f, topDb - 55f)
                val range = (topDb - bottomDb).coerceAtLeast(10f)

                fun xOf(freqHz: Double): Float =
                    (((freqHz / frame.outputRate) + 0.5) * w).toFloat()

                fun yOf(v: Float): Float =
                    specH * (1f - ((v - bottomDb) / range).coerceIn(0f, 1f))

                // 网格
                for (i in 0..3) {
                    val y = specH * i / 3f
                    drawLine(Line, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                }
                for (i in 0..4) {
                    val x = w * i / 4f
                    drawLine(Line, Offset(x, 0f), Offset(x, specH), strokeWidth = 1f)
                }

                // 频谱填充 + 折线
                val fill = Path()
                val line = Path()
                fill.moveTo(0f, specH)
                for (j in 0 until n) {
                    val x = j.toFloat() / (n - 1) * w
                    val y = yOf(db[j])
                    if (j == 0) {
                        line.moveTo(x, y)
                        fill.lineTo(x, y)
                    } else {
                        line.lineTo(x, y)
                        fill.lineTo(x, y)
                    }
                }
                fill.lineTo(w, specH)
                fill.close()
                drawPath(fill, Green.copy(alpha = 0.12f))
                drawPath(line, Green, style = Stroke(width = 2f))

                // 噪声基线
                drawLine(
                    TextDim.copy(alpha = 0.6f),
                    Offset(0f, yOf(frame.noiseDb)),
                    Offset(w, yOf(frame.noiseDb)),
                    strokeWidth = 1f
                )

                // 峰值标记
                for (p in frame.peaks.take(8)) {
                    drawCircle(
                        Amber,
                        radius = 4f,
                        center = Offset(xOf(p.freqHz), yOf(p.powerDb) - 8f)
                    )
                }

                // 解码窗口边界：宽带显示中只有中间这一段参与多路解码
                if (frame.decodeRate < frame.outputRate) {
                    val edge = xOf(frame.decodeRate / 2.0)
                    for (x in floatArrayOf(w - edge, edge)) {
                        drawLine(
                            Amber.copy(alpha = 0.35f),
                            Offset(x, 0f),
                            Offset(x, specH),
                            strokeWidth = 1.5f
                        )
                    }
                    textPaint.color = Amber.copy(alpha = 0.7f).toArgb()
                    drawContext.canvas.nativeCanvas.drawText(
                        "解码带", w - edge + 6f, specH - 26f, textPaint
                    )
                }

                // 解码通道竖线与可调带宽阴影
                val halfW = (channelBwHz / 2.0 / frame.outputRate * w).toFloat()
                for (ch in channels) {
                    val x = xOf(ch.offsetHz)
                    val c = if (ch.selected) Amber else TextDim
                    drawRect(
                        color = if (ch.selected) Amber.copy(alpha = 0.16f)
                        else Green.copy(alpha = 0.07f),
                        topLeft = Offset(x - halfW, 0f),
                        size = Size(halfW * 2f, specH)
                    )
                    drawLine(
                        c,
                        Offset(x, 0f),
                        Offset(x, specH),
                        strokeWidth = if (ch.selected) 3f else 1.5f
                    )
                    textPaint.color = c.toArgb()
                    drawContext.canvas.nativeCanvas.drawText(
                        "CH${ch.id}", x + 5f, 20f, textPaint
                    )
                }

                // 瀑布（读取 lastSeq 以订阅 draw 阶段重绘）
                if (lastSeq != 0L) {
                    drawImage(
                        image = wfImage,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(WF_BINS, WF_ROWS),
                        dstOffset = IntOffset(0, wfTop.roundToInt()),
                        dstSize = IntSize(w.roundToInt(), (size.height - wfTop).roundToInt())
                    )
                }

                // 文本标注
                textPaint.color = TextDim.toArgb()
                drawContext.canvas.nativeCanvas.drawText(
                    "噪声 ${frame.noiseDb.roundToInt()} dB", 8f, specH - 8f, textPaint
                )
                val halfK = frame.outputRate / 2000.0
                drawContext.canvas.nativeCanvas.drawText(
                    "-%.1fk".format(halfK), 8f, wfTop + 22f, textPaint
                )
                val centerText = "%.3f MHz".format(frame.centerHz / 1e6)
                drawContext.canvas.nativeCanvas.drawText(
                    centerText, w / 2f - textPaint.measureText(centerText) / 2f, wfTop + 22f, textPaint
                )
                val rightText = "+%.1fk".format(halfK)
                drawContext.canvas.nativeCanvas.drawText(
                    rightText, w - textPaint.measureText(rightText) - 8f, wfTop + 22f, textPaint
                )
            }
        }
    }
}

/** 瀑布热力配色：暗蓝 → 蓝 → 绿 → 黄 → 红 */
private fun heatColor(t: Float): Int {
    val x = t.coerceIn(0f, 1f)
    val r: Int
    val g: Int
    val b: Int
    when {
        x < 0.25f -> {
            r = 0
            g = 0
            b = (x / 0.25f * 170).toInt()
        }
        x < 0.5f -> {
            r = 0
            g = ((x - 0.25f) / 0.25f * 190).toInt()
            b = 170
        }
        x < 0.75f -> {
            r = ((x - 0.5f) / 0.25f * 255).toInt()
            g = 190 + ((x - 0.5f) / 0.25f * 50).toInt()
            b = (170 * (1f - (x - 0.5f) / 0.25f)).toInt()
        }
        else -> {
            r = 255
            g = (240 * (1f - (x - 0.75f) / 0.25f)).toInt()
            b = 0
        }
    }
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}
