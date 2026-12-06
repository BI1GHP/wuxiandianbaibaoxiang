package com.wc.cwtrainer.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.wc.cwtrainer.AppState
import com.wc.cwtrainer.core.AudioIqDecoder
import com.wc.cwtrainer.core.CwAudioDecoder
import com.wc.cwtrainer.core.CwChannelState
import com.wc.cwtrainer.core.CwSdrSource
import com.wc.cwtrainer.core.CwSnapshot
import com.wc.cwtrainer.core.CwSpectrumFrame
import com.wc.cwtrainer.core.Fist
import com.wc.cwtrainer.core.Morse
import com.wc.cwtrainer.core.RigCtlClient
import com.wc.cwtrainer.core.RtlSdrUsbDecoder
import com.wc.cwtrainer.core.RtlTcpCwDecoder
import com.wc.cwtrainer.core.SdrInput
import com.wc.cwtrainer.core.VoiceSpec
import com.wc.cwtrainer.core.buildSegments
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Bg
import com.wc.cwtrainer.ui.Green
import com.wc.cwtrainer.ui.Line
import com.wc.cwtrainer.ui.Red
import com.wc.cwtrainer.ui.ScreenHeader
import com.wc.cwtrainer.ui.SpectrumWaterfall
import com.wc.cwtrainer.ui.Surface1
import com.wc.cwtrainer.ui.Surface2
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain
import kotlinx.coroutines.delay

enum class TranslatorTab { DECODE, SDR, ENCODE }

/** 文本转 CW 统一使用的基准码速：解码端会自动匹配实际码速 */
private const val AUTO_SEND_WPM = 20.0

@Composable
fun TranslatorScreen(app: AppState, onBack: () -> Unit) {
    var tab by remember { mutableStateOf(TranslatorTab.DECODE) }

    DisposableEffect(tab) {
        app.sidetone.stop()
        onDispose { app.sidetone.stop() }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        ScreenHeader("CW 翻译器", onBack, subtitle = "TRANSLATOR · CW")
        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Surface1).border(1.dp, Line, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TabBtn("🔍 解码", tab == TranslatorTab.DECODE, Modifier.weight(1f)) { tab = TranslatorTab.DECODE }
            TabBtn("📡 SDR", tab == TranslatorTab.SDR, Modifier.weight(1f)) { tab = TranslatorTab.SDR }
            TabBtn("📝 文本", tab == TranslatorTab.ENCODE, Modifier.weight(1f)) { tab = TranslatorTab.ENCODE }
        }

        Spacer(Modifier.height(10.dp))

        when (tab) {
            TranslatorTab.DECODE -> DecodeBlock(app)
            TranslatorTab.SDR -> SdrBlock(app)
            TranslatorTab.ENCODE -> EncodeBlock(app)
        }
    }
}

@Composable
private fun TabBtn(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Amber.copy(alpha = 0.2f) else Color.Transparent)
            .border(1.dp, if (selected) Amber.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Amber else TextDim,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ============ Tab 1: 麦克风 / 侧音实时解码 ============
@Composable
private fun DecodeBlock(app: AppState) {
    val ctx = LocalContext.current
    val s = app.prefs.data
    var listening by remember { mutableStateOf(false) }
    var micDenied by remember { mutableStateOf(false) }
    var snap by remember { mutableStateOf(CwSnapshot(status = "未开始")) }

    val decoder = remember { CwAudioDecoder(s.extToneHz.toDouble(), s.micSensitivity) }
    val scrollState = rememberScrollState()

    LaunchedEffect(s.extToneHz, s.micSensitivity) {
        decoder.configure(s.extToneHz.toDouble(), s.micSensitivity)
    }
    DisposableEffect(Unit) {
        onDispose { decoder.stop() }
    }
    LaunchedEffect(snap.text) {
        val max = scrollState.maxValue
        if (max > 0 && scrollState.value != max) scrollState.animateScrollTo(max)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            micDenied = false
            listening = true
        } else {
            micDenied = true
        }
    }

    fun toggle() {
        if (listening) {
            listening = false
        } else {
            val ok = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (ok) listening = true else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun clearAll() {
        decoder.reset()
        snap = decoder.snapshot()
    }

    LaunchedEffect(listening) {
        if (listening) {
            if (!decoder.start()) listening = false
        } else {
            decoder.stop()
        }
        while (listening) {
            delay(60)
            snap = decoder.snapshot()
        }
        snap = decoder.snapshot()
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(Surface1).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                        .clip(CircleShape)
                        .background(if (listening) Green.copy(alpha = 0.15f) else Surface2)
                        .border(2.dp, if (listening) Green.copy(alpha = 0.6f) else Line, CircleShape)
                        .clickable { toggle() }
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (listening) "■" else "▶",
                        color = if (listening) Green else Amber,
                        fontSize = 18.sp, fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (listening) "监听中 · 自适应码速" else "点击开始监听外部电码",
                        color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Medium
                    )
                    Box(
                        modifier = Modifier.fillMaxWidth().height(6.dp)
                            .clip(RoundedCornerShape(3.dp)).background(Surface2)
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth(snap.level.coerceIn(0.001f, 1f))
                                .height(6.dp).clip(RoundedCornerShape(3.dp))
                                .background(if (snap.signal) Green else Line)
                        )
                    }
                }
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(Surface2).border(1.dp, Line, RoundedCornerShape(8.dp))
                        .clickable { clearAll() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("清屏", color = TextDim, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatChip("估测 ${"%.0f".format(snap.wpm)} WPM", Green)
                StatChip("平均点 ${"%.0f".format(snap.dotMs)} ms", Amber)
                StatChip("音调 ${"%.0f".format(snap.toneHz)} Hz", TextDim)
            }
            if (micDenied) {
                Spacer(Modifier.height(6.dp))
                Text("⚠ 未获得麦克风权限，请在系统设置中允许录音。", color = Red, fontSize = 11.sp)
            }
        }

        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier.fillMaxWidth().height(250.dp).clip(RoundedCornerShape(14.dp))
                .background(Surface2).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("解码结果", color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (snap.signal) "● 信号" else if (listening) "○ 静默" else "○ 停止",
                    color = if (snap.signal) Green else TextDim,
                    fontSize = 10.sp, fontFamily = FontFamily.Monospace
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
                    .background(Surface2)
                    .border(1.dp, Line, RoundedCornerShape(8.dp))
                    .padding(12.dp).verticalScroll(scrollState)
            ) {
                Text(
                    text = snap.text.ifEmpty { "等待接收电码…" },
                    color = if (snap.text.isEmpty()) TextDim else Green,
                    fontSize = 26.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 2.sp,
                    lineHeight = 34.sp
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = "将电台侧音 / 键控器 / USB 声卡输出接入手机麦克风。" +
                "解码器会自适应噪声底、点长与码速；空闲时自动跟踪 350–900 Hz 内的 CW 单音。",
            color = TextDim, fontSize = 11.sp, lineHeight = 16.sp
        )
    }
}

// ============ Tab 2: RTL-SDR 解码（USB OTG 直连 / rtl_tcp） ============
@Composable
private fun SdrBlock(app: AppState) {
    val s = app.prefs.data
    val context = LocalContext.current
    var input by remember { mutableStateOf(s.sdrInput) }
    var host by remember { mutableStateOf(s.sdrHost) }
    var port by remember { mutableStateOf(s.sdrPort.toString()) }
    var freqKHz by remember { mutableStateOf(formatKHz(s.sdrFreqHz)) }
    var rate by remember { mutableStateOf(s.sdrRate) }
    var invert by remember { mutableStateOf(s.sdrInvert) }
    var pitchText by remember { mutableStateOf(s.extToneHz.toString()) }
    var chanBw by remember { mutableStateOf(s.sdrChanBw.coerceIn(200, 800)) }
    var maxCh by remember { mutableStateOf(s.sdrMaxChannels.coerceIn(1, 32)) }
    var rigHostText by remember { mutableStateOf(s.rigHost) }
    var rigPortText by remember { mutableStateOf(s.rigPort.toString()) }
    var rigOn by remember { mutableStateOf(false) }
    var followRig by remember { mutableStateOf(true) }
    var rigFreq by remember { mutableStateOf<Long?>(null) }
    var rigStatus by remember { mutableStateOf("未连接") }
    var pendingAudio by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var snap by remember { mutableStateOf(CwSnapshot(status = "未连接")) }
    var spectrum by remember { mutableStateOf<CwSpectrumFrame?>(null) }
    var channelList by remember { mutableStateOf<List<CwChannelState>>(emptyList()) }
    var autoMode by remember { mutableStateOf(true) }

    val usbDecoder = remember { RtlSdrUsbDecoder() }
    val tcpDecoder = remember { RtlTcpCwDecoder() }
    val audioDecoder = remember { AudioIqDecoder() }
    val rig = remember { RigCtlClient() }
    val scrollState = rememberScrollState()

    fun active(): CwSdrSource = when (input) {
        SdrInput.USB -> usbDecoder
        SdrInput.TCP -> tcpDecoder
        SdrInput.AUDIO -> audioDecoder
    }

    fun snapshotNow(): CwSnapshot = active().snapshot()

    fun pollExtras() {
        spectrum = active().spectrumFrame()
        channelList = active().channelStates()
        autoMode = active().isAutoMode()
    }

    fun stopRigClient() {
        rig.disconnect()
        rigOn = false
        rigFreq = null
        rigStatus = "未连接"
    }

    fun connectRig() {
        val p = rigPortText.toIntOrNull()?.takeIf { it in 1..65535 } ?: 4532
        rigPortText = p.toString()
        app.prefs.update { it.copy(rigHost = rigHostText.trim(), rigPort = p, rigSync = true) }
        rig.connect(rigHostText.trim(), p, chanBw)
        rigOn = true
    }

    fun toggleRig() {
        if (rigOn) {
            stopRigClient()
            app.prefs.update { it.copy(rigSync = false) }
        } else {
            connectRig()
        }
    }

    fun connectInternal() {
        val f = freqKHz.toDoubleOrNull()?.times(1000.0)?.toLong()
        val pitch = pitchText.toIntOrNull()?.takeIf { it in 300..900 } ?: s.extToneHz
        val p = port.toIntOrNull()
        if (f == null || f <= 0L) {
            snap = CwSnapshot(status = "请输入有效的中心频率")
            return
        }
        if (input == SdrInput.TCP && (p == null || p !in 1..65535)) {
            snap = CwSnapshot(status = "请输入有效的主机和端口")
            return
        }
        pitchText = pitch.toString()
        app.prefs.update {
            it.copy(
                sdrInput = input,
                sdrHost = host.trim(),
                sdrPort = p ?: it.sdrPort,
                sdrFreqHz = f,
                sdrRate = rate,
                sdrInvert = invert,
                sdrMaxChannels = maxCh,
                sdrChanBw = chanBw,
                extToneHz = pitch
            )
        }
        when (input) {
            SdrInput.USB ->
                usbDecoder.connect(
                    context, f, rate, pitch.toDouble(), s.micSensitivity, invert,
                    maxCh, chanBw.toDouble()
                )
            SdrInput.TCP ->
                tcpDecoder.connect(
                    host.trim(), p!!, f, rate, pitch.toDouble(), s.micSensitivity, invert,
                    maxCh, chanBw.toDouble()
                )
            SdrInput.AUDIO ->
                audioDecoder.connect(
                    f, pitch.toDouble(), s.micSensitivity, invert,
                    maxCh, chanBw.toDouble()
                )
        }
        running = true
        snap = snapshotNow()
        if (app.prefs.data.rigSync && !rigOn) connectRig()
    }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && pendingAudio) {
            pendingAudio = false
            connectInternal()
        } else {
            pendingAudio = false
            snap = CwSnapshot(status = "需要录音权限才能采集音频 I/Q")
        }
    }

    fun connect() {
        val needMic = input == SdrInput.AUDIO &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        if (needMic) {
            pendingAudio = true
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        connectInternal()
    }

    DisposableEffect(Unit) {
        onDispose {
            usbDecoder.disconnect()
            tcpDecoder.disconnect()
            audioDecoder.disconnect()
            rig.disconnect()
        }
    }
    LaunchedEffect(snap.text) {
        val max = scrollState.maxValue
        if (max > 0 && scrollState.value != max) scrollState.animateScrollTo(max)
    }
    LaunchedEffect(running, input) {
        if (running) {
            while (running) {
                delay(80)
                snap = snapshotNow()
                pollExtras()
                if (!active().isRunning()) running = false
            }
        }
        snap = snapshotNow()
        pollExtras()
    }
    // CAT 频率轮询；开启跟随后把中心频率同步到电台 VFO
    LaunchedEffect(Unit) {
        while (true) {
            delay(400)
            rigOn = rig.connected
            rigFreq = rig.freqHz
            rigStatus = rig.status
            val rf = rig.freqHz
            if (rig.connected && followRig && rf != null && running) {
                val cur = spectrum?.centerHz ?: 0L
                if (cur != 0L && kotlin.math.abs(rf - cur) > 100L) {
                    active().setCenterFreq(rf)
                }
            }
        }
    }

    fun stop() {
        usbDecoder.disconnect()
        tcpDecoder.disconnect()
        audioDecoder.disconnect()
        stopRigClient()
        running = false
        spectrum = null
        channelList = emptyList()
        snap = CwSnapshot(status = "已断开")
    }

    fun clearAll() {
        active().reset()
        snap = snapshotNow()
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(Surface1).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(14.dp)
        ) {
            Text(
                when (input) {
                    SdrInput.USB -> "RTL-SDR · USB OTG 直连"
                    SdrInput.TCP -> "RTL-SDR · rtl_tcp"
                    SdrInput.AUDIO -> "音频 I/Q · 立体声输入"
                },
                color = Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(10.dp))

            Text("输入源", color = TextDim, fontSize = 10.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ChoiceChip("USB OTG", input == SdrInput.USB) {
                    if (input != SdrInput.USB) {
                        stop()
                        input = SdrInput.USB
                    }
                }
                ChoiceChip("网络 rtl_tcp", input == SdrInput.TCP) {
                    if (input != SdrInput.TCP) {
                        stop()
                        input = SdrInput.TCP
                    }
                }
                ChoiceChip("音频 I/Q", input == SdrInput.AUDIO) {
                    if (input != SdrInput.AUDIO) {
                        stop()
                        input = SdrInput.AUDIO
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            when (input) {
                SdrInput.USB -> Text(
                    "用 OTG 转接线接入 RTL-SDR（0bda:2832 / 2838），首次连接会弹出 USB 授权。",
                    color = TextDim, fontSize = 10.sp, lineHeight = 14.sp
                )
                SdrInput.TCP -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FieldBox("主机", host, Modifier.weight(1.7f)) { host = it }
                    FieldBox("端口", port, Modifier.weight(1f), KeyboardType.Number) { port = it }
                }
                SdrInput.AUDIO -> Text(
                    "USB 声卡 / 线路输入的立体声 I/Q：左声道 I、右声道 Q（SoftRock 等 SDR）。" +
                        "固定 48 kHz，需要录音权限；单声道输入无法形成复数频谱。",
                    color = TextDim, fontSize = 10.sp, lineHeight = 14.sp
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldBox("中心频率 (kHz)", freqKHz, Modifier.weight(1.5f), KeyboardType.Decimal) { freqKHz = it }
                FieldBox("CW 偏移 (Hz)", pitchText, Modifier.weight(1f), KeyboardType.Number) {
                    if (it.length <= 4) pitchText = it
                }
            }

            if (input != SdrInput.AUDIO) {
                Spacer(Modifier.height(10.dp))
                Text("采样率", color = TextDim, fontSize = 10.sp)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChoiceChip("1024 kSPS", rate == 1024000) { rate = 1024000 }
                    ChoiceChip("1200 kSPS", rate == 1200000) { rate = 1200000 }
                    ChoiceChip("2400 kSPS", rate == 2400000) { rate = 2400000 }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("边带（中心频率与信号的关系）", color = TextDim, fontSize = 10.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ChoiceChip("上边带", !invert) { invert = false }
                ChoiceChip("下边带", invert) { invert = true }
            }

            Spacer(Modifier.height(10.dp))
            Text("单通道音频带宽", color = TextDim, fontSize = 10.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(200, 300, 400, 600, 800).forEach { bw ->
                    ChoiceChip("$bw Hz", chanBw == bw) {
                        chanBw = bw
                        active().setChannelBandwidth(bw.toDouble())
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("全带宽解码通道", color = TextDim, fontSize = 10.sp)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(4, 12, 24).forEach { n ->
                    ChoiceChip(if (n == 24) "24 路全带宽" else "$n 路", maxCh == n) {
                        maxCh = n
                        active().setMaxChannels(n)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier.weight(1f).heightIn(min = 46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (running) Red else Amber)
                        .clickable { if (running) stop() else connect() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (running) "断开 SDR" else when (input) {
                            SdrInput.USB -> "连接 USB SDR"
                            SdrInput.TCP -> "连接 rtl_tcp"
                            SdrInput.AUDIO -> "连接音频 I/Q"
                        },
                        color = if (running) Color.White else Color(0xFF1A1200),
                        fontSize = 14.sp, fontWeight = FontWeight.Bold
                    )
                }
                Box(
                    modifier = Modifier.heightIn(min = 46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Surface2).border(1.dp, Line, RoundedCornerShape(10.dp))
                        .clickable { clearAll() }
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("清屏", color = TextDim, fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = snap.status,
                color = if (
                    snap.status.contains("失败") || snap.status.contains("拒绝") ||
                    snap.status.contains("未找到")
                ) Red else TextDim,
                fontSize = 11.sp, lineHeight = 15.sp
            )
        }

        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(Surface1).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "CAT 电台同步 · hamlib rigctld",
                    color = Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.weight(1f))
                val rf = rigFreq
                Text(
                    if (rf != null) "%.5f MHz".format(rf / 1e6) else "—",
                    color = if (rigOn) Green else TextDim,
                    fontSize = 11.sp, fontFamily = FontFamily.Monospace
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldBox("rigctld 主机", rigHostText, Modifier.weight(1.7f)) { rigHostText = it }
                FieldBox("端口", rigPortText, Modifier.weight(1f), KeyboardType.Number) {
                    rigPortText = it
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChoiceChip("跟随电台频率", followRig) { followRig = !followRig }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (rigOn) Red.copy(alpha = 0.85f) else Surface2)
                        .border(1.dp, Line, RoundedCornerShape(8.dp))
                        .clickable { toggleRig() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (rigOn) "断开 CAT" else "连接 CAT",
                        color = if (rigOn) Color.White else Amber, fontSize = 11.sp
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                rigStatus,
                color = if (rigStatus.contains("失败")) Red else TextDim,
                fontSize = 10.sp, lineHeight = 14.sp
            )
        }

        Spacer(Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("频谱 · 点选信号", color = TextDim, fontSize = 11.sp, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            ChoiceChip("自动多信号", autoMode) { active().setAutoMode() }
            Spacer(Modifier.width(6.dp))
            ChoiceChip("手动单路", !autoMode) {
                active().selectFrequency(if (snap.toneHz != 0.0) snap.toneHz else 700.0)
            }
        }
        Spacer(Modifier.height(6.dp))
        SpectrumWaterfall(
            frame = spectrum,
            channels = channelList,
            channelBwHz = chanBw.toDouble(),
            modifier = Modifier.fillMaxWidth()
        ) { f ->
            val center = spectrum?.centerHz ?: 0L
            val decodeHalf = (spectrum?.decodeRate ?: 0) * 0.45
            if (rig.connected) {
                rig.setFreq(center + f.toLong())
                rig.setCwMode(chanBw)
            }
            if (kotlin.math.abs(f) > decodeHalf) {
                // 点选解码窗口外的信号：搬移中心频率，让它进入可解码范围
                active().setCenterFreq(center + f.toLong())
                if (!autoMode) active().selectFrequency(0.0)
            } else if (!rig.connected || !followRig) {
                active().selectFrequency(f)
            }
        }

        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(14.dp))
                .background(Surface2).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SDR 解码结果", color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (snap.signal) "● 信号" else if (running) "○ 静默" else "○ 停止",
                    color = if (snap.signal) Green else TextDim,
                    fontSize = 10.sp, fontFamily = FontFamily.Monospace
                )
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
                    .background(Surface2)
                    .border(1.dp, Line, RoundedCornerShape(8.dp))
                    .padding(12.dp).verticalScroll(scrollState)
            ) {
                Text(
                    text = snap.text.ifEmpty { "等待 SDR 电码…" },
                    color = if (snap.text.isEmpty()) TextDim else Green,
                    fontSize = 24.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 2.sp,
                    lineHeight = 32.sp
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatChip("估测 ${"%.0f".format(snap.wpm)} WPM", Green)
            StatChip("平均点 ${"%.0f".format(snap.dotMs)} ms", Amber)
            StatChip("偏移 ${"%+.0f".format(snap.toneHz)} Hz", TextDim)
        }

        if (channelList.size > 1) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                channelList.forEach { ch ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (ch.selected) Surface1 else Surface2)
                            .border(1.dp, Line, RoundedCornerShape(8.dp))
                            .clickable { active().selectChannel(ch.id) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "CH${ch.id} %.5f".format(
                                (spectrum?.centerHz ?: 0L) / 1e6 + ch.offsetHz / 1e6
                            ),
                            color = if (ch.selected) Amber else TextDim,
                            fontSize = 11.sp, fontFamily = FontFamily.Monospace
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("${"%.0f".format(ch.wpm)}WPM", color = Green, fontSize = 11.sp)
                        Spacer(Modifier.width(6.dp))
                        Text("SNR ${"%.0f".format(ch.snrDb)}dB", color = TextDim, fontSize = 10.sp)
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = ch.text.takeLast(28).ifEmpty { "…" },
                            color = Green, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = when (input) {
                SdrInput.USB ->
                    "USB OTG：手机通过 OTG 转接头直连 RTL-SDR，无需电脑。中心频率填目标频率（kHz），" +
                        "频谱显示整个抽取带宽（约 ±100 kHz），中心 ±24 kHz 内自动多路解码（最多 24 路）；" +
                        "点带外信号会自动搬移中心频率，点带内信号手动锁定一路。"
                SdrInput.TCP ->
                    "rtl_tcp：在电脑 / 树莓派上接好 RTL-SDR，运行  rtl_tcp -a 0.0.0.0 -p 1234 ，" +
                        "手机与主机连同一局域网。频谱显示约 ±100 kHz，中心 ±24 kHz 内自动检测全部 CW 信号并行解码；" +
                        "点带外信号搬移中心频率，收不到时可切换上/下边带翻转频谱。"
                SdrInput.AUDIO ->
                    "音频 I/Q：把 SDR 的立体声 I/Q 输出（左 I / 右 Q）接到手机的 USB 声卡或线路输入，" +
                        "中心频率填电台频率（kHz）。固定 48 kHz 采样，频谱与解码窗口均为 ±24 kHz；" +
                        "CAT 同步开启后，频谱中心跟随电台 VFO，点频谱会把信号频率下发给电台（QSY）。"
            },
            color = TextDim, fontSize = 11.sp, lineHeight = 16.sp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "CAT 同步使用 hamlib rigctld：在电脑 / 树莓派执行  rigctld -m <机型号> -r <串口> -s <波特率> -t 4532 ，" +
                "手机填该主机与端口即可。单通道音频带宽 200–800 Hz 对应解码滤波器的选择性。",
            color = TextDim.copy(alpha = 0.8f), fontSize = 10.sp, lineHeight = 15.sp
        )
    }
}

private fun formatKHz(hz: Long): String {
    val khz = hz / 1000.0
    return if (khz % 1.0 == 0.0) "%.0f".format(khz) else "%.3f".format(khz)
}

@Composable
private fun FieldBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    onValue: (String) -> Unit
) {
    Column(modifier) {
        Text(label, color = TextDim, fontSize = 10.sp)
        Spacer(Modifier.height(4.dp))
        BasicTextField(
            value = value,
            onValueChange = onValue,
            singleLine = true,
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = TextMain
            ),
            cursorBrush = SolidColor(Amber),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            modifier = Modifier.fillMaxWidth().height(42.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Surface2).border(1.dp, Line, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 11.dp)
        )
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Amber.copy(alpha = 0.16f) else Surface2)
            .border(1.dp, if (selected) Amber.copy(alpha = 0.55f) else Line, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (selected) Amber else TextDim, fontSize = 11.sp)
    }
}

// ============ Tab 3: 文本转 CW ============
@Composable
private fun EncodeBlock(app: AppState) {
    val s = app.prefs.data
    var input by remember { mutableStateOf(TextFieldValue("CQ CQ DE BI1GHP K")) }
    var isPlaying by remember { mutableStateOf(false) }

    LaunchedEffect(app.audio.isPlaying) { isPlaying = app.audio.isPlaying }

    val textOnly = remember(input.text) {
        input.text.uppercase().filter { Morse.code(it) != null }
    }
    val durationMs = remember(textOnly) {
        buildSegments(textOnly, Fist(wpm = AUTO_SEND_WPM, farnsworth = s.farnsworth.toDouble()))
            .sumOf { it.ms }
    }

    fun play() {
        val txt = input.text.uppercase().trim().filter { Morse.code(it) != null }
        if (txt.isEmpty()) return
        val fist = Fist(wpm = AUTO_SEND_WPM, farnsworth = s.farnsworth.toDouble())
        app.audio.play(
            voices = listOf(VoiceSpec(text = txt, fist = fist, toneHz = s.toneHz.toDouble())),
            volume = s.volume, noiseLevel = s.noiseLevel,
            title = "CW 翻译器",
            subtitle = "自动码速 ${AUTO_SEND_WPM.toInt()} WPM"
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(Surface1).border(1.dp, Line, RoundedCornerShape(14.dp))
                .padding(14.dp)
        ) {
            Text("要转换的文本", color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.height(8.dp))
            BasicTextField(
                value = input, onValueChange = { input = it },
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace, fontSize = 18.sp,
                    fontWeight = FontWeight.Medium, color = TextMain
                ),
                cursorBrush = SolidColor(Amber),
                modifier = Modifier.fillMaxWidth().height(100.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Surface2).border(1.dp, Line, RoundedCornerShape(8.dp))
                    .padding(12.dp),
                decorationBox = { inner ->
                    if (input.text.isEmpty()) Text(
                        "输入字母 / 数字 / 常用标点…",
                        color = TextDim.copy(alpha = 0.5f), fontSize = 18.sp, fontFamily = FontFamily.Monospace
                    )
                    inner()
                }
            )
        }

        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(Surface2).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(14.dp)
        ) {
            Text("CW 预览 · 点划", color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.height(8.dp))
            Text(
                text = Morse.grouped(textOnly).joinToString("  ") { "${it.first} ${it.second}" },
                color = Amber, fontSize = 16.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatChip("自动码速 ${AUTO_SEND_WPM.toInt()} WPM", Amber)
            StatChip("音调 ${s.toneHz} Hz", Green)
            StatChip("时长 ${"%.1f".format(durationMs / 1000.0)} s", TextDim)
        }

        Spacer(Modifier.height(16.dp))

        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (isPlaying) Red else Amber)
                .clickable { if (isPlaying) app.audio.stop() else play() },
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (isPlaying) "■" else "▶",
                    color = if (isPlaying) Color.White else Color(0xFF1A1200),
                    fontSize = 20.sp, fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isPlaying) "停止播放 CW" else "播放 CW 电码",
                    color = if (isPlaying) Color.White else Color(0xFF1A1200),
                    fontSize = 18.sp, fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun StatChip(text: String, color: Color) {
    Text(
        text = text, color = color, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
        modifier = Modifier.clip(RoundedCornerShape(6.dp))
            .background(Surface2).border(1.dp, Line, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp)
    )
}
