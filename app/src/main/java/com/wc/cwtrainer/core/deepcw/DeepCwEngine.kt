package com.wc.cwtrainer.core.deepcw

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * DeepCW 神经网络解码引擎的 Android 宿主。
 *
 * 引擎本体（dcwworker.js + ONNX Runtime Web + model.onnx）运行在隐藏 WebView 的
 * Worker 中，与上游 BI1GHP/cw-decoder-android（AGPL-3.0-only）协议一致。
 * 原生侧只负责：
 *  - 提供 https://dcw.local/ 虚拟同源，经 shouldInterceptRequest 注入 assets/deepcw；
 *  - 接收麦克风 / 文件 / SDR 解调 PCM（Int16），Base64 后送入 Worker；
 *  - 接收 commit/tentative/stat 文本与状态。
 *
 * 音频全部本地处理。WebView 必须在主线程创建。
 */
class DeepCwEngine(context: Context) {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    /** 个别机型 WebView 缺失/初始化失败时为 null，引擎所有调用安全空转 */
    val webView: WebView?
    val available: Boolean get() = webView != null

    /** idle/loading/ready/running/error/unsupported */
    val state = MutableStateFlow("idle")
    val text = MutableStateFlow("")
    val tentative = MutableStateFlow("")
    val statusText = MutableStateFlow("DeepCW 未启动")
    val stat = MutableStateFlow("")
    val error = MutableStateFlow<String?>(null)

    @Volatile private var initialized = false
    @Volatile private var pendingSr = 0
    @Volatile private var pendingCfg: String? = null

    /** 致命/运行期错误回调（主线程），UI 据此自动回退传统引擎 */
    @Volatile var onEngineError: ((String) -> Unit)? = null

    // flush 代次：支持多个尾段冲刷并发，超时兜底防止 Worker 无回执时卡死
    private val flushLock = Any()
    private val flushListeners = HashMap<Int, () -> Unit>()
    private val flushTimeouts = HashMap<Int, Runnable>()
    private var flushSeq = 0

    // PCM 累积缓冲（音频线程写入，主线程读走编码）
    private val pcmLock = Any()
    private val pcmBuf = ShortArray(ACCUM_SAMPLES * 2)
    private var pcmCount = 0

    init {
        @SuppressLint("SetJavaScriptEnabled")
        val wv = runCatching { WebView(appContext) }.getOrNull()
        if (wv == null) {
            webView = null
            state.value = "error"
            statusText.value = "当前设备 WebView 不可用，已使用传统引擎"
            onEngineError?.invoke("webview_unavailable")
        } else {
        wv.setBackgroundColor(Color.TRANSPARENT)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        }
        wv.addJavascriptInterface(Bridge(), "DcwBridge")
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?, request: WebResourceRequest?
            ): WebResourceResponse? = intercept(request?.url?.path)
        }
        // 宿主页面从 assets 读取，用虚拟 origin 加载以支持同源 Worker
        val html = runCatching {
            appContext.assets.open("deepcw/dcw-host.html").bufferedReader().use { it.readText() }
        }.getOrNull() ?: "<html><body>host missing</body></html>"
        val loaded = runCatching {
            wv.loadDataWithBaseURL(
                "https://dcw.local/", html, "text/html", "utf-8", null
            )
        }.isSuccess
        if (!loaded) {
            runCatching { wv.destroy() }
            webView = null
            state.value = "error"
            statusText.value = "DeepCW 宿主页面加载失败，已使用传统引擎"
        } else {
            webView = wv
        }
        }
    }

    private fun intercept(path: String?): WebResourceResponse? {
        if (path == null) return null
        val p = path.removePrefix("/")
        if (!p.startsWith("deepcw/")) return null
        val assetPath = p
        return try {
            val stream = appContext.assets.open(assetPath)
            val mime = mimeOf(assetPath)
            WebResourceResponse(mime, "utf-8", stream)
        } catch (e: Exception) {
            null
        }
    }

    private fun mimeOf(path: String): String = when {
        path.endsWith(".wasm") -> "application/wasm"
        path.endsWith(".mjs") || path.endsWith(".js") -> "text/javascript"
        path.endsWith(".json") -> "application/json"
        path.endsWith(".onnx") -> "application/octet-stream"
        path.endsWith(".html") -> "text/html"
        path.endsWith(".md") -> "text/markdown"
        else -> "application/octet-stream"
    }

    /** 初始化引擎（加载 15MB 模型，首次较慢）；可重复调用 */
    fun init() {
        val wv = webView ?: return
        main.post {
            if (initialized) return@post
            initialized = true
            state.value = "loading"
            statusText.value = "DeepCW 模型加载中…"
            wv.evaluateJavascript("DcwHost.init();", null)
        }
    }

    /** 开启一次解码会话；sr 为输入 PCM 采样率（16k/48k 均可，引擎内部重采样） */
    fun start(sr: Int, cfgJson: String? = null) {
        main.post {
            pendingSr = sr
            if (cfgJson != null) pendingCfg = cfgJson
            if (state.value == "ready" || state.value == "running") {
                applyStart(sr, cfgJson)
            } else {
                init()
            }
        }
    }

    private fun applyStart(sr: Int, cfgJson: String?) {
        val wv = webView ?: return
        wv.evaluateJavascript("DcwHost.start($sr);", null)
        if (cfgJson != null) {
            wv.evaluateJavascript("DcwHost.cfg(${jsString(cfgJson)});", null)
        }
        state.value = "running"
        statusText.value = "DeepCW 解码中"
    }

    /** 送入 Int16 单声道 PCM（任意线程）；内部累积到约 128ms 再编码发送 */
    fun feedShorts(samples: ShortArray, sr: Int) {
        if (sr > 0) pendingSr = sr // 以实际流采样率为准（文件可能 44.1k/16k，SDR tap 非整 8k）
        synchronized(pcmLock) {
            var off = 0
            while (off < samples.size) {
                if (pcmCount >= pcmBuf.size) flushLocked(sr)
                val n = minOf(samples.size - off, pcmBuf.size - pcmCount)
                System.arraycopy(samples, off, pcmBuf, pcmCount, n)
                pcmCount += n
                off += n
                if (pcmCount >= ACCUM_SAMPLES) flushLocked(sr)
            }
        }
    }

    /** 送入归一化 Float PCM（文件/SDR tap），转 Int16 后走同一通道 */
    fun feedFloats(samples: FloatArray, sr: Int) {
        val shorts = ShortArray(samples.size) { i ->
            (samples[i].coerceIn(-1f, 1f) * 32768f).toInt().coerceIn(-32768, 32767).toShort()
        }
        feedShorts(shorts, sr)
    }

    private fun flushLocked(sr: Int) {
        if (pcmCount == 0) return
        val bytes = ByteArray(pcmCount * 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer().put(pcmBuf, 0, pcmCount)
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val count = pcmCount
        pcmCount = 0
        val wv = webView ?: return
        main.post {
            if (state.value == "running" || state.value == "ready") {
                wv.evaluateJavascript(
                    "DcwHost.feedB64(${jsString(b64)},$sr);", null
                )
            }
        }
    }

    /** 冲刷尾段；onDone 在引擎 flushed 回执后（或 8s 超时）回调，始终在主线程 */
    fun flush(onDone: (() -> Unit)? = null) {
        main.post {
            synchronized(pcmLock) { flushLocked(pendingSr.ifZero(16000)) }
            var id = -1
            if (onDone != null) {
                synchronized(flushLock) {
                    id = ++flushSeq
                    flushListeners[id] = onDone
                    val timeout = Runnable {
                        synchronized(flushLock) {
                            flushTimeouts.remove(id)
                            flushListeners.remove(id)?.invoke()
                        }
                    }
                    flushTimeouts[id] = timeout
                    main.postDelayed(timeout, FLUSH_TIMEOUT_MS)
                }
            }
            webView?.evaluateJavascript("DcwHost.flush();", null)
        }
    }

    /** 清空当前会话文本并复位（Worker 保留，不重新加载模型） */
    fun resetSession() {
        main.post {
            text.value = ""
            tentative.value = ""
            stat.value = ""
            webView?.evaluateJavascript("DcwHost.reset();", null)
            if (state.value == "running") state.value = "ready"
        }
    }

    fun clearText() {
        text.value = ""
        tentative.value = ""
    }

    fun setCfg(json: String) {
        val wv = webView ?: return
        main.post { wv.evaluateJavascript("DcwHost.cfg(${jsString(json)});", null) }
    }

    fun release() {
        val wv = webView ?: return
        main.post {
            runCatching { wv.stopLoading() }
            runCatching { wv.removeJavascriptInterface("DcwBridge") }
            runCatching { wv.destroy() }
        }
    }

    private fun jsString(s: String): String {
        val sb = StringBuilder(s.length + 2)
        sb.append('\'')
        for (ch in s) {
            when (ch) {
                '\\', '\'', '\n', '\r' -> sb.append('\\').append(ch)
                else -> sb.append(ch)
            }
        }
        sb.append('\'')
        return sb.toString()
    }

    private fun Int.ifZero(fallback: Int) = if (this == 0) fallback else this

    /** JS → Kotlin 回调桥（方法在 WebView binder 线程被调用） */
    private inner class Bridge {
        @JavascriptInterface
        fun onReady(ms: String) {
            main.post {
                state.value = "ready"
                statusText.value = "DeepCW 就绪（${ms}ms）"
                error.value = null
                val sr = pendingSr
                val cfg = pendingCfg
                if (sr > 0) applyStart(sr, cfg)
            }
        }

        @JavascriptInterface
        fun onCommit(t: String) {
            main.post {
                if (t.isNotEmpty()) {
                    text.value = text.value + t
                    if (!text.value.endsWith(" ")) text.value += " "
                }
            }
        }

        @JavascriptInterface
        fun onTentative(t: String) {
            main.post { tentative.value = t }
        }

        @JavascriptInterface
        fun onStat(payload: String) {
            main.post {
                val parts = payload.split('|')
                stat.value = if (parts.size >= 3) {
                    "帧${parts.getOrNull(0) ?: 0} · ${parts.getOrNull(1) ?: 0}ms · 待解${parts.getOrNull(2) ?: 0}s"
                } else payload
            }
        }

        @JavascriptInterface
        fun onFlushed() {
            main.post {
                synchronized(flushLock) {
                    // 取最早未完成的一次 flush（Worker 按序回执）
                    val id = flushListeners.keys.sorted().firstOrNull() ?: return@post
                    val cb = flushListeners.remove(id)
                    flushTimeouts.remove(id)?.let { main.removeCallbacks(it) }
                    cb?.invoke()
                }
            }
        }

        @JavascriptInterface
        fun onError(where: String, msg: String) {
            main.post {
                val full = "$where: $msg"
                error.value = full
                if (where == "init") {
                    // 允许用户再次选择 DeepCW 时重新加载模型（init 门控复位）
                    initialized = false
                    state.value = "error"
                    statusText.value = "DeepCW 不可用，已回退传统引擎"
                } else {
                    statusText.value = "DeepCW 错误：$full"
                }
                onEngineError?.invoke(full)
            }
        }
    }

    companion object {
        // 约 128ms@16kHz；缓冲数组按双倍上限
        private const val ACCUM_SAMPLES = 2048
        private const val FLUSH_TIMEOUT_MS = 8000L
    }
}
