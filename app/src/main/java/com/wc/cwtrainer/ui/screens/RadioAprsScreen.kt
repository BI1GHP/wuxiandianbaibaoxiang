package com.wc.cwtrainer.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.wc.cwtrainer.core.AprsAudioDecoder
import com.wc.cwtrainer.core.AprsPosition
import com.wc.cwtrainer.core.AprsUploader
import com.wc.cwtrainer.core.BtAprsPacket
import com.wc.cwtrainer.core.RadioBridge
import com.wc.cwtrainer.core.RadioDevice
import kotlin.math.roundToInt
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Cyan
import com.wc.cwtrainer.ui.Green
import com.wc.cwtrainer.ui.Line
import com.wc.cwtrainer.ui.ScreenHeader
import com.wc.cwtrainer.ui.SectionCard
import com.wc.cwtrainer.ui.SectionTitle
import com.wc.cwtrainer.ui.Surface1
import com.wc.cwtrainer.ui.Surface2
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class UiAprsPacket(
    val call: String,
    val pos: AprsPosition? = null,
    val message: String? = null,
    val messageTo: String? = null,
    val rawLine: String = "",
    val source: String,
    val upload: String = "待上传"
)

/**
 * K10 APRS 读取（蓝牙读取电台接收的 APRS 信息与手台 GPRS/GPS 定位）
 * + 手台音频 APRS 信标解码上传 + 接收监视声音频谱。
 */
@Composable
fun RadioAprsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("未连接 · 选择下方设备或开始音频监听") }
    var devices by remember { mutableStateOf(listOf<RadioDevice>()) }
    var scanning by remember { mutableStateOf(false) }
    var autoUpload by remember { mutableStateOf(true) }
    var igate by remember { mutableStateOf(false) }
    var connectedName by remember { mutableStateOf("") }
    var audioRunning by remember { mutableStateOf(false) }
    var decoder by remember { mutableStateOf<AprsAudioDecoder?>(null) }
    var spectrum by remember { mutableStateOf(FloatArray(0)) }
    var signalLevel by remember { mutableStateOf(0f) }
    val packets = remember { mutableStateListOf<UiAprsPacket>() }

    val autoUploadState = rememberUpdatedState(autoUpload)
    val igateState = rememberUpdatedState(igate)

    val bridge = remember {
        RadioBridge(ctx.applicationContext).apply {
            autoUpload = false // 上传统一由界面层处理并展示状态
        }
    }

    fun addPacket(pkt: BtAprsPacket, source: String) {
        val pos = pkt.position
        val item = UiAprsPacket(
            call = pkt.call,
            pos = pos,
            message = pkt.message,
            messageTo = pkt.messageTo,
            rawLine = pkt.rawLine,
            source = source
        )
        packets.add(0, item)
        while (packets.size > 40) packets.removeAt(packets.size - 1)
        if (pos != null && autoUploadState.value) {
            scope.launch {
                val raw = pkt.rawLine
                val res = AprsUploader.upload(
                    ctx, pos.copy(raw = raw.ifBlank { pos.raw }),
                    rawPacket = raw.takeIf { it.isNotBlank() },
                    source = if (source == "音频") "app-audio" else "app-bt",
                    igate = igateState.value
                )
                val idx = packets.indexOf(item)
                if (idx >= 0) {
                    packets[idx] = item.copy(upload = res.getOrElse { "上传失败：${it.message}" })
                }
            }
        }
    }

    fun makeDecoder(): AprsAudioDecoder = AprsAudioDecoder(
        onPosition = { pos ->
            scope.launch {
                addPacket(
                    BtAprsPacket(
                        call = pos.call,
                        info = pos.raw,
                        rawLine = pos.raw,
                        position = pos,
                        fromKiss = false
                    ),
                    "音频"
                )
            }
        },
        onStatus = { text ->
            scope.launch { status = text }
        },
        onSpectrum = { bands, level ->
            scope.launch {
                spectrum = bands
                signalLevel = level
            }
        }
    )

    DisposableEffect(Unit) {
        bridge.listener = object : RadioBridge.Listener {
            override fun onStatus(text: String) {
                scope.launch { status = text }
            }

            override fun onPacket(pos: AprsPosition) {
                scope.launch {
                    addPacket(
                        BtAprsPacket(
                            call = pos.call,
                            info = pos.raw,
                            rawLine = pos.raw,
                            position = pos,
                            fromKiss = false
                        ),
                        "蓝牙"
                    )
                }
            }

            override fun onPacketInfo(pkt: BtAprsPacket) {
                scope.launch {
                    val src = if (pkt.dest == "NMEA" || pkt.dest == "K10-GPS") "K10 GPRS" else "K10 APRS"
                    addPacket(pkt, src)
                }
            }
        }
        onDispose {
            bridge.release()
            decoder?.stop()
        }
    }

    fun refreshDevices() {
        devices = bridge.pairedDevices()
        if (devices.isEmpty()) status = "没有已配对设备，可尝试 BLE 扫描"
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            refreshDevices()
        } else {
            status = "蓝牙权限未授予，无法读取设备"
        }
    }

    fun ensureBtPermission(onReady: () -> Unit) {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            // Android 11 及以下 BLE 扫描需要定位权限
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) onReady() else btPermissionLauncher.launch(missing.toTypedArray())
    }

    val recordPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val dec = makeDecoder()
            decoder = dec
            dec.start()
            audioRunning = true
        } else {
            status = "未授予麦克风权限，无法监听音频"
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = "K10 APRS读取 / 音频APRS", subtitle = "K10 READ · AUDIO APRS", onBack = onBack)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TabPill("K10 APRS读取", tab == 0, Modifier.weight(1f)) { tab = 0 }
            TabPill("手台音频信标", tab == 1, Modifier.weight(1f)) { tab = 1 }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            SectionCard {
                Text(
                    text = if (connectedName.isNotBlank()) "当前设备：$connectedName" else "当前设备：未连接",
                    color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(4.dp))
                Text(text = status, color = TextDim, fontSize = 11.sp, lineHeight = 16.sp)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CheckRow("自动上传到地图", autoUpload) { autoUpload = it }
                    Spacer(Modifier.weight(1f))
                    CheckRow("IGATE 转发", igate) { igate = it }
                }
                Text(
                    text = "蓝牙连接泉盛 UV-K10 Pro（BLE 服务 FF12 / 通知 FFF3，私有 AB CD 帧），读取电台内接收到的 APRS 位置、消息与手台 GPRS/GPS 定位数据，自动叠加到 APRS 地图并上传同步；同时兼容经典蓝牙 SPP 与通用 BLE 透传设备（APRS 文本 / KISS 帧 / NMEA），连接后自动发送 KISS 初始化参数。K10 Pro 请先在机身开启当前信道 APRS 接收并调到 APRS 频率，且不要与原厂 APP 同时连接；IGATE 转发需服务端配置 APRS_PASSCODE。",
                    color = TextDim, fontSize = 10.sp, lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            Spacer(Modifier.height(12.dp))

            if (tab == 0) {
                SectionCard {
                    SectionTitle("K10 APRS读取")
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton("刷新已配对", Modifier.weight(1f)) {
                            ensureBtPermission { refreshDevices() }
                        }
                        ActionButton(if (scanning) "扫描中…" else "BLE 扫描", Modifier.weight(1f)) {
                            ensureBtPermission {
                                scanning = true
                                bridge.startBleScan { dev ->
                                    scope.launch {
                                        if (devices.none { it.address == dev.address }) {
                                            devices = devices + dev
                                        }
                                    }
                                }
                                scope.launch {
                                    delay(8500)
                                    scanning = false
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (devices.isEmpty()) {
                        Text("点击上方按钮获取设备列表；首次使用请先在系统蓝牙里配对手台。", color = TextDim, fontSize = 11.sp)
                    } else {
                        devices.forEach { dev ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Surface2)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(dev.name, color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        dev.address + if (dev.ble) " · BLE" else " · 已配对",
                                        color = TextDim, fontSize = 10.sp
                                    )
                                }
                                SmallButton("SPP") {
                                    connectedName = dev.name
                                    bridge.connectSpp(dev.address)
                                }
                                Spacer(Modifier.padding(horizontal = 3.dp))
                                SmallButton("BLE") {
                                    connectedName = dev.name
                                    bridge.connectBle(dev.address)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton("手动读取", Modifier.weight(1f)) {
                            bridge.requestK10Read()
                        }
                        ActionButton("断开连接", Modifier.weight(1f)) {
                            bridge.disconnect()
                            connectedName = ""
                            status = "已断开"
                        }
                    }
                }
            } else {
                SectionCard {
                    SectionTitle("手台音频 APRS")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "把手机麦克风靠近手台喇叭，手台用 APRS 发射时点击开始监听，自动解调 1200bps AFSK 信标并上传位置；监听时实时监视接收情况声音频谱。",
                        color = TextDim, fontSize = 11.sp, lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton(if (audioRunning) "停止监听" else "开始监听", Modifier.weight(1f)) {
                            if (audioRunning) {
                                decoder?.stop()
                                decoder = null
                                audioRunning = false
                                spectrum = FloatArray(0)
                                signalLevel = 0f
                                status = "已停止音频监听"
                            } else {
                                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
                                    == PackageManager.PERMISSION_GRANTED
                                ) {
                                    val dec = makeDecoder()
                                    decoder = dec
                                    dec.start()
                                    audioRunning = true
                                } else {
                                    recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                SectionCard {
                    SectionTitle(
                        "接收监视 · 声音频谱",
                        trailing = if (audioRunning) "监听中" else "未监听"
                    )
                    Spacer(Modifier.height(8.dp))
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0B1220))
                    ) {
                        val bands = spectrum
                        val w = size.width
                        val h = size.height
                        if (bands.isEmpty()) {
                            drawLine(
                                color = Color(0xFF1E293B),
                                start = Offset(0f, h - 2f),
                                end = Offset(w, h - 2f),
                                strokeWidth = 2f
                            )
                        } else {
                            val n = bands.size
                            val gap = w * 0.01f
                            val bw = (w - gap * (n + 1)) / n
                            for (i in 0 until n) {
                                val v = bands[i].coerceIn(0f, 1f)
                                val bh = (h - 10f) * v
                                val x = gap + i * (bw + gap)
                                val color = when {
                                    v > 0.75f -> Color(0xFFF87171)
                                    v > 0.45f -> Color(0xFFFBBF24)
                                    else -> Color(0xFF38BDF8)
                                }
                                drawRoundRect(
                                    color = color,
                                    topLeft = Offset(x, h - bh - 3f),
                                    size = Size(bw, bh.coerceAtLeast(2f)),
                                    cornerRadius = CornerRadius(2f, 2f)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("信号电平", color = TextDim, fontSize = 10.sp)
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .weight(1f)
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Surface2)
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(signalLevel.coerceIn(0f, 1f))
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (signalLevel > 0.6f) Amber else Cyan)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("${(signalLevel * 100).roundToInt()}%", color = TextMain, fontSize = 10.sp)
                    }
                    Text(
                        "300Hz – 3.2kHz · 24 频段（AFSK 1200/2200Hz 位于低频段），开始监听后实时刷新。",
                        color = TextDim, fontSize = 9.5.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            SectionCard {
                SectionTitle("接收到的 APRS 信息", trailing = "${packets.size} 条")
                Spacer(Modifier.height(6.dp))
                if (packets.isEmpty()) {
                    Text("暂无信息。连接 K10 或开始音频监听后，读取/解调到的 APRS 位置、消息与手台 GPRS/GPS 定位会显示在这里。", color = TextDim, fontSize = 11.sp)
                } else {
                    packets.forEach { item ->
                        val p = item.pos
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Surface2)
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(item.call, color = Amber, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.weight(1f))
                                Text(item.source, color = Cyan, fontSize = 10.sp)
                            }
                            if (item.message != null) {
                                Text(
                                    (if (item.messageTo != null) "→ ${item.messageTo}: " else "") + item.message,
                                    color = TextMain, fontSize = 11.sp, maxLines = 2
                                )
                            } else if (p != null) {
                                Text(
                                    text = "%.5f°%s  %.5f°%s".format(
                                        kotlin.math.abs(p.lat), if (p.lat >= 0) "N" else "S",
                                        kotlin.math.abs(p.lon), if (p.lon >= 0) "E" else "W"
                                    ),
                                    color = TextMain, fontSize = 11.sp
                                )
                                if (p.comment.isNotBlank()) {
                                    Text(p.comment, color = TextDim, fontSize = 10.sp)
                                }
                            } else {
                                Text(
                                    item.rawLine.ifBlank { "（无解析内容）" },
                                    color = TextMain, fontSize = 11.sp, maxLines = 2
                                )
                            }
                            if (p != null) {
                                Text(
                                    text = item.upload,
                                    color = if (item.upload.startsWith("上传失败")) Color(0xFFFF7A7A)
                                    else if (item.upload.startsWith("已上传")) Green else TextDim,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun TabPill(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Amber.copy(alpha = 0.16f) else Surface1)
            .border(1.dp, if (selected) Amber.copy(alpha = 0.6f) else Line, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (selected) Amber else TextDim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ActionButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Surface2)
            .border(1.dp, Line, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = TextMain, fontSize = 12.sp)
    }
}

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(Amber.copy(alpha = 0.16f))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Amber, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(text, color = TextDim, fontSize = 11.sp)
    }
}
