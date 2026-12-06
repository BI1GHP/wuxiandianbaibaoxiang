package com.wc.cwtrainer.core

import kotlin.math.abs
import kotlin.math.max

/** 解码器的实时快照，UI 轮询读取，避免跨线程直接操作界面状态 */
data class CwSnapshot(
    val text: String = "",
    val wpm: Double = 0.0,
    val dotMs: Double = 0.0,
    val toneHz: Double = 0.0,
    val level: Float = 0f,
    val signal: Boolean = false,
    val status: String = "",
    val running: Boolean = false
)

/**
 * CW 流式时序解码核心。
 *
 * 输入是前端检测出的“信号强度包络”（每个音频帧一个 level + 时间戳），
 * 内部完成：
 *  - 自适应噪声底 + 双阈值滞回，得到稳定的 on/off 边沿；
 *  - 测量每个点划脉冲、每个间隔的持续时间；
 *  - 用滑动统计 / 聚类估计当前点长（1 个时间单位），点划按 2:1 阈值分类；
 *  - 按字母间隔（约 3 单位）、单词间隔（约 7 单位）推进状态机并查表输出。
 *
 * 音频（麦克风侧音）与 SDR（I/Q 包络）共用这一层，保证两种输入解码行为一致。
 */
class CwTimingDecoder(
    initialWpm: Double = 20.0,
    sensitivity: Float = 0.6f
) {
    private companion object {
        const val MIN_PULSE_MS = 10.0
        const val MAX_PULSE_MS = 2500.0
        const val MIN_UNIT_MS = 16.0
        const val MAX_UNIT_MS = 350.0
        const val DASH_RATIO = 2.0
        const val CHAR_GAP_UNITS = 2.2
        const val WORD_GAP_UNITS = 5.5
        const val ON_FRAMES = 2
        const val OFF_FRAMES = 2
        const val WARMUP_FRAMES = 4
        const val MAX_UNIT_SAMPLES = 12
    }

    private var sens = sensitivity.coerceIn(0f, 1f)
    private val initialUnit = (1200.0 / initialWpm.coerceIn(4.0, 66.0))
        .coerceIn(MIN_UNIT_MS, MAX_UNIT_MS)

    private var unit = initialUnit
    private var noiseFloor = 1e-5
    private var warmup = WARMUP_FRAMES
    private var isOn = false
    private var onRun = 0
    private var offRun = 0
    private var lastFrameAt = -1L
    private var downAt = -1L
    private var lastUpAt = -1L

    private val elems = ArrayList<Double>()
    private val gaps = ArrayList<Double>()
    private val unitSamples = ArrayList<Double>()
    private val dotSamples = ArrayList<Double>()
    private val out = StringBuilder()

    @Volatile
    private var levelShown = 0f

    val text: String
        @Synchronized get() = out.toString()

    val estimatedWpm: Double
        @Synchronized get() = if (unit <= 0.0) 0.0 else 1200.0 / unit

    val avgDotMs: Double
        @Synchronized get() = if (dotSamples.isEmpty()) 0.0 else dotSamples.average()

    val signalOn: Boolean
        @Synchronized get() = isOn

    val currentLevel: Float
        get() = levelShown

    @Synchronized
    fun configure(sensitivity: Float) {
        sens = sensitivity.coerceIn(0f, 1f)
    }

    /**
     * 用频谱噪声底直接播种门限，跳过启动热身，
     * 避免通道刚建立时把信号起始的第一个点吞掉。
     */
    @Synchronized
    fun seedNoise(level: Float) {
        if (level <= 0f) return
        noiseFloor = level.toDouble().coerceAtLeast(1e-6)
        warmup = 0
    }

    @Synchronized
    fun reset() {
        unit = initialUnit
        noiseFloor = 1e-5
        warmup = WARMUP_FRAMES
        isOn = false
        onRun = 0
        offRun = 0
        lastFrameAt = -1L
        downAt = -1L
        lastUpAt = -1L
        elems.clear()
        gaps.clear()
        unitSamples.clear()
        dotSamples.clear()
        out.setLength(0)
        levelShown = 0f
    }

    /** 送入一帧包络强度；nowMs 为单调时钟毫秒 */
    @Synchronized
    fun feed(level: Float, nowMs: Long) {
        val lv = max(0f, level)
        levelShown = lv
        if (lastFrameAt < 0L) {
            lastFrameAt = nowMs
            return
        }
        val dt = (nowMs - lastFrameAt).toDouble().coerceIn(1.0, 60.0)
        lastFrameAt = nowMs

        val onTh = max(noiseFloor * (3.2f - 0.8f * sens), 1e-5).toFloat()
        val holdTh = max(noiseFloor * (2.4f - 0.6f * sens), 5e-6).toFloat()
        val lit = lv > if (isOn) holdTh else onTh

        if (lit) {
            onRun++
            offRun = 0
        } else {
            offRun++
            onRun = 0
        }

        if (warmup > 0) {
            // 启动阶段先估计环境噪声底，避免把底噪当成连续信号
            noiseFloor = noiseFloor * 0.7f + lv * 0.3f
            warmup--
            if (warmup == 0) noiseFloor = max(noiseFloor, 1e-6)
            return
        }

        if (!isOn && onRun >= ON_FRAMES) {
            isOn = true
            beginSignal((nowMs - ((onRun - 1) * dt).toLong()))
        } else if (isOn && offRun >= OFF_FRAMES) {
            isOn = false
            endSignal((nowMs - ((offRun - 1) * dt).toLong()))
        }

        if (!isOn && !lit) {
            noiseFloor = noiseFloor * 0.92f + lv * 0.08f
        }
    }

    /** 空闲时推进超时判定：字符间隔到点即输出，长间隔补空格 */
    @Synchronized
    fun tick(nowMs: Long) {
        if (isOn || lastUpAt < 0L) return
        val gap = (nowMs - lastUpAt).toDouble()
        if (elems.isNotEmpty() && gap > gapLimit()) {
            flushLetter(gap)
            return
        }
        if (elems.isEmpty() && out.isNotEmpty() && !out.endsWith(" ") && gap > wordLimit()) {
            out.append(' ')
        }
    }

    /** 停止输入时把缓存中的点划立即成字 */
    @Synchronized
    fun commit() {
        if (elems.isNotEmpty()) flushLetter(0.0)
        downAt = -1L
        lastUpAt = -1L
        isOn = false
        onRun = 0
        offRun = 0
        lastFrameAt = -1L
    }

    private fun beginSignal(t: Long) {
        if (lastUpAt >= 0L) {
            val gap = (t - lastUpAt).toDouble()
            if (gap > 0.0) {
                if (elems.isNotEmpty()) {
                    if (gap > gapLimit()) {
                        flushLetter(gap)
                    } else {
                        gaps.add(gap)
                    }
                } else if (out.isNotEmpty() && !out.endsWith(" ") && gap > wordLimit()) {
                    out.append(' ')
                }
            }
        }
        downAt = t
    }

    private fun endSignal(t: Long) {
        if (downAt < 0L) return
        val dur = (t - downAt).toDouble()
        downAt = -1L
        if (dur < MIN_PULSE_MS || dur > MAX_PULSE_MS) return
        lastUpAt = t
        elems.add(dur)
    }

    private fun gapLimit(): Double {
        val last = elems.lastOrNull()
            ?: return unit * CHAR_GAP_UNITS
        val byPulse = if (last > unit * DASH_RATIO) last * 0.85 else last * 2.0
        return max(unit * CHAR_GAP_UNITS, byPulse)
    }

    private fun wordLimit(): Double = max(unit * WORD_GAP_UNITS, gapLimit() * 1.8)

    private fun flushLetter(letterGap: Double) {
        if (elems.isEmpty()) return
        val est = letterUnitEstimate(letterGap)
        if (est > 0.0) {
            unitSamples.add(est)
            if (unitSamples.size > MAX_UNIT_SAMPLES) unitSamples.removeAt(0)
            val med = median(unitSamples)
            unit = if (abs(med - unit) > unit * 0.35) med else unit * 0.7 + med * 0.3
            unit = unit.coerceIn(MIN_UNIT_MS, MAX_UNIT_MS)
        }

        val threshold = unit * DASH_RATIO
        val code = StringBuilder()
        for (d in elems) {
            if (d > threshold) {
                code.append('-')
            } else {
                code.append('.')
                dotSamples.add(d)
                if (dotSamples.size > 12) dotSamples.removeAt(0)
            }
        }
        out.append(Morse.charFor(code.toString()) ?: Morse.UNKNOWN)
        elems.clear()
        gaps.clear()
    }

    /**
     * 用当前字母内部的点划与间隔估计 1 个时间单位：
     * 点长取最短一簇脉冲，内部间隔理论上也是 1 单位；
     * 单元素字母（E/T）无法内部估计，用字母间隔 / 3 反推。
     */
    private fun letterUnitEstimate(letterGap: Double): Double {
        if (elems.isEmpty()) return 0.0
        val sorted = elems.sorted()
        val take = max(1, sorted.size / 3)
        val pulseEst = median(sorted.take(take))
        val gapEst = if (gaps.isNotEmpty()) median(gaps) else 0.0

        // 内部间隔比脉冲更可靠：通道可能在点划中途建立，
        // 第一个脉冲会被截短，但后面的间隔长度不受影响。
        val structural = when {
            gapEst > 0.0 -> gapEst
            elems.size >= 2 -> pulseEst
            else -> 0.0
        }
        if (structural > 0.0) return structural.coerceIn(MIN_UNIT_MS, MAX_UNIT_MS)

        // 单元素字母：字母间隔标准为 3 个单位；过长的停顿不参与估计
        if (letterGap > 0.0 && letterGap < unit * 15.0) {
            return (letterGap / 3.0).coerceIn(MIN_UNIT_MS, MAX_UNIT_MS)
        }
        return 0.0
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
    }
}
