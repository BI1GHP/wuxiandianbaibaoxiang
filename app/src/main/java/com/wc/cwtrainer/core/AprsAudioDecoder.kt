package com.wc.cwtrainer.core

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 手台 APRS 音频信标解码器（AFSK 1200 / Bell 202 → AX.25 → APRS 位置）。
 *
 * 处理流程：麦克风 48kHz PCM → 1200/2200Hz 正交相关解调 → 4 倍过采样 DPLL 位同步
 * → NRZI 解码 → HDLC 去帧/去填充/FCS 校验 → AX.25 UI 帧 → APRS 位置解析。
 */
class AprsAudioDecoder(
    private val onPosition: (AprsPosition) -> Unit,
    private val onStatus: (String) -> Unit = {}
) {
    @Volatile
    private var running = false
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        val sampleRate = 48000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            onStatus("当前设备不支持 48kHz 录音")
            return
        }
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, sampleRate * 2)
            )
        } catch (e: Exception) {
            onStatus("初始化录音失败：${e.message}")
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            onStatus("麦克风不可用")
            return
        }
        record = rec
        running = true
        onStatus("正在监听 APRS 音频…")
        thread = Thread {
            processLoop(rec, sampleRate)
        }.apply {
            name = "AprsAudioDecoder"
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        try { thread?.join(500) } catch (e: Exception) { /* ignore */ }
        thread = null
        try { record?.stop() } catch (e: Exception) { /* ignore */ }
        try { record?.release() } catch (e: Exception) { /* ignore */ }
        record = null
        onStatus("已停止音频监听")
    }

    private fun processLoop(rec: AudioRecord, sampleRate: Int) {
        val spb = sampleRate / 1200 // 每 bit 采样数：48k/1200 = 40
        val w1 = 2.0 * PI * 1200.0 / sampleRate
        val w2 = 2.0 * PI * 2200.0 / sampleRate
        var ph1 = 0.0
        var ph2 = 0.0
        // 滑动平均窗口 = 1 bit
        val rI1 = DoubleArray(spb)
        val rQ1 = DoubleArray(spb)
        val rI2 = DoubleArray(spb)
        val rQ2 = DoubleArray(spb)
        var sI1 = 0.0; var sQ1 = 0.0; var sI2 = 0.0; var sQ2 = 0.0
        var winIdx = 0
        var decAcc = 0.0
        var decCount = 0
        var phase = 0
        var lastSign = 0
        var nrzi = 0
        val deframer = HdlcDeframer()
        val buf = ShortArray(4800)
        try {
            rec.startRecording()
        } catch (e: Exception) {
            onStatus("启动录音失败：${e.message}")
            running = false
            return
        }
        while (running) {
            val n = rec.read(buf, 0, buf.size)
            if (n <= 0) continue
            for (i in 0 until n) {
                val x = buf[i].toDouble()
                ph1 += w1; if (ph1 > 2 * PI) ph1 -= 2 * PI
                ph2 += w2; if (ph2 > 2 * PI) ph2 -= 2 * PI
                val c1 = cos(ph1); val s1 = sin(ph1)
                val c2 = cos(ph2); val s2 = sin(ph2)
                val nI1 = x * c1; val nQ1 = x * s1
                val nI2 = x * c2; val nQ2 = x * s2
                sI1 += nI1 - rI1[winIdx]; rI1[winIdx] = nI1
                sQ1 += nQ1 - rQ1[winIdx]; rQ1[winIdx] = nQ1
                sI2 += nI2 - rI2[winIdx]; rI2[winIdx] = nI2
                sQ2 += nQ2 - rQ2[winIdx]; rQ2[winIdx] = nQ2
                winIdx++
                if (winIdx >= spb) winIdx = 0
                val e1 = sI1 * sI1 + sQ1 * sQ1
                val e2 = sI2 * sI2 + sQ2 * sQ2
                decAcc += (e1 - e2)
                decCount++
                if (decCount < 10) continue
                decAcc /= 10.0
                val d = decAcc
                decAcc = 0.0
                decCount = 0
                val sign = if (d >= 0) 1 else -1
                if (lastSign != 0 && sign != lastSign) {
                    // 检测到符号翻转（bit 边界），重置相位
                    phase = 0
                }
                if (phase == 2) {
                    val bit = if (sign > 0) 1 else 0 // mark=1200Hz→1，space=2200Hz→0
                    // NRZI：0 跳变，1 保持
                    if (bit == 0) nrzi = nrzi xor 1
                    val frames = deframer.feedLevelBit(nrzi)
                    for (frame in frames) {
                        try {
                            val pos = AprsParser.parseAx25(frame)
                            if (pos != null) onPosition(pos)
                        } catch (e: Exception) { /* 忽略单帧错误 */ }
                    }
                }
                phase = (phase + 1) % 4
                lastSign = sign
            }
        }
        try { rec.stop() } catch (e: Exception) { /* ignore */ }
    }
}
