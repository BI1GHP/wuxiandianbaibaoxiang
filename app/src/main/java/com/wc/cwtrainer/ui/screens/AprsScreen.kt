package com.wc.cwtrainer.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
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

// 地图浮层固定高对比配色，避免受 App 主题底色影响看不清
private val MapPanelBg = Color(0xF2111820)
private val MapPanelBorder = Color(0xFF566579)
private val MapPanelText = Color(0xFFFFFFFF)
private val MapPanelSub = Color(0xFFC9D4E3)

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
 * 独立 APRS 模块（原生实现，不依赖网页版 / WebView）：
 * - 地图：原生 View 加载高德标准地图瓦片，支持拖动、缩放、点击信标、轨迹、新信标动画；
 * - 信标：列表 / 搜索 / 时间窗；
 * - 车队：列表添加删除、锁定过滤；
 * - 上报：手机定位、信标样式、SSID、APRS-IS 验证码与 IGATE；
 * - 蓝牙手台 / 音频信标接入入口。
 */
@Composable
fun AprsScreen(onBack: () -> Unit, onOpenRadio: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("wc_aprs", Context.MODE_PRIVATE) }

    var tab by remember { mutableIntStateOf(0) } // 0 地图 1 信标 2 车队 3 上报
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
                    if (r.station != null) selectedStation = r.station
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
        track = emptyList()
        mapView?.selectStation(null, false)
        mapView?.setTrack(emptyList())
    }

    fun selectFromList(st: AprsStation) {
        selectedCall = st.call
        selectedStation = st
        focusCall = st.call
        tab = 0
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

    LaunchedEffect(windowKey) {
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

    // 从列表点击信标后，地图页创建/更新时居中并播放动画
    LaunchedEffect(focusCall, tab, mapView) {
        val fc = focusCall ?: return@LaunchedEffect
        if (tab != 0) return@LaunchedEffect
        val view = mapView ?: return@LaunchedEffect
        val st = visibleStations.firstOrNull { it.call.equals(fc, true) }
            ?: stations.firstOrNull { it.call.equals(fc, true) }
            ?: return@LaunchedEffect
        view.centerOn(st.lat, st.lon, max(view.currentZoom(), 10.0))
        view.selectStation(st.call, true)
        focusCall = null
    }

    LaunchedEffect(mapView, myLat, myLon, tab) {
        val view = mapView ?: return@LaunchedEffect
        if (tab != 0) return@LaunchedEffect
        if (myLat != null && myLon != null && !centeredOnMe && selectedCall == null) {
            view.centerOn(myLat!!, myLon!!, 9.0)
            centeredOnMe = true
        }
    }

    LaunchedEffect(newBeaconCall) {
        val call = newBeaconCall ?: return@LaunchedEffect
        delay(3500)
        if (newBeaconCall == call) newBeaconCall = null
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            title = "APRS 信标",
            subtitle = "APRS · NATIVE MAP",
            onBack = onBack,
            status = if (snapshot?.connected == false) "OFFLINE" else if (snapshot == null) "SYNC" else "LIVE"
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TabPill("地图", tab == 0, Modifier.weight(1f)) { tab = 0 }
            TabPill("信标", tab == 1, Modifier.weight(1f)) { tab = 1 }
            TabPill("车队", tab == 2, Modifier.weight(1f)) { tab = 2 }
            TabPill("上报", tab == 3, Modifier.weight(1f)) { tab = 3 }
        }

        when (tab) {
            0 -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface1)
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { c ->
                            AprsNativeMapView(c).apply {
                                onSelect = { st ->
                                    if (st != null) {
                                        selectedCall = st.call
                                        selectedStation = st
                                        loadTrackFor(st.call)
                                    } else {
                                        selectedCall = null
                                        selectedStation = null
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
                                    val c = currentCenterWgs()
                                    mapCenterLat = c.first
                                    mapCenterLon = c.second
                                    setMyLocation(myLat, myLon)
                                    setStations(visibleStations)
                                }
                            }
                        },
                        update = { view ->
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

                    // 左上角：状态 + 坐标/网格（固定排布，避免被任何浮层遮挡）
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(MapPanelBg)
                                .border(1.dp, MapPanelBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .width(7.dp)
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (snapshot?.connected == false) Color(0xFFFF7A7A) else Color(0xFF4ADE80))
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = buildString {
                                    if (snapshot == null) append("加载中…")
                                    else if (snapshot?.connected == false) append("APRS-IS 未连接")
                                    else append("实时接收")
                                    append(" · ${visibleStations.size} 台")
                                    if (fleetOn) append(" · 车队")
                                },
                                color = MapPanelText, fontSize = 10.5.sp, fontWeight = FontWeight.Medium
                            )
                        }
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(MapPanelBg)
                                .border(1.dp, MapPanelBorder, RoundedCornerShape(10.dp))
                                .padding(horizontal = 9.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "WGS84 ${fmtLatLon(mapCenterLat, mapCenterLon)}",
                                color = MapPanelText, fontSize = 10.sp, fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "梅登海德 ${AprsNativeMapView.latLonToGrid(mapCenterLat, mapCenterLon)} · 标准地图",
                                color = Color(0xFF67E8F9), fontSize = 9.5.sp
                            )
                        }
                    }

                    // 新信标提示（放在右侧控制按钮下方，避免遮挡左上角坐标/网格）
                    val nc = newBeaconCall
                    if (nc != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 204.dp, end = 10.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xF20F2530))
                                .border(1.dp, Color(0xFF67E8F9), RoundedCornerShape(999.dp))
                                .clickable {
                                    val st = stations.firstOrNull { it.call.equals(nc, true) }
                                    if (st != null) selectFromList(st)
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text("新信标 $nc", color = Color(0xFFE6FBFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // 右侧地图控制
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        MapCtrlButton("+") { mapView?.zoomBy(1.0) }
                        MapCtrlButton("−") { mapView?.zoomBy(-1.0) }
                        MapCtrlButton("◎") {
                            val la = myLat
                            val lo = myLon
                            if (la != null && lo != null) {
                                mapView?.centerOn(la, lo, 14.0)
                                centeredOnMe = true
                            } else {
                                locatePhone(true)
                            }
                        }
                        MapCtrlButton("⌖") {
                            val st = selectedStation
                            if (st != null) mapView?.centerOn(st.lat, st.lon, max(mapView?.currentZoom() ?: 10.0, 10.0))
                        }
                    }

                    // 底部：选中信标详情卡 / 提示
                    val st = selectedStation
                    if (st != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(8.dp)
                        ) {
                            SelectedBeaconCard(
                                st = st,
                                myLat = myLat,
                                myLon = myLon,
                                trackCount = track.size,
                                trackLoading = trackLoading,
                                onReplay = { mapView?.selectStation(st.call, true) },
                                onRefreshTrack = { loadTrackFor(st.call) },
                                onNavigate = { openAmapNavigation(ctx, myLat, myLon, st) },
                                onClose = { clearSelection() }
                            )
                        }
                    } else {
                        Text(
                            "点击信标查看详情 · 拖动平移 · 双指缩放",
                            color = MapPanelText,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xE6111820))
                                .border(1.dp, MapPanelBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            1 -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                ) {
                    Spacer(Modifier.height(6.dp))
                    StatusCard(snapshot, stations.size, afterFleet.size, fleetOn, loading, error) { loadStations() }
                    Spacer(Modifier.height(10.dp))
                    SectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "10" to "实时",
                                "30" to "30分钟",
                                "60" to "1小时",
                                "today" to "当日",
                                "4320" to "72小时"
                            ).forEach { (w, label) ->
                                WindowChip(label, windowKey == w) { windowKey = w }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        CompactInput(
                            value = search,
                            placeholder = "搜索呼号 / 报文内容",
                            modifier = Modifier.fillMaxWidth()
                        ) { search = it }
                        Spacer(Modifier.height(8.dp))
                        if (visibleStations.isEmpty()) {
                            EmptyHint(
                                if (loading) "正在加载信标…"
                                else if (fleetOn) "车队模式已开启，请在“车队”页添加呼号或名称"
                                else "当前时间窗内无信标"
                            )
                        } else {
                            visibleStations.take(150).forEach { item ->
                                StationRow(item, myLat, myLon, selectedCall == item.call) { selectFromList(item) }
                            }
                            if (visibleStations.size > 150) {
                                Text(
                                    "仅显示前 150 台，共 ${visibleStations.size} 台",
                                    color = TextDim, fontSize = 10.sp,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }

            2 -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                ) {
                    Spacer(Modifier.height(6.dp))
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
                                    StationRow(item, myLat, myLon, selectedCall == item.call) { selectFromList(item) }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                ) {
                    Spacer(Modifier.height(6.dp))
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
                                color = if (uploadMsg.startsWith("上传失败")) Color(0xFFFF7A7A) else Green,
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("蓝牙手台 / 音频信标", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text("连接手台车台或监听 APRS 音频，自动上传信标", color = TextDim, fontSize = 10.sp)
                            }
                            SmallButton("进入接入") { onOpenRadio() }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }
}

@Composable
private fun StatusCard(
    snapshot: AprsSnapshot?,
    total: Int,
    fleetCount: Int,
    fleetOn: Boolean,
    loading: Boolean,
    error: String,
    onRefresh: () -> Unit
) {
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
                    else if (snapshot.connected == false) append("APRS-IS 未连接")
                    else append("实时接收中")
                    val srv = snapshot?.server ?: ""
                    if (srv.isNotBlank()) append(" · $srv")
                },
                color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            SmallButton(if (loading) "刷新中" else "刷新") { onRefresh() }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "共 $total 台" +
                (if (fleetOn) " · 车队 $fleetCount 台" else "") +
                (snapshot?.updatedAt?.takeIf { it > 0 }?.let { " · 更新 ${fmtAgo(it)}" } ?: ""),
            color = TextDim, fontSize = 10.sp
        )
        if (error.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(error, color = Color(0xFFFF7A7A), fontSize = 10.sp)
        }
    }
}

@Composable
private fun SelectedBeaconCard(
    st: AprsStation,
    myLat: Double?,
    myLon: Double?,
    trackCount: Int,
    trackLoading: Boolean,
    onReplay: () -> Unit,
    onRefreshTrack: () -> Unit,
    onNavigate: () -> Unit,
    onClose: () -> Unit
) {
    val grid = AprsNativeMapView.latLonToGrid(st.lat, st.lon)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xF7111820))
            .border(1.5.dp, MapPanelBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(st.call, color = Color(0xFFFFC857), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text(fmtAgo(st.time), color = MapPanelSub, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            MapActionButton("关闭") { onClose() }
        }
        Spacer(Modifier.height(6.dp))
        val distText = if (myLat != null && myLon != null) {
            val d = distKm(myLat, myLon, st.lat, st.lon)
            val b = bearingDeg(myLat, myLon, st.lat, st.lon)
            "距离 ${if (d < 10) "%.2f".format(d) else "%.1f".format(d)} km · 方位 ${b.roundToInt()}°"
        } else {
            "未定位，无法计算距离"
        }
        Text(distText, color = Color(0xFF67E8F9), fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(3.dp))
        Text("${fmtLatLon(st.lat, st.lon)} · 网格 $grid", color = MapPanelText, fontSize = 11.sp)
        Spacer(Modifier.height(3.dp))
        val meta = buildList {
            if (st.speed != null) add("速度 ${st.speed.roundToInt()} km/h")
            if (st.course != null) add("方向 ${st.course.roundToInt()}°")
            if (st.alt != null) add("高度 ${st.alt.roundToInt()} m")
        }.joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(meta, color = MapPanelSub, fontSize = 11.sp)
            Spacer(Modifier.height(3.dp))
        }
        Text("接收路径：${pathText(st)}", color = MapPanelSub, fontSize = 11.sp)
        Text("转发路径：${forwardText(st)}", color = MapPanelSub, fontSize = 11.sp)
        if (st.comment.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(st.comment, color = MapPanelText, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            MapActionButton("导航", primary = true) { onNavigate() }
            MapActionButton("重播路径") { onReplay() }
            MapActionButton(if (trackLoading) "轨迹加载中" else if (trackCount > 1) "刷新轨迹" else "加载轨迹") { onRefreshTrack() }
        }
    }
}

@Composable
private fun MapActionButton(text: String, primary: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (primary) Color(0xFFFFC857) else Color(0xFF243247))
            .border(1.dp, if (primary) Color(0xFFFFE2A0) else Color(0xFF5B6B80), RoundedCornerShape(9.dp))
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = if (primary) Color(0xFF1A1203) else Color(0xFFFFFFFF),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun MapCtrlButton(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(42.dp)
            .height(42.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(MapPanelBg)
            .border(1.5.dp, MapPanelBorder, RoundedCornerShape(11.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = MapPanelText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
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
        if (st.path.isNotEmpty()) {
            Text("路径：${st.path.joinToString(" → ")}", color = TextDim, fontSize = 9.sp)
        }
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
