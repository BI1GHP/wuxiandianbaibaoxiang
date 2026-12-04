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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.wc.cwtrainer.BuildConfig
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Bg
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain

private const val SAT_URL = "http://103.236.93.96:3000/sat/?v=3.1.17"

@Composable
fun SatelliteScreen(onBack: () -> Unit) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // 进入卫星页时申请定位权限，便于网页取用手机位置
    LaunchedEffect(Unit) {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    BackHandler {
        if (webView?.canGoBack() == true) webView?.goBack() else onBack()
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.stopLoading()
            webView?.destroy()
        }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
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
                                for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                                    try {
                                        if (lm.isProviderEnabled(p)) {
                                            lm.requestSingleUpdate(p, listener, android.os.Looper.getMainLooper())
                                        }
                                    } catch (e: Exception) { /* 单个 provider 不可用忽略 */ }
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
            if (loading) {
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
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Bg),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("卫星页面加载失败", color = TextMain, fontSize = 15.sp)
                        Text(
                            "请检查网络后重试",
                            color = TextDim,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        Text(
                            text = "重试",
                            color = Bg,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .padding(top = 16.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Amber)
                                .clickable {
                                    failed = false
                                    loading = true
                                    webView?.reload()
                                }
                                .padding(horizontal = 22.dp, vertical = 9.dp)
                        )
                    }
                }
            }
        }
    }
}
