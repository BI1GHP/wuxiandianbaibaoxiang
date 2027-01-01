package com.wc.cwtrainer.core

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos

/**
 * 本地音频文件解码（离线）：
 * MediaExtractor + MediaCodec 解为 PCM 后送入 [CwSdrEngine]。
 *
 * - 单声道（或未勾选立体声 I/Q）：希尔伯特变换构造解析信号，等价于麦克风采集；
 * - 立体声且勾选 I/Q：左声道 I、右声道 Q，等价于音频 I/Q 输入；
 * - 整个文件以最快速度顺序处理，界面可实时看到进度与解码结果。
 */
class AudioFileCwDecoder : CwSdrSource {

    @Volatile
    private var engine: CwSdrEngine? = null
    private var engineRate = 0
    private var settings = Settings()

    @Volatile
    private var running = false

    @Volatile
    private var status = "未选择文件"

    /** 0f–1f，按文件时长推进 */
    @Volatile
    var progress = 0f
        private set

    @Volatile
    var fileName = ""

    /** 归一化单声道 PCM 输出（文件原始采样率），供 DeepCW 引擎消费 */
    @Volatile
    private var audioSink: ((FloatArray, Int) -> Unit)? = null

    override fun setAudioSink(sink: ((FloatArray, Int) -> Unit)?) {
        audioSink = sink
    }

    private var worker: Thread? = null
    private var stereoIq = false
    private var hilbert: Hilbert? = null

    private data class Settings(
        val centerHz: Long = 0L,
        val toneHz: Double = 700.0,
        val sensitivity: Float = 0.6f,
        val invert: Boolean = false,
        val maxChannels: Int = 12,
        val bandwidthHz: Double = 400.0
    )

    fun decode(
        context: Context,
        uri: Uri,
        centerHz: Long,
        toneHz: Double,
        sensitivity: Float,
        invert: Boolean,
        maxChannels: Int,
        bandwidthHz: Double,
        stereoIq: Boolean
    ) {
        disconnect()
        running = true
        progress = 0f
        status = "正在解析音频文件…"
        fileName = uri.lastPathSegment?.substringAfterLast('/') ?: "音频文件"
        this.stereoIq = stereoIq
        hilbert = if (stereoIq) null else Hilbert()
        settings = Settings(centerHz, toneHz, sensitivity, invert, maxChannels, bandwidthHz)
        worker = Thread({ run(context, uri) }, "cw-audio-file").also {
            it.isDaemon = true
            it.start()
        }
    }

    override fun isRunning(): Boolean = running

    override fun disconnect() {
        running = false
        try {
            worker?.join(800)
        } catch (_: InterruptedException) {
        }
        worker = null
        engine?.commit()
        engine = null
        engineRate = 0
        if (status != "未选择文件" && !status.contains("完成") && !status.contains("失败")) {
            status = "已断开"
        }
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
        engine?.setChannelBandwidth(hz)
        settings = settings.copy(bandwidthHz = hz)
    }

    override fun setMaxChannels(count: Int) {
        engine?.setMaxChannels(count)
        settings = settings.copy(maxChannels = count)
    }

    override fun setCenterFreq(hz: Long) {
        engine?.setCenterFreq(hz)
        settings = settings.copy(centerHz = hz)
    }

    // ---------------- 解码线程 ----------------

    private fun run(context: Context, uri: Uri) {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        try {
            extractor = MediaExtractor()
            extractor.setDataSource(context, uri, null)
            var track = -1
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    track = i
                    break
                }
            }
            if (track < 0) {
                status = "未找到音频轨道"
                return
            }
            extractor.selectTrack(track)
            var format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)
            if (mime == null) {
                status = "无法识别音频格式"
                return
            }
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (running && !outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val input = codec.getInputBuffer(inIdx)
                        val size = if (input != null) extractor.readSampleData(input, 0) else -1
                        if (size < 0) {
                            codec.queueInputBuffer(
                                inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    format = codec.outputFormat
                } else if (outIdx >= 0) {
                    if (info.size > 0) {
                        codec.getOutputBuffer(outIdx)?.let { out ->
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            feed(out, format)
                        }
                        if (durationUs > 0) {
                            progress = (info.presentationTimeUs.toFloat() / durationUs)
                                .coerceIn(0f, 1f)
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                    }
                }
            }
            if (running) {
                val eng = engine
                eng?.commit()
                // 离线解码：选择文本最完整、信噪比最高的通道，避免自动模式落到镜像/噪声通道
                if (eng != null) {
                    var bestId = -1
                    var bestScore = Double.NEGATIVE_INFINITY
                    for (st in eng.channelStates()) {
                        val len = st.text.count { !it.isWhitespace() }
                        if (len == 0) continue
                        // 以信噪比为主、文本长度为辅，避免选到噪声/镜像通道
                        val score = st.snrDb * 10.0 + minOf(len, 60) +
                            if (!stereoIq && st.offsetHz > 0.0) 0.5 else 0.0
                        if (score > bestScore) {
                            bestScore = score
                            bestId = st.id
                        }
                    }
                    if (bestId >= 0) eng.selectChannel(bestId)
                }
                progress = 1f
                status = "文件解码完成 · ${engineRate / 1000} kHz · " +
                    if (stereoIq) "立体声 I/Q" else "单声道"
            }
        } catch (e: Exception) {
            status = "文件解码失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            running = false
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            try {
                codec?.release()
            } catch (_: Exception) {
            }
            try {
                extractor?.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun ensureEngine(rate: Int): CwSdrEngine {
        val cur = engine
        if (cur != null && engineRate == rate) return cur
        val eng = CwSdrEngine(
            inputRate = rate,
            sensitivity = settings.sensitivity,
            maxChannels = settings.maxChannels,
            centerHz = settings.centerHz,
            invert = settings.invert,
            initialOffsetHz = settings.toneHz
        )
        eng.setChannelBandwidth(if (settings.bandwidthHz <= 200.0) settings.bandwidthHz else 200.0)
        engine = eng
        engineRate = rate
        return eng
    }

    private fun feed(buffer: ByteBuffer, format: MediaFormat) {
        val rate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else {
            48000
        }
        val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else {
            1
        }
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        val eng = ensureEngine(rate)
        buffer.order(ByteOrder.nativeOrder())

        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val fb = buffer.asFloatBuffer()
            val count = fb.remaining()
            if (count <= 0) return
            val floats = FloatArray(count)
            fb.get(floats)
            val samples = DoubleArray(count)
            for (i in 0 until count) samples[i] = floats[i].toDouble()
            feedSamples(eng, samples, channels, rate)
        } else {
            val sb = buffer.asShortBuffer()
            val count = sb.remaining()
            if (count <= 0) return
            val samples = DoubleArray(count)
            for (i in 0 until count) samples[i] = sb.get(i) / 32768.0
            feedSamples(eng, samples, channels, rate)
        }
    }

    /** samples 为归一化到 ±1 的交错 PCM */
    private fun feedSamples(eng: CwSdrEngine, samples: DoubleArray, channels: Int, rate: Int) {
        val scale = 32768.0 / 256.0 // 与 feedIq16 的幅度量级对齐
        if (stereoIq && channels >= 2) {
            val n = samples.size / 2
            val out = DoubleArray(n * 2)
            for (i in 0 until n) {
                out[i * 2] = samples[i * 2] * scale
                out[i * 2 + 1] = samples[i * 2 + 1] * scale
            }
            eng.feedBaseband(out, n)
            return
        }
        // 单声道：多声道先取平均
        val frames = samples.size / channels
        if (frames <= 0) return
        val mono = DoubleArray(frames)
        for (i in 0 until frames) {
            var sum = 0.0
            for (c in 0 until channels) sum += samples[i * channels + c]
            mono[i] = sum / channels
        }
        audioSink?.let { sink ->
            val f = FloatArray(frames) { mono[it].toFloat() }
            runCatching { sink(f, rate) }
        }
        val hil = hilbert ?: Hilbert().also { hilbert = it }
        val out = DoubleArray(frames * 2)
        for (i in 0 until frames) {
            hil.process(mono[i])
            out[i * 2] = hil.i * scale
            out[i * 2 + 1] = hil.q * scale
        }
        eng.feedBaseband(out, frames)
    }

    /** 63 阶 FIR 希尔伯特变换：输入实信号，输出 (i, q) 解析信号 */
    private class Hilbert(n: Int = 63) {
        private val taps = DoubleArray(n)
        private val buf = DoubleArray(n)
        private val delay = (n - 1) / 2
        private var pos = 0

        var i = 0.0
            private set
        var q = 0.0
            private set

        init {
            val mid = (n - 1) / 2.0
            for (k in 0 until n) {
                val m = k - mid
                var v = 0.0
                if (m != 0.0 && (kotlin.math.abs(m).toInt() and 1) == 1) {
                    v = 2.0 / (PI * m)
                }
                v *= 0.54 - 0.46 * cos(2.0 * PI * k / (n - 1))
                taps[k] = v
            }
        }

        fun process(x: Double) {
            buf[pos] = x
            var acc = 0.0
            var idx = pos
            for (k in taps.indices) {
                idx = if (idx == 0) taps.size - 1 else idx - 1
                acc += taps[k] * buf[idx]
            }
            i = buf[(pos - delay + taps.size) % taps.size]
            q = acc
            pos = if (pos + 1 >= taps.size) 0 else pos + 1
        }
    }
}
