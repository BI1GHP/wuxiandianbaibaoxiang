package com.wc.cwtrainer.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** 频谱中的一个 CW 信号峰 */
data class CwPeak(
    val freqHz: Double,
    val powerDb: Float,
    val snrDb: Float
)

/** 一帧频谱（已按 -fs/2 … +fs/2 重排） */
data class CwSpectrumFrame(
    /** 频谱/瀑布的采样率（宽带显示），用于 x 轴映射 */
    val outputRate: Int,
    /** 实际参与解码的基带采样率，解码窗口为中心 ±decodeRate/2 */
    val decodeRate: Int,
    val fftSize: Int,
    val centerHz: Long,
    val db: FloatArray,
    val noiseDb: Float,
    val peaks: List<CwPeak>,
    val seq: Long
)

/** 一路解码通道的实时状态 */
data class CwChannelState(
    val id: Int,
    val offsetHz: Double,
    val text: String,
    val wpm: Double,
    val dotMs: Double,
    val level: Float,
    val signal: Boolean,
    val snrDb: Float,
    val selected: Boolean
)

/**
 * CW Skimmer 风格的 SDR 处理引擎。
 *
 * 原始 I/Q（8 bit 或 16 bit）→ 抗混叠 FIR 低通 + 抽取到约 48 kHz 复数基带
 *   ├─ FFT 频谱（Hann 窗，fftshift，噪声中位数估计，峰值检测）
 *   └─ 多路并行解码通道：每路 NCO 混频到零中频 → 可调带宽（200–800 Hz）
 *        滑动窗口复滤波 → 4 ms 包络帧 → CwTimingDecoder
 *
 * 自动模式下按频谱峰值动态分配通道，覆盖整个处理带宽（最多 32 路）；
 * 手动模式只保留一路，由 selectFrequency() 指定频率。
 */
class CwSdrEngine(
    private val inputRate: Int,
    private val sensitivity: Float,
    maxChannels: Int = 16,
    centerHz: Long = 0L,
    private val invert: Boolean = false,
    initialOffsetHz: Double = 700.0
) {
    companion object {
        const val TARGET_RATE = 48000
        const val FFT_SIZE = 2048
        const val FFT_HOP = FFT_SIZE / 2
        /** 宽带频谱目标采样率，RTL-SDR 1.2M 抽取后约 200 kHz（±100 kHz） */
        const val DISPLAY_TARGET_RATE = 192000
        const val DISPLAY_FFT_SIZE = 4096
        const val DISPLAY_HOP = DISPLAY_FFT_SIZE / 2
        /** 包络帧间隔：4 ms，兼顾点划时序分辨率与 CPU */
        const val DECODE_FRAME_MS = 4
        const val MIN_BANDWIDTH_HZ = 200.0
        const val MAX_BANDWIDTH_HZ = 800.0
        const val PEAK_SNR_DB = 12f
        const val CHANNEL_LOCK_HZ = 150.0
        const val MAX_CHANNELS = 32
        const val AUDIO_TAP_RATE = 8000
        const val AUDIO_BLOCK_SAMPLES = 1024
    }

    @Volatile
    var centerHz: Long = centerHz

    val outputRate: Int
    private val decimation: Int
    private val fir: DoubleArray
    private val histI: DoubleArray
    private val histQ: DoubleArray
    private var histPos = 0
    private var decimCount = 0

    private val fft = ComplexFft(FFT_SIZE)
    private val hann = DoubleArray(FFT_SIZE)
    private val winI = DoubleArray(FFT_SIZE)
    private val winQ = DoubleArray(FFT_SIZE)
    private var winPos = 0
    private var hopCount = 0
    private val fftRe = DoubleArray(FFT_SIZE)
    private val fftIm = DoubleArray(FFT_SIZE)
    private val smoothDb = FloatArray(FFT_SIZE)
    private var smoothInit = false

    // ---- 宽带频谱链：与解码链并行，独立抽取与 FFT ----
    private val displayDecimation: Int
    private val displayRate: Int
    private val displayFir: DoubleArray
    private val dHistI: DoubleArray
    private val dHistQ: DoubleArray
    private var dHistPos = 0
    private var dDecimCount = 0
    private val dfft = ComplexFft(DISPLAY_FFT_SIZE)
    private val dHann = DoubleArray(DISPLAY_FFT_SIZE)
    private val dWinI = DoubleArray(DISPLAY_FFT_SIZE)
    private val dWinQ = DoubleArray(DISPLAY_FFT_SIZE)
    private var dWinPos = 0
    private var dHopCount = 0
    private val dFftRe = DoubleArray(DISPLAY_FFT_SIZE)
    private val dFftIm = DoubleArray(DISPLAY_FFT_SIZE)
    private val dSmoothDb = FloatArray(DISPLAY_FFT_SIZE)
    private var dSmoothInit = false
    private var decodePeaks: List<CwPeak> = emptyList()

    /** 每路解码通道送包络的样本间隔（4 ms） */
    private val frameSamples = max(1, outputRateSafe() * DECODE_FRAME_MS / 1000)

    private var totalSamples = 0L
    private var frameSeq = 0L

    /** 频谱噪声换算出的包络底噪，用于给新建通道做门限种子 */
    private var noiseEnv = 0f

    @Volatile
    private var frame: CwSpectrumFrame? = null

    /** DeepCW 音频 tap：选中通道解调后抽取到 8kHz 的单声道音频 */
    @Volatile
    var audioSink: ((FloatArray, Int) -> Unit)? = null

    private val channels = ArrayList<Channel>()
    private var nextChannelId = 1
    private var selectedId: Int? = null
    private var autoMode = true
    private var manualOffset = initialOffsetHz
    private val qSign = if (invert) -1.0 else 1.0

    private var maxChannels = maxChannels.coerceIn(1, MAX_CHANNELS)

    /** 单通道音频带宽（Hz），200–800 可调 */
    private var channelBandwidth = 400.0

    init {
        require(inputRate >= 8000) { "采样率过低" }
        decimation = max(1, (inputRate + TARGET_RATE / 2) / TARGET_RATE)
        outputRate = inputRate / decimation
        val len = min(255, max(63, decimation * 4 or 1))
        fir = designLowPass(len, 0.45 * outputRate.toDouble() / inputRate)
        histI = DoubleArray(len)
        histQ = DoubleArray(len)

        displayDecimation = max(1, (inputRate + DISPLAY_TARGET_RATE / 2) / DISPLAY_TARGET_RATE)
        displayRate = inputRate / displayDecimation
        val dLen = min(255, max(63, displayDecimation * 4 or 1))
        displayFir = designLowPass(dLen, 0.45 * displayRate.toDouble() / inputRate)
        dHistI = DoubleArray(dLen)
        dHistQ = DoubleArray(dLen)

        for (i in 0 until FFT_SIZE) {
            hann[i] = 0.5 - 0.5 * cos(2.0 * PI * i / FFT_SIZE)
        }
        for (i in 0 until DISPLAY_FFT_SIZE) {
            dHann[i] = 0.5 - 0.5 * cos(2.0 * PI * i / DISPLAY_FFT_SIZE)
        }
        if (!autoMode) ensureManualChannel()
    }

    private fun outputRateSafe(): Int =
        max(8000, inputRate / max(1, (inputRate + TARGET_RATE / 2) / TARGET_RATE))

    /** 窗函数法 FIR 低通，fc 为归一化截止频率（周期 / 输入样本） */
    private fun designLowPass(len: Int, fc: Double): DoubleArray {
        val h = DoubleArray(len)
        val mid = (len - 1) / 2.0
        var sum = 0.0
        for (n in 0 until len) {
            val m = n - mid
            val sinc = if (abs(m) < 1e-9) 2.0 * fc
            else sin(2.0 * PI * fc * m) / (PI * m)
            val window = 0.54 - 0.46 * cos(2.0 * PI * n / (len - 1))
            h[n] = sinc * window
            sum += h[n]
        }
        for (n in 0 until len) h[n] /= sum
        return h
    }

    /** 送入原始 8 bit 无符号交错 I/Q */
    @Synchronized
    fun feedIq(buf: ByteArray, length: Int = buf.size) {
        val n = length.coerceAtMost(buf.size)
        var i = 0
        while (i + 1 < n) {
            val iv = (buf[i].toInt() and 0xFF) - 127.5
            val qv = ((buf[i + 1].toInt() and 0xFF) - 127.5) * qSign
            decimate(iv, qv)
            displayDecimate(iv, qv)
            i += 2
        }
    }

    /** 送入音频接口的 16 bit 有符号交错 I/Q（立体声左右声道） */
    @Synchronized
    fun feedIq16(buf: ShortArray, length: Int = buf.size) {
        val n = length.coerceAtMost(buf.size)
        var i = 0
        while (i + 1 < n) {
            val iv = buf[i] / 256.0
            val qv = (buf[i + 1] / 256.0) * qSign
            decimate(iv, qv)
            displayDecimate(iv, qv)
            i += 2
        }
    }

    /** 直接送入复数基带（测试 / 外部预处理后），iq 为 I/Q 交错 */
    @Synchronized
    fun feedBaseband(iq: DoubleArray, sampleCount: Int) {
        var i = 0
        for (n in 0 until sampleCount) {
            processBaseband(iq[i], iq[i + 1])
            displayDecimate(iq[i], iq[i + 1])
            i += 2
        }
    }

    private fun decimate(iv: Double, qv: Double) {
        histI[histPos] = iv
        histQ[histPos] = qv
        histPos = (histPos + 1) % fir.size
        decimCount++
        if (decimCount < decimation) return
        decimCount = 0
        var si = 0.0
        var sq = 0.0
        var idx = histPos
        for (k in fir.indices) {
            idx = if (idx == 0) fir.size - 1 else idx - 1
            si += fir[k] * histI[idx]
            sq += fir[k] * histQ[idx]
        }
        processBaseband(si, sq)
    }

    /** 宽带频谱抽取链（与解码链并行） */
    private fun displayDecimate(iv: Double, qv: Double) {
        if (displayDecimation == 1) {
            displayProcess(iv, qv)
            return
        }
        dHistI[dHistPos] = iv
        dHistQ[dHistPos] = qv
        dHistPos = (dHistPos + 1) % displayFir.size
        dDecimCount++
        if (dDecimCount < displayDecimation) return
        dDecimCount = 0
        var si = 0.0
        var sq = 0.0
        var idx = dHistPos
        for (k in displayFir.indices) {
            idx = if (idx == 0) displayFir.size - 1 else idx - 1
            si += displayFir[k] * dHistI[idx]
            sq += displayFir[k] * dHistQ[idx]
        }
        displayProcess(si, sq)
    }

    private fun displayProcess(iv: Double, qv: Double) {
        dWinI[dWinPos] = iv
        dWinQ[dWinPos] = qv
        dWinPos = (dWinPos + 1) % DISPLAY_FFT_SIZE
        dHopCount++
        if (dHopCount >= DISPLAY_HOP) {
            dHopCount = 0
            computeDisplaySpectrum()
        }
    }

    /** 宽带 FFT 只负责显示；峰值仍来自解码带内的精细 FFT */
    private fun computeDisplaySpectrum() {
        var idx = dWinPos
        for (k in 0 until DISPLAY_FFT_SIZE) {
            dFftRe[k] = dWinI[idx] * dHann[k]
            dFftIm[k] = dWinQ[idx] * dHann[k]
            idx = (idx + 1) % DISPLAY_FFT_SIZE
        }
        dfft.transform(dFftRe, dFftIm)

        val db = FloatArray(DISPLAY_FFT_SIZE)
        for (j in 0 until DISPLAY_FFT_SIZE) {
            val k = (j + DISPLAY_FFT_SIZE / 2) % DISPLAY_FFT_SIZE
            val p = dFftRe[k] * dFftRe[k] + dFftIm[k] * dFftIm[k]
            db[j] = (10.0 * log10(p / (DISPLAY_FFT_SIZE.toDouble() * DISPLAY_FFT_SIZE) + 1e-12)).toFloat()
        }
        if (!dSmoothInit) {
            db.copyInto(dSmoothDb)
            dSmoothInit = true
        } else {
            for (j in 0 until DISPLAY_FFT_SIZE) {
                dSmoothDb[j] = 0.55f * dSmoothDb[j] + 0.45f * db[j]
            }
        }
        val sorted = dSmoothDb.sortedArray()
        val noise = sorted[DISPLAY_FFT_SIZE / 2]
        frame = CwSpectrumFrame(
            outputRate = displayRate,
            decodeRate = outputRate,
            fftSize = DISPLAY_FFT_SIZE,
            centerHz = centerHz,
            db = dSmoothDb.copyOf(),
            noiseDb = noise,
            peaks = decodePeaks,
            seq = ++frameSeq
        )
    }

    private fun processBaseband(iv: Double, qv: Double) {
        totalSamples++
        val nowMs = totalSamples * 1000L / outputRate

        // FFT 环形窗
        winI[winPos] = iv
        winQ[winPos] = qv
        winPos = (winPos + 1) % FFT_SIZE
        hopCount++
        if (hopCount >= FFT_HOP) {
            hopCount = 0
            computeSpectrum(nowMs)
        }

        // 多路解码
        for (ch in channels) {
            ch.process(iv, qv, nowMs)
        }
    }

    private fun computeSpectrum(nowMs: Long) {
        var idx = winPos
        for (k in 0 until FFT_SIZE) {
            fftRe[k] = winI[idx] * hann[k]
            fftIm[k] = winQ[idx] * hann[k]
            idx = (idx + 1) % FFT_SIZE
        }
        fft.transform(fftRe, fftIm)

        val db = FloatArray(FFT_SIZE)
        for (j in 0 until FFT_SIZE) {
            val k = (j + FFT_SIZE / 2) % FFT_SIZE
            val p = fftRe[k] * fftRe[k] + fftIm[k] * fftIm[k]
            val v = (10.0 * log10(p / (FFT_SIZE.toDouble() * FFT_SIZE) + 1e-12)).toFloat()
            db[j] = v
        }
        if (!smoothInit) {
            db.copyInto(smoothDb)
            smoothInit = true
        } else {
            for (j in 0 until FFT_SIZE) {
                smoothDb[j] = 0.55f * smoothDb[j] + 0.45f * db[j]
            }
        }

        val sorted = smoothDb.sortedArray()
        val noise = sorted[FFT_SIZE / 2]
        val peaks = detectPeaks(smoothDb, noise)
        updateNoiseEnv(noise)
        decodePeaks = peaks
        // 每个频谱帧都尝试分配通道，缩短新信号的首字符延迟
        assignChannels(peaks, nowMs)
    }

    /** 把频谱噪声底换算成解码包络的底噪，作为新建通道的初始门限 */
    private fun updateNoiseEnv(noiseDb: Float) {
        val lpfLen = (outputRate / channelBandwidth).roundToInt().coerceAtLeast(1)
        // noiseDb = 10log10(0.375 σ² / N)，σ 为 8 bit 尺度下的 I/Q 噪声标准差
        val sigma = 10.0.pow((noiseDb + 10.0 * log10(FFT_SIZE.toDouble()) + 4.26) / 20.0)
        // 滑动窗口长度 lpfLen 后，复包络均值 ≈ 1.253σ/√lpfLen
        val env = (1.253 * sigma / sqrt(lpfLen.toDouble()) / 127.5).toFloat()
        if (!env.isFinite() || env <= 0f) return
        // 数字静默或极低噪时也保留最小底噪，避免门限过低把邻道泄漏当成信号
        val v = env.coerceAtLeast(3e-4f)
        noiseEnv = if (noiseEnv <= 0f) v else noiseEnv * 0.8f + v * 0.2f
    }

    private fun detectPeaks(db: FloatArray, noise: Float): List<CwPeak> {
        val result = ArrayList<CwPeak>()
        val minBin = (FFT_SIZE * 0.05).toInt()
        val maxBin = FFT_SIZE - minBin
        // 局部基线：±48 bin 的 dB 均值。用局部噪声代替全局中位数，
        // 避免把噪声起伏当成信号而生成大量虚假通道。
        val prefix = DoubleArray(FFT_SIZE + 1)
        for (j in 0 until FFT_SIZE) prefix[j + 1] = prefix[j] + db[j]
        val half = 48
        var j = minBin + 2
        while (j < maxBin - 2) {
            val c = db[j]
            val lo = max(0, j - half)
            val hi = min(FFT_SIZE, j + half + 1)
            val base = ((prefix[hi] - prefix[lo]) / (hi - lo)).toFloat()
            if (c - base > PEAK_SNR_DB && c - noise > PEAK_SNR_DB &&
                c > db[j - 1] && c >= db[j + 1] &&
                c > db[j - 2] && c >= db[j + 2]
            ) {
                val left = db[j - 1].toDouble()
                val center = c.toDouble()
                val right = db[j + 1].toDouble()
                val denom = left - 2.0 * center + right
                val delta = if (abs(denom) > 1e-9) 0.5 * (left - right) / denom else 0.0
                val freq = (j - FFT_SIZE / 2 + delta.coerceIn(-0.5, 0.5)) * outputRate / FFT_SIZE
                result.add(CwPeak(freq, c, c - noise))
            }
            j++
        }
        // 合并过近的峰（Hann 主瓣/近旁瓣），按信噪比排序
        val minSpacing = max(250.0, outputRate * 4.0 / FFT_SIZE)
        val merged = ArrayList<CwPeak>()
        for (p in result.sortedByDescending { it.snrDb }) {
            if (merged.none { abs(it.freqHz - p.freqHz) < minSpacing }) {
                merged.add(p)
            }
        }
        return merged.take(max(maxChannels, 8) * 2)
    }

    private fun assignChannels(peaks: List<CwPeak>, nowMs: Long) {
        if (!autoMode) {
            val ch = ensureManualChannel()
            if (!ch.seeded && noiseEnv > 0f) ch.seedNoise(noiseEnv)
            val near = peaks.minByOrNull { abs(it.freqHz - ch.offsetHz) }
            ch.snrDb = if (near != null && abs(near.freqHz - ch.offsetHz) < CHANNEL_LOCK_HZ) near.snrDb else 0f
            return
        }

        val top = peaks.filter { abs(it.freqHz) < outputRate * 0.46 }.take(maxChannels)
        for (ch in channels) {
            val near = top.minByOrNull { abs(it.freqHz - ch.offsetHz) }
            if (near != null && abs(near.freqHz - ch.offsetHz) < CHANNEL_LOCK_HZ) {
                if (abs(near.freqHz - ch.offsetHz) > 4.0) ch.retune(near.freqHz)
                ch.snrDb = near.snrDb
                ch.lastPeakMs = nowMs
            } else {
                ch.snrDb = 0f
            }
        }
        for (p in top) {
            if (channels.any { abs(it.offsetHz - p.freqHz) < CHANNEL_LOCK_HZ }) continue
            val reusable = channels.firstOrNull {
                nowMs - it.lastPeakMs > 2500 && !it.core.signalOn && it.id != selectedId
            }
            if (reusable != null) {
                reusable.reassign(p.freqHz)
                reusable.seedNoise(noiseEnv)
                reusable.snrDb = p.snrDb
                reusable.lastPeakMs = nowMs
            } else if (channels.size < maxChannels) {
                val ch = Channel(nextChannelId++, p.freqHz)
                ch.seedNoise(noiseEnv)
                ch.snrDb = p.snrDb
                ch.lastPeakMs = nowMs
                channels.add(ch)
            }
        }
    }

    private fun ensureManualChannel(): Channel {
        if (channels.isEmpty()) {
            channels.add(Channel(nextChannelId++, manualOffset))
        }
        return channels[0]
    }

    /** 手动点选频率（相对中心频率的偏移 Hz），并切到手动模式 */
    @Synchronized
    fun selectFrequency(offsetHz: Double) {
        autoMode = false
        manualOffset = offsetHz
        channels.clear()
        val ch = ensureManualChannel()
        ch.retune(offsetHz)
        ch.seedNoise(noiseEnv)
        selectedId = ch.id
    }

    /** 回到自动多信号跟踪 */
    @Synchronized
    fun setAutoMode() {
        autoMode = true
        selectedId = null
        channels.clear()
    }

    /** 在自动模式下把某一路设为当前主显示通道 */
    @Synchronized
    fun selectChannel(id: Int) {
        selectedId = if (channels.any { it.id == id }) id else null
    }

    /** 单通道音频带宽（200–800 Hz），实时生效 */
    @Synchronized
    fun setChannelBandwidth(hz: Double) {
        channelBandwidth = hz.coerceIn(MIN_BANDWIDTH_HZ, MAX_BANDWIDTH_HZ)
        noiseEnv = 0f
        channels.forEach { it.applyBandwidth() }
    }

    fun channelBandwidthHz(): Double = channelBandwidth

    /** 全带宽解码的通道数上限（1–32），实时生效 */
    @Synchronized
    fun setMaxChannels(count: Int) {
        maxChannels = count.coerceIn(1, MAX_CHANNELS)
        while (channels.size > maxChannels) {
            val idx = channels.indexOfLast { it.id != selectedId }
            if (idx < 0) break
            channels.removeAt(idx)
        }
    }

    fun maxChannelCount(): Int = maxChannels

    /**
     * 中心频率变化（CAT 同步）。偏移量是按中心频率计算的，
     * 中心移动后原通道失效，因此清空通道并重新跟踪。
     */
    @Synchronized
    fun setCenterFreq(hz: Long) {
        if (abs(hz - centerHz) < 100) return
        centerHz = hz
        channels.clear()
        selectedId = null
        if (!autoMode) ensureManualChannel()
    }

    fun isAutoMode(): Boolean = autoMode

    fun spectrumFrame(): CwSpectrumFrame? = frame

    @Synchronized
    fun channelStates(): List<CwChannelState> {
        val main = mainChannel()
        return channels.map {
            CwChannelState(
                id = it.id,
                offsetHz = it.offsetHz,
                text = it.core.text,
                wpm = it.core.estimatedWpm,
                dotMs = it.core.avgDotMs,
                level = it.level,
                signal = it.core.signalOn,
                snrDb = it.snrDb,
                selected = it.id == main?.id
            )
        }
    }

    /** DeepCW 模型仅覆盖约 400–1200Hz 音调，窗外侧信号不送神经网络（传统引擎照常解码） */
    private val audioToneMinHz = 350.0
    private val audioToneMaxHz = 1300.0

    /** 抽取系数：把 outputRate 降到最接近 8kHz 的整数分频，实际上报 [audioTapRate] */
    private val audioDecimation: Int get() = max(1, outputRate / AUDIO_TAP_RATE)
    val audioTapRate: Int get() = outputRate / audioDecimation

    @Synchronized
    /** 仅把选中（或自动模式下最强）且音调落在模型频窗内的通道解调音频送给 DeepCW */
    private fun dispatchAudio(ch: Channel, samples: FloatArray) {
        val sel = selectedId
        if (sel != null && ch.id != sel) return
        if (sel == null && mainChannel() !== ch) return
        val off = kotlin.math.abs(ch.offsetHz)
        if (off < audioToneMinHz || off > audioToneMaxHz) return
        audioSink?.invoke(samples, audioTapRate)
    }

    fun mainChannel(): Channel? {
        if (channels.isEmpty()) return null
        if (!autoMode) return channels[0]
        selectedId?.let { id -> channels.firstOrNull { it.id == id }?.let { return it } }
        return channels.maxByOrNull {
            (if (it.core.signalOn) 1000f else 0f) + it.snrDb + it.level * 10f
        } ?: channels[0]
    }

    @Synchronized
    fun commit() {
        channels.forEach { it.core.commit() }
    }

    @Synchronized
    fun reset() {
        channels.forEach { it.core.reset() }
    }

    /** 单路解码通道：NCO 混频到零中频 + 可调带宽滑动滤波 + 时序解码 */
    inner class Channel(val id: Int, var offsetHz: Double) {
        val core = CwTimingDecoder(20.0, sensitivity)
        private var cs = 1.0
        private var sn = 0.0
        private var cosP = 1.0
        private var sinP = 0.0
        private var ring1I = DoubleArray(1)
        private var ring1Q = DoubleArray(1)
        private var ring2I = DoubleArray(1)
        private var ring2Q = DoubleArray(1)
        private var pos1 = 0
        private var pos2 = 0
        private var sum1I = 0.0
        private var sum1Q = 0.0
        private var sum2I = 0.0
        private var sum2Q = 0.0
        private var acc = 0
        private var mag = 0.0

        // DeepCW 音频 tap：滤波后重载波到音调频率，按引擎级抽取系数降到约 8kHz
        private val audioDecim get() = this@CwSdrEngine.audioDecimation
        private val audioBlock = ArrayList<Double>(max(1, outputRate / AUDIO_TAP_RATE))
        private val audioOut = ArrayList<Float>(AUDIO_BLOCK_SAMPLES)

        @Volatile
        var level = 0f

        @Volatile
        var snrDb = 0f

        var lastPeakMs = 0L

        var seeded = false
            private set

        init {
            updateStep()
            rebuildFilter()
        }

        /** 同一信号内的小幅跟频，保留滤波与解码状态 */
        fun retune(freqHz: Double) {
            offsetHz = freqHz
            updateStep()
        }

        /** 改配到另一路信号：清空滤波器与解码状态 */
        fun reassign(freqHz: Double) {
            offsetHz = freqHz
            updateStep()
            clearFilter()
            core.reset()
            seeded = false
        }

        fun applyBandwidth() {
            rebuildFilter()
        }

        fun seedNoise(env: Float) {
            if (env > 0f) {
                core.seedNoise(env * 1.5f)
                seeded = true
            }
        }

        private fun rebuildFilter() {
            val n = (outputRate / channelBandwidth).roundToInt().coerceIn(8, outputRate / 2)
            // 两级滑动平均级联：三角窗，旁瓣比单级矩形窗低约 26 dB，
            // 能压住邻近强信号泄漏，避免在间隔里被误判为持续信号。
            val l = max(4, n / 2)
            ring1I = DoubleArray(l)
            ring1Q = DoubleArray(l)
            ring2I = DoubleArray(l)
            ring2Q = DoubleArray(l)
            clearFilter()
        }

        private fun clearFilter() {
            ring1I.fill(0.0)
            ring1Q.fill(0.0)
            ring2I.fill(0.0)
            ring2Q.fill(0.0)
            pos1 = 0
            pos2 = 0
            sum1I = 0.0
            sum1Q = 0.0
            sum2I = 0.0
            sum2Q = 0.0
            acc = 0
            mag = 0.0
            audioBlock.clear()
            audioOut.clear()
        }

        private fun updateStep() {
            // NCO 递推得到 e^{jωt}，配合 process 中的旋转等效 x * e^{-jωt}，
            // 把 +offsetHz 的信号搬到零中频
            val step = 2.0 * PI * offsetHz / outputRate
            cs = cos(step)
            sn = sin(step)
        }

        fun process(iv: Double, qv: Double, nowMs: Long) {
            val phaseCos = cosP
            val phaseSin = sinP
            // 与 RTL2832 I/Q 定义一致：x * e^{-jωt} 把 +offset 信号搬到零频
            val mI = iv * cosP + qv * sinP
            val mQ = -iv * sinP + qv * cosP
            val nc = cs * cosP - sn * sinP
            sinP = sn * cosP + cs * sinP
            cosP = nc

            // 两级滑窗复数低通：窗长 ≈ 1/带宽，实时对应 200–800 Hz 选择性
            sum1I += mI - ring1I[pos1]
            sum1Q += mQ - ring1Q[pos1]
            ring1I[pos1] = mI
            ring1Q[pos1] = mQ
            pos1++
            if (pos1 >= ring1I.size) pos1 = 0

            sum2I += sum1I - ring2I[pos2]
            sum2Q += sum1Q - ring2Q[pos2]
            ring2I[pos2] = sum1I
            ring2Q[pos2] = sum1Q
            pos2++
            if (pos2 >= ring2I.size) pos2 = 0

            // 解调音频 tap：二级滤波输出（零中频复基带）重载波回 offsetHz 音调。
            // sum2 是两级窗长 l 的级联滑动和，稳态幅度为 l²·A；必须 /l² 并按
            // 8-bit I/Q 尺度 /127.5 归一化到 ±1，否则 Android 端会被硬削波。
            val l2 = ring2I.size.coerceAtLeast(1)
            val norm = l2.toDouble() * l2 * 127.5
            val zI = sum2I / norm
            val zQ = sum2Q / norm
            val audio = zI * phaseCos - zQ * phaseSin
            audioBlock.add(audio)
            if (audioBlock.size >= audioDecim) {
                var sum = 0.0
                for (v in audioBlock) sum += v
                audioBlock.clear()
                audioOut.add((sum / audioDecim).toFloat())
                if (audioOut.size >= AUDIO_BLOCK_SAMPLES) {
                    val out = FloatArray(audioOut.size)
                    for (i in out.indices) out[i] = audioOut[i]
                    audioOut.clear()
                    this@CwSdrEngine.dispatchAudio(this, out)
                }
            }

            acc++
            if (acc < frameSamples) return
            acc = 0
            val l = ring1I.size
            mag = sqrt(sum2I * sum2I + sum2Q * sum2Q) / (l.toDouble() * l) / 127.5
            core.feed(mag.toFloat(), nowMs)
            core.tick(nowMs)
            level = (mag * 3.0).toFloat().coerceIn(0f, 1f)
        }
    }
}
