package com.wc.cwtrainer.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.collectAsState
import com.wc.cwtrainer.core.cwapp.CwAppHost
import com.wc.cwtrainer.core.deepcw.DeepCwEngine
import com.wc.cwtrainer.core.deepcw.MicCwSource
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
import com.wc.cwtrainer.core.AudioFileCwDecoder
import com.wc.cwtrainer.core.AudioIqDecoder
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

enum class TranslatorTab { SDR, AUDIO }

@Composable
fun TranslatorScreen(app: AppState, onBack: () -> Unit) {
    var tab by remember { mutableStateOf(TranslatorTab.SDR) }
    val context = LocalContext.current
    // DeepCW 推理引擎（隐藏 WebView 宿主，SDR tap 用，随页面释放）
    val deepCw = remember { DeepCwEngine(context) }
    // CW音频：延迟到首次进入标签时才创建（上游 5.6MB 页面，初始化较重）
    var cwApp by remember { mutableStateOf<CwAppHost?>(null) }
    var cwAppError by remember { mutableStateOf(false) }
    val cwPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    LaunchedEffect(tab) {
        if (tab == TranslatorTab.AUDIO) {
            app.sidetone.stop()
            if (cwApp == null && !cwAppError) {
                val themeCss = runCatching {
                    CwAppHost.themeCss(com.wc.cwtrainer.ui.paletteOf(app.prefs.data.theme))
                }.getOrNull()
                cwApp = CwAppHost.create(context, themeCss)
                cwAppError = cwApp == null
            }
            if (cwApp != null && !CwAppHost.hasPermissions(context)) {
                cwPermLauncher.launch(CwAppHost.requiredPermissions())
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { deepCw.release() }
            runCatching { cwApp?.release() }
        }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        ScreenHeader("CW 解码器", onBack, subtitle = "CW DECODER · DeepCW")
        Spacer(Modifier.height(8.dp))

        // DeepCW WebView 宿主：1dp 常驻、透明，仅用于 Worker 推理，不展示其 UI
        val dcwWebView = deepCw.webView
        if (dcwWebView != null) {
            AndroidView(
                factory = { dcwWebView },
                modifier = Modifier.fillMaxWidth().height(1.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Surface1).border(1.dp, Line, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TabBtn("SDR", tab == TranslatorTab.SDR, Modifier.weight(1f)) { tab = TranslatorTab.SDR }
            TabBtn("CW音频", tab == TranslatorTab.AUDIO, Modifier.weight(1f)) { tab = TranslatorTab.AUDIO }
        }

        Spacer(Modifier.height(10.dp))

        when (tab) {
            TranslatorTab.SDR -> SdrBlock(app, audioTab = false, deepCw = deepCw)
            TranslatorTab.AUDIO -> Box(Modifier.fillMaxSize()) {
                val host = cwApp
                when {
                    host != null -> AndroidView(
                        factory = { host.webView },
                        modifier = Modifier.fillMaxSize()
                    )
                    cwAppError -> Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("CW音频引擎初始化失败", color = TextMain, fontSize = 15.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("当前系统 WebView 不可用或版本过旧，请更新「Android System WebView」后重试；SDR 解码仍可正常使用。",
                            color = TextDim, fontSize = 12.sp)
                        Spacer(Modifier.height(14.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(10.dp))
                                .background(Amber.copy(alpha = 0.2f))
                                .padding(horizontal = 18.dp, vertical = 10.dp)
                                .clickable {
                                    cwAppError = false
                                    cwApp = CwAppHost.create(context)
                                    cwAppError = cwApp == null
                                }
                        ) { Text("重试", color = Amber, fontSize = 14.sp) }
                    }
                    else -> Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = Amber)
                        Spacer(Modifier.height(12.dp))
                        Text("正在加载 CW音频…", color = TextDim, fontSize = 13.sp)
                    }
                }
            }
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

// ============ SDR（USB OTG / rtl_tcp）与 音频/麦克风（音频 I/Q / 音频文件） ============
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SdrBlock(app: AppState, audioTab: Boolean, deepCw: DeepCwEngine) {
    val s = app.prefs.data
    val context = LocalContext.current
    // 每个标签只保留归属的输入源；进入标签时若上次选择不属于本标签，则取该标签默认源
    var input by remember {
        mutableStateOf(
            when {
                audioTab && s.sdrInput in listOf(SdrInput.FILE, SdrInput.MIC) -> s.sdrInput
                audioTab && s.sdrInput == SdrInput.AUDIO -> SdrInput.MIC
                audioTab -> SdrInput.MIC
                !audioTab && s.sdrInput in listOf(SdrInput.USB, SdrInput.TCP) -> s.sdrInput
                else -> SdrInput.USB
            }
        )
    }
    // DeepCW 默认引擎；设备不支持 WASM 时由引擎错误回调自动回退
    var deepEngine by remember { mutableStateOf(true) }
    val dcwText by deepCw.text.collectAsState()
    val dcwTentative by deepCw.tentative.collectAsState()
    val dcwStatus by deepCw.statusText.collectAsState()
    val dcwStat by deepCw.stat.collectAsState()
    val dcwState by deepCw.state.collectAsState()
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
    var showAdvanced by remember { mutableStateOf(false) }
    var fileUri by remember { mutableStateOf<Uri?>(null) }
    var fileLabel by remember { mutableStateOf("未选择文件") }
    var fileProgress by remember { mutableStateOf(0f) }
    var stereoIq by remember { mutableStateOf(false) }

    val usbDecoder = remember { RtlSdrUsbDecoder() }
    val tcpDecoder = remember { RtlTcpCwDecoder() }
    val audioDecoder = remember { AudioIqDecoder() }
    val micDecoder = remember { MicCwSource() }
    val fileDecoder = remember { AudioFileCwDecoder() }
    val rig = remember { RigCtlClient() }
    val scrollState = rememberScrollState()

    fun active(): CwSdrSource = when (input) {
        SdrInput.USB -> usbDecoder
        SdrInput.TCP -> tcpDecoder
        SdrInput.AUDIO -> audioDecoder
        SdrInput.MIC -> micDecoder
        SdrInput.FILE -> fileDecoder
    }

    fun snapshotNow(): CwSnapshot = active().snapshot()

    fun pollExtras() {
        spectrum = active().spectrumFrame()
        channelList = active().channelStates()
        autoMode = active().isAutoMode()
        fileProgress = if (input == SdrInput.FILE) fileDecoder.progress else 0f
        if (input == SdrInput.FILE && fileDecoder.fileName.isNotEmpty()) {
            fileLabel = fileDecoder.fileName
        }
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
                // 音频文件是临时操作，不覆盖上次的流式输入源
                sdrInput = if (input == SdrInput.FILE) it.sdrInput else input,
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
            SdrInput.MIC ->
                micDecoder.connect(pitch.toDouble(), s.micSensitivity)
            SdrInput.FILE -> {
                val uri = fileUri
                if (uri == null) {
                    snap = CwSnapshot(status = "请先选择要解码的音频文件")
                    return
                }
                fileDecoder.decode(
                    context, uri, f, pitch.toDouble(), s.micSensitivity, invert,
                    maxCh, chanBw.toDouble(), stereoIq
                )
            }
        }
        // DeepCW 引擎接线：音频 tap → WebView Worker；传统模式下摘除 sink
        val cfgJson = "{\"fc\":$pitch,\"narrow\":false,\"beam\":true}"
        if (deepEngine) {
            active().setAudioSink { pcm, sr -> deepCw.feedFloats(pcm, sr) }
            deepCw.clearText()
            // 采样率由各源首包自适应：MIC=16k，SDR tap=8k，文件=原始率
            val startSr = when (input) {
                SdrInput.MIC -> 16000
                SdrInput.FILE -> 48000
                else -> 8000
            }
            deepCw.start(startSr, cfgJson)
        } else {
            active().setAudioSink(null)
        }
        running = true
        snap = snapshotNow()
        if (app.prefs.data.rigSync && !rigOn) connectRig()
    }

    // 选择本地音频文件（WAV / MP3 / M4A / OGG 等），选完立即离线解码
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            fileUri = uri
            fileLabel = uri.lastPathSegment?.substringAfterLast('/') ?: "音频文件"
            connectInternal()
        }
    }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && pendingAudio) {
            pendingAudio = false
            connectInternal()
        } else {
            pendingAudio = false
            snap = CwSnapshot(status = "需要录音权限才能采集麦克风音频")
        }
    }

    fun connect() {
        val needMic = (input == SdrInput.AUDIO || input == SdrInput.MIC) &&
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
        // WebView 不可用的机型直接默认传统引擎
        if (!deepCw.available) deepEngine = false
        // DeepCW 初始化/运行期错误：自动摘除音频桥并切回传统引擎（与网页端行为一致）
        deepCw.onEngineError = {
            deepEngine = false
            runCatching { active().setAudioSink(null) }
        }
        onDispose {
            deepCw.onEngineError = null
            usbDecoder.disconnect()
            tcpDecoder.disconnect()
            audioDecoder.disconnect()
            micDecoder.disconnect()
            fileDecoder.disconnect()
            rig.disconnect()
            deepCw.resetSession()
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
                if (!active().isRunning()) {
                    running = false
                    // 文件离线解码结束：冲刷 DeepCW 尾段
                    if (input == SdrInput.FILE && deepEngine) {
                        deepCw.flush { deepCw.resetSession() }
                    }
                }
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
        micDecoder.disconnect()
        fileDecoder.disconnect()
        stopRigClient()
        running = false
        spectrum = null
        channelList = emptyList()
        snap = CwSnapshot(status = "已断开")
        if (deepEngine) deepCw.flush { deepCw.resetSession() }
    }

    fun clearAll() {
        active().reset()
        deepCw.clearText()
        deepCw.resetSession()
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
                    SdrInput.MIC -> "手机麦克风 · DeepCW"
                    SdrInput.FILE -> "音频文件 · 离线解码"
                },
                color = Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(10.dp))

            Text("输入源", color = TextDim, fontSize = 10.sp)
            Spacer(Modifier.height(4.dp))
            if (audioTab) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ChoiceChip("麦克风", input == SdrInput.MIC) {
                        if (input != SdrInput.MIC) {
                            stop()
                            input = SdrInput.MIC
                        }
                    }
                    ChoiceChip("音频文件", input == SdrInput.FILE) {
                        if (input != SdrInput.FILE) {
                            stop()
                            input = SdrInput.FILE
                        }
                    }
                }
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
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
                SdrInput.MIC -> Text(
                    "使用手机麦克风或线路音频输入采集电报音（16 kHz 单声道），" +
                        "默认由 DeepCW 神经网络引擎解码，弱信号更准；需要录音权限。",
                    color = TextDim, fontSize = 10.sp, lineHeight = 14.sp
                )
                SdrInput.AUDIO -> Text(
                    "USB 声卡 / 线路输入的立体声 I/Q：左声道 I、右声道 Q（SoftRock 等 SDR）。" +
                        "固定 48 kHz，需要录音权限；单声道输入无法形成复数频谱。",
                    color = TextDim, fontSize = 10.sp, lineHeight = 14.sp
                )
                SdrInput.FILE -> Text(
                    "音频文件：选择手机里的 CW 录音（WAV / MP3 / M4A / OGG 等），按最快速度离线解码；" +
                        "默认 DeepCW 神经网络识别，本地处理不上传。",
                    color = TextDim, fontSize = 10.sp, lineHeight = 14.sp
                )
            }

            Spacer(Modifier.height(10.dp))
            Text("解码引擎", color = TextDim, fontSize = 10.sp)
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ChoiceChip("DeepCW 神经网络", deepEngine) {
                    if (!deepEngine) {
                        if (running) stop()
                        deepEngine = true
                    }
                }
                ChoiceChip("传统 DSP", !deepEngine) {
                    if (deepEngine) {
                        if (running) stop()
                        deepEngine = false
                    }
                }
            }
            if (deepEngine) {
                Spacer(Modifier.height(4.dp))
                Text(
                    when (dcwState) {
                        "loading" -> dcwStatus
                        "error" -> "DeepCW 不可用，将自动使用传统引擎"
                        else -> dcwStatus
                    },
                    color = if (dcwState == "error") Red else Green,
                    fontSize = 10.sp, lineHeight = 14.sp
                )
            }

            // 音频文件上传入口仅在「音频/麦克风」标签显示
            if (audioTab) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(8.dp))
                        .background(Surface2).border(1.dp, Line, RoundedCornerShape(8.dp))
                        .clickable {
                            if (input != SdrInput.FILE) {
                                stop()
                                input = SdrInput.FILE
                            }
                            filePicker.launch(arrayOf("audio/*"))
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (fileUri == null) "选择音频文件" else "更换文件",
                        color = Amber, fontSize = 12.sp
                    )
                }
            }
            if (fileUri != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    fileLabel,
                    color = TextDim, fontSize = 10.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (running && input == SdrInput.FILE && fileProgress > 0f && fileProgress < 1f) {
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().height(6.dp)
                        .clip(RoundedCornerShape(3.dp)).background(Surface2)
                ) {
                    Box(
                        Modifier.fillMaxWidth(fileProgress.coerceIn(0f, 1f))
                            .height(6.dp).clip(RoundedCornerShape(3.dp)).background(Amber)
                    )
                }
            }
            }
            Spacer(Modifier.height(8.dp))
            FieldBox("中心频率 (kHz)", freqKHz, Modifier.fillMaxWidth(), KeyboardType.Decimal) {
                freqKHz = it
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .background(Surface2).border(1.dp, Line, RoundedCornerShape(8.dp))
                    .clickable { showAdvanced = !showAdvanced }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("高级参数", color = TextDim, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                Text(if (showAdvanced) "收起" else "展开", color = Amber, fontSize = 11.sp)
            }

            if (showAdvanced) {
                Spacer(Modifier.height(10.dp))
                FieldBox("CW 偏移 (Hz)", pitchText, Modifier.fillMaxWidth(), KeyboardType.Number) {
                    if (it.length <= 4) pitchText = it
                }

                if (input == SdrInput.USB || input == SdrInput.TCP) {
                    Spacer(Modifier.height(10.dp))
                    Text("采样率", color = TextDim, fontSize = 10.sp)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ChoiceChip("1024 kSPS", rate == 1024000) { rate = 1024000 }
                        ChoiceChip("1200 kSPS", rate == 1200000) { rate = 1200000 }
                        ChoiceChip("2400 kSPS", rate == 2400000) { rate = 2400000 }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text("边带（中心频率与信号的关系）", color = TextDim, fontSize = 10.sp)
                Spacer(Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ChoiceChip("上边带", !invert) { invert = false }
                    ChoiceChip("下边带", invert) { invert = true }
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
                        text = if (running) {
                            if (input == SdrInput.FILE) "停止解码" else "断开 SDR"
                        } else when (input) {
                            SdrInput.USB -> "连接 USB SDR"
                            SdrInput.TCP -> "连接 rtl_tcp"
                            SdrInput.MIC -> "开始麦克风解码"
                            SdrInput.AUDIO -> "连接音频 I/Q"
                            SdrInput.FILE -> if (fileUri == null) "选择并解码" else "重新解码"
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

        Text("频谱 / 瀑布 · 点选信号", color = TextDim, fontSize = 11.sp, letterSpacing = 1.sp)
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
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(Surface1).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(14.dp)
        ) {
            Text("通道调节", color = Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ChoiceChip("自动多信号", autoMode) { active().setAutoMode() }
                ChoiceChip("手动单路", !autoMode) {
                    active().selectFrequency(if (snap.toneHz != 0.0) snap.toneHz else 700.0)
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("单通道音频带宽", color = TextDim, fontSize = 10.sp)
            Spacer(Modifier.height(4.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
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
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(4, 12, 24).forEach { n ->
                    ChoiceChip(if (n == 24) "24 路全带宽" else "$n 路", maxCh == n) {
                        maxCh = n
                        active().setMaxChannels(n)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(14.dp))
                .background(Surface2).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("解码结果", color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (deepEngine && dcwState == "running") "● DeepCW"
                    else if (snap.signal) "● 信号" else if (running) "○ 静默" else "○ 停止",
                    color = if ((deepEngine && dcwState == "running") || snap.signal) Green else TextDim,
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
                Column {
                    val showDcw = deepEngine && (dcwState == "running" || dcwText.isNotEmpty() || dcwState == "ready")
                    val resultText = when {
                        showDcw -> dcwText.ifEmpty { "等待 DeepCW 识别…" }
                        else -> snap.text.ifEmpty { "等待 SDR 电码…" }
                    }
                    Text(
                        text = resultText,
                        color = if (resultText.endsWith("…")) TextDim else Green,
                        fontSize = 24.sp, fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 2.sp,
                        lineHeight = 32.sp
                    )
                    if (showDcw && dcwTentative.isNotEmpty()) {
                        Text(
                            "~ $dcwTentative",
                            color = Green.copy(alpha = 0.55f),
                            fontSize = 16.sp, fontFamily = FontFamily.Monospace,
                            lineHeight = 24.sp
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (deepEngine && dcwStat.isNotEmpty()) {
            StatChip(dcwStat, Green)
        }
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
                SdrInput.MIC ->
                    "麦克风：手机麦克风或线路输入采集环境中的电报音（16 kHz 单声道）。" +
                        "默认 DeepCW 神经网络引擎识别，自动跟随音调；也可切换传统 DSP 引擎。" +
                        "请把电台侧音或扬声器音量调到适中，避免削波。"
                SdrInput.AUDIO ->
                    "音频 I/Q：把 SDR 的立体声 I/Q 输出（左 I / 右 Q）接到手机的 USB 声卡或线路输入，" +
                        "中心频率填电台频率（kHz）。固定 48 kHz 采样，频谱与解码窗口均为 ±24 kHz；" +
                        "CAT 同步开启后，频谱中心跟随电台 VFO，点频谱会把信号频率下发给电台（QSY）。"
                SdrInput.FILE ->
                    "音频文件：选择手机里的 CW 录音（WAV / MP3 / M4A / OGG 等），离线以最快速度解码，" +
                        "进度条显示解析进度。默认 DeepCW 神经网络识别，全程本地处理、不上传音频。"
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

@Composable
private fun StatChip(text: String, color: Color) {
    Text(
        text = text, color = color, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
        modifier = Modifier.clip(RoundedCornerShape(6.dp))
            .background(Surface2).border(1.dp, Line, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp)
    )
}
