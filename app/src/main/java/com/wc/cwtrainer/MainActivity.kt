package com.wc.cwtrainer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wc.cwtrainer.core.AppPrefs
import com.wc.cwtrainer.core.CwAudio
import com.wc.cwtrainer.core.NoiseAudio
import com.wc.cwtrainer.core.RadioVoice
import com.wc.cwtrainer.core.SatelliteReminder
import com.wc.cwtrainer.core.VoiceBank
import com.wc.cwtrainer.core.VoiceSynth
import com.wc.cwtrainer.core.Sidetone
import com.wc.cwtrainer.core.UiSound
import com.wc.cwtrainer.core.UiSounds
import com.wc.cwtrainer.core.Speaker
import com.wc.cwtrainer.core.ExamManager
import com.wc.cwtrainer.core.MemberStore
import com.wc.cwtrainer.core.StatsStore
import com.wc.cwtrainer.core.Telemetry
import com.wc.cwtrainer.core.UsageTracker
import com.wc.cwtrainer.core.UpdateManager
import com.wc.cwtrainer.widget.CwWidgetProvider
import com.wc.cwtrainer.ui.BottomNav
import com.wc.cwtrainer.ui.MainTab
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain
import com.wc.cwtrainer.ui.WcTheme
import com.wc.cwtrainer.ui.screens.AccentScreen
import com.wc.cwtrainer.ui.screens.AccountScreen
import com.wc.cwtrainer.ui.screens.AccountWebScreen
import com.wc.cwtrainer.ui.screens.ContestScreen
import com.wc.cwtrainer.ui.screens.CallsignScreen
import com.wc.cwtrainer.ui.screens.CoachScreen
import com.wc.cwtrainer.ui.screens.CopyScreen
import com.wc.cwtrainer.ui.screens.ExamScreen
import com.wc.cwtrainer.ui.screens.HomeScreen
import com.wc.cwtrainer.ui.screens.LearnScreen
import com.wc.cwtrainer.ui.screens.MemberScreen
import com.wc.cwtrainer.ui.screens.MineScreen
import com.wc.cwtrainer.ui.screens.ProfileScreen
import com.wc.cwtrainer.ui.screens.OnboardingScreen
import com.wc.cwtrainer.ui.screens.AprsScreen
import com.wc.cwtrainer.ui.screens.RadioAprsScreen
import com.wc.cwtrainer.ui.screens.SatelliteScreen
import com.wc.cwtrainer.ui.screens.SolarScreen
import com.wc.cwtrainer.ui.screens.PropagationScreen
import com.wc.cwtrainer.ui.screens.SettingsScreen
import com.wc.cwtrainer.ui.screens.SkinStoreScreen
import com.wc.cwtrainer.ui.screens.SyncScreen
import com.wc.cwtrainer.ui.screens.ThemePreviewScreen
import com.wc.cwtrainer.ui.screens.ToolsScreen
import com.wc.cwtrainer.ui.screens.TranslatorScreen
import com.wc.cwtrainer.ui.screens.HandbookScreen
import com.wc.cwtrainer.ui.screens.HelpScreen
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    /** 捕获未处理崩溃堆栈到本机 SP，下次启动弹窗可复制（无 adb 时用于排查闪退） */
    private fun installCrashCapture() {
        val prefs = getSharedPreferences("crash_report", Context.MODE_PRIVATE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = java.io.StringWriter()
                throwable.printStackTrace(java.io.PrintWriter(sw))
                val tag = "time=${java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA
                ).format(java.util.Date())} thread=${thread.name}\n"
                prefs.edit().putString("last", tag + sw.toString().take(6000)).apply()
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            UsageTracker.touch()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        // 回到前台时刷新小组件上的码速与最高正确率
        CwWidgetProvider.refresh(this)
        UsageTracker.startSession()
    }

    override fun onStop() {
        super.onStop()
        // 结算本次会话（含功能停留与有效时长）
        UsageTracker.endSession(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashCapture()
        UpdateManager.init(this)
        SatelliteReminder.reschedule(this)
        Telemetry.onAppStart(this)
        UsageTracker.startTicker(this)
        // Android 13+ 通知权限：拒绝时仍可前台播放，只是通知栏不显示控制
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        setContent {
            // AppState 提到主题外层：主题选项变化时整个界面按新色板重组
            val app = remember { AppState(applicationContext) }
            DisposableEffect(Unit) {
                onDispose { app.shutdown() }
            }
            WcTheme(app.prefs.data.theme, app.prefs.data.fontScale) {
                // 小组件可带 screen 参数直达最近科目，冷启动时读取一次
                var screen by remember { mutableStateOf(screenFromIntent(intent)) }
                // 账号网页（修改密码 / 忘记密码）的参数与返回页
                var webTitle by remember { mutableStateOf("账号") }
                var webUrl by remember { mutableStateOf("") }
                var webReturn by remember { mutableStateOf(AppScreen.PROFILE) }

                // 功能使用埋点：进入/离开功能时上报打开、停留与有效时长（不含训练内容）
                LaunchedEffect(screen) {
                    val feature = when (screen) {
                        AppScreen.COPY -> "copy"
                        AppScreen.LEARN -> "learn"
                        AppScreen.CONTEST -> "contest"
                        AppScreen.ACCENT -> "accent"
                        AppScreen.COACH -> "coach"
                        AppScreen.TRANSLATOR -> "translator"
                        AppScreen.HANDBOOK -> "handbook"
                        AppScreen.EXAM -> "exam"
                        AppScreen.SATELLITE -> "satellite"
                        AppScreen.SOLAR -> "solar"
                        AppScreen.PROPAGATION -> "propagation"
                        AppScreen.APRS, AppScreen.RADIO_APRS -> "aprs"
                        AppScreen.CALLSIGN -> "callsign"
                        AppScreen.MEMBER -> "member"
                        AppScreen.PROFILE -> "profile"
                        AppScreen.ACCOUNT -> "account"
                        AppScreen.SETTINGS -> "settings"
                        AppScreen.SYNC -> "sync"
                        else -> null
                    }
                    UsageTracker.openFeature(this@MainActivity, feature)
                }

                // 动态启动页已由 SplashActivity 播放，进入首页后直接处理首启引导
                var onboarded by remember { mutableStateOf(app.prefs.data.onboarded) }

                // 页面切换时统一停掉所有声音源，避免串扰。
                // 注意：底噪（noise）不停——它由赛事页 DisposableEffect 全权管理。
                // 本协程体在 Compose 应用阶段之后才执行，若在这里停 noise，
                // 会把赛事页刚启动的底噪立刻掐掉（stop 在 start 之后跑）。
                LaunchedEffect(screen) {
                    // 记住最近一次训练科目，供首页「继续上次训练」使用
                    if (screen.isTraining) {
                        app.prefs.recordScreen(screen.name)
                    }
                    app.audio.stop()
                    app.voice.stop()
                    app.radio.stop()
                    app.voiceBank.stop()
                    app.speaker.stop()
                    app.sidetone.gated = false
                    app.sidetone.stop()
                }

                BackHandler(enabled = screen != AppScreen.HOME) {
                    screen = when (screen) {
                        AppScreen.TOOLS, AppScreen.MINE -> AppScreen.HOME
                        else -> parentOf(screen)
                    }
                }

                // 启动时自动检查更新一次（GitHub → Gitee 双源），有新版本弹窗询问
                val context = LocalContext.current
                LaunchedEffect(Unit) {
                    UpdateManager.checkUpdateAsync(BuildConfig.VERSION_CODE)
                }
                // 上次崩溃堆栈：弹窗展示并可复制，帮助无 adb 环境定位闪退
                val crashPrefs = remember {
                    context.getSharedPreferences("crash_report", Context.MODE_PRIVATE)
                }
                var crashLog by remember { mutableStateOf(crashPrefs.getString("last", null)) }
                if (crashLog != null) {
                    AlertDialog(
                        onDismissRequest = {
                            crashPrefs.edit().remove("last").apply()
                            crashLog = null
                        },
                        title = { Text("上次运行发生崩溃") },
                        text = {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                Text(
                                    text = crashLog ?: "",
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    color = TextDim
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                    as android.content.ClipboardManager
                                cm.setPrimaryClip(
                                    android.content.ClipData.newPlainText("crash", crashLog)
                                )
                                crashPrefs.edit().remove("last").apply()
                                crashLog = null
                            }) { Text("复制堆栈") }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                crashPrefs.edit().remove("last").apply()
                                crashLog = null
                            }) { Text("忽略") }
                        }
                    )
                }
                val updateFlow by UpdateManager.flow.collectAsState()
                var promptedVersion by remember { mutableStateOf<String?>(null) }
                val newVersion = updateFlow.newVersion
                val changeLog = remember(updateFlow.body) {
                    UpdateManager.displayNotes(updateFlow.body)
                }
                // 弹窗在下载/安装/出错期间保持打开，便于展示进度与重试
                val uStatus = updateFlow.status
                val showUpdateDialog = newVersion != null && newVersion != promptedVersion &&
                    !newVersion.equals(BuildConfig.VERSION_NAME, ignoreCase = true) &&
                    (uStatus == "new" || uStatus == "downloading" || uStatus == "installing" || uStatus == "error")
                if (showUpdateDialog && newVersion != null) {
                    val busy = uStatus == "downloading" || uStatus == "installing"
                    AlertDialog(
                        onDismissRequest = { promptedVersion = newVersion },
                        title = { Text("发现新版本 $newVersion") },
                        text = {
                            Column {
                                Text(
                                    text = "来源 ${updateFlow.source} · " +
                                        "%.1f MB".format(updateFlow.apkSizeBytes / 1048576.0),
                                    color = TextDim,
                                    fontSize = 12.sp
                                )
                                Spacer(Modifier.height(12.dp))
                                if (changeLog.isNotBlank()) {
                                    Text(
                                        text = "更新内容",
                                        color = TextMain,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Column(
                                        modifier = Modifier
                                            .heightIn(max = 240.dp)
                                            .verticalScroll(rememberScrollState())
                                    ) {
                                        Text(
                                            text = changeLog,
                                            color = TextMain,
                                            fontSize = 12.sp,
                                            lineHeight = 18.sp
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "暂无更新说明",
                                        color = TextDim,
                                        fontSize = 12.sp
                                    )
                                }
                                when (uStatus) {
                                    "downloading" -> {
                                        Spacer(Modifier.height(14.dp))
                                        if (updateFlow.progress >= 0f) {
                                            LinearProgressIndicator(
                                                progress = { updateFlow.progress },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                text = "下载中 ${(updateFlow.progress * 100).roundToInt()}%",
                                                color = TextDim,
                                                fontSize = 12.sp
                                            )
                                        } else {
                                            // 服务器未给总长：不定态进度条
                                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                            Spacer(Modifier.height(6.dp))
                                            Text(text = "下载中…", color = TextDim, fontSize = 12.sp)
                                        }
                                    }
                                    "installing" -> {
                                        Spacer(Modifier.height(14.dp))
                                        Text(
                                            text = "📦 下载完成，正在调起安装器…",
                                            color = TextMain,
                                            fontSize = 13.sp
                                        )
                                    }
                                    "error" -> {
                                        Spacer(Modifier.height(14.dp))
                                        Text(
                                            text = updateFlow.message,
                                            color = MaterialTheme.colorScheme.error,
                                            fontSize = 12.sp
                                        )
                                    }
                                    else -> {
                                        Spacer(Modifier.height(14.dp))
                                        Text(
                                            text = "是否立即下载并安装？",
                                            color = TextMain,
                                            fontSize = 13.sp
                                        )
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = { UpdateManager.downloadAndInstallAsync(context.applicationContext) },
                                enabled = !busy
                            ) {
                                Text(
                                    when (uStatus) {
                                        "downloading", "installing" -> "下载中…"
                                        "error" -> "重试下载"
                                        else -> "下载更新"
                                    }
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { promptedVersion = newVersion }) {
                                Text(if (busy) "后台下载" else "稍后")
                            }
                        }
                    )
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .systemBarsPadding()
                        ) {
                            Box(Modifier.weight(1f)) {
                                when (screen) {
                                    AppScreen.HOME -> HomeScreen(
                                        app,
                                        onOpen = { screen = it },
                                        onOpenWeb = { title, url ->
                                            webTitle = title
                                            webUrl = url
                                            webReturn = AppScreen.HOME
                                            screen = AppScreen.ACCOUNT_WEB
                                        }
                                    )
                                    AppScreen.TOOLS -> ToolsScreen(
                                        onOpen = { screen = it },
                                        onOpenWeb = { title, url ->
                                            webTitle = title
                                            webUrl = url
                                            webReturn = AppScreen.TOOLS
                                            screen = AppScreen.ACCOUNT_WEB
                                        }
                                    )
                                    AppScreen.MINE -> MineScreen(
                                        app = app,
                                        onOpenAccount = { screen = AppScreen.ACCOUNT },
                                        onOpenProfile = { screen = AppScreen.PROFILE },
                                        onOpenMember = { screen = AppScreen.MEMBER },
                                        onOpenSync = { screen = AppScreen.SYNC },
                                        onOpenCallsign = { screen = AppScreen.CALLSIGN },
                                        onOpenSettings = { screen = AppScreen.SETTINGS }
                                    )
                                    AppScreen.COPY -> CopyScreen(app) { screen = AppScreen.HOME }
                                    AppScreen.LEARN -> LearnScreen(app) { screen = AppScreen.HOME }
                                    AppScreen.CONTEST -> ContestScreen(app) { screen = AppScreen.HOME }
                                    AppScreen.ACCENT -> AccentScreen(app) { screen = AppScreen.HOME }
                                    AppScreen.COACH -> CoachScreen(
                                        app = app,
                                        onBack = { screen = AppScreen.HOME },
                                        onOpen = { screen = it }
                                    )
                                    AppScreen.TRANSLATOR -> TranslatorScreen(app) { screen = AppScreen.TOOLS }
                                    AppScreen.HANDBOOK -> HandbookScreen { screen = AppScreen.TOOLS }
                                    AppScreen.EXAM -> ExamScreen(app) { screen = AppScreen.TOOLS }
                                    AppScreen.SATELLITE -> SatelliteScreen { screen = AppScreen.TOOLS }
                                    AppScreen.SOLAR -> SolarScreen { screen = AppScreen.TOOLS }
                                    AppScreen.PROPAGATION -> PropagationScreen { screen = AppScreen.TOOLS }
                                    AppScreen.APRS -> AprsScreen(
                                        onBack = { screen = AppScreen.TOOLS },
                                        onOpenRadio = { screen = AppScreen.RADIO_APRS }
                                    )
                                    AppScreen.RADIO_APRS -> RadioAprsScreen { screen = AppScreen.TOOLS }
                                    AppScreen.SETTINGS -> SettingsScreen(
                                        app = app,
                                        onBack = { screen = AppScreen.MINE },
                                        onPreviewTheme = { screen = AppScreen.THEME_PREVIEW },
                                        onOpenSkins = { screen = AppScreen.SKIN_STORE },
                                        onOpenSync = { screen = AppScreen.SYNC },
                                        onOpenAccount = { screen = AppScreen.ACCOUNT },
                                        onOpenHelp = { screen = AppScreen.HELP }
                                    )
                                    AppScreen.HELP -> HelpScreen {
                                        screen = AppScreen.SETTINGS
                                    }
                                    AppScreen.THEME_PREVIEW -> ThemePreviewScreen(app) {
                                        screen = AppScreen.SETTINGS
                                    }
                                    AppScreen.SKIN_STORE -> SkinStoreScreen(app) {
                                        screen = AppScreen.SETTINGS
                                    }
                                    AppScreen.CALLSIGN -> CallsignScreen(app) {
                                        screen = AppScreen.MINE
                                    }
                                    AppScreen.SYNC -> SyncScreen(app) {
                                        screen = AppScreen.SETTINGS
                                    }
                                    AppScreen.ACCOUNT -> AccountScreen(
                                        app = app,
                                        onBack = { screen = AppScreen.MINE },
                                        onLoggedIn = { screen = AppScreen.PROFILE },
                                        onOpenForgot = {
                                            webTitle = "忘记密码"
                                            webUrl = "https://bi1ghp.com/cw-sync/forgot-password.html"
                                            webReturn = AppScreen.ACCOUNT
                                            screen = AppScreen.ACCOUNT_WEB
                                        }
                                    )
                                    AppScreen.PROFILE -> ProfileScreen(
                                        app = app,
                                        onBack = { screen = AppScreen.MINE },
                                        onOpenMember = { screen = AppScreen.MEMBER },
                                        onLoggedOut = { screen = AppScreen.MINE },
                                        onOpenChangePassword = { url ->
                                            webTitle = "修改密码"
                                            webUrl = url
                                            webReturn = AppScreen.PROFILE
                                            screen = AppScreen.ACCOUNT_WEB
                                        }
                                    )
                                    AppScreen.ACCOUNT_WEB -> AccountWebScreen(
                                        title = webTitle,
                                        url = webUrl,
                                        onBack = { screen = webReturn }
                                    )
                                    AppScreen.MEMBER -> MemberScreen(
                                        app = app,
                                        onBack = { screen = AppScreen.MINE },
                                        onOpenAccount = { screen = AppScreen.ACCOUNT },
                                        onOpenProfile = { screen = AppScreen.PROFILE }
                                    )
                                }
                            }
                            if (screen.isRoot) {
                                BottomNav(
                                    current = screen.tab,
                                    onSelect = { screen = it.root }
                                )
                            }
                        }
                    }

                    // 首启引导：启动页之后盖在界面上，完成后直接进入第一次训练
                    if (!onboarded) {
                        OnboardingScreen(app, onFinish = { target ->
                            onboarded = true
                            screen = target
                        })
                    }
                }
            }
        }
    }
}

class AppState(context: Context) {
    val appContext = context.applicationContext
    val prefs = AppPrefs(context)
    val stats = StatsStore(context)
    val member = MemberStore(context)
    val srs = com.wc.cwtrainer.core.SrsStore(context)
    val contestLog = com.wc.cwtrainer.core.ContestLogStore(context)
    val accent = com.wc.cwtrainer.core.AccentStore(context)
    val audio = CwAudio(context)
    val noise = NoiseAudio(context)
    val voice = VoiceSynth(context)
    val speaker = Speaker(context)
    val radio = RadioVoice(context, speaker)
    val voiceBank = VoiceBank(context)
    val sidetone = Sidetone(context)
    val exam = ExamManager(context)
    val uiSound = UiSound(context).also {
        UiSounds.enabled = prefs.data.uiSound
        UiSounds.attach(it)
    }

    fun shutdown() {
        uiSound.release()
        audio.stop()
        noise.stop()
        voice.stop()
        radio.stop()
        voiceBank.stop()
        sidetone.stop()
        speaker.shutdown()
    }
}

enum class AppScreen {
    HOME, COPY, LEARN, CONTEST, ACCENT, COACH, TRANSLATOR, HANDBOOK, EXAM, SETTINGS, THEME_PREVIEW, SKIN_STORE,
    CALLSIGN, SYNC, ACCOUNT, PROFILE, MEMBER, SATELLITE, SOLAR, PROPAGATION, APRS, RADIO_APRS, TOOLS, MINE, HELP,
    ACCOUNT_WEB
}

/** 底部导航的三个一级页面 */
private val AppScreen.isRoot: Boolean
    get() = this == AppScreen.HOME || this == AppScreen.TOOLS || this == AppScreen.MINE

private val AppScreen.isTraining: Boolean
    get() = when (this) {
        AppScreen.COPY, AppScreen.LEARN, AppScreen.CONTEST, AppScreen.ACCENT,
        AppScreen.COACH, AppScreen.TRANSLATOR, AppScreen.HANDBOOK, AppScreen.EXAM -> true
        else -> false
    }

/** 二级页面的返回目标：回到所属 Tab，而不是一律回首页 */
private fun parentOf(screen: AppScreen): AppScreen = when (screen) {
    AppScreen.COPY, AppScreen.LEARN, AppScreen.CONTEST,
    AppScreen.ACCENT, AppScreen.COACH -> AppScreen.HOME
    AppScreen.TRANSLATOR, AppScreen.HANDBOOK,
    AppScreen.EXAM, AppScreen.SATELLITE, AppScreen.SOLAR, AppScreen.PROPAGATION, AppScreen.APRS, AppScreen.RADIO_APRS -> AppScreen.TOOLS
    AppScreen.THEME_PREVIEW, AppScreen.SKIN_STORE, AppScreen.HELP -> AppScreen.SETTINGS
    AppScreen.ACCOUNT_WEB -> AppScreen.PROFILE
    else -> AppScreen.MINE
}

private val AppScreen.tab: MainTab
    get() = when (this) {
        AppScreen.TOOLS -> MainTab.TOOLS
        AppScreen.MINE, AppScreen.SETTINGS, AppScreen.SYNC, AppScreen.ACCOUNT,
        AppScreen.PROFILE, AppScreen.MEMBER, AppScreen.CALLSIGN,
        AppScreen.THEME_PREVIEW, AppScreen.SKIN_STORE, AppScreen.HELP -> MainTab.MINE
        else -> MainTab.TRAIN
    }

private val MainTab.root: AppScreen
    get() = when (this) {
        MainTab.TRAIN -> AppScreen.HOME
        MainTab.TOOLS -> AppScreen.TOOLS
        MainTab.MINE -> AppScreen.MINE
    }

/** 从小组件 Intent 解析目标页，非法值回落首页 */
private fun screenFromIntent(intent: android.content.Intent?): AppScreen {
    val name = intent?.getStringExtra("screen") ?: return AppScreen.HOME
    return runCatching { AppScreen.valueOf(name) }.getOrDefault(AppScreen.HOME)
}
