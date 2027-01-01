package com.wc.cwtrainer.core

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * RTL-SDR（rtl_tcp）I/Q 流解码器。
 *
 * 手机与运行 rtl_tcp 的主机（PC / 树莓派）在同一网络即可使用：
 *   rtl_tcp -a 0.0.0.0 -p 1234
 *
 * 处理链：8 bit I/Q → CwSdrEngine（抽取、FFT 频谱、峰值检测、多路 NCO
 * 相干积分）→ 与麦克风解码共用的流式时序解码。
 */
class RtlTcpCwDecoder : CwSdrSource {
    @Volatile
    private var running = false

    @Volatile
    private var status = "未连接"

    @Volatile
    private var tone = 700.0

    @Volatile
    private var centerHz = 0L

    @Volatile
    private var sampleRate = 1200000

    private var socket: Socket? = null
    private var worker: Thread? = null
    private var engine: CwSdrEngine? = null

    @Volatile
    private var output: OutputStream? = null

    private var maxChannels = 16
    private var bandwidthHz = 400.0

    @Volatile
    private var audioSink: ((FloatArray, Int) -> Unit)? = null

    override fun setAudioSink(sink: ((FloatArray, Int) -> Unit)?) {
        audioSink = sink
        engine?.audioSink = sink
    }

    override fun isRunning(): Boolean = running

    fun connect(
        host: String,
        port: Int,
        centerHz: Long,
        sampleRate: Int,
        pitchHz: Double,
        sensitivity: Float,
        invert: Boolean,
        maxChannels: Int = 16,
        bandwidthHz: Double = 400.0
    ) {
        disconnect()
        this.centerHz = centerHz
        this.sampleRate = sampleRate
        this.tone = pitchHz.coerceIn(250.0, 1200.0)
        this.maxChannels = maxChannels
        this.bandwidthHz = bandwidthHz
        engine = CwSdrEngine(
            inputRate = sampleRate,
            sensitivity = sensitivity,
            maxChannels = maxChannels,
            centerHz = centerHz,
            invert = invert,
            initialOffsetHz = this.tone
        ).also {
            it.setChannelBandwidth(bandwidthHz)
            it.audioSink = audioSink
        }
        running = true
        status = "连接 $host:$port …"
        worker = Thread { loop(host.trim(), port) }.also {
            it.isDaemon = true
            it.start()
        }
    }

    override fun disconnect() {
        running = false
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        try {
            worker?.join(600)
        } catch (_: InterruptedException) {
        }
        worker = null
        socket = null
        output = null
        engine?.commit()
        engine = null
        status = "已断开"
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
        val out = output ?: return
        try {
            synchronized(out) { sendCmd(out, 0x01, hz) }
        } catch (_: Exception) {
        }
    }

    private fun loop(host: String, port: Int) {
        var sock: Socket? = null
        var out: OutputStream? = null
        try {
            sock = Socket()
            socket = sock
            sock.connect(InetSocketAddress(host, port), 6000)
            sock.tcpNoDelay = true
            sock.soTimeout = 8000
            val input = sock.getInputStream()
            out = sock.getOutputStream()
            this.output = out

            val header = ByteArray(12)
            if (!readFully(input, header) || String(header, 0, 4, Charsets.US_ASCII) != "RTL0") {
                throw IOException("不是 rtl_tcp 服务")
            }
            sendCmd(out, 0x02, sampleRate.toLong())
            sendCmd(out, 0x01, centerHz)
            sendCmd(out, 0x03, 0)
            sendCmd(out, 0x05, 0)
            sendCmd(out, 0x0e, 0)
            status = "已连接 · %.3f MHz · %d kSPS".format(centerHz / 1e6, sampleRate / 1000)

            val eng = engine ?: return
            val buf = ByteArray(65536)

            while (running) {
                val n = input.read(buf)
                if (n <= 0) continue
                eng.feedIq(buf, n)
            }
        } catch (e: Exception) {
            if (running) status = "连接失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            running = false
            try {
                sock?.close()
            } catch (_: Exception) {
            }
            if (socket === sock) socket = null
            if (out != null && this.output === out) this.output = null
            engine?.commit()
            if (!status.startsWith("连接失败")) status = "已断开"
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n <= 0) return false
            off += n
        }
        return true
    }

    private fun sendCmd(out: OutputStream, cmd: Int, param: Long) {
        val b = ByteArray(5)
        b[0] = cmd.toByte()
        b[1] = ((param shr 24) and 0xFF).toByte()
        b[2] = ((param shr 16) and 0xFF).toByte()
        b[3] = ((param shr 8) and 0xFF).toByte()
        b[4] = (param and 0xFF).toByte()
        out.write(b)
        out.flush()
    }
}
