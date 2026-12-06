package com.wc.cwtrainer.core

/** SDR / 音频 I/Q 输入源的统一能力接口，供界面轮询与选频 */
interface CwSdrSource {
    fun isRunning(): Boolean
    fun disconnect()
    fun commit()
    fun reset()
    fun snapshot(): CwSnapshot
    fun spectrumFrame(): CwSpectrumFrame?
    fun channelStates(): List<CwChannelState>
    fun selectFrequency(offsetHz: Double)
    fun selectChannel(id: Int)
    fun setAutoMode()
    fun isAutoMode(): Boolean

    /** 单通道音频带宽（200–800 Hz） */
    fun setChannelBandwidth(hz: Double) {}

    /** 全带宽解码的通道数上限 */
    fun setMaxChannels(count: Int) {}

    /** CAT 同步中心频率（Hz） */
    fun setCenterFreq(hz: Long) {}
}
