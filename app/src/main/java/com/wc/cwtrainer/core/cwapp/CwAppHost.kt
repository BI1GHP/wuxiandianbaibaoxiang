package com.wc.cwtrainer.core.cwapp

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.WindowManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat

/**
 * 上游 BI1GHP/cw-decoder-android 全套页面（index.html，单文件含 CWNET/KEYNET 权重）的宿主。
 *
 * - https://cw.local/ 虚拟同源：根路径注入 assets/cwapp/index.html，deepcw 前缀注入 assets/deepcw；
 * - CwSave 桥：导出 zip/录音保存到「下载/CW解码器/」；
 * - CwRx 桥：驱动 microphone 类型前台服务，后台/息屏持续收听；
 * - 麦克风 Web 权限与 Android RECORD_AUDIO / POST_NOTIFICATIONS 运行时权限在此统一申请。
 */
class CwAppHost private constructor(
    private val context: Context,
    private val themeCss: String? = null
) {

    val webView: WebView

    private val activity: Activity? =
        generateSequence(context) { if (it is android.content.ContextWrapper) it.baseContext else null }
            .filterIsInstance<Activity>().firstOrNull()

    init {
        @SuppressLint("SetJavaScriptEnabled")
        val wv = WebView(context.applicationContext)
        wv.setBackgroundColor(Color.parseColor("#0b0f14"))
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
            cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        }
        wv.addJavascriptInterface(SaveBridge(), "CwSave")
        wv.addJavascriptInterface(RxBridge(), "CwRx")
        wv.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                request.grant(request.resources)
            }
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?, request: WebResourceRequest?
            ): WebResourceResponse? = intercept(request?.url?.path)

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!themeCss.isNullOrBlank()) {
                    val js = "var s=document.createElement('style');" +
                        "s.textContent=${org.json.JSONObject.quote(themeCss)};" +
                        "document.head.appendChild(s);"
                    runCatching { view?.evaluateJavascript(js, null) }
                }
            }
        }
        val html = runCatching {
            context.assets.open("cwapp/index.html").bufferedReader().use { it.readText() }
        }.getOrNull() ?: "<html><body>cw app missing</body></html>"
        wv.loadDataWithBaseURL("https://cw.local/", html, "text/html", "utf-8", null)
        webView = wv
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun intercept(path: String?): WebResourceResponse? {
        if (path == null) return null
        val p = path.trimStart('/')
        return try {
            when {
                p.isEmpty() || p == "index.html" ->
                    WebResourceResponse("text/html", "utf-8", context.assets.open("cwapp/index.html"))
                p.startsWith("deepcw/") -> {
                    val mime = when {
                        p.endsWith(".wasm") -> "application/wasm"
                        p.endsWith(".mjs") || p.endsWith(".js") -> "text/javascript"
                        p.endsWith(".json") -> "application/json"
                        p.endsWith(".onnx") -> "application/octet-stream"
                        p.endsWith(".md") -> "text/markdown"
                        else -> "application/octet-stream"
                    }
                    WebResourceResponse(mime, "utf-8", context.assets.open(p))
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 进入 CW音频 页时申请必要运行时权限；返回是否已全部授予 */
    fun hasPermissions(): Boolean = hasPermissions(context)

    fun requiredPermissions(): Array<String> = requiredPermissions()

    companion object {
        /** WebView 初始化（含 5.6MB 页面加载）在个别机型可能失败，统一捕获避免闪退 */
        fun create(context: Context, themeCss: String? = null): CwAppHost? =
            runCatching { CwAppHost(context.applicationContext, themeCss) }.getOrNull()

        /** 按 App 当前皮肤生成覆盖样式（资产内已内置默认蛙主题，此样式用于其他皮肤） */
        fun themeCss(c: com.wc.cwtrainer.ui.WcColors): String {
            fun hex(v: androidx.compose.ui.graphics.Color) =
                String.format("#%06X", 0xFFFFFF and v.toArgb())
            val bg = hex(c.bg); val panel = hex(c.surface1); val p2 = hex(c.surface2)
            val line = hex(c.line); val green = hex(c.accentAlt); val amber = hex(c.accent)
            val red = hex(c.danger); val txt = hex(c.textMain); val dim = hex(c.textDim)
            val onA = hex(c.onAccent)
            return """
:root{--bg:$bg !important;--panel:$panel !important;--panel2:$p2 !important;--line:$line !important;--green:$green !important;--amber:$amber !important;--red:$red !important;--txt:$txt !important;--dim:$dim !important;}
html,body{background:$bg!important;color:$txt!important;}
h1,.stat .v,.ctl .val,.tune b{color:$amber!important;}
h1 small,.hint,.tune,.badge,.ctl label{color:$dim!important;}
.card,.stat,.btn2,textarea,#txtOut,#txMorse,#qbBoard button,#qbBar button,#qbInp,#trainRep{background:$p2!important;color:$txt!important;border-color:$line!important;}
.btn2.on,.seg button.on,#btnQbAdd{background:$amber!important;color:$onA!important;border-color:$amber!important;}
#btnStart{background:$green!important;color:$onA!important;}#btnStart.listening{background:$red!important;color:#fff!important;}
#sigBar,.seg,#keyLed{background:$p2!important;border-color:$line!important;}
#keyLed.on{background:$green!important;}#sigFill{background:linear-gradient(90deg,$green,$amber)!important;}
.tabbar{background:${bg}f2!important;border-top-color:$line!important;}.tabbar button{color:$dim!important;}.tabbar button.on{color:$amber!important;border-top-color:$amber!important;}
input[type=range]{accent-color:$amber!important;}select{background:$p2!important;color:$txt!important;border-color:$line!important;}
#qbDel{background:$red!important;color:#fff!important;}
""".trimIndent()
        }

        fun hasPermissions(context: Context): Boolean {
            val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            val notif = if (Build.VERSION.SDK_INT >= 33) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            } else true
            return mic && notif
        }

        fun requiredPermissions(): Array<String> = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }

    fun release() {
        runCatching { context.stopService(Intent(context, CwRxService::class.java)) }
        activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        runCatching { webView.removeJavascriptInterface("CwSave") }
        runCatching { webView.removeJavascriptInterface("CwRx") }
        runCatching { webView.stopLoading() }
        runCatching { webView.destroy() }
    }

    private inner class SaveBridge {
        @android.webkit.JavascriptInterface
        fun save(b64: String, name: String, mime: String) {
            val msg = runCatching {
                val data = Base64.decode(b64, Base64.DEFAULT)
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/CW解码器")
                    }
                    val uri: Uri? = context.contentResolver.insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                    )
                    context.contentResolver.openOutputStream(uri!!)?.use { it.write(data) }
                    "已保存：下载/CW解码器/$name"
                } else {
                    val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!
                    val f = java.io.File(dir, name)
                    f.outputStream().use { it.write(data) }
                    "已保存：${f.absolutePath}"
                }
            }.getOrElse { "保存失败：${it.message}" }
            android.os.Handler(context.mainLooper).post {
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private inner class RxBridge {
        @android.webkit.JavascriptInterface
        fun start() {
            runCatching {
                val i = Intent(context, CwRxService::class.java)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
            }
        }

        @android.webkit.JavascriptInterface
        fun stop() {
            runCatching { context.stopService(Intent(context, CwRxService::class.java)) }
        }
    }
}
