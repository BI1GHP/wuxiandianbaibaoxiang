package com.wc.cwtrainer.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.wc.cwtrainer.core.AprsApi
import com.wc.cwtrainer.core.AprsAudioDecoder
import com.wc.cwtrainer.core.AprsAudioTx
import com.wc.cwtrainer.core.AprsPosition
import com.wc.cwtrainer.core.AprsSnapshot
import com.wc.cwtrainer.core.AprsStation
import com.wc.cwtrainer.core.AprsTrackPoint
import com.wc.cwtrainer.core.AprsUploader
import com.wc.cwtrainer.core.BtAprsPacket
import com.wc.cwtrainer.core.PhoneLocation
import com.wc.cwtrainer.core.RadioBridge
import com.wc.cwtrainer.core.RadioDevice
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Bg
import com.wc.cwtrainer.ui.Green
import com.wc.cwtrainer.ui.Line
import com.wc.cwtrainer.ui.SectionCard
import com.wc.cwtrainer.ui.SectionTitle
import com.wc.cwtrainer.ui.Surface1
import com.wc.cwtrainer.ui.Surface2
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private fun distKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
        sin(dLon / 2) * sin(dLon / 2)
    return r * 2 * atan2(sqrt(a), sqrt(1 - a))
}

private fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val rad = Math.PI / 180.0
    val y = sin((lon2 - lon1) * rad) * cos(lat2 * rad)
    val x = cos(lat1 * rad) * sin(lat2 * rad) -
        sin(lat1 * rad) * cos(lat2 * rad) * cos((lon2 - lon1) * rad)
    return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
}

private fun fmtAgo(ts: Long): String {
    if (ts <= 0L) return "--"
    val s = ((System.currentTimeMillis() - ts) / 1000).coerceAtLeast(0)
    return when {
        s < 5 -> "刚刚"
        s < 60 -> "${s}秒前"
        s < 3600 -> "${s / 60}分钟前"
        s < 86400 -> "${s / 3600}小时前"
        else -> "${s / 86400}天前"
    }
}

private fun fmtLatLon(lat: Double, lon: Double): String =
    "%.5f°%s  %.5f°%s".format(
        abs(lat), if (lat >= 0) "N" else "S",
        abs(lon), if (lon >= 0) "E" else "W"
    )

private fun pathText(st: AprsStation): String =
    if (st.path.isEmpty()) "直连" else st.path.joinToString(" → ")

private fun forwardText(st: AprsStation): String {
    val via = st.via.ifBlank { "APRS-IS" }
    return if (via == "APRS-IS") "APRS-IS → CW 地图" else "$via → 本服务 → CW 地图"
}

private fun matchesFleet(st: AprsStation, terms: List<String>): Boolean {
    if (terms.isEmpty()) return false
    val call = st.call.uppercase()
    val comment = st.comment.uppercase()
    for (t in terms) {
        if (call == t || call.startsWith("$t-")) return true
        if (comment.contains(t)) return true
    }
    return false
}

private fun windowLabel(key: String): String = when (key) {
    "10" -> "实时 10 分钟"
    "30" -> "近 30 分钟"
    "60" -> "近 1 小时"
    "today" -> "当日 24 小时"
    "4320" -> "近 72 小时"
    else -> "实时"
}

// 地图白玻璃浮层配色：浅色半透明底 + 深色文字，保证在标准地图上清晰可读
private val GlassBg = Color(0xF5FFFFFF)
private val GlassBgSoft = Color(0xEBFFFFFF)
private val GlassBorder = Color(0x2B0F172A)
private val GlassText = Color(0xFF0F172A)
private val GlassSub = Color(0xFF475569)
private val GlassAccent = Color(0xFF0369A1)
private val GlassGreen = Color(0xFF059669)
private val GlassRed = Color(0xFFDC2626)

private fun openAmapNavigation(ctx: Context, fromLat: Double?, fromLon: Double?, st: AprsStation) {
    val to = "${st.lon},${st.lat},${Uri.encode(st.call)}"
    val from = if (fromLat != null && fromLon != null) {
        "&from=$fromLon,$fromLat,${Uri.encode("我的位置")}"
    } else {
        ""
    }
    val url = "https://uri.amap.com/navigation?to=$to$from&mode=car&policy=1&src=cw-aprs&coordinate=wgs84&callnative=1"
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) { /* 无浏览器 / 高德时忽略 */ }
}

/**
 * 独立 APRS 模块（原生地图 + 白玻璃浮层）：
 * - 地图全屏铺底，左上状态/坐标卡、右侧竖向控制、底部可展开信标抽屉；
 * - 选中信标弹出白玻璃详情卡（信息双列网格 + 路径 + 操作按钮）；
 * - 车队 / 上报为独立面板，从抽屉入口进入。
 */
@Composable
fun AprsScreen(onBack: () -> Unit, onOpenRadio: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("wc_aprs", Context.MODE_PRIVATE) }

    var panel by remember { mutableIntStateOf(0) } // 0 地图 1 车队 2 上报
    var sheetExpanded by remember { mutableStateOf(false) }
    var detailExpanded by remember { mutableStateOf(false) }
    var windowKey by remember { mutableStateOf("10") }
    var mapCenterLat by remember { mutableStateOf(39.9042) }
    var mapCenterLon by remember { mutableStateOf(116.4074) }
    var snapshot by remember { mutableStateOf<AprsSnapshot?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }

    var fleetOn by remember { mutableStateOf(prefs.getBoolean("fleetOn", false)) }
    val fleetList = remember {
        mutableStateListOf<String>().apply {
            try {
                val arr = JSONArray(prefs.getString("fleetList", "[]") ?: "[]")
                for (i in 0 until arr.length()) {
                    val t = arr.optString(i, "").trim().uppercase()
                    if (t.isNotEmpty() && !contains(t)) add(t)
                }
            } catch (_: Exception) { /* ignore */ }
        }
    }
    var fleetInput by remember { mutableStateOf("") }

    var selectedCall by remember { mutableStateOf<String?>(null) }
    var selectedStation by remember { mutableStateOf<AprsStation?>(null) }
    var track by remember { mutableStateOf(listOf<AprsTrackPoint>()) }
    var trackLoading by remember { mutableStateOf(false) }
    var mapView by remember { mutableStateOf<AprsNativeMapView?>(null) }
    var newBeaconCall by remember { mutableStateOf<String?>(null) }
    var focusCall by remember { mutableStateOf<String?>(null) }
    var centeredOnMe by remember { mutableStateOf(false) }
    var nightMap by remember { mutableStateOf(prefs.getBoolean("nightMap", false)) }
    var gridOn by remember { mutableStateOf(prefs.getBoolean("mapGrid", false)) }
    var cqOn by remember { mutableStateOf(prefs.getBoolean("mapCq", false)) }
    var ituOn by remember { mutableStateOf(prefs.getBoolean("mapItu", false)) }
    val centerZones = remember(mapCenterLat, mapCenterLon) {
        runCatching { AprsZones.get(ctx).zonesAt(mapCenterLat, mapCenterLon) }
            .getOrDefault(Pair(null, null))
    }

    var myLat by remember { mutableStateOf<Double?>(null) }
    var myLon by remember { mutableStateOf<Double?>(null) }
    var mySource by remember { mutableStateOf("尚未定位") }
    val savedCallRaw = prefs.getString("myCall", "BI1GHP") ?: "BI1GHP"
    var myCall by remember { mutableStateOf(savedCallRaw.trim().uppercase().substringBefore('-')) }
    var mySsid by remember {
        mutableIntStateOf(
            (prefs.getInt("mySsid", -1).takeIf { it >= 0 }
                ?: savedCallRaw.substringAfter('-', "").toIntOrNull()
                ?: 9).coerceIn(0, 15)
        )
    }
    var mySymbol by remember { mutableStateOf(prefs.getString("mySymbol", ">") ?: ">") }
    var myTable by remember { mutableStateOf(prefs.getString("myTable", "/") ?: "/") }
    var myPasscode by remember { mutableStateOf(prefs.getString("myPasscode", "") ?: "") }
    var myIgate by remember { mutableStateOf(prefs.getBoolean("myIgate", false)) }
    var uploadMsg by remember { mutableStateOf("") }
    var locating by remember { mutableStateOf(false) }

    // 蓝牙手台 / 车台（威诺 VR-N76 / N7600 等 KISS TNC）状态
    val bridge = remember {
        RadioBridge(ctx.applicationContext).apply {
            autoUpload = false
            defaultCall = myCall
        }
    }
    var btStatus by remember { mutableStateOf("未连接 · 选择已配对设备或 BLE 扫描") }
    var btDevices by remember { mutableStateOf(listOf<RadioDevice>()) }
    val btBleDevices = remember { mutableStateListOf<RadioDevice>() }
    var btScanning by remember { mutableStateOf(false) }
    var btConnectedName by remember { mutableStateOf("") }
    var btTxMsg by remember { mutableStateOf("") }
    var btRxCount by remember { mutableIntStateOf(0) }
    val btStations = remember { mutableStateListOf<AprsStation>() }
    val btPackets = remember { mutableStateListOf<BtAprsPacket>() }
    // 单台锁定查看：只显示该信标并拉近地图
    var lockedCall by remember { mutableStateOf<String?>(null) }
    var lockedStation by remember { mutableStateOf<AprsStation?>(null) }

    // 音频 TNC（声卡收发 AFSK）：开关在地图页，开启后悬浮显示音量条 / 频谱
    var audioOn by remember { mutableStateOf(false) }
    var audioDecoder by remember { mutableStateOf<AprsAudioDecoder?>(null) }
    var audioSpectrum by remember { mutableStateOf(FloatArray(0)) }
    var audioLevel by remember { mutableStateOf(0f) }
    var audioMsg by remember { mutableStateOf("") }
    var audioRxCount by remember { mutableIntStateOf(0) }
    var audioBusy by remember { mutableStateOf(false) }

    fun isGprsDest(dest: String): Boolean = dest == "NMEA"

    fun handleBtPacket(pkt: BtAprsPacket) {
        btRxCount += 1
        btPackets.add(0, pkt)
        while (btPackets.size > 60) btPackets.removeAt(btPackets.size - 1)
        val pos = pkt.position ?: return
        val st = AprsStation(
            call = pos.call.uppercase(),
            lat = pos.lat,
            lon = pos.lon,
            time = pkt.time,
            speed = pos.speedKmh,
            course = pos.course,
            alt = pos.altM,
            comment = pos.comment,
            table = pos.table,
            symbol = pos.symbol,
            path = pkt.path,
            dest = pkt.dest,
            via = if (isGprsDest(pkt.dest)) "手台 GPS" else "蓝牙 TNC"
        )
        val idx = btStations.indexOfFirst { it.call.equals(st.call, true) }
        if (idx >= 0) btStations[idx] = st else btStations.add(0, st)
        while (btStations.size > 100) btStations.removeAt(btStations.size - 1)
        // 上传服务端，网页与其他 APP 地图同步展示
        scope.launch {
            val raw = pkt.rawLine
            AprsUploader.upload(
                ctx, pos.copy(raw = raw),
                rawPacket = raw.takeIf { it.isNotBlank() },
                source = "app-bt-tnc",
                igate = false
            )
        }
    }

    fun refreshBtDevices() {
        btDevices = bridge.pairedDevices()
        if (btDevices.isEmpty()) btStatus = "没有已配对设备，可点击 BLE 扫描"
    }

    // ---------- 音频 TNC：声卡解调 AFSK 报文并上传 ----------
    fun handleAudioPacket(pos: AprsPosition) {
        audioRxCount += 1
        val call = pos.call.uppercase()
        val st = AprsStation(
            call = call,
            lat = pos.lat,
            lon = pos.lon,
            time = System.currentTimeMillis(),
            speed = pos.speedKmh,
            course = pos.course,
            alt = pos.altM,
            comment = pos.comment,
            table = pos.table,
            symbol = pos.symbol,
            path = emptyList(),
            dest = "APRS",
            via = "音频 TNC"
        )
        val idx = btStations.indexOfFirst { it.call.equals(call, true) }
        if (idx >= 0) btStations[idx] = st else btStations.add(0, st)
        while (btStations.size > 100) btStations.removeAt(btStations.size - 1)
        btPackets.add(
            0,
            BtAprsPacket(
                call = call, info = pos.raw, rawLine = pos.raw,
                position = pos, fromKiss = false
            )
        )
        while (btPackets.size > 60) btPackets.removeAt(btPackets.size - 1)
        audioMsg = "解调 $call · ${fmtLatLon(pos.lat, pos.lon)}"
        scope.launch {
            AprsUploader.upload(
                ctx, pos,
                rawPacket = pos.raw.takeIf { it.isNotBlank() },
                source = "app-audio-tnc",
                igate = false
            )
        }
    }

    fun startAudioTnc() {
        if (audioDecoder?.isRunning == true) return
        val dec = AprsAudioDecoder(
            onPosition = { pos -> scope.launch { handleAudioPacket(pos) } },
            onStatus = { t -> scope.launch { audioMsg = t } },
            onSpectrum = { bands, level ->
                scope.launch {
                    audioSpectrum = bands
                    audioLevel = level
                }
            }
        )
        audioDecoder = dec
        dec.start()
        audioOn = dec.isRunning
        if (!audioOn) audioDecoder = null
    }

    fun stopAudioTnc() {
        audioDecoder?.stop()
        audioDecoder = null
        audioOn = false
        audioSpectrum = FloatArray(0)
        audioLevel = 0f
        audioMsg = "已停止音频 TNC"
    }

    /** 声卡发射 AFSK：把本机位置经 1200bps Bell 202 音频送给手台（手台需开 VOX） */
    fun transmitAudio() {
        val la = myLat
        val lo = myLon
        if (la == null || lo == null) {
            audioMsg = "请先获取本机位置"
            return
        }
        if (audioBusy) return
        audioBusy = true
        val call = if (mySsid > 0) "$myCall-$mySsid" else myCall
        val pos = AprsPosition(
            call = call, lat = la, lon = lo,
            comment = "APRS AFSK", table = myTable, symbol = mySymbol
        )
        scope.launch {
            withContext(Dispatchers.IO) {
                AprsAudioTx.transmit(pos, onStatus = { t -> audioMsg = t })
            }
            audioBusy = false
        }
    }

    val recordPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startAudioTnc() else audioMsg = "未授予麦克风权限，无法启用音频 TNC"
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) refreshBtDevices() else btStatus = "蓝牙权限未授予，无法读取设备"
    }

    fun ensureBtPermission(onReady: () -> Unit) {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) onReady() else btPermLauncher.launch(missing.toTypedArray())
    }

    DisposableEffect(Unit) {
        bridge.listener = object : RadioBridge.Listener {
            override fun onStatus(text: String) {
                scope.launch {
                    btStatus = text
                    btConnectedName = bridge.connectedDeviceName()
                }
            }

            override fun onPacket(pos: AprsPosition) {
                scope.launch {
                    handleBtPacket(
                        BtAprsPacket(
                            call = pos.call,
                            info = pos.raw,
                            rawLine = pos.raw,
                            position = pos
                        )
                    )
                }
            }

            override fun onPacketInfo(pkt: BtAprsPacket) {
                scope.launch { handleBtPacket(pkt) }
            }
        }
        onDispose {
            bridge.release()
            audioDecoder?.stop()
            audioDecoder = null
        }
    }

    fun saveFleet() {
        prefs.edit()
            .putBoolean("fleetOn", fleetOn)
            .putString("fleetList", JSONArray(fleetList).toString())
            .apply()
    }

    fun loadStations() {
        scope.launch {
            loading = true
            AprsApi.fetchStations(ctx, windowKey)
                .onSuccess { snapshot = it; error = "" }
                .onFailure { error = "加载失败：${it.message}" }
            loading = false
        }
    }

    fun loadTrackFor(call: String) {
        track = emptyList()
        trackLoading = true
        mapView?.setTrack(emptyList())
        scope.launch {
            AprsApi.fetchTrack(ctx, call).onSuccess { r ->
                if (selectedCall.equals(call, true)) {
                    if (r.station != null && lockedCall == null) selectedStation = r.station
                    track = r.track
                    mapView?.setTrack(r.track)
                }
            }
            trackLoading = false
        }
    }

    fun clearSelection() {
        selectedCall = null
        selectedStation = null
        detailExpanded = false
        track = emptyList()
        mapView?.selectStation(null, false)
        mapView?.setTrack(emptyList())
    }

    fun clearLock() {
        lockedCall = null
        lockedStation = null
        selectedCall = null
        selectedStation = null
        detailExpanded = false
        track = emptyList()
        trackLoading = false
        mapView?.clearLockView()
    }

    fun focusBtPacket(p: BtAprsPacket) {
        val pos = p.position ?: return
        val call = pos.call.uppercase()
        val gprs = isGprsDest(p.dest)
        val st = btStations.firstOrNull { it.call.equals(call, true) }
            ?: AprsStation(
                call = call,
                lat = pos.lat,
                lon = pos.lon,
                time = p.time,
                speed = pos.speedKmh,
                course = pos.course,
                alt = pos.altM,
                comment = pos.comment,
                table = pos.table,
                symbol = pos.symbol,
                path = p.path,
                dest = p.dest,
                via = if (gprs) "手台 GPS" else "蓝牙 TNC"
            )
        lockedCall = call
        lockedStation = st
        selectedCall = call
        selectedStation = null
        detailExpanded = false
        sheetExpanded = false
        panel = 0
        track = emptyList()
        mapView?.focusStation(st)
        loadTrackFor(call)
    }

    fun selectFromList(st: AprsStation) {
        if (lockedCall != null) {
            lockedCall = null
            lockedStation = null
            mapView?.clearLockView()
        }
        selectedCall = st.call
        selectedStation = st
        focusCall = st.call
        panel = 0
        sheetExpanded = false
        detailExpanded = false
        loadTrackFor(st.call)
    }

    fun locatePhone(zoomToMe: Boolean = false) {
        if (!PhoneLocation.hasPermission(ctx)) {
            mySource = "未授予定位权限"
            return
        }
        locating = true
        scope.launch {
            val loc = PhoneLocation.current(ctx)
            if (loc != null) {
                myLat = loc.first
                myLon = loc.second
                mySource = "手机定位"
                if (zoomToMe) {
                    mapView?.centerOn(loc.first, loc.second, 14.0)
                    centeredOnMe = true
                }
            } else {
                val geo = AprsApi.fetchGeo(ctx)
                if (geo != null) {
                    myLat = geo.first
                    myLon = geo.second
                    mySource = "IP 定位（GPS 不可用）"
                    if (zoomToMe) {
                        mapView?.centerOn(geo.first, geo.second, 14.0)
                        centeredOnMe = true
                    }
                } else {
                    mySource = "定位失败，请开启手机定位"
                }
            }
            locating = false
        }
    }

    fun uploadMyPosition() {
        val la = myLat
        val lo = myLon
        if (la == null || lo == null) {
            uploadMsg = "请先完成定位"
            return
        }
        val baseCall = myCall.trim().uppercase().replace(Regex("-[0-9]{1,2}$"), "")
        if (baseCall.isEmpty()) {
            uploadMsg = "请填写呼号"
            return
        }
        val call = if (mySsid > 0) "$baseCall-$mySsid" else baseCall
        val pass = myPasscode.trim()
        if (myIgate && pass.isEmpty()) {
            uploadMsg = "请填写 APRS-IS 验证码，或取消勾选 IGATE"
            return
        }
        uploadMsg = "上传中…"
        scope.launch {
            val pos = AprsPosition(
                call = call, lat = la, lon = lo,
                comment = "手机 APRS 定位", table = myTable, symbol = mySymbol, raw = ""
            )
            val res = AprsUploader.upload(
                ctx, pos, rawPacket = null, source = "app-mobile",
                igate = myIgate, passcode = pass.ifBlank { null }
            )
            uploadMsg = res.getOrElse { "上传失败：${it.message}" }
            if (res.isSuccess) {
                loadStations()
            }
        }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.any { it }) locatePhone() else mySource = "未授予定位权限"
    }

    LaunchedEffect(Unit) {
        if (PhoneLocation.hasPermission(ctx)) locatePhone()
        else locationLauncher.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        )
    }

    LaunchedEffect(myCall) {
        bridge.defaultCall = myCall
    }

    LaunchedEffect(windowKey) {
        loadStations()
        while (true) {
            delay(10000)
            loadStations()
        }
    }

    val serverStations = snapshot?.stations ?: emptyList()
    val stations = (serverStations + btStations.filter { b ->
        serverStations.none { it.call.equals(b.call, true) }
    }).sortedByDescending { it.time }
    val fleetTerms = fleetList.toList()
    val afterFleet = if (fleetOn) {
        if (fleetTerms.isEmpty()) emptyList() else stations.filter { matchesFleet(it, fleetTerms) }
    } else stations
    val visibleStations = if (search.isBlank()) afterFleet else afterFleet.filter {
        it.call.contains(search.trim(), true) || it.comment.contains(search.trim(), true)
    }

    // 从列表点击信标后，地图居中并播放动画
    LaunchedEffect(focusCall, panel, mapView) {
        val fc = focusCall ?: return@LaunchedEffect
        if (panel != 0) return@LaunchedEffect
        val view = mapView ?: return@LaunchedEffect
        val st = visibleStations.firstOrNull { it.call.equals(fc, true) }
            ?: stations.firstOrNull { it.call.equals(fc, true) }
            ?: return@LaunchedEffect
        view.centerOn(st.lat, st.lon, max(view.currentZoom(), 10.0))
        view.selectStation(st.call, true)
        focusCall = null
    }

    LaunchedEffect(mapView, myLat, myLon, panel) {
        val view = mapView ?: return@LaunchedEffect
        if (panel != 0) return@LaunchedEffect
        if (myLat != null && myLon != null && !centeredOnMe && selectedCall == null) {
            // 进入 APRS 页即自动锁定当前位置并拉近
            view.centerOn(myLat!!, myLon!!, 12.0)
            centeredOnMe = true
        }
    }

    // 搜索呼号：命中即自动锁定该呼号位置并拉近
    var searchLockKey by remember { mutableStateOf("") }
    LaunchedEffect(search, visibleStations.size, panel) {
        if (panel != 0) return@LaunchedEffect
        val q = search.trim().uppercase()
        if (q.length < 3 || q == searchLockKey) return@LaunchedEffect
        val hit = visibleStations.firstOrNull { it.call.equals(q, true) }
            ?: visibleStations.firstOrNull { it.call.uppercase().startsWith("$q-") }
            ?: visibleStations.firstOrNull { it.call.uppercase().startsWith(q) }
            ?: return@LaunchedEffect
        searchLockKey = q
        selectFromList(hit)
    }

    LaunchedEffect(newBeaconCall) {
        val call = newBeaconCall ?: return@LaunchedEffect
        delay(3500)
        if (newBeaconCall == call) newBeaconCall = null
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Bg)) {
        val sheetMaxHeight = maxHeight * 0.5f

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                AprsNativeMapView(c).apply {
                    setNightMode(nightMap)
                    setGridVisible(gridOn)
                    setCqZonesVisible(cqOn)
                    setItuZonesVisible(ituOn)
                    onSelect = { st ->
                        if (lockedCall != null) {
                            // 锁定查看中：点空白取消锁定，点目标保持锁定
                            if (st == null) clearLock()
                        } else if (st != null) {
                            selectedCall = st.call
                            selectedStation = st
                            sheetExpanded = false
                            detailExpanded = false
                            loadTrackFor(st.call)
                        } else {
                            selectedCall = null
                            selectedStation = null
                            detailExpanded = false
                            track = emptyList()
                            trackLoading = false
                        }
                    }
                    onNewBeacon = { st -> post { newBeaconCall = st.call } }
                    onCenterChanged = { la, lo ->
                        mapCenterLat = la
                        mapCenterLon = lo
                    }
                    post {
                        mapView = this
                        val c0 = currentCenterWgs()
                        mapCenterLat = c0.first
                        mapCenterLon = c0.second
                        setMyLocation(myLat, myLon)
                        setStations(visibleStations)
                    }
                }
            },
            update = { view ->
                view.setNightMode(nightMap)
                view.setGridVisible(gridOn)
                view.setCqZonesVisible(cqOn)
                view.setItuZonesVisible(ituOn)
                view.setStations(visibleStations)
                view.setMyLocation(myLat, myLon)
                if (selectedCall != null) {
                    view.selectStation(selectedCall, false)
                    view.setTrack(track)
                } else {
                    view.selectStation(null, false)
                    view.setTrack(emptyList())
                }
            }
        )

        if (panel == 0) {
            // ---------- 顶部：返回 + 状态 / 坐标玻璃卡 ----------
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GlassCircleButton("‹", 42.dp, 24.sp) { onBack() }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(GlassBg)
                        .border(1.dp, GlassBorder, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val ok = snapshot?.connected != false
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (ok) GlassGreen else GlassRed)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = buildString {
                                if (snapshot == null) append("正在同步信标")
                                else if (snapshot?.connected == false) append("APRS-IS 未连接")
                                else append("实时接收")
                                if (fleetOn) append(" · 车队")
                            },
                            color = GlassText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "${visibleStations.size} 台",
                            color = GlassAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "WGS84 ${fmtLatLon(mapCenterLat, mapCenterLon)}",
                        color = GlassText,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1
                    )
                    Text(
                        text = "梅登海德 ${AprsNativeMapView.latLonToGrid(mapCenterLat, mapCenterLon)} · ${if (nightMap) "高德夜间底图" else "高德标准底图"}",
                        color = GlassSub,
                        fontSize = 9.5.sp,
                        maxLines = 1
                    )
                    Text(
                        text = "CQ ${centerZones.first ?: "--"} 分区 · ITU ${centerZones.second ?: "--"} 分区",
                        color = GlassAccent,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1
                    )
                    if (error.isNotBlank()) {
                        Text(error, color = GlassRed, fontSize = 9.5.sp, maxLines = 1)
                    }
                }
            }

            // ---------- 右侧竖向地图控制 ----------
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 104.dp, end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GlassSquareButton("+") { mapView?.zoomBy(1.0) }
                GlassSquareButton("−") { mapView?.zoomBy(-1.0) }
                GlassSquareButton(if (nightMap) "☀" else "☾", active = nightMap) {
                    nightMap = !nightMap
                    prefs.edit().putBoolean("nightMap", nightMap).apply()
                }
                GlassSquareButton("▦", active = gridOn) {
                    gridOn = !gridOn
                    prefs.edit().putBoolean("mapGrid", gridOn).apply()
                }
                GlassSquareButton("CQ", fontSize = 11.sp, active = cqOn) {
                    cqOn = !cqOn
                    prefs.edit().putBoolean("mapCq", cqOn).apply()
                }
                GlassSquareButton("ITU", fontSize = 11.sp, active = ituOn) {
                    ituOn = !ituOn
                    prefs.edit().putBoolean("mapItu", ituOn).apply()
                }
                GlassSquareButton("◎") {
                    val la = myLat
                    val lo = myLon
                    if (la != null && lo != null) {
                        mapView?.centerOn(la, lo, 14.0)
                        centeredOnMe = true
                    } else {
                        locatePhone(true)
                    }
                }
                GlassSquareButton("⌖") {
                    val lockSt = lockedStation
                    val st = selectedStation
                    if (lockedCall != null && lockSt != null) {
                        mapView?.focusStation(lockSt)
                    } else if (st != null) {
                        mapView?.centerOn(st.lat, st.lon, max(mapView?.currentZoom() ?: 10.0, 10.0))
                    }
                }
                // 音频 TNC 开关（声卡收发 AFSK）：开启后下方悬浮显示音量条 / 频谱
                GlassSquareButton("音", fontSize = 12.sp, active = audioOn) {
                    if (audioOn) {
                        stopAudioTnc()
                    } else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED
                    ) {
                        startAudioTnc()
                    } else {
                        recordPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            }

            // ---------- 音频 TNC 悬浮监视：音量条 + 频谱 ----------
            if (audioOn) {
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 12.dp)
                        .width(168.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(GlassBgSoft)
                        .border(1.dp, GlassBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(GlassGreen))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "音频 TNC · 上传中",
                            color = GlassText, fontSize = 10.sp, fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.weight(1f))
                        Text("$audioRxCount", color = GlassAccent, fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace)
                    }
                    Spacer(Modifier.height(4.dp))
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(30.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF0B1220))
                    ) {
                        val bands = audioSpectrum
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
                                val bh = (h - 4f) * v
                                val x = gap + i * (bw + gap)
                                val color = when {
                                    v > 0.75f -> Color(0xFFF87171)
                                    v > 0.45f -> Color(0xFFFBBF24)
                                    else -> Color(0xFF38BDF8)
                                }
                                drawRoundRect(
                                    color = color,
                                    topLeft = Offset(x, h - bh - 2f),
                                    size = Size(bw, bh.coerceAtLeast(2f)),
                                    cornerRadius = CornerRadius(1.5f, 1.5f)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .weight(1f)
                                .height(5.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0x220F172A))
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(audioLevel.coerceIn(0f, 1f))
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (audioLevel > 0.6f) Color(0xFFF59E0B) else Color(0xFF0EA5E9))
                            )
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "${(audioLevel * 100).roundToInt()}%",
                            color = GlassSub, fontSize = 9.sp, fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (audioBusy) Color(0x2238BDF8) else Color(0x1A0F172A))
                            .clickable(enabled = !audioBusy) { transmitAudio() }
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (audioBusy) "发射中…" else "发射本机位置",
                            color = GlassText, fontSize = 9.5.sp, fontWeight = FontWeight.Bold
                        )
                    }
                    if (audioMsg.isNotBlank()) {
                        Text(
                            audioMsg,
                            color = GlassSub, fontSize = 8.5.sp,
                            maxLines = 2,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                }
            }

            // ---------- 新信标提示 ----------
            val nc = newBeaconCall
            if (nc != null && lockedCall == null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 108.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(GlassBg)
                        .border(1.dp, Color(0x5538BDF8), RoundedCornerShape(999.dp))
                        .clickable {
                            val st = stations.firstOrNull { it.call.equals(nc, true) }
                            if (st != null) selectFromList(st)
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF0EA5E9)))
                    Spacer(Modifier.width(6.dp))
                    Text("新信标 $nc", color = GlassText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            // ---------- 底部：锁定胶囊 / 选中详情卡 / 可展开信标抽屉 ----------
            val lock = lockedCall
            val st = selectedStation
            if (lock != null) {
                val lockSt = lockedStation?.let { s ->
                    btStations.firstOrNull { it.call.equals(s.call, true) } ?: s
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(GlassBg)
                            .border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(20.dp))
                            .clickable { clearLock() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF22D3EE))
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "已锁定 $lock",
                                color = GlassText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            Text(
                                text = lockSt?.let {
                                    "${fmtLatLon(it.lat, it.lon)} · ${AprsNativeMapView.latLonToGrid(it.lat, it.lon)}"
                                } ?: "地图已拉近锁定 · 单独显示该位置",
                                color = GlassSub,
                                fontSize = 9.5.sp,
                                maxLines = 1
                            )
                        }
                        GlassMiniButton("取消锁定") { clearLock() }
                    }
                }
            } else if (st != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(10.dp)
                ) {
                    SelectedBeaconCard(
                        st = st,
                        myLat = myLat,
                        myLon = myLon,
                        trackCount = track.size,
                        trackLoading = trackLoading,
                        expanded = detailExpanded,
                        onToggleExpand = { detailExpanded = !detailExpanded },
                        onReplay = { mapView?.selectStation(st.call, true) },
                        onRefreshTrack = { loadTrackFor(st.call) },
                        onNavigate = { openAmapNavigation(ctx, myLat, myLon, st) },
                        onClose = { clearSelection() }
                    )
                }
            } else {
                val upd = snapshot?.updatedAt?.takeIf { it > 0 }?.let { " · ${fmtAgo(it)}更新" } ?: ""
                if (!sheetExpanded) {
                    // 收起态：仅一条悬浮胶囊，尽量把地图留给用户
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(GlassBg)
                            .border(1.dp, GlassBorder, RoundedCornerShape(20.dp))
                            .clickable { sheetExpanded = true }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF0EA5E9))
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "${if (fleetOn) "车队" else "信标"} ${visibleStations.size} 台",
                                color = GlassText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            Text(
                                text = "${windowLabel(windowKey)}$upd",
                                color = GlassSub,
                                fontSize = 9.5.sp,
                                maxLines = 1
                            )
                        }
                        GlassMiniButton("列表") { sheetExpanded = true }
                        Spacer(Modifier.width(5.dp))
                        GlassMiniButton("车队") { panel = 1; sheetExpanded = false }
                        Spacer(Modifier.width(5.dp))
                        GlassMiniButton("上报") { panel = 2; sheetExpanded = false }
                        Spacer(Modifier.width(5.dp))
                        GlassMiniButton("蓝牙") { panel = 3; sheetExpanded = false }
                    }
                } else {
                    val sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(sheetMaxHeight)
                            .clip(sheetShape)
                            .background(GlassBg)
                            .border(1.dp, GlassBorder, sheetShape)
                            .padding(horizontal = 14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { sheetExpanded = false }
                                .padding(top = 9.dp, bottom = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                Modifier
                                    .width(38.dp)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0x330F172A))
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = if (fleetOn) "车队信标" else "信标列表",
                                    color = GlassText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${windowLabel(windowKey)} · ${visibleStations.size} 台$upd",
                                    color = GlassSub,
                                    fontSize = 10.sp,
                                    maxLines = 1
                                )
                            }
                            GlassMiniButton("车队") { panel = 1; sheetExpanded = false }
                            Spacer(Modifier.width(6.dp))
                            GlassMiniButton("上报") { panel = 2; sheetExpanded = false }
                            Spacer(Modifier.width(5.dp))
                            GlassMiniButton("蓝牙") { panel = 3; sheetExpanded = false }
                            Spacer(Modifier.width(6.dp))
                            GlassCircleButton("⌄", 34.dp, 16.sp) { sheetExpanded = false }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "10" to "实时",
                                "30" to "30分",
                                "60" to "1时",
                                "today" to "当日",
                                "4320" to "72时"
                            ).forEach { (w, label) ->
                                GlassChip(label, windowKey == w) { windowKey = w }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        GlassSearchField(
                            value = search,
                            placeholder = "搜索呼号 / 报文内容",
                            modifier = Modifier.fillMaxWidth()
                        ) { search = it }
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(GlassBorder))
                        if (visibleStations.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    if (loading) "正在加载信标…"
                                    else if (fleetOn) "车队模式已开启，请到「车队」添加呼号或名称"
                                    else "当前时间窗内无信标",
                                    color = GlassSub, fontSize = 11.sp
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState())
                                    .padding(top = 6.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                visibleStations.take(150).forEach { item ->
                                    StationRow(
                                        st = item, myLat = myLat, myLon = myLon,
                                        selected = selectedCall == item.call, light = true
                                    ) { selectFromList(item) }
                                }
                                if (visibleStations.size > 150) {
                                    Text(
                                        "仅显示前 150 台，共 ${visibleStations.size} 台",
                                        color = GlassSub, fontSize = 10.sp,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // ---------- 车队 / 上报 独立面板 ----------
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Bg)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Surface1)
                            .border(1.dp, Line, CircleShape)
                            .clickable { panel = 0 },
                        contentAlignment = Alignment.Center
                    ) { Text("‹", color = TextMain, fontSize = 22.sp) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = when (panel) {
                                1 -> "车队"
                                2 -> "上报位置"
                                else -> "蓝牙手台 / 车台"
                            },
                            color = TextMain,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when (panel) {
                                1 -> "FLEET · LOCK MODE"
                                2 -> "UPLOAD · POSITION"
                                else -> "BLUETOOTH KISS TNC"
                            },
                            color = TextDim,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.6.sp
                        )
                    }
                }

                if (panel == 1) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                    ) {
                        SectionCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = fleetOn, onCheckedChange = {
                                    fleetOn = it
                                    saveFleet()
                                })
                                Text("车队模式", color = if (fleetOn) Amber else TextDim, fontSize = 12.sp)
                                Spacer(Modifier.weight(1f))
                                if (fleetOn) Text("已锁定 · 取消勾选退出", color = Amber, fontSize = 10.sp)
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CompactInput(
                                    value = fleetInput,
                                    placeholder = "输入呼号或名称后点添加",
                                    modifier = Modifier.weight(1f),
                                    imeAction = ImeAction.Done,
                                    onDone = {
                                        addFleet(fleetInput, fleetList) { fleetInput = ""; saveFleet() }
                                    }
                                ) { fleetInput = it }
                                SmallButton("添加") {
                                    addFleet(fleetInput, fleetList) { fleetInput = ""; saveFleet() }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            if (fleetList.isEmpty()) {
                                Text("尚未添加车队成员", color = TextDim, fontSize = 10.sp)
                            } else {
                                fleetList.forEach { term ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 3.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Surface2)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(term, color = Amber, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                        SmallButton("删除") {
                                            fleetList.remove(term)
                                            saveFleet()
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (fleetOn) "仅显示列表内呼号/名称对应的信标，其余屏蔽；取消勾选“车队模式”退出锁定。"
                                else "勾选“车队模式”后进入锁定状态，只显示列表内呼号或名称的信标。",
                                color = TextDim, fontSize = 10.sp, lineHeight = 15.sp
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        if (fleetOn) {
                            SectionCard {
                                SectionTitle("车队信标", trailing = "${visibleStations.size} 台")
                                Spacer(Modifier.height(4.dp))
                                if (visibleStations.isEmpty()) {
                                    EmptyHint(if (fleetList.isEmpty()) "请先在上方列表添加呼号或名称" else "车队台站当前无数据，稍候自动刷新")
                                } else {
                                    visibleStations.forEach { item ->
                                        StationRow(item, myLat, myLon, selectedCall == item.call, light = false) {
                                            selectFromList(item)
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                } else if (panel == 2) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                    ) {
                        SectionCard {
                            SectionTitle("我的位置", trailing = mySource)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = if (myLat != null && myLon != null) fmtLatLon(myLat!!, myLon!!)
                                else "使用手机 GPS 定位后可直接上报 APRS 位置",
                                color = if (myLat != null) TextMain else TextDim,
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SmallButton(if (locating) "定位中" else "定位") { locatePhone() }
                                SmallButton("上报位置") { uploadMyPosition() }
                            }
                            if (uploadMsg.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    uploadMsg,
                                    color = if (uploadMsg.startsWith("上传失败")) Color(0xFFF87171) else Green,
                                    fontSize = 10.sp
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        SectionCard {
                            AprsUploadSettings(
                                call = myCall,
                                onCall = {
                                    myCall = it.uppercase().replace(Regex("-[0-9]{1,2}$"), "")
                                    prefs.edit().putString("myCall", myCall).apply()
                                },
                                ssid = mySsid,
                                onSsid = {
                                    mySsid = it.coerceIn(0, 15)
                                    prefs.edit().putInt("mySsid", mySsid).apply()
                                },
                                table = myTable,
                                symbol = mySymbol,
                                onSymbol = { t, s ->
                                    myTable = t
                                    mySymbol = s
                                    prefs.edit().putString("myTable", t).putString("mySymbol", s).apply()
                                },
                                passcode = myPasscode,
                                onPasscode = {
                                    myPasscode = it.filter { ch -> ch.isDigit() }.take(6)
                                    prefs.edit().putString("myPasscode", myPasscode).apply()
                                },
                                igate = myIgate,
                                onIgate = {
                                    myIgate = it
                                    prefs.edit().putBoolean("myIgate", it).apply()
                                }
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        SectionCard {
                            Column(Modifier.fillMaxWidth()) {
                                Text("蓝牙手台 / 车台 · 音频 TNC", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text("蓝牙 KISS 读取手台/车台接收的 APRS 与 GPS 定位；声卡解调手台音频 AFSK 信标", color = TextDim, fontSize = 10.sp)
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmallButton("蓝牙 TNC") { panel = 3 }
                                    SmallButton("音频 TNC") { onOpenRadio() }
                                }
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp)
                    ) {
                        SectionCard {
                            SectionTitle(
                                "蓝牙手台 / 车台",
                                trailing = if (bridge.isConnected()) "已连接" else "未连接"
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (bridge.isConnected()) Green else TextDim)
                                )
                                Spacer(Modifier.width(7.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = if (btConnectedName.isNotBlank()) "当前设备：$btConnectedName" else "当前设备：未连接",
                                        color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = btStatus,
                                        color = TextDim, fontSize = 10.5.sp, lineHeight = 15.sp
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SmallButton("刷新已配对") { ensureBtPermission { refreshBtDevices() } }
                                SmallButton(if (btScanning) "扫描中…" else "BLE 扫描") {
                                    ensureBtPermission {
                                        btBleDevices.clear()
                                        btScanning = true
                                        bridge.startBleScan { d ->
                                            scope.launch {
                                                if (btBleDevices.none { it.address == d.address }) btBleDevices.add(d)
                                            }
                                        }
                                        scope.launch {
                                            delay(8500)
                                            btScanning = false
                                        }
                                    }
                                }
                                if (bridge.isConnected()) {
                                    SmallButton("断开") {
                                        bridge.disconnect()
                                        btConnectedName = ""
                                        btStatus = "已断开"
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "连接威诺 VR-N76 / N7600 等支持蓝牙 KISS TNC 的手台/车台：经典蓝牙 SPP 或 BLE 透传均可，连接后自动发送 KISS 初始化参数，电台接收到的 APRS 位置、消息与 GPS 定位会叠加到地图并上传同步。首次使用请先在系统蓝牙配对，并在手台上开启 APRS/KISS 输出。",
                                color = TextDim, fontSize = 10.sp, lineHeight = 15.sp
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        SectionCard {
                            SectionTitle("设备列表", trailing = "经典蓝牙 + BLE")
                            Spacer(Modifier.height(6.dp))
                            if (btDevices.isEmpty()) {
                                Text("暂无已配对设备，请点击「刷新已配对」或「BLE 扫描」", color = TextDim, fontSize = 10.sp)
                            } else {
                                btDevices.forEach { d ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 3.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Surface2)
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(d.name, color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                            Text(
                                                "经典蓝牙 · ${d.address}",
                                                color = TextDim, fontSize = 9.5.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                        SmallButton("连接") {
                                            ensureBtPermission {
                                                btStatus = "正在连接 ${d.name}…"
                                                bridge.connectSpp(d.address)
                                            }
                                        }
                                    }
                                }
                            }
                            if (btBleDevices.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Text("BLE 扫描结果", color = TextDim, fontSize = 10.sp)
                                Spacer(Modifier.height(3.dp))
                                btBleDevices.take(12).forEach { d ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 3.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Surface2)
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(d.name, color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                            Text(
                                                "BLE · ${d.address}",
                                                color = TextDim, fontSize = 9.5.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                        SmallButton("连接") {
                                            ensureBtPermission {
                                                btStatus = "正在连接 ${d.name}…"
                                                bridge.connectBle(d.address)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        SectionCard {
                            SectionTitle(
                                "通过蓝牙发射本机位置",
                                trailing = if (mySsid > 0) "$myCall-$mySsid" else myCall
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                if (myLat != null && myLon != null) "当前位置：${fmtLatLon(myLat!!, myLon!!)}"
                                else "尚未定位，请先点击「获取定位」",
                                color = if (myLat != null) TextMain else TextDim,
                                fontSize = 10.5.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SmallButton(if (locating) "定位中" else "获取定位") { locatePhone() }
                                SmallButton("KISS 发射") {
                                    val la = myLat
                                    val lo = myLon
                                    if (la == null || lo == null) {
                                        btTxMsg = "请先获取本机位置"
                                    } else if (!bridge.isConnected()) {
                                        btTxMsg = "请先连接蓝牙 TNC"
                                    } else {
                                        val call = if (mySsid > 0) "$myCall-$mySsid" else myCall
                                        val pos = AprsPosition(
                                            call = call, lat = la, lon = lo,
                                            comment = "APRS BT KISS",
                                            table = myTable, symbol = mySymbol
                                        )
                                        val ok = bridge.sendKissPosition(pos)
                                        btTxMsg = if (ok) "已通过蓝牙发送 KISS 位置帧（$call）"
                                        else "发送失败，请检查蓝牙连接与 KISS 模式"
                                    }
                                }
                            }
                            if (btTxMsg.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    btTxMsg,
                                    color = if (btTxMsg.startsWith("已通过")) Green else Color(0xFFF87171),
                                    fontSize = 10.sp
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "发射帧使用呼号/SSID/符号与当前定位，目的地址 APRS、路径 WIDE1-1；实际转发取决于手台/车台与中继设置。通用 KISS TNC / BLE 透传设备连接后会自动发送 KISS 初始化参数。",
                                color = TextDim, fontSize = 9.5.sp, lineHeight = 14.sp
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        SectionCard {
                            SectionTitle(
                                "蓝牙 / 音频接收信息",
                                trailing = "收包 $btRxCount · 台站 ${btStations.size}"
                            )
                            Spacer(Modifier.height(6.dp))
                            if (btPackets.isEmpty()) {
                                Text(
                                    "等待数据… 蓝牙连接手台/车台或在地图页开启音频 TNC 后，接收到的 APRS 位置、消息与 GPS 定位会显示在这里；位置信标会自动叠加到地图并上传服务端，点击列表项可单独定位并锁定查看。",
                                    color = TextDim, fontSize = 10.5.sp, lineHeight = 15.sp
                                )
                            } else {
                                btPackets.take(30).forEach { p ->
                                    val pos = p.position
                                    val gprs = isGprsDest(p.dest)
                                    val isLockedItem = lockedCall != null && pos?.call.equals(lockedCall, true)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 3.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isLockedItem) Color(0xFFE0F2FE) else Surface2)
                                            .then(
                                                if (pos != null) Modifier.clickable { focusBtPacket(p) }
                                                else Modifier
                                            )
                                            .padding(horizontal = 9.dp, vertical = 6.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(p.call, color = Amber, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                when {
                                                    gprs -> "GPRS定位"
                                                    pos != null -> "位置"
                                                    p.message != null -> "消息"
                                                    else -> "信息"
                                                },
                                                color = if (gprs) Color(0xFF38BDF8) else Green,
                                                fontSize = 9.5.sp
                                            )
                                            Spacer(Modifier.weight(1f))
                                            if (pos != null) {
                                                Text(
                                                    if (isLockedItem) "已锁定" else "定位 ›",
                                                    color = Color(0xFF0369A1),
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Spacer(Modifier.width(6.dp))
                                            }
                                            Text(fmtAgo(p.time), color = TextDim, fontSize = 9.5.sp)
                                        }
                                        if (p.message != null) {
                                            Text(
                                                (if (p.messageTo != null) "→ ${p.messageTo}: " else "") + p.message,
                                                color = TextMain, fontSize = 10.5.sp, maxLines = 2
                                            )
                                        } else if (pos != null) {
                                            Text(
                                                "${fmtLatLon(pos.lat, pos.lon)} · ${AprsNativeMapView.latLonToGrid(pos.lat, pos.lon)}",
                                                color = TextMain, fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace, maxLines = 1
                                            )
                                            val sub = pos.comment.ifBlank { p.rawLine.ifBlank { p.info } }
                                            if (sub.isNotBlank()) {
                                                Text(sub, color = TextDim, fontSize = 9.5.sp, maxLines = 1)
                                            }
                                        } else {
                                            Text(
                                                p.rawLine.ifBlank { p.info },
                                                color = TextDim, fontSize = 9.5.sp, maxLines = 2
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                }
            }
        }
    }
}

// ---------------- 白玻璃浮层组件 ----------------

@Composable
private fun GlassCircleButton(text: String, size: androidx.compose.ui.unit.Dp, fontSize: androidx.compose.ui.unit.TextUnit, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(GlassBg)
            .border(1.dp, GlassBorder, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = GlassText, fontSize = fontSize, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun GlassSquareButton(
    text: String,
    fontSize: TextUnit = 20.sp,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Color(0xFFE0F2FE) else GlassBg)
            .border(1.dp, if (active) Color(0xFF38BDF8) else GlassBorder, RoundedCornerShape(14.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = if (active) Color(0xFF0369A1) else GlassText,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun GlassMiniButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xFF0F172A))
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GlassChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Color(0xFF0F172A) else Color(0xFFF1F5F9))
            .border(1.dp, if (selected) Color(0xFF0F172A) else Color(0xFFE2E8F0), RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (selected) Color.White else GlassSub,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
private fun GlassSearchField(
    value: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit
) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = GlassText, fontSize = 12.sp),
        cursorBrush = SolidColor(Color(0xFF0284C7)),
        modifier = modifier,
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFF1F5F9))
                    .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(12.dp))
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("⌕", color = GlassSub, fontSize = 14.sp)
                Spacer(Modifier.width(6.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(placeholder, color = Color(0xFF94A3B8), fontSize = 12.sp)
                    }
                    inner()
                }
            }
        }
    )
}

@Composable
private fun SelectedBeaconCard(
    st: AprsStation,
    myLat: Double?,
    myLon: Double?,
    trackCount: Int,
    trackLoading: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onReplay: () -> Unit,
    onRefreshTrack: () -> Unit,
    onNavigate: () -> Unit,
    onClose: () -> Unit
) {
    val grid = AprsNativeMapView.latLonToGrid(st.lat, st.lon)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(GlassBg)
            .border(1.dp, GlassBorder, RoundedCornerShape(20.dp))
            .padding(horizontal = 13.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AprsSymbolBadge(st.table, st.symbol, 22)
            Spacer(Modifier.width(7.dp))
            Text(st.call, color = GlassText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            Text(fmtAgo(st.time), color = GlassSub, fontSize = 10.sp)
            Spacer(Modifier.weight(1f))
            GlassMiniButton(if (expanded) "收起" else "详情") { onToggleExpand() }
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFF1F5F9))
                    .clickable { onClose() },
                contentAlignment = Alignment.Center
            ) { Text("✕", color = GlassSub, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(4.dp))
        val distText = if (myLat != null && myLon != null) {
            val d = distKm(myLat, myLon, st.lat, st.lon)
            val b = bearingDeg(myLat, myLon, st.lat, st.lon)
            "距离 ${if (d < 10) "%.2f".format(d) else "%.1f".format(d)} km · 方位 ${b.roundToInt()}° · $grid"
        } else {
            "网格 $grid · 未定位"
        }
        Text(
            distText,
            color = GlassAccent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )

        if (expanded) {
            Spacer(Modifier.height(7.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                val speed = st.speed?.let { "${it.roundToInt()} km/h" } ?: "--"
                val course = st.course?.let { "${it.roundToInt()}°" } ?: "--"
                val alt = st.alt?.let { "${it.roundToInt()} m" } ?: "--"
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    GlassInfoCell("纬度 LAT", "%.5f°%s".format(abs(st.lat), if (st.lat >= 0) "N" else "S"), Modifier.weight(1f))
                    GlassInfoCell("经度 LON", "%.5f°%s".format(abs(st.lon), if (st.lon >= 0) "E" else "W"), Modifier.weight(1f))
                }
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    GlassInfoCell("速度 / 方向", "$speed · $course", Modifier.weight(1f))
                    GlassInfoCell("高度 ALT", alt, Modifier.weight(1f))
                }
                Spacer(Modifier.height(7.dp))
                GlassPathLine("接收路径", pathText(st))
                Spacer(Modifier.height(3.dp))
                GlassPathLine("转发路径", forwardText(st))
                if (st.comment.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(st.comment, color = GlassText, fontSize = 11.sp, lineHeight = 15.sp)
                }
                Spacer(Modifier.height(4.dp))
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassActionButton("导航", primary = true, modifier = Modifier.weight(1.15f)) { onNavigate() }
            GlassActionButton("重播", modifier = Modifier.weight(0.9f)) { onReplay() }
            GlassActionButton(
                if (trackLoading) "加载中" else if (trackCount > 1) "轨迹 $trackCount" else "轨迹",
                modifier = Modifier.weight(1f)
            ) { onRefreshTrack() }
        }
    }
}

@Composable
private fun GlassInfoCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF8FAFC))
            .padding(horizontal = 9.dp, vertical = 6.dp)
    ) {
        Text(label, color = Color(0xFF64748B), fontSize = 9.sp, letterSpacing = 0.5.sp)
        Text(
            value,
            color = GlassText,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1
        )
    }
}

@Composable
private fun GlassPathLine(label: String, value: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text(label, color = Color(0xFF64748B), fontSize = 10.sp, modifier = Modifier.width(54.dp))
        Text(
            value,
            color = GlassText,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun GlassActionButton(
    text: String,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary) Color(0xFF0EA5E9) else Color(0xFFF1F5F9))
            .border(
                1.dp,
                if (primary) Color(0xFF0284C7) else Color(0xFFE2E8F0),
                RoundedCornerShape(12.dp)
            )
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = if (primary) Color.White else GlassText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

/** 使用官方 APRS 图标精灵渲染信标样式（sym0 / sym1 为 16×16 精灵表） */
@Composable
private fun AprsSymbolBadge(table: String, symbol: String, size: Int) {
    val ctx = LocalContext.current
    val bmp = remember(table) {
        runCatching {
            ctx.assets.open(if (table == "\\") "aprs/sym1.png" else "aprs/sym0.png")
                .use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }
    if (bmp == null) {
        Text(symbol, color = GlassText, fontSize = size.sp)
        return
    }
    val image = remember(bmp) { bmp.asImageBitmap() }
    Canvas(Modifier.size(size.dp)) {
        val cell = bmp.width / 16
        if (cell <= 0) return@Canvas
        val idx = ((symbol.firstOrNull()?.code ?: 62) - 33).coerceIn(0, 95)
        val col = idx % 16
        val row = idx / 16
        if (row * cell + cell > bmp.height) return@Canvas
        drawImage(
            image = image,
            srcOffset = IntOffset(col * cell, row * cell),
            srcSize = IntSize(cell, cell),
            dstOffset = IntOffset(0, 0),
            dstSize = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt()),
            filterQuality = FilterQuality.Medium
        )
    }
}

private fun addFleet(raw: String, list: MutableList<String>, onChanged: () -> Unit) {
    val parts = raw.split(',', '，', ';', '；', ' ', '\n', '\t')
    var changed = false
    for (p in parts) {
        val t = p.trim().uppercase()
        if (t.isNotEmpty() && !list.contains(t) && list.size < 40) {
            list.add(t)
            changed = true
        }
    }
    if (changed) onChanged()
}

@Composable
private fun StationRow(
    st: AprsStation,
    myLat: Double?,
    myLon: Double?,
    selected: Boolean,
    light: Boolean,
    onClick: () -> Unit
) {
    val bg = if (light) {
        if (selected) Color(0xFFE0F2FE) else Color(0xFFF8FAFC)
    } else {
        if (selected) Amber.copy(alpha = 0.14f) else Surface2
    }
    val borderColor = if (light) {
        if (selected) Color(0xFF38BDF8) else Color(0xFFE2E8F0)
    } else {
        if (selected) Amber.copy(alpha = 0.5f) else Line
    }
    val callColor = if (light) Color(0xFF0369A1) else Amber
    val mainColor = if (light) GlassText else TextMain
    val subColor = if (light) GlassSub else TextDim
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AprsSymbolBadge(st.table, st.symbol, 20)
            Spacer(Modifier.width(6.dp))
            Text(st.call, color = callColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (myLat != null && myLon != null) {
                val d = distKm(myLat, myLon, st.lat, st.lon)
                Text(
                    if (d < 1.0) "${(d * 1000).roundToInt()} m" else "%.1f km".format(d),
                    color = if (light) GlassAccent else Amber, fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(fmtAgo(st.time), color = subColor, fontSize = 10.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val meta = buildList {
                if (st.speed != null) add("${st.speed.roundToInt()} km/h")
                if (st.alt != null) add("${st.alt.roundToInt()} m")
                add("%.2f, %.2f".format(st.lat, st.lon))
            }.joinToString(" · ")
            Text(meta, color = subColor, fontSize = 10.sp, maxLines = 1)
        }
        if (st.comment.isNotBlank()) {
            Text(st.comment, color = mainColor.copy(alpha = 0.78f), fontSize = 10.sp, lineHeight = 14.sp, maxLines = 2)
        }
        if (st.path.isNotEmpty()) {
            Text("路径：${st.path.joinToString(" → ")}", color = subColor, fontSize = 9.sp, maxLines = 1)
        }
    }
}

/** APRS-IS 呼号验证码生成算法（与 aprs.do3sww.de 一致） */
private fun aprsPasscode(callRaw: String): String? {
    val call = callRaw.trim().uppercase().substringBefore('-').filter { it.isLetterOrDigit() }
    if (call.isEmpty()) return null
    var hash = 0x73e2
    var i = 0
    while (i < call.length) {
        hash = hash xor (call[i].code shl 8)
        if (i + 1 < call.length) hash = hash xor call[i + 1].code
        i += 2
    }
    return (hash and 0x7fff).toString()
}

@Composable
private fun AprsUploadSettings(
    call: String,
    onCall: (String) -> Unit,
    ssid: Int,
    onSsid: (Int) -> Unit,
    table: String,
    symbol: String,
    onSymbol: (String, String) -> Unit,
    passcode: String,
    onPasscode: (String) -> Unit,
    igate: Boolean,
    onIgate: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var passGenTip by remember { mutableStateOf("") }
    val symbols = listOf(
        Triple("小车", "/", ">"),
        Triple("人员", "/", "["),
        Triple("自行车", "/", "b"),
        Triple("卡车", "/", "k"),
        Triple("房屋", "/", "-"),
        Triple("船只", "/", "s"),
        Triple("飞机", "/", "^")
    )
    SectionTitle("上报设置", trailing = if (ssid > 0) "$call-$ssid" else call)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CompactInput(
            value = call,
            placeholder = "呼号（不含 SSID）",
            modifier = Modifier.weight(1f)
        ) { onCall(it) }
        CompactInput(
            value = ssid.toString(),
            placeholder = "SSID",
            modifier = Modifier.width(72.dp),
            keyboardType = KeyboardType.Number
        ) { v ->
            val n = v.filter { it.isDigit() }.take(2).toIntOrNull() ?: 0
            onSsid(n.coerceIn(0, 15))
        }
    }
    Spacer(Modifier.height(8.dp))
    Text("信标样式（官方 APRS 图标）", color = TextDim, fontSize = 10.sp)
    Spacer(Modifier.height(5.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        symbols.forEach { (label, t, s) ->
            val selected = table == t && symbol == s
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) Amber.copy(alpha = 0.16f) else Surface2)
                    .border(1.dp, if (selected) Amber.copy(alpha = 0.7f) else Line, RoundedCornerShape(12.dp))
                    .clickable { onSymbol(t, s) }
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AprsSymbolBadge(t, s, 20)
                Spacer(Modifier.width(5.dp))
                Text(label, color = if (selected) Amber else TextDim, fontSize = 11.sp)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CompactInput(
            value = passcode,
            placeholder = "APRS-IS 验证码（呼号 Passcode）",
            modifier = Modifier.weight(1f),
            keyboardType = KeyboardType.Number
        ) { onPasscode(it) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = igate, onCheckedChange = onIgate)
            Text("IGATE", color = if (igate) Amber else TextDim, fontSize = 11.sp)
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        SmallButton("生成验证码") {
            val code = aprsPasscode(call)
            if (code == null) {
                passGenTip = "请先填写呼号，再生成 APRS-IS 验证码"
            } else {
                onPasscode(code)
                passGenTip = "已按呼号 ${call.trim().uppercase()} 生成验证码：$code"
            }
        }
        SmallButton("在线生成器") {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aprs.do3sww.de/")))
            }
        }
    }
    if (passGenTip.isNotBlank()) {
        Text(
            passGenTip,
            color = Green,
            fontSize = 9.5.sp,
            lineHeight = 13.sp,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
    Text(
        "验证码为 APRS-IS 呼号验证码（数字），可点「生成验证码」按当前呼号本地计算（算法与 aprs.do3sww.de 一致），也可打开在线生成器；勾选 IGATE 后上报位置时同步转发 APRS-IS，不勾选仅上传到本服务地图。",
        color = TextDim, fontSize = 9.sp, lineHeight = 13.sp,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun CompactInput(
    value: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Search,
    onDone: (() -> Unit)? = null,
    onChange: (String) -> Unit
) {
    TextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text(placeholder, color = TextDim, fontSize = 11.sp) },
        textStyle = TextStyle(color = TextMain, fontSize = 12.sp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = {
            if (onDone != null) onDone() else onChange(value)
        }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Surface2,
            unfocusedContainerColor = Surface2,
            disabledContainerColor = Surface2,
            focusedIndicatorColor = Amber,
            unfocusedIndicatorColor = Line,
            cursorColor = Amber
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
    )
}

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Amber.copy(alpha = 0.16f))
            .border(1.dp, Amber.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Amber, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Surface1)
            .padding(vertical = 18.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = TextDim, fontSize = 11.sp)
    }
}
