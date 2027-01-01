package com.wc.cwtrainer.core

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 麦克风 / 侧音输入的传统 DSP 解码器：
 * 16 kHz 单声道 → 每 16 ms 一帧 → Goertzel 单频能量 → 自适应阈值 → 流式时序解码。
 *
 * 空闲时会自动搜索 350~900 Hz 内最强的 CW 单音并跟频，避免信号偏离设定音调后丢失。
 */
class CwAudioDecoder(
    toneHz: Double = 700.0,
    sensitivity: Float = 0.6f,
    private val autoTune: Boolean = true
) {
    companion object {
        const val SAMPLE_RATE = 16000
        private const val FRAME = 256
    }

    @Volatile
    private var tone = toneHz.coerceIn(250.0, 1200.0)

    @Volatile
    private var running = false

    @Volatile
    private var status = "未开始"

    @Volatile
    private var level = 0f

    private val core = CwTimingDecoder(20.0, sensitivity)
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private val frameBuf = ShortArray(FRAME)

    /** 原始 PCM 输出（16kHz 单声道），供 DeepCW 神经网络引擎消费；每次回调为独立副本 */
    @Volatile
    var pcmSink: ((ShortArray, Int) -> Unit)? = null

    fun configure(toneHz: Double, sensitivity: Float) {
        tone = toneHz.coerceIn(250.0, 1200.0)
        core.configure(sensitivity)
    }

    fun isRunning(): Boolean = running

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            status = "设备不支持 16 kHz 录音"
            return false
        }
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuf, FRAME * 8)
            )
        } catch (e: Exception) {
            null
        }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            try {
                rec?.release()
            } catch (_: Exception) {
            }
            status = "麦克风初始化失败"
            return false
        }
        record = rec
        running = true
        status = "正在监听 ${tone.toInt()} Hz"
        worker = Thread { loop(rec) }.also {
            it.isDaemon = true
            it.start()
        }
        return true
    }

    fun stop() {
        running = false
        try {
            record?.stop()
        } catch (_: Exception) {
        }
        try {
            worker?.join(400)
        } catch (_: InterruptedException) {
        }
        worker = null
        core.commit()
        status = "已停止"
    }

    /** 停止前把已收到的点划立即成字 */
    fun commit() {
        core.commit()
    }

    fun reset() {
        core.reset()
        status = "已清空"
    }

    fun snapshot(): CwSnapshot = CwSnapshot(
        text = core.text,
        wpm = core.estimatedWpm,
        dotMs = core.avgDotMs,
        toneHz = tone,
        level = level,
        signal = core.signalOn,
        status = status,
        running = running
    )

    private fun loop(rec: AudioRecord) {
        var sampleCount = 0L
        var lastSignalAt = SystemClock.elapsedRealtime()
        var lastTuneAt = 0L
        try {
            rec.startRecording()
            while (running) {
                val n = rec.read(frameBuf, 0, FRAME)
                if (n <= 0) continue
                sampleCount += n
                pcmSink?.let { sink ->
                    val copy = frameBuf.copyOf(n)
                    runCatching { sink(copy, SAMPLE_RATE) }
                }
                val now = sampleCount * 1000L / SAMPLE_RATE

                val amp = toneAmplitude(frameBuf, n, tone)
                val rms = rmsOf(frameBuf, n)
                val ratio = amp / (rms + 1e-9)
                val conf = ((ratio - 0.12) / 0.5).coerceIn(0.0, 1.0)
                val lv = (amp * (0.3 + 0.7 * conf)).toFloat()
                core.feed(if (ratio >= 0.13) lv else 0f, now)
                core.tick(now)
                level = (amp * 4.0).toFloat().coerceIn(0f, 1f)

                val wall = SystemClock.elapsedRealtime()
                if (core.signalOn) lastSignalAt = wall
                if (autoTune && wall - lastSignalAt > 1500 && wall - lastTuneAt > 600) {
                    lastTuneAt = wall
                    val best = scanTone(frameBuf, n)
                    if (best > 0.0) {
                        tone = best
                        status = "自动跟频 · ${tone.toInt()} Hz"
                    }
                }
            }
        } catch (e: Exception) {
            if (running) status = "音频中断：${e.message ?: e.javaClass.simpleName}"
        } finally {
            running = false
            try {
                rec.stop()
            } catch (_: Exception) {
            }
            try {
                rec.release()
            } catch (_: Exception) {
            }
            record = null
            if (!status.startsWith("音频中断")) status = "已停止"
        }
    }

    private fun rmsOf(buf: ShortArray, n: Int): Double {
        var sum = 0.0
        var sq = 0.0
        for (i in 0 until n) {
            val x = buf[i] / 32768.0
            sum += x
            sq += x * x
        }
        val mean = sum / n
        return sqrt(max(0.0, sq / n - mean * mean))
    }

    /** 以设定音调为中心取 3 个相邻频点，容忍一定音调偏差 */
    private fun toneAmplitude(buf: ShortArray, n: Int, freq: Double): Double {
        var best = 0.0
        for (offset in doubleArrayOf(-50.0, 0.0, 50.0)) {
            best = max(best, goertzelAmp(buf, n, freq + offset))
        }
        return best
    }

    private fun goertzelAmp(buf: ShortArray, n: Int, freq: Double): Double {
        val w = 2.0 * PI * freq / SAMPLE_RATE
        val coeff = 2.0 * cos(w)
        var s1 = 0.0
        var s2 = 0.0
        for (i in 0 until n) {
            val x = buf[i] / 32768.0
            val s0 = x + coeff * s1 - s2
            s2 = s1
            s1 = s0
        }
        val power = s1 * s1 + s2 * s2 - coeff * s1 * s2
        return 2.0 * sqrt(max(0.0, power)) / n
    }

    /** 空闲时扫描常见 CW 音调，找到明显强于噪声的峰值才切换 */
    private fun scanTone(buf: ShortArray, n: Int): Double {
        val rms = rmsOf(buf, n)
        var bestF = 0.0
        var bestA = 0.0
        val amps = ArrayList<Double>()
        var f = 350.0
        while (f <= 900.0) {
            val a = goertzelAmp(buf, n, f)
            amps.add(a)
            if (a > bestA) {
                bestA = a
                bestF = f
            }
            f += 50.0
        }
        if (amps.isEmpty()) return 0.0
        val med = amps.sorted()[amps.size / 2]
        return if (bestA > rms * 0.45 && bestA > med * 3.0 && abs(bestF - tone) > 25.0) bestF else 0.0
    }
}
