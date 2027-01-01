package com.wc.cwtrainer.core.deepcw

import com.wc.cwtrainer.core.CwAudioDecoder
import com.wc.cwtrainer.core.CwChannelState
import com.wc.cwtrainer.core.CwSnapshot
import com.wc.cwtrainer.core.CwSdrSource
import com.wc.cwtrainer.core.CwSpectrumFrame

/**
 * 手机麦克风输入源（16kHz 单声道），适配为 [CwSdrSource]：
 * - 传统 Goertzel/时序解码由内部 [CwAudioDecoder] 完成（snapshot 复用）；
 * - 原始 PCM 经 audioSink 同时送 DeepCW 神经网络引擎。
 */
class MicCwSource : CwSdrSource {

    private val decoder = CwAudioDecoder()

    @Volatile
    private var audioSink: ((FloatArray, Int) -> Unit)? = null

    @Volatile
    private var connected = false

    fun connect(pitchHz: Double, sensitivity: Float) {
        decoder.configure(pitchHz, sensitivity)
        decoder.pcmSink = { pcm, sr ->
            val sink = audioSink
            if (sink != null) {
                val floats = FloatArray(pcm.size) { pcm[it] / 32768f }
                runCatching { sink(floats, sr) }
            }
        }
        connected = decoder.start()
    }

    override fun isRunning(): Boolean = connected && decoder.isRunning()

    override fun disconnect() {
        decoder.pcmSink = null
        decoder.stop()
        connected = false
    }

    override fun commit() = decoder.commit()
    override fun reset() = decoder.reset()

    override fun snapshot(): CwSnapshot = decoder.snapshot()

    // 麦克风单通道模式不提供频谱/多通道
    override fun spectrumFrame(): CwSpectrumFrame? = null
    override fun channelStates(): List<CwChannelState> = emptyList()
    override fun selectFrequency(offsetHz: Double) {}
    override fun selectChannel(id: Int) {}
    override fun setAutoMode() {}
    override fun isAutoMode(): Boolean = true
    override fun setChannelBandwidth(hz: Double) {}
    override fun setMaxChannels(count: Int) {}
    override fun setCenterFreq(hz: Long) {}

    override fun setAudioSink(sink: ((FloatArray, Int) -> Unit)?) {
        audioSink = sink
    }
}
