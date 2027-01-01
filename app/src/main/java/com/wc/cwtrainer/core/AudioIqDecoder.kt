package com.wc.cwtrainer.core

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/**
 * 音频 I/Q 输入源（SoftRock / SDR 接收机的立体声 I/Q 输出）。
 *
 * 手机通过 USB 声卡或线路输入采集 48 kHz 立体声：
 *   左声道 = I，右声道 = Q
 * 送入 [CwSdrEngine] 后做 FIR 抗混叠、FFT 频谱与全带宽多路 CW 解码。
 * 需要 RECORD_AUDIO 权限；输入为单声道时 Q 恒为 0，无法形成复数频谱。
 */
class AudioIqDecoder : CwSdrSource {
    private companion object {
        val RATES = intArrayOf(48000, 44100)
    }

    @Volatile
    private var running = false

    @Volatile
    private var status = "未连接"

    @Volatile
    private var tone = 700.0

    private var engine: CwSdrEngine? = null
    private var record: AudioRecord? = null
    private var worker: Thread? = null

    private var centerHz = 0L
    private var sensitivity = 0.6f
    private var invert = false
    private var maxChannels = 16
    private var bandwidthHz = 400.0

    override fun isRunning(): Boolean = running

    @SuppressLint("MissingPermission")
    fun connect(
        centerHz: Long,
        pitchHz: Double,
        sensitivity: Float,
        invert: Boolean,
        maxChannels: Int = 16,
        bandwidthHz: Double = 400.0
    ) {
        disconnect()
        this.centerHz = centerHz
        this.tone = pitchHz.coerceIn(250.0, 1200.0)
        this.sensitivity = sensitivity
        this.invert = invert
        this.maxChannels = maxChannels
        this.bandwidthHz = bandwidthHz
        running = true
        status = "正在打开音频输入…"
        worker = Thread { openAndRead() }.also {
            it.isDaemon = true
            it.name = "cw-audio-iq"
            it.start()
        }
    }

    override fun disconnect() {
        running = false
        try {
            record?.stop()
        } catch (_: Exception) {
        }
        try {
            worker?.join(600)
        } catch (_: InterruptedException) {
        }
        worker = null
        try {
            record?.release()
        } catch (_: Exception) {
        }
        record = null
        engine?.commit()
        engine = null
        if (status != "未连接") status = "已断开"
    }

    override fun commit() {
        engine?.commit()
    }

    override fun reset() {
        engine?.reset()
        status = "已清空"
    }

    override fun snapshot(): CwSnapshot {
        val m = engine?.mainChannel()
        return CwSnapshot(
            text = m?.core?.text ?: "",
            wpm = m?.core?.estimatedWpm ?: 0.0,
            dotMs = m?.core?.avgDotMs ?: 0.0,
            toneHz = m?.offsetHz ?: 0.0,
            level = m?.level ?: 0f,
            signal = m?.core?.signalOn ?: false,
            status = status,
            running = running
        )
    }

    override fun spectrumFrame(): CwSpectrumFrame? = engine?.spectrumFrame()

    override fun channelStates(): List<CwChannelState> = engine?.channelStates() ?: emptyList()

    override fun selectFrequency(offsetHz: Double) {
        engine?.selectFrequency(offsetHz)
    }

    override fun selectChannel(id: Int) {
        engine?.selectChannel(id)
    }

    override fun setAutoMode() {
        engine?.setAutoMode()
    }

    override fun isAutoMode(): Boolean = engine?.isAutoMode() ?: true

    override fun setChannelBandwidth(hz: Double) {
        bandwidthHz = hz
        engine?.setChannelBandwidth(hz)
    }

    override fun setMaxChannels(count: Int) {
        maxChannels = count
        engine?.setMaxChannels(count)
    }

    override fun setCenterFreq(hz: Long) {
        centerHz = hz
        engine?.setCenterFreq(hz)
    }

    @Volatile
    private var audioSink: ((FloatArray, Int) -> Unit)? = null

    override fun setAudioSink(sink: ((FloatArray, Int) -> Unit)?) {
        audioSink = sink
        engine?.audioSink = sink
    }

    private fun openAndRead() {
        var rec: AudioRecord? = null
        var rate = 0
        for (r in RATES) {
            val min = AudioRecord.getMinBufferSize(
                r, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (min <= 0) continue
            val ar = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    r,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(min * 4, 16384)
                )
            } catch (_: Exception) {
                null
            }
            if (ar != null && ar.state == AudioRecord.STATE_INITIALIZED) {
                rec = ar
                rate = r
                break
            }
            ar?.release()
        }
        if (rec == null) {
            running = false
            status = "音频输入不可用：需要 48 kHz 立体声输入设备与录音权限"
            return
        }
        record = rec
        val eng = CwSdrEngine(
            inputRate = rate,
            sensitivity = sensitivity,
            maxChannels = maxChannels,
            centerHz = centerHz,
            invert = invert,
            initialOffsetHz = tone
        )
        eng.setChannelBandwidth(bandwidthHz)
        eng.audioSink = audioSink
        engine = eng

        try {
            rec.startRecording()
        } catch (e: Exception) {
            running = false
            status = "无法开始录音：${e.message ?: e.javaClass.simpleName}"
            try {
                rec.release()
            } catch (_: Exception) {
            }
            if (record === rec) record = null
            return
        }
        status = "音频 I/Q · ${rate / 1000} kHz · 左 I / 右 Q"

        val buf = ShortArray(8192)
        try {
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) {
                    eng.feedIq16(buf, n)
                } else if (n < 0) {
                    status = "音频读取错误（$n）"
                    break
                }
            }
        } catch (e: Exception) {
            if (running) status = "音频读取失败：${e.message ?: e.javaClass.simpleName}"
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
            if (record === rec) record = null
            engine?.commit()
            if (!status.startsWith("音频读取")) status = "已断开"
        }
    }
}
