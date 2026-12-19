package com.wc.cwtrainer.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.webkit.GeolocationPermissions
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wc.cwtrainer.core.AprsApi
import com.wc.cwtrainer.core.AprsPosition
import com.wc.cwtrainer.core.AprsSnapshot
import com.wc.cwtrainer.core.AprsStation
import com.wc.cwtrainer.core.AprsTrackPoint
import com.wc.cwtrainer.core.AprsUploader
import com.wc.cwtrainer.core.PhoneLocation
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
import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private fun distKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = kotlin.math.sin(dLat / 2) * kotlin.math.sin(dLat / 2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
        kotlin.math.sin(dLon / 2) * kotlin.math.sin(dLon / 2)
    return r * 2 * kotlin.math.atan2(sqrt(a), sqrt(1 - a))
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

/**
 * 独立 APRS 模块（原生 Compose，适配手机屏幕）：
 * - 默认使用手机自身 GPS 定位并上报位置；
 * - 实时信标列表 / 搜索 / 时间窗 / 车队模式（列表添加删除、锁定）；
 * - 台站轨迹原生 Canvas 绘制；
 * - 蓝牙 / 音频接入入口。
 */
@Composable
fun AprsScreen(onBack: () -> Unit, onOpenRadio: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("wc_aprs", Context.MODE_PRIVATE) }

    var tab by remember { mutableIntStateOf(0) } // 0 地图 1 信标 2 车队 3 轨迹
    var mapReload by remember { mutableIntStateOf(0) }
    var mapUrl by remember { mutableStateOf<String?>(AprsUploader.mapUrl(ctx)) }
    var workingBase by remember { mutableStateOf(AprsUploader.serverBase(ctx)) }
    var windowMin by remember { mutableIntStateOf(2) }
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
            } catch (e: Exception) { /* ignore */ }
        }
    }
    var fleetInput by remember { mutableStateOf("") }

    var selectedCall by remember { mutableStateOf<String?>(null) }
    var selectedStation by remember { mutableStateOf<AprsStation?>(null) }
    var track by remember { mutableStateOf(listOf<AprsTrackPoint>()) }
    var trackLoading by remember { mutableStateOf(false) }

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

    fun saveFleet() {
        prefs.edit()
            .putBoolean("fleetOn", fleetOn)
            .putString("fleetList", JSONArray(fleetList).toString())
            .apply()
    }

    fun loadStations() {
        scope.launch {
            loading = true
            AprsApi.fetchStations(ctx, windowMin)
                .onSuccess { snapshot = it; error = ""; workingBase = AprsUploader.serverBase(ctx) }
                .onFailure { error = "加载失败：${it.message}" }
            loading = false
        }
    }

    fun locatePhone() {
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
            } else {
                val geo = AprsApi.fetchGeo(ctx)
                if (geo != null) {
                    myLat = geo.first
                    myLon = geo.second
                    mySource = "IP 定位（GPS 不可用）"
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
                workingBase = AprsUploader.serverBase(ctx)
                loadStations()
            }
        }
    }

    fun selectStation(call: String) {
        selectedCall = call
        val found = snapshot?.stations?.firstOrNull { it.call.equals(call, true) }
        selectedStation = found
        track = emptyList()
        trackLoading = true
        scope.launch {
            AprsApi.fetchTrack(ctx, call).onSuccess { r ->
                if (r.station != null) selectedStation = r.station
                track = r.track
            }
            trackLoading = false
        }
        tab = 3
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

    // 先用当前服务地址立即加载地图，再后台校验是否有更合适的 APRS 页面地址
    LaunchedEffect(Unit) {
        val immediate = AprsUploader.mapUrl(ctx)
        if (mapUrl != immediate) mapUrl = immediate
        val resolved = AprsApi.resolveMapUrl(ctx)
        if (resolved != immediate) {
            mapUrl = resolved
            mapReload++
        }
    }

    LaunchedEffect(windowMin) {
        loadStations()
        while (true) {
            delay(10000)
            loadStations()
        }
    }

    val stations = snapshot?.stations ?: emptyList()
    val fleetTerms = fleetList.toList()
    val afterFleet = if (fleetOn) {
        if (fleetTerms.isEmpty()) emptyList() else stations.filter { matchesFleet(it, fleetTerms) }
    } else stations
    val visibleStations = if (search.isBlank()) afterFleet else afterFleet.filter {
        it.call.contains(search.trim(), true) || it.comment.contains(search.trim(), true)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = "APRS 信标", subtitle = "APRS · MOBILE", onBack = onBack)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TabPill("地图", tab == 0, Modifier.weight(1f)) { tab = 0 }
            TabPill("信标", tab == 1, Modifier.weight(1f)) { tab = 1 }
            TabPill("车队", tab == 2, Modifier.weight(1f)) { tab = 2 }
            TabPill("轨迹", tab == 3, Modifier.weight(1f)) { tab = 3 }
        }

        if (tab == 0) {
            val currentMapUrl = mapUrl
            if (currentMapUrl == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Surface1),
                    contentAlignment = Alignment.Center
                ) {
                    Text("正在加载 APRS 地图…", color = TextDim, fontSize = 12.sp)
                }
            } else {
                key(mapReload) {
                    AprsMapView(
                        url = currentMapUrl,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 10.dp)
                    )
                }
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (myLat != null && myLon != null) fmtLatLon(myLat!!, myLon!!)
                                else "使用手机 GPS 定位后可直接上报 APRS 位置",
                                color = if (myLat != null) TextMain else TextDim,
                                fontSize = 11.sp
                            )
                            Text(
                                text = mySource + (if (uploadMsg.isNotBlank()) " · $uploadMsg" else ""),
                                color = TextDim, fontSize = 10.sp
                            )
                        }
                        SmallButton(if (locating) "定位中" else "定位") { locatePhone() }
                        Spacer(Modifier.width(6.dp))
                        SmallButton("上报位置") { uploadMyPosition() }
                        Spacer(Modifier.width(6.dp))
                        SmallButton("刷新地图") {
                            mapReload++
                        }
                    }
                    Spacer(Modifier.height(10.dp))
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
            }
        } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            // 实时接收状态
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .width(8.dp)
                            .height(8.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (snapshot?.connected == false) Color(0xFFFF7A7A) else Green)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = buildString {
                            if (snapshot == null) append("APRS 加载中…")
                            else if (snapshot?.connected == false) append("APRS-IS 未连接")
                            else append("实时接收中")
                            val srv = snapshot?.server ?: ""
                            if (srv.isNotBlank()) append(" · $srv")
                        },
                        color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    SmallButton(if (loading) "刷新中" else "刷新") { loadStations() }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "共 ${stations.size} 台" +
                        (if (fleetOn) " · 车队 ${afterFleet.size} 台" else "") +
                        (snapshot?.updatedAt?.takeIf { it > 0 }?.let { " · 更新 ${fmtAgo(it)}" } ?: ""),
                    color = TextDim, fontSize = 10.sp
                )
                if (error.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(error, color = Color(0xFFFF7A7A), fontSize = 10.sp)
                }
            }

            Spacer(Modifier.height(10.dp))

            // 我的位置（默认使用手机定位）
            SectionCard {
                SectionTitle("我的位置", trailing = mySource)
                Spacer(Modifier.height(6.dp))
                if (myLat != null && myLon != null) {
                    Text(fmtLatLon(myLat!!, myLon!!), color = TextMain, fontSize = 12.sp)
                } else {
                    Text("使用手机 GPS 定位后可直接上报 APRS 位置", color = TextDim, fontSize = 11.sp)
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallButton(if (locating) "定位中" else "定位") { locatePhone() }
                    SmallButton("上报位置") { uploadMyPosition() }
                }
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
                if (uploadMsg.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        uploadMsg,
                        color = if (uploadMsg.startsWith("上传失败")) Color(0xFFFF7A7A) else Green,
                        fontSize = 10.sp
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            when (tab) {
                1 -> {
                    // 信标列表
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(2 to "实时", 5 to "5分钟", 30 to "30分钟", 60 to "1小时").forEach { (w, label) ->
                            WindowChip(label, windowMin == w) { windowMin = w }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    CompactInput(
                        value = search,
                        placeholder = "搜索呼号 / 报文内容",
                        modifier = Modifier.fillMaxWidth()
                    ) { search = it }
                    Spacer(Modifier.height(6.dp))
                    if (visibleStations.isEmpty()) {
                        EmptyHint(if (loading) "正在加载信标…" else if (fleetOn) "车队模式已开启，请在“车队”页添加呼号或名称" else "当前时间窗内无信标")
                    } else {
                        visibleStations.take(120).forEach { st ->
                            StationRow(st, myLat, myLon, selectedCall == st.call) { selectStation(st.call) }
                        }
                        if (visibleStations.size > 120) {
                            Text("仅显示前 120 台，共 ${visibleStations.size} 台", color = TextDim, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
                2 -> {
                    // 车队模式：添加列表、列表内删除、锁定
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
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
                    Spacer(Modifier.height(8.dp))
                    if (fleetOn) {
                        SectionTitle("车队信标", trailing = "${visibleStations.size} 台")
                        Spacer(Modifier.height(4.dp))
                        if (visibleStations.isEmpty()) {
                            EmptyHint(if (fleetList.isEmpty()) "请先在上方列表添加呼号或名称" else "车队台站当前无数据，稍候自动刷新")
                        } else {
                            visibleStations.forEach { st ->
                                StationRow(st, myLat, myLon, selectedCall == st.call) { selectStation(st.call) }
                            }
                        }
                    }
                }
                else -> {
                    // 轨迹
                    val st = selectedStation
                    if (st == null) {
                        EmptyHint("在信标列表或车队列表中选择一个台站查看 24 小时轨迹")
                    } else {
                        SectionCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(st.call, color = Amber, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                SmallButton(if (trackLoading) "加载中" else "刷新") { selectStation(st.call) }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(fmtLatLon(st.lat, st.lon), color = TextMain, fontSize = 11.sp)
                            Spacer(Modifier.height(2.dp))
                            Row {
                                if (st.speed != null) {
                                    Text("速度 ${st.speed.roundToInt()} km/h  ", color = TextDim, fontSize = 10.sp)
                                }
                                if (st.alt != null) {
                                    Text("高度 ${st.alt.roundToInt()} m  ", color = TextDim, fontSize = 10.sp)
                                }
                                Text(fmtAgo(st.time), color = TextDim, fontSize = 10.sp)
                            }
                            if (st.comment.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(st.comment, color = TextDim, fontSize = 10.sp, lineHeight = 15.sp)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        SectionCard {
                            SectionTitle("24 小时轨迹", trailing = "${track.size} 点")
                            Spacer(Modifier.height(6.dp))
                            if (track.size < 2) {
                                Text(
                                    if (trackLoading) "正在加载轨迹…" else "该台站暂无历史轨迹点（需台站移动后才会形成轨迹）",
                                    color = TextDim, fontSize = 11.sp
                                )
                            } else {
                                TrackCanvas(track, Modifier.fillMaxWidth().height(240.dp))
                                Spacer(Modifier.height(6.dp))
                                Row {
                                    Text("起点", color = Green, fontSize = 10.sp)
                                    Spacer(Modifier.width(10.dp))
                                    Text("终点", color = Cyan, fontSize = 10.sp)
                                    Spacer(Modifier.weight(1f))
                                    Text("范围 ${track.first().lat.toString().take(7)}, ${track.first().lon.toString().take(8)}", color = TextDim, fontSize = 9.sp)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("蓝牙手台 / 音频信标", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text("连接手台车台或监听 APRS 音频，自动上传信标", color = TextDim, fontSize = 10.sp)
                    }
                    SmallButton("进入接入") { onOpenRadio() }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AprsMapView(url: String, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Surface1),
        factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.setSupportZoom(true)
                settings.builtInZoomControls = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                settings.setGeolocationEnabled(true)
                settings.javaScriptCanOpenWindowsAutomatically = true
                settings.loadsImagesAutomatically = true
                settings.allowFileAccess = true
                settings.allowContentAccess = true
                settings.cacheMode = WebSettings.LOAD_DEFAULT
                webViewClient = object : WebViewClient() {
                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true) {
                            val msg = error?.description?.toString() ?: "网络错误"
                            view?.loadDataWithBaseURL(
                                null,
                                "<html><body style='background:#0D1117;color:#E6EDF3;font-family:sans-serif;padding:24px;font-size:14px'>地图加载失败：$msg<br><br>请检查网络后点击下方“刷新地图”重试</body></html>",
                                "text/html", "utf-8", null
                            )
                        }
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onGeolocationPermissionsShowPrompt(
                        origin: String?,
                        callback: GeolocationPermissions.Callback?
                    ) {
                        callback?.invoke(origin, true, false)
                    }
                }
                setBackgroundColor(android.graphics.Color.parseColor("#0D1117"))
                loadUrl(url)
            }
        },
        update = { wv ->
            if (wv.url == null || !wv.url!!.startsWith(url)) {
                wv.loadUrl(url)
            }
        }
    )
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
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Amber.copy(alpha = 0.14f) else Surface2)
            .border(1.dp, if (selected) Amber.copy(alpha = 0.5f) else Line, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(st.call, color = Amber, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            if (myLat != null && myLon != null) {
                val d = distKm(myLat, myLon, st.lat, st.lon)
                Text(
                    if (d < 1.0) "${(d * 1000).roundToInt()} m" else "%.1f km".format(d),
                    color = Cyan, fontSize = 10.sp
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(fmtAgo(st.time), color = TextDim, fontSize = 10.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val meta = buildList {
                if (st.speed != null) add("${st.speed.roundToInt()} km/h")
                if (st.alt != null) add("${st.alt.roundToInt()} m")
                add("%.2f, %.2f".format(st.lat, st.lon))
            }.joinToString(" · ")
            Text(meta, color = TextDim, fontSize = 10.sp)
        }
        if (st.comment.isNotBlank()) {
            Text(st.comment, color = TextMain.copy(alpha = 0.75f), fontSize = 10.sp, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun TrackCanvas(track: List<AprsTrackPoint>, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.clip(RoundedCornerShape(10.dp)).background(Surface1)) {
        val w = size.width
        val h = size.height
        val pad = 26f
        val minLat = track.minOf { it.lat }
        val maxLat = track.maxOf { it.lat }
        val minLon = track.minOf { it.lon }
        val maxLon = track.maxOf { it.lon }
        val spanLat = max(0.0005, maxLat - minLat)
        val spanLon = max(0.0005, maxLon - minLon)
        val usableW = w - pad * 2
        val usableH = h - pad * 2
        fun pt(p: AprsTrackPoint): Offset {
            val x = pad + ((p.lon - minLon) / spanLon * usableW).toFloat()
            val y = pad + ((maxLat - p.lat) / spanLat * usableH).toFloat()
            return Offset(x, y)
        }
        // 网格背景
        val gridColor = Color(0x1AFFFFFF)
        for (i in 1..3) {
            val y = h * i / 4f
            drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            val x = w * i / 4f
            drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
        }
        val path = Path()
        track.forEachIndexed { idx, p ->
            val o = pt(p)
            if (idx == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
        }
        drawPath(path, Color(0xFF60A5FA), style = Stroke(width = 5f))
        val start = pt(track.first())
        val end = pt(track.last())
        drawCircle(Green, radius = 9f, center = start)
        drawCircle(Cyan, radius = 9f, center = end)
        drawCircle(Color(0xFF0D1117), radius = 4f, center = end)
    }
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
    val symbols = listOf(
        Triple("小车", "/", ">"),
        Triple("人员", "/", "["),
        Triple("自行车", "/", "b"),
        Triple("卡车", "/", "k"),
        Triple("房屋", "/", "-"),
        Triple("船只", "/", "s"),
        Triple("飞机", "/", "^")
    )
    Spacer(Modifier.height(8.dp))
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
    Spacer(Modifier.height(6.dp))
    Text("信标样式", color = TextDim, fontSize = 10.sp)
    Spacer(Modifier.height(4.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        symbols.forEach { (label, t, s) ->
            val selected = table == t && symbol == s
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (selected) Amber.copy(alpha = 0.16f) else Surface1)
                    .border(1.dp, if (selected) Amber.copy(alpha = 0.6f) else Line, RoundedCornerShape(999.dp))
                    .clickable { onSymbol(t, s) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text("$label $s", color = if (selected) Amber else TextDim, fontSize = 11.sp)
            }
        }
    }
    Spacer(Modifier.height(6.dp))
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
    Text(
        "验证码为 APRS-IS 呼号验证码（数字），勾选 IGATE 后上报位置时同步转发 APRS-IS；不勾选仅上传到本服务地图。",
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
        textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 12.sp),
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
private fun WindowChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Amber.copy(alpha = 0.16f) else Surface1)
            .border(1.dp, if (selected) Amber.copy(alpha = 0.6f) else Line, RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (selected) Amber else TextDim, fontSize = 11.sp)
    }
}

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Amber.copy(alpha = 0.16f))
            .border(1.dp, Amber.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Amber, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Surface1)
            .padding(vertical = 18.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = TextDim, fontSize = 11.sp)
    }
}
