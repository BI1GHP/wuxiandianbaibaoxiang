package com.wc.cwtrainer.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import android.util.Log
import com.wc.cwtrainer.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 双源自动更新模块：GitHub + Gitee
 *
 * 查询顺序：Gitee 网页端 → GitHub Releases API。
 * Gitee 匿名 API 已全面 403（2026 年起必须带 token），改为请求网页端
 * /releases/latest 并跟随 302 重定向，从最终 URL 里解析最新 tag；
 * 附件下载走网页直链（releases/download/{tag}/{name}），同样无需登录。
 * 国内网络 GitHub 不通时自动用 Gitee，延迟 < 3s（connectTimeout=2s）。
 *
 * 发版约定：
 * - GitHub / Gitee 均发 Release + 上传 .apk asset
 * - tag_name 格式统一 "V主.次"（如 V2.06, V2.07）
 * - Gitee APK 附件名随版本命名（当前为 "蛤蟆HAM宝典_{tag}.apk"）；
 *   网页探测拿不到资产列表时按当前名和历史名依次探测，避免改名后 404。
 */
object UpdateManager {

    /** 由 MainActivity 注入，用于读取用户配置的同步服务器（自有更新接口） */
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private const val TAG = "UpdateManager"
    private const val OWNER = "BI1GHP"
    private const val REPO = "wuxiandianbaibaoxiang"

    // 双源：GitHub / Gitee 均优先用 Releases API（匿名可访问）拿真实资产直链
    private const val GITHUB_RELEASES = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"
    private const val GITEE_API_LATEST = "https://gitee.com/api/v5/repos/$OWNER/$REPO/releases/latest"
    private const val GITEE_LATEST_WEB = "https://gitee.com/$OWNER/$REPO/releases/latest"

    data class ReleaseInfo(
        val versionName: String,
        val versionCode: Int,
        val htmlUrl: String,
        val apkUrl: String?,
        val apkSizeBytes: Long,
        val body: String,
        val source: String   // "GitHub" / "Gitee" — 让用户知道从哪更的
    )

    data class UpdateResult(
        val hasUpdate: Boolean,
        val info: ReleaseInfo? = null,
        val error: String? = null
    )

    private data class Parsed(
        val tag: String, val htmlUrl: String, val body: String,
        val apkUrl: String?, val apkSize: Long
    )

    suspend fun checkUpdate(currentCode: Int): UpdateResult = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        val candidates = mutableListOf<ReleaseInfo>()

        // 查询顺序：Gitee 网页端 → GitHub
        // 国内 Gitee 稳定 (<0.3s)，GitHub 常超时 2.5s 白等；
        // 两个源结果统一收集后取 versionCode 最大者，不会因顺序丢新

        // —— 0. 自有更新接口（统一下载链接，后台可切换最新版/强制更新）——
        try {
            fetchOwnServer()?.let { parsed ->
                val code = parseVersionCode(parsed.tag)
                if (code > 0 && parsed.apkUrl != null) {
                    candidates += ReleaseInfo(
                        versionName = parsed.tag, versionCode = code,
                        htmlUrl = parsed.htmlUrl, apkUrl = parsed.apkUrl,
                        apkSizeBytes = parsed.apkSize, body = parsed.body, source = "官网"
                    )
                    Log.d(TAG, "own server hit: ${parsed.tag}, code=$code")
                }
            }
        } catch (e: Exception) {
            errors.add("官网: ${e.message}")
        }

        // —— 1. Gitee 网页端（首选；匿名 API 已 403，跟随 302 拿 tag）——
        try {
            fetchGitee()?.let { parsed ->
                val code = parseVersionCode(parsed.tag)
                if (code > 0 && parsed.apkUrl != null) {
                    candidates += ReleaseInfo(
                        versionName = parsed.tag, versionCode = code,
                        htmlUrl = parsed.htmlUrl, apkUrl = parsed.apkUrl,
                        apkSizeBytes = parsed.apkSize, body = parsed.body, source = "Gitee"
                    )
                    Log.d(TAG, "Gitee hit: ${parsed.tag}, code=$code")
                }
            }
        } catch (e: Exception) {
            errors.add("Gitee: ${e.message}")
        }

        // —— 2. GitHub（仅海外或 Gitee 完全不通时才会命中）——
        try {
            fetchGitHub()?.let { parsed ->
                val code = parseVersionCode(parsed.tag)
                if (code > 0 && parsed.apkUrl != null) {
                    candidates += ReleaseInfo(
                        versionName = parsed.tag, versionCode = code,
                        htmlUrl = parsed.htmlUrl, apkUrl = parsed.apkUrl,
                        apkSizeBytes = parsed.apkSize, body = parsed.body, source = "GitHub"
                    )
                    Log.d(TAG, "GitHub hit: ${parsed.tag}, code=$code")
                }
            }
        } catch (e: Exception) {
            errors.add("GitHub: ${e.message}")
            Log.w(TAG, "GitHub failed", e)
        }

        if (candidates.isEmpty()) {
            return@withContext UpdateResult(false,
                error = errors.joinToString(" | ").ifBlank { "无 Release 信息" })
        }

        val best = candidates.maxByOrNull { it.versionCode }!!
        Log.d(TAG, "best source=${best.source} tag=${best.versionName} " +
            "code=${best.versionCode} cur=$currentCode")
        // 双保险：版本名与本机完全一致时视为最新，避免历史版本码编码差异误报
        val sameName = best.versionName.trim().equals(BuildConfig.VERSION_NAME.trim(), ignoreCase = true)
        UpdateResult(best.versionCode > currentCode && !sameName, info = best)
    }

    // ================== 自有更新接口 ==================

    /** 后台 /api/app/latest 返回：{ok,versionCode,versionName,apkUrl,size,notes,force} */
    private fun fetchOwnServer(): Parsed? {
        val base = appContext?.getSharedPreferences("wc_account", Context.MODE_PRIVATE)
            ?.getString("server", null)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_SYNC_SERVER
        val json = httpGet(base.trimEnd('/') + "/api/app/latest", accept = "application/json", timeout = 3000)
        val root = JSONObject(json)
        if (!root.optBoolean("ok", true)) return null
        val versionName = root.optString("versionName", "")
        val apkUrl = root.optString("apkUrl", "")
        if (versionName.isBlank() || apkUrl.isBlank()) return null
        return Parsed(
            tag = versionName,
            htmlUrl = root.optString("htmlUrl", apkUrl),
            body = root.optString("notes", ""),
            apkUrl = apkUrl,
            apkSize = root.optLong("size", 0L)
        )
    }

    // ================== 两个 source 的 fetch 函数 ==================

    private fun httpGet(urlStr: String, accept: String = "*/*", timeout: Int = 2500): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeout
            readTimeout = timeout
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "wc-trainer")
        }
        val code = conn.responseCode
        if (code != 200) throw Exception("HTTP $code")
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    /** GitHub 官方 Releases API */
    private fun fetchGitHub(): Parsed? {
        val json = httpGet(GITHUB_RELEASES, accept = "application/vnd.github+json")
        val root = JSONObject(json)
        val tag = root.optString("tag_name", "")
        if (tag.isBlank()) return null
        return Parsed(
            tag = tag,
            htmlUrl = root.optString("html_url", ""),
            body = root.optString("body", ""),
            apkUrl = findApkGitHub(root.optJSONArray("assets")),
            apkSize = findApkSizeGitHub(root.optJSONArray("assets"))
        )
    }

    private fun findApkGitHub(assets: JSONArray?): String? {
        if (assets == null) return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk", true)) {
                val url = a.optString("browser_download_url")
                if (url.isNotBlank()) return url
            }
        }
        return null
    }

    private fun findApkSizeGitHub(assets: JSONArray?): Long {
        if (assets == null) return 0L
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name", "").endsWith(".apk", true)) {
                return a.optLong("size", 0L)
            }
        }
        return 0L
    }

    /**
     * Gitee 最新 Release。
     * 优先用匿名 Releases API 取实际 APK 资产直链：附件名由每次发版决定，
     * 硬编码文件名一旦改名就会 404，附件名随发版变化。
     * API 不可用时退回网页 /releases/latest 解析 tag，再按当前/旧两套命名探测。
     */
    private fun fetchGitee(): Parsed? {
        try {
            val json = httpGet(GITEE_API_LATEST, timeout = 4000)
            val root = JSONObject(json)
            val tag = root.optString("tag_name", "")
            val apkUrl = findApkGitHub(root.optJSONArray("assets"))
            if (tag.isNotBlank() && apkUrl != null) {
                return Parsed(
                    tag = tag,
                    htmlUrl = root.optString(
                        "html_url", "https://gitee.com/$OWNER/$REPO/releases/tag/$tag"
                    ),
                    body = root.optString("body", ""),
                    apkUrl = apkUrl,
                    apkSize = findApkSizeGitHub(root.optJSONArray("assets"))
                )
            }
        } catch (_: Exception) {
            // 匿名 API 被限流/不可用时继续走网页兜底
        }

        val conn = (URL(GITEE_LATEST_WEB).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2500
            readTimeout = 2500
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "wc-trainer")
        }
        val code = conn.responseCode
        if (code != 200) throw Exception("HTTP $code")
        val finalUrl = conn.url.toString()
        conn.disconnect()
        val tag = Regex("/releases/tag/([^/?#]+)").find(finalUrl)
            ?.groupValues?.get(1) ?: return null

        // API 不可用时的网页兜底：依次探测多种附件命名，取第一个 HEAD 命中的。
        // 发版命名历史不统一：V3.1.20 用 tag 全名，V3.2.x 用去零后的 versionName，
        // 早期还用 CW练考通 / CW百宝箱 前缀；全部覆盖避免 404。
        val tagVariants = buildList {
            add(tag)
            val parts = tag.split(".")
            if (parts.size == 3) {
                var last = parts[2].trimEnd('0')
                if (last.isEmpty()) last = "0"   // V3.2.00 → V3.2.0
                add("${parts[0]}.${parts[1]}.$last")
            }
        }.distinct()
        val nameCandidates = listOf("蛤蟆HAM宝典", "CW练考通", "CW百宝箱")
            .flatMap { p -> tagVariants.map { "${p}_${it}.apk" } }
        for (name in nameCandidates) {
            val url = "https://gitee.com/$OWNER/$REPO/releases/download/$tag/" +
                Uri.encode(name)
            if (headExists(url)) {
                return Parsed(
                    tag = tag,
                    htmlUrl = finalUrl,
                    body = "",
                    apkUrl = url,
                    apkSize = headSize(url).coerceAtLeast(0L)
                )
            }
        }
        return null
    }

    /** HEAD 探测附件是否存在（跟随重定向，2xx 即视为存在） */
    private fun headExists(urlStr: String): Boolean = try {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2500
            readTimeout = 2500
            requestMethod = "HEAD"
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "wc-trainer")
        }
        val ok = conn.responseCode in 200..299
        conn.disconnect()
        ok
    } catch (_: Exception) {
        false
    }

    /** HEAD 取附件大小，失败返回 0（网页直链支持 HEAD） */
    private fun headSize(urlStr: String): Long = try {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2500
            readTimeout = 2500
            requestMethod = "HEAD"
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "wc-trainer")
        }
        val len = if (conn.responseCode == 200) conn.contentLengthLong else 0L
        conn.disconnect()
        len
    } catch (_: Exception) {
        0L
    }

    // ================== 版本号解析 ==================

    /**
     * tag_name → 数字版本码，与 versionCode 编码规则保持一致：
     * 三段式 = 主×1000 + 次×100 + 修订（V3.5.3 → 3503，V3.1.20 → 3120）；
     * 两段式历史 tag = 主×100 + 次（V1.01 → 101）；
     * 单段直接取值。
     *
     * 旧实现按“数字串”整体补零（V3.5.3 → 3530），会把已是最新的版本判成更新，
     * 导致 APP 启动后反复弹更新提示。
     */
    private fun parseVersionCode(tag: String): Int {
        val nums = tag.split(Regex("[^0-9]+"))
            .filter { it.isNotBlank() }
            .map { it.toIntOrNull() ?: 0 }
        if (nums.isEmpty()) return 0
        return when {
            nums.size >= 3 -> nums[0] * 1000 + nums[1] * 100 + nums[2].coerceIn(0, 99)
            nums.size == 2 -> nums[0] * 100 + nums[1].coerceIn(0, 99)
            else -> nums[0]
        }
    }

    // ================== 应用级更新流程状态 ==================
    // 检查/下载跑在应用级作用域：离开设置页、重组或返回都不会被取消。
    // 之前下载写在 LaunchedEffect 里，Composable 退出时协程被取消，界面上报
    // TimeoutCancellationException: The coroutine scope left the composition。

    data class Flow(
        val status: String = "idle",   // idle/checking/new/downloading/installing/need_perm/up_to_date/error
        val message: String = "🔄 点击检查更新",
        val newVersion: String? = null,
        val apkUrl: String? = null,
        val source: String? = null,
        val apkSizeBytes: Long = 0L,
        val body: String = "",         // Release 说明（更新内容），弹窗展示
        val progress: Float = -1f      // 下载进度 0..1；-1 表示无进度（总长未知或未在下载）
    )

    /**
     * 把 Release 说明里的 Markdown 片段整理成弹窗可直接显示的纯文本：
     * 去掉标题井号、图片、链接地址，列表项换成中文圆点。
     */
    fun displayNotes(raw: String): String {
        if (raw.isBlank()) return ""
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("![") }
            .joinToString("\n") { line ->
                val cleaned = line
                    .replace(Regex("!\\[[^]]*]\\([^)]*\\)"), "")
                    .replace(Regex("\\[([^]]+)]\\([^)]*\\)"), "\$1")
                    .replace("**", "")
                    .replace("`", "")
                    .trimStart('#', ' ')
                    .trim()
                when {
                    cleaned.startsWith("- ") -> "· " + cleaned.drop(2).trim()
                    cleaned.startsWith("* ") -> "· " + cleaned.drop(2).trim()
                    else -> cleaned
                }
            }
            .take(2000)
    }

    private val workScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _flow = MutableStateFlow(Flow())
    val flow: StateFlow<Flow> = _flow

    fun checkUpdateAsync(currentCode: Int) {
        if (_flow.value.status == "checking") return
        _flow.value = _flow.value.copy(status = "checking", message = "⏳ 检查中…")
        workScope.launch {
            val result = checkUpdate(currentCode)
            val info = result.info
            _flow.value = when {
                result.hasUpdate && info != null -> Flow(
                    status = "new",
                    message = "⬇ 发现 ${info.versionName}（%.1f MB · ${info.source}），点击下载"
                        .format(info.apkSizeBytes / 1024.0 / 1024.0),
                    newVersion = info.versionName,
                    apkUrl = info.apkUrl,
                    source = info.source,
                    apkSizeBytes = info.apkSizeBytes,
                    body = info.body
                )
                result.error != null -> _flow.value.copy(status = "error", message = "❌ ${result.error}")
                else -> _flow.value.copy(status = "up_to_date", message = "✅ 已是最新版本（源: ${info?.source ?: "-"}）")
            }
        }
    }

    fun downloadAndInstallAsync(context: Context) {
        val url = _flow.value.apkUrl ?: return
        val status = _flow.value.status
        if (status == "downloading" || status == "installing") return
        _flow.value = _flow.value.copy(status = "downloading", message = "⏳ 下载中…", progress = 0f)
        workScope.launch {
            try {
                var lastPct = -1
                val file = downloadApk(context, url) { read, total ->
                    val pct = if (total > 0) (read * 100 / total).toInt() else -1
                    if (pct != lastPct) {
                        lastPct = pct
                        _flow.value = if (pct >= 0) {
                            _flow.value.copy(
                                progress = pct / 100f,
                                // 注意 %% 是转义：字符串里有 format 占位符时，字面百分号必须写成 %%
                                message = "⏳ 下载中 $pct%%（%.1f/%.1f MB）"
                                    .format(read / 1048576.0, total / 1048576.0)
                            )
                        } else {
                            // 服务器没给总长：退化为只显示已下载量，进度条走不定态
                            _flow.value.copy(
                                progress = -1f,
                                message = "⏳ 下载中 %.1f MB…".format(read / 1048576.0)
                            )
                        }
                    }
                }
                _flow.value = _flow.value.copy(status = "installing", message = "📦 正在安装…", progress = 1f)
                Telemetry.updateDownloaded(context, _flow.value.newVersion ?: "")
                if (canInstallUnknownApp(context)) {
                    installApk(context, file)
                    // 回到可点击态，避免安装器返回后按钮一直停在 installing
                    _flow.value = _flow.value.copy(status = "idle", message = "📦 已启动安装器", progress = -1f)
                } else {
                    requestInstallPermission(context)
                    _flow.value = _flow.value.copy(status = "need_perm", message = "⚠ 请允许安装未知应用，然后重新点击", progress = -1f)
                }
            } catch (e: Exception) {
                // 带异常类型便于定位：ConnectException / SocketTimeoutException / SSLException 等
                _flow.value = _flow.value.copy(status = "error", message = "❌ 下载失败：${e.javaClass.simpleName}: ${e.message}", progress = -1f)
            }
        }
    }

    // ================== 下载 + 安装 ==================

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        onProgress: (readBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        // 手动跟随重定向（Gitee 会 302 两次到 foruda CDN，部分机型自动跟随不可靠）
        var url = apkUrl
        var conn: HttpURLConnection
        var redirects = 0
        while (true) {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = false   // 手动处理，避免跨域自动跟随的坑
                setRequestProperty("User-Agent", "wc-trainer")
            }
            when (conn.responseCode) {
                in 200..299 -> break
                HttpURLConnection.HTTP_MOVED_PERM,
                HttpURLConnection.HTTP_MOVED_TEMP,
                HttpURLConnection.HTTP_SEE_OTHER,
                307, 308 -> {
                    val loc = conn.getHeaderField("Location")
                        ?: throw Exception("HTTP ${conn.responseCode} 无跳转地址")
                    conn.disconnect()
                    url = URL(URL(url), loc).toString()   // 支持相对路径跳转
                    if (++redirects > 5) throw Exception("重定向次数过多")
                }
                else -> throw Exception("HTTP ${conn.responseCode}")
            }
        }

        val downloadsDir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "updates")
        } else {
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "hama-updates")
        }
        if (!downloadsDir.exists()) downloadsDir.mkdirs()

        val versionTag = (_flow.value.newVersion ?: "update").replace("/", "_")
        val apkFile = File(downloadsDir, "蛤蟆HAM宝典_$versionTag.apk")
        if (apkFile.exists()) apkFile.delete()

        // 总长用于进度显示；服务器不给 Content-Length 时为 -1，上层退化为不定态进度
        val totalBytes = conn.contentLengthLong
        var readBytes = 0L
        onProgress(0L, totalBytes)
        conn.inputStream.use { input ->
            FileOutputStream(apkFile).use { output ->
                val buffer = ByteArray(16384)
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    output.write(buffer, 0, read)
                    readBytes += read
                    onProgress(readBytes, totalBytes)
                }
                output.flush()
            }
        }
        conn.disconnect()

        // 校验文件完整性：APK 是 ZIP，必须以 PK 头开头
        val magic = apkFile.inputStream().use { it.read().toByte() to it.read().toByte() }
        if (apkFile.length() < 1024 * 1024 || magic != (0x50.toByte() to 0x4B.toByte())) {
            apkFile.delete()
            throw Exception("下载文件无效（${apkFile.length()} 字节）")
        }
        apkFile
    }

    fun installApk(context: Context, apkFile: File) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            } else {
                Uri.fromFile(apkFile)
            }
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    fun requestInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (context.packageManager.canRequestPackageInstalls()) return
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun canInstallUnknownApp(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else true
}
