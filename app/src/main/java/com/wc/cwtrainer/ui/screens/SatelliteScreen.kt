package com.wc.cwtrainer.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.location.LocationManager
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.wc.cwtrainer.BuildConfig
import com.wc.cwtrainer.core.SatelliteReminder
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Bg
import com.wc.cwtrainer.ui.Line
import com.wc.cwtrainer.ui.Surface1
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain

private const val SAT_URL = "http://bi1ghp.com/sat/?v=3.2.0"

/** 离线兜底用的常用业余卫星（上下行与亚音为公开常用参数） */
private data class SatInfo(
    val name: String,
    val up: String,
    val down: String,
    val note: String
)

private val OfflineSats = listOf(
    SatInfo("ISS 国际空间站", "145.990 MHz（67 Hz）", "145.800 MHz", "过境频繁，需边听边调多普勒"),
    SatInfo("SO-50", "145.850 MHz（67 Hz）", "436.795 MHz", "先发亚音唤醒，再进行通联"),
    SatInfo("AO-91（Fox-1B）", "435.250 MHz", "145.960 MHz", "FM 转发，过境约 8–10 分钟"),
    SatInfo("AO-92（Fox-1D）", "435.350 MHz", "145.880 MHz", "含 L 波段模式，注意模式切换"),
    SatInfo("PO-101（Diwata-2）", "437.500 MHz", "145.900 MHz", "FM 转发，亚太过境较多"),
    SatInfo("AO-7", "145.850 MHz", "29.400 MHz", "老化卫星，输出功率不稳")
)

@Composable
fun SatelliteScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var remindHour by remember { mutableStateOf(SatelliteReminder.hour(ctx)) }
    var remindMinute by remember { mutableStateOf(SatelliteReminder.minute(ctx)) }
    var showRemindDialog by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // 进入卫星页时申请定位权限，便于网页取用手机位置
    LaunchedEffect(Unit) {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    BackHandler {
        if (showRemindDialog) showRemindDialog = false
        else if (webView?.canGoBack() == true) webView?.goBack()
        else onBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.stopLoading()
            webView?.destroy()
        }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        // 顶部细条：过境提醒设置入口（页面本身由网页渲染，不占太多高度）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Surface1)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "卫星追踪",
                color = TextMain,
                fontSize = 12.sp,
                letterSpacing = 2.sp
            )
            Spacer(Modifier.weight(1f))
            val enabled = remindHour >= 0
            Text(
                text = if (enabled) "过境提醒 ${two(remindHour)}:${two(remindMinute)} ⌄" else "过境提醒：关闭 ⌄",
                color = if (enabled) Amber else TextDim,
                fontSize = 11.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { showRemindDialog = true }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor(AndroidColor.BLACK)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            setGeolocationEnabled(true)
                            mediaPlaybackRequiresUserGesture = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            // 联网优先（否则网页更新永远读旧缓存）；断网时由下面的原生兜底卡接管
                            cacheMode = WebSettings.LOAD_DEFAULT
                            builtInZoomControls = false
                            displayZoomControls = false
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            setSupportZoom(false)
                            textZoom = 100
                            userAgentString = userAgentString + " CWTrainer/" + BuildConfig.VERSION_NAME
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loading = newProgress < 100
                            }

                            override fun onGeolocationPermissionsShowPrompt(
                                origin: String?,
                                callback: GeolocationPermissions.Callback?
                            ) {
                                if (origin == null || callback == null) return
                                val granted = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                                    PackageManager.PERMISSION_GRANTED
                                callback.invoke(origin, granted, false)
                            }
                        }
                        val wv = this
                        addJavascriptInterface(object {
                            @android.webkit.JavascriptInterface
                            fun goHome() {
                                post { onBack() }
                            }

                            /** 返回上次已知位置 "lat,lon"；无权限或暂无位置时返回空串 */
                            @android.webkit.JavascriptInterface
                            fun locate(): String {
                                return try {
                                    if (ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
                                        PackageManager.PERMISSION_GRANTED
                                    ) return ""
                                    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                                        ?: return ""
                                    val loc = listOf(
                                        LocationManager.GPS_PROVIDER,
                                        LocationManager.NETWORK_PROVIDER,
                                        LocationManager.PASSIVE_PROVIDER
                                    ).asSequence().mapNotNull { p ->
                                        try { lm.getLastKnownLocation(p) } catch (e: Exception) { null }
                                    }.firstOrNull()
                                    if (loc == null) "" else "${loc.latitude},${loc.longitude}"
                                } catch (e: Exception) {
                                    ""
                                }
                            }

                            /** 请求一次实时定位，结果通过 window.onNativeLocation 回调网页 */
                            @Suppress("DEPRECATION")
                            @android.webkit.JavascriptInterface
                            fun requestLocation() {
                                if (ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
                                    PackageManager.PERMISSION_GRANTED
                                ) return
                                val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                                    ?: return
                                val listener = object : android.location.LocationListener {
                                    override fun onLocationChanged(location: android.location.Location) {
                                        try { lm.removeUpdates(this) } catch (e: Exception) { /* ignore */ }
                                        wv.post {
                                            wv.evaluateJavascript(
                                                "window.onNativeLocation&&onNativeLocation(" +
                                                    location.latitude + "," + location.longitude + ")",
                                                null
                                            )
                                        }
                                    }
                                    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                                    override fun onProviderEnabled(provider: String) {}
                                    override fun onProviderDisabled(provider: String) {}
                                }
                                // 优先请求 GPS 实时定位，避免网络定位精度差导致地图位置偏差
                                val provider = when {
                                    lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                                    else -> null
                                }
                                if (provider != null) {
                                    try {
                                        lm.requestSingleUpdate(provider, listener, android.os.Looper.getMainLooper())
                                    } catch (e: Exception) { /* provider 不可用忽略 */ }
                                }
                            }
                        }, "CWTrainerAndroid")
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                failed = false
                                loading = true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                loading = false
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    failed = true
                                    loading = false
                                }
                            }
                        }
                        loadUrl(SAT_URL)
                        webView = this
                    }
                }
            )
            if (loading && !failed) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "正在加载卫星数据…",
                        color = TextDim,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
            if (failed) {
                // 离线兜底：不联网也能查到常用卫星频率与操作要点
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(Bg)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Text("卫星页面当前离线", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "没有网络时先用手边的频率表；联网后点「重试」即可看实时过境预报。",
                        color = TextDim,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(top = 5.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("常用业余卫星", color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp)
                    Spacer(Modifier.height(6.dp))
                    OfflineSats.forEach { sat ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Surface1)
                                .border(1.dp, Line, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(sat.name, color = Amber, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Row(Modifier.padding(top = 4.dp)) {
                                Text(
                                    text = "上行 ${sat.up}",
                                    color = TextMain,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "下行 ${sat.down}",
                                    color = TextMain,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Text(
                                text = sat.note,
                                color = TextDim,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("操作要点", color = TextDim, fontSize = 11.sp, letterSpacing = 2.sp)
                    Spacer(Modifier.height(6.dp))
                    listOf(
                        "先守听下行频率，确认有信号再发射，避免空占卫星。",
                        "FM 卫星全程需要微调频率补偿多普勒：接近时偏高，远离时偏低。",
                        "一次过境通常 6–12 分钟，提前 2 分钟准备好呼号与信号报告。",
                        "过境时刻与仰角以联网后的预报为准，本表只作频率参考。"
                    ).forEach { line ->
                        Text(
                            text = "· $line",
                            color = TextMain.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "重试",
                        color = Bg,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Amber)
                            .clickable {
                                failed = false
                                loading = true
                                webView?.reload()
                            }
                            .padding(horizontal = 22.dp, vertical = 9.dp)
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }

    if (showRemindDialog) {
        RemindDialog(
            hour = remindHour,
            minute = remindMinute,
            onDismiss = { showRemindDialog = false },
            onPick = { h, m ->
                if (h < 0) {
                    SatelliteReminder.disable(ctx)
                    remindHour = -1
                    remindMinute = 0
                } else {
                    SatelliteReminder.set(ctx, h, m)
                    remindHour = h
                    remindMinute = m
                }
                showRemindDialog = false
            }
        )
    }
}

/** 过境提醒设置：只做定时通知，不做本地算轨（APP 内没有 TLE 数据） */
@Composable
private fun RemindDialog(
    hour: Int,
    minute: Int,
    onDismiss: () -> Unit,
    onPick: (Int, Int) -> Unit
) {
    val options = listOf(
        Triple(-1, 0, "关闭提醒"),
        Triple(18, 0, "每天 18:00"),
        Triple(19, 30, "每天 19:30"),
        Triple(21, 0, "每天 21:00")
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("过境提醒") },
        text = {
            Column {
                Text(
                    text = "APP 离线时无法算出精确过境时刻，这里只在你设定的时间提醒去卫星页查看当晚预报。",
                    color = TextDim,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(10.dp))
                options.forEach { (h, m, label) ->
                    val selected = if (h < 0) hour < 0 else hour == h && minute == m
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Amber.copy(alpha = 0.14f) else Surface1)
                            .border(1.dp, if (selected) Amber else Line, RoundedCornerShape(10.dp))
                            .clickable { onPick(h, m) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Amber else TextMain,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) Text("✓", color = Amber, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun two(v: Int) = if (v < 10) "0$v" else "$v"
