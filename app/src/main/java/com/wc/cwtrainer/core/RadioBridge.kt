package com.wc.cwtrainer.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

data class RadioDevice(
    val name: String,
    val address: String,
    val bonded: Boolean,
    val ble: Boolean = false
)

/**
 * 对讲机 / 车台蓝牙桥接：
 * - 蓝牙经典 SPP（RFCOMM）读取串口数据；
 * - BLE GATT 订阅所有通知特征（适配 FFE0/FFE1 等常见透传模块）；
 * - 自动识别 KISS 帧 / APRS 文本 / NMEA，解析出位置后可自动上传服务端（可选 IGATE 上传）。
 * 支持威诺 VR-N76 / N7600 等带蓝牙 KISS TNC 的手台/车台，
 * 按通用透传模式解析，连接后自动发送 KISS 初始化参数。
 */
class RadioBridge(private val ctx: Context) {

    interface Listener {
        fun onStatus(text: String)
        fun onPacket(pos: AprsPosition)
        /** 完整 APRS 信息（含位置、消息、原始报文行与路径）；默认回退到 onPacket */
        fun onPacketInfo(pkt: BtAprsPacket) {
            pkt.position?.let { onPacket(it) }
        }
    }

    var listener: Listener? = null
    var autoUpload: Boolean = false
    var igate: Boolean = false
    var defaultCall: String = "BI1GHP"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var decoder = AprsBtDecoder(defaultCall)
    private var sppSocket: BluetoothSocket? = null
    private var sppOut: java.io.OutputStream? = null
    private var gatt: BluetoothGatt? = null
    private var bleWriteChar: BluetoothGattCharacteristic? = null
    @Volatile
    private var connectedName: String = ""
    private var readJob: Job? = null
    private var scanning = false
    private var scannerCallback: ScanCallback? = null
    @Volatile
    private var connected = false
    @Volatile
    private var rxTotal = 0

    private val adapter: BluetoothAdapter?
        get() = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun isBluetoothEnabled(): Boolean = try {
        adapter?.isEnabled == true
    } catch (e: Exception) {
        false
    }

    @SuppressLint("MissingPermission")
    fun pairedDevices(): List<RadioDevice> {
        val list = ArrayList<RadioDevice>()
        try {
            adapter?.bondedDevices?.forEach { d ->
                val name = try { d.name } catch (e: Exception) { null } ?: "未知设备"
                list.add(RadioDevice(name, d.address, true, false))
            }
        } catch (e: Exception) { /* 权限不足等忽略 */ }
        return list.sortedBy { it.name }
    }

    @SuppressLint("MissingPermission")
    fun startBleScan(onFound: (RadioDevice) -> Unit) {
        val a = adapter ?: run { listener?.onStatus("蓝牙不可用"); return }
        if (scanning) return
        val scanner = a.bluetoothLeScanner ?: run {
            listener?.onStatus("当前设备不支持 BLE 扫描")
            return
        }
        scanning = true
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                val d = result?.device ?: return
                val name = try { d.name } catch (e: Exception) { null }
                    ?: result.scanRecord?.deviceName
                // 部分手台/车台 BLE 广播不带名称，也展示出来（用地址区分），避免设备被过滤掉
                val shown = if (name.isNullOrBlank()) "未命名设备" else name
                onFound(RadioDevice(shown, d.address, false, true))
            }

            override fun onScanFailed(errorCode: Int) {
                scanning = false
                listener?.onStatus("BLE 扫描失败（$errorCode）")
            }
        }
        scannerCallback = cb
        try {
            scanner.startScan(cb)
            listener?.onStatus("正在扫描 BLE 设备（8 秒）…")
            scope.launch {
                delay(8000)
                stopBleScan()
                listener?.onStatus("BLE 扫描结束")
            }
        } catch (e: Exception) {
            scanning = false
            listener?.onStatus("BLE 扫描失败：${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopBleScan() {
        if (!scanning) return
        scanning = false
        try {
            val cb = scannerCallback
            if (cb != null) adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (e: Exception) { /* ignore */ }
        scannerCallback = null
    }

    @SuppressLint("MissingPermission")
    fun connectSpp(address: String) {
        disconnect()
        val a = adapter ?: run { listener?.onStatus("蓝牙不可用"); return }
        val dev = try { a.getRemoteDevice(address) } catch (e: Exception) { null }
            ?: run { listener?.onStatus("设备地址无效"); return }
        scope.launch {
            try {
                listener?.onStatus("正在连接（SPP 串口）…")
                try { a.cancelDiscovery() } catch (e: Exception) { /* ignore */ }
                val sock = connectSppSocket(dev)
                if (sock == null) {
                    listener?.onStatus("SPP 连接失败：请确认手台蓝牙已开启并已配对（部分机型需先在系统蓝牙配对）")
                    return@launch
                }
                sppSocket = sock
                sppOut = try { sock.outputStream } catch (e: Exception) { null }
                connected = true
                decoder = AprsBtDecoder(defaultCall)
                val devName = try { dev.name } catch (e: Exception) { address } ?: address
                connectedName = devName
                listener?.onStatus("已连接 SPP：$devName，已发送 KISS 初始化")
                // 进入 KISS 模式并设置 TXDELAY / PERSIST / SLOTTIME / PACLEN（非 KISS 设备会忽略）
                sendKissInit()
                readJob = launch {
                    val buf = ByteArray(1024)
                    try {
                        val input = sock.inputStream
                        while (isActive && connected) {
                            val n = input.read(buf)
                            if (n <= 0) continue
                            val packets = decoder.feed(buf, n)
                            for (p in packets) deliverPacket(p)
                        }
                    } catch (e: Exception) {
                        if (connected) listener?.onStatus("连接断开：${e.message ?: ""}")
                    } finally {
                        connected = false
                        connectedName = ""
                    }
                }
            } catch (e: Exception) {
                listener?.onStatus("连接失败：${e.message}")
            }
        }
    }

    /** 依次尝试：标准 SPP UUID → 不安全 RFCOMM → 反射 channel 1（兼容国产手台/车台） */
    @SuppressLint("MissingPermission")
    private fun connectSppSocket(dev: BluetoothDevice): BluetoothSocket? {
        val attempts: List<() -> BluetoothSocket> = listOf(
            { dev.createRfcommSocketToServiceRecord(SPP_UUID) },
            { dev.createInsecureRfcommSocketToServiceRecord(SPP_UUID) },
            {
                val m = dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(dev, 1) as BluetoothSocket
            }
        )
        for (make in attempts) {
            val s = try { make() } catch (e: Exception) { null } ?: continue
            try {
                s.connect()
                return s
            } catch (e: Exception) {
                try { s.close() } catch (_: Exception) { /* ignore */ }
            }
        }
        return null
    }

    @SuppressLint("MissingPermission")
    fun connectBle(address: String) {
        disconnect()
        val a = adapter ?: run { listener?.onStatus("蓝牙不可用"); return }
        val dev = try { a.getRemoteDevice(address) } catch (e: Exception) { null } ?: return
        decoder = AprsBtDecoder(defaultCall)
        bleWriteChar = null
        connectedName = try { dev.name } catch (e: Exception) { address } ?: address
        listener?.onStatus("正在连接（BLE）…")
        try {
            gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                dev.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                dev.connectGatt(ctx, false, gattCallback)
            }
        } catch (e: Exception) {
            listener?.onStatus("BLE 连接失败：${e.message}")
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt?, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connected = true
                listener?.onStatus("已连接 BLE，正在发现服务…")
                try { g?.discoverServices() } catch (e: Exception) { /* ignore */ }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connected = false
                listener?.onStatus(if (status != BluetoothGatt.GATT_SUCCESS) "BLE 已断开（错误码 $status）" else "BLE 已断开")
                try { g?.close() } catch (e: Exception) { /* ignore */ }
                if (gatt === g) gatt = null
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt?, status: Int) {
            if (g == null) return
            val svcCount = try { g.services.size } catch (e: Exception) { 0 }
            // 通用 BLE 透传设备（FFE0/FFE1、NUS 等，威诺 N76/N7600 等手台车台属于此类）
            var enabled = 0
            val diag = StringBuilder()
            var writeCandidate: BluetoothGattCharacteristic? = null
            var writeScore = -1
            try {
                for (svc in g.services) {
                    diag.append(svc.uuid.toString().substring(4, 8)).append(':')
                    for (ch in svc.characteristics) {
                        diag.append(ch.uuid.toString().substring(4, 8)).append(' ')
                        val props = ch.properties
                        val canWrite = (props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
                            (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                        if (canWrite) {
                            val u = ch.uuid.toString().lowercase()
                            val score = when {
                                u.contains("6e400002") -> 3 // NUS RX
                                u.contains("ffe1") -> 2
                                else -> 1
                            }
                            if (score > writeScore) {
                                writeScore = score
                                writeCandidate = ch
                            }
                        }
                        val notify = (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                        val indicate = (props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                        if (!notify && !indicate) continue
                        try {
                            g.setCharacteristicNotification(ch, true)
                            val cccd = ch.getDescriptor(CCCD_UUID)
                            if (cccd != null) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                                } else {
                                    @Suppress("DEPRECATION")
                                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                                    @Suppress("DEPRECATION")
                                    g.writeDescriptor(cccd)
                                }
                                enabled++
                            }
                        } catch (e: Exception) { /* 单个特征失败忽略 */ }
                    }
                }
            } catch (e: Exception) { /* ignore */ }
            bleWriteChar = writeCandidate
            if (writeCandidate != null) sendKissInit()
            listener?.onStatus(
                if (enabled > 0) "BLE 已就绪（$svcCount 个服务 / $enabled 个通知通道${if (writeCandidate != null) " / 可发送" else ""}），等待手台数据…"
                else "BLE 已连接（$svcCount 个服务），未找到通知通道；服务/特征：${diag.toString().trim().take(120)}"
            )
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            ch: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleBleData(value)
        }

        // Android 12 及以下系统使用旧版回调
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val v = ch.value
            if (v != null) handleBleData(v)
        }
    }

    private fun handleBleData(value: ByteArray) {
        val packets = decoder.feed(value, value.size)
        for (p in packets) deliverPacket(p)
    }

    private fun deliver(p: AprsPosition) {
        rxTotal += 1
        listener?.onPacket(p)
        if (autoUpload) {
            scope.launch {
                AprsUploader.upload(ctx, p, p.raw.takeIf { it.isNotBlank() }, source = "app-bt", igate = igate)
            }
        }
    }

    private fun deliverPacket(pkt: BtAprsPacket) {
        rxTotal += 1
        val pos = pkt.position
        val withRaw = if (pos != null && pkt.rawLine.isNotBlank()) pos.copy(raw = pkt.rawLine) else pos
        val out = if (withRaw != null && withRaw !== pos) pkt.copy(position = withRaw) else pkt
        listener?.onPacketInfo(out)
        if (autoUpload && withRaw != null) {
            scope.launch {
                AprsUploader.upload(
                    ctx, withRaw,
                    rawPacket = pkt.rawLine.takeIf { it.isNotBlank() },
                    source = "app-bt", igate = igate
                )
            }
        }
    }

    /** 发送 KISS 初始化参数（进入 KISS 模式） */
    fun sendKissInit(): Boolean = writeRaw(KissCodec.initSequence())

    /** 通过蓝牙 KISS TNC 发射本机 APRS 位置，返回是否已写入蓝牙串口 */
    fun sendKissPosition(
        pos: AprsPosition,
        dest: String = "APRS",
        path: List<String> = listOf("WIDE1-1")
    ): Boolean {
        if (!connected) return false
        val frame = AprsAx25.buildKissPositionFrame(pos, dest, path)
        return writeRaw(frame)
    }

    /** 写入原始字节：SPP 直接写串口，BLE 分片写入可写特征 */
    @SuppressLint("MissingPermission")
    private fun writeRaw(bytes: ByteArray): Boolean {
        val out = sppOut
        if (out != null && connected) {
            return try {
                synchronized(out) {
                    out.write(bytes)
                    out.flush()
                }
                true
            } catch (e: Exception) {
                listener?.onStatus("发送失败：${e.message}")
                false
            }
        }
        val g = gatt
        val ch = bleWriteChar
        if (g != null && ch != null && connected) {
            return try {
                val chunkSize = 20
                var i = 0
                while (i < bytes.size) {
                    val n = minOf(chunkSize, bytes.size - i)
                    val chunk = bytes.copyOfRange(i, i + n)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeCharacteristic(
                            ch, chunk, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        ch.value = chunk
                        @Suppress("DEPRECATION")
                        g.writeCharacteristic(ch)
                    }
                    i += n
                    try { Thread.sleep(18) } catch (_: InterruptedException) { }
                }
                true
            } catch (e: Exception) {
                listener?.onStatus("BLE 发送失败：${e.message}")
                false
            }
        }
        listener?.onStatus("尚未连接蓝牙设备")
        return false
    }

    fun isConnected(): Boolean = connected
    fun connectedDeviceName(): String = connectedName

    @SuppressLint("MissingPermission")
    fun disconnect() {
        stopBleScan()
        connected = false
        connectedName = ""
        bleWriteChar = null
        try { readJob?.cancel() } catch (e: Exception) { /* ignore */ }
        readJob = null
        try { sppOut?.close() } catch (e: Exception) { /* ignore */ }
        sppOut = null
        try { sppSocket?.close() } catch (e: Exception) { /* ignore */ }
        sppSocket = null
        try { gatt?.disconnect() } catch (e: Exception) { /* ignore */ }
        try { gatt?.close() } catch (e: Exception) { /* ignore */ }
        gatt = null
    }

    fun release() {
        disconnect()
        scope.cancel()
    }

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
    }
}
