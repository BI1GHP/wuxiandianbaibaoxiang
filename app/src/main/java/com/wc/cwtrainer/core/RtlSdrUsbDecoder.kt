package com.wc.cwtrainer.core

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * RTL-SDR USB OTG 直连解码器。
 *
 * 手机通过 OTG 线接 RTL2832U（R820T/R828D 等）后：
 *   UsbManager 授权 → openDevice → 把 fd 交给 librtlsdr（libusb_wrap_sys_device）
 *   → 原生异步批量读取 8 bit I/Q → CwSdrEngine 频谱与多路流式摩尔斯解码。
 */
class RtlSdrUsbDecoder : CwSdrSource {
    private companion object {
        const val ACTION_USB_PERMISSION = "com.wc.cwtrainer.USB_PERMISSION"
        const val VENDOR_ID = 0x0bda
        val PRODUCT_IDS = setOf(0x2832, 0x2838)
    }

    @Volatile
    private var running = false

    @Volatile
    private var status = "未连接"

    @Volatile
    private var tone = 700.0

    private var appContext: Context? = null
    private var manager: UsbManager? = null
    private var connection: UsbDeviceConnection? = null
    private var handle = 0L
    private var engine: CwSdrEngine? = null
    private var worker: Thread? = null
    private var receiver: BroadcastReceiver? = null

    private var centerHz = 0L
    private var sampleRate = 1200000
    private var sensitivity = 0.6f
    private var invert = false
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
        context: Context,
        centerHz: Long,
        sampleRate: Int,
        pitchHz: Double,
        sensitivity: Float,
        invert: Boolean,
        maxChannels: Int = 16,
        bandwidthHz: Double = 400.0
    ) {
        disconnect()
        val ctx = context.applicationContext
        appContext = ctx
        this.centerHz = centerHz
        this.sampleRate = sampleRate
        this.tone = pitchHz.coerceIn(250.0, 1200.0)
        this.sensitivity = sensitivity
        this.invert = invert
        this.maxChannels = maxChannels
        this.bandwidthHz = bandwidthHz
        running = true

        val mgr = ctx.getSystemService(Context.USB_SERVICE) as? UsbManager
        if (mgr == null) {
            running = false
            status = "USB 服务不可用"
            return
        }
        manager = mgr
        val dev = findDevice(mgr)
        if (dev == null) {
            running = false
            status = "未找到 RTL-SDR（请用 OTG 线接入 0bda:2832 / 2838）"
            return
        }
        if (mgr.hasPermission(dev)) {
            startSession(dev)
        } else {
            requestPermission(dev)
        }
    }

    override fun disconnect() {
        running = false
        val h = handle
        if (h != 0L) {
            RtlSdrNative.nativeCancel(h)
        }
        try {
            worker?.join(1200)
        } catch (_: InterruptedException) {
        }
        worker = null
        if (h != 0L) {
            RtlSdrNative.nativeClose(h)
            handle = 0L
        }
        val conn = connection
        if (conn != null) {
            try {
                conn.close()
            } catch (_: Exception) {
            }
        }
        connection = null
        engine?.commit()
        engine = null
        unregisterReceiver()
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
        val h = handle
        if (h != 0L) {
            try {
                RtlSdrNative.nativeSetCenterFreq(h, hz)
                RtlSdrNative.nativeResetBuffer(h)
            } catch (_: Exception) {
            }
        }
    }

    private fun findDevice(mgr: UsbManager): UsbDevice? =
        mgr.deviceList.values.firstOrNull {
            it.vendorId == VENDOR_ID && it.productId in PRODUCT_IDS
        }

    private fun requestPermission(dev: UsbDevice) {
        val ctx = appContext ?: return
        status = "等待 USB 授权…"
        unregisterReceiver()
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ACTION_USB_PERMISSION) return
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                val target = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                if (granted && target != null) {
                    startSession(target)
                } else {
                    running = false
                    status = "USB 授权被拒绝"
                    unregisterReceiver()
                }
            }
        }
        receiver = r
        ContextCompat.registerReceiver(
            ctx,
            r,
            IntentFilter(ACTION_USB_PERMISSION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(
            ctx,
            0,
            Intent(ACTION_USB_PERMISSION).setPackage(ctx.packageName),
            flags
        )
        manager?.requestPermission(dev, pi)
    }

    private fun startSession(dev: UsbDevice) {
        status = "正在初始化 USB 设备…"
        unregisterReceiver()
        worker = Thread { openAndRead(dev) }.also {
            it.isDaemon = true
            it.name = "rtlsdr-usb"
            it.start()
        }
    }

    private fun openAndRead(dev: UsbDevice) {
        val mgr = manager ?: run {
            running = false
            status = "USB 服务已失效"
            return
        }
        val conn = mgr.openDevice(dev)
        if (conn == null) {
            running = false
            status = "打开 USB 设备失败（检查 OTG 供电/授权）"
            return
        }
        connection = conn

        // 不在 Java 层 claimInterface：由 librtlsdr 通过 libusb 对同一 fd 完成接口占用，
        // 两边同时 claim 会返回 EBUSY。
        val h = RtlSdrNative.nativeOpen(conn.fileDescriptor)
        if (h < 0) {
            try {
                conn.close()
            } catch (_: Exception) {
            }
            connection = null
            running = false
            status = "RTL-SDR 初始化失败（$h）：设备型号需为 RTL2832U，且未被占用"
            return
        }
        handle = h

        RtlSdrNative.nativeSetSampleRate(h, sampleRate)
        RtlSdrNative.nativeSetCenterFreq(h, centerHz)
        RtlSdrNative.nativeSetGainMode(h, 0)
        RtlSdrNative.nativeSetFreqCorrection(h, 0)

        val actualRate = RtlSdrNative.nativeGetActualSampleRate(h).takeIf { it > 0 } ?: sampleRate
        val actualHz = RtlSdrNative.nativeGetActualCenterFreq(h).takeIf { it > 0 } ?: centerHz
        val eng = CwSdrEngine(
            inputRate = actualRate,
            sensitivity = sensitivity,
            maxChannels = maxChannels,
            centerHz = actualHz,
            invert = invert,
            initialOffsetHz = tone
        )
        eng.setChannelBandwidth(bandwidthHz)
        eng.audioSink = audioSink
        engine = eng
        RtlSdrNative.nativeResetBuffer(h)

        val tuner = tunerName(RtlSdrNative.nativeGetTunerType(h))
        status = "USB 已连接 · $tuner · %.3f MHz · %d kSPS".format(
            actualHz / 1e6, actualRate / 1000
        )

        val r = RtlSdrNative.nativeReadAsync(h) { data ->
            eng.feedIq(data)
        }
        if (running) {
            status = "USB 读取结束（$r），请重新连接"
            running = false
        }
    }

    private fun tunerName(type: Int): String = when (type) {
        1 -> "E4000"
        2 -> "FC0012"
        3 -> "FC0013"
        4 -> "FC2580"
        5 -> "R820T"
        6 -> "R828D"
        else -> "未知调谐器"
    }

    private fun unregisterReceiver() {
        val r = receiver ?: return
        val ctx = appContext
        if (ctx != null) {
            try {
                ctx.unregisterReceiver(r)
            } catch (_: Exception) {
            }
        }
        receiver = null
    }
}
