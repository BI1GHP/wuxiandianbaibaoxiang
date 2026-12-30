package com.wc.cwtrainer

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.wc.cwtrainer.BuildConfig

/**
 * 动态启动页：本地 assets/splash/index.html 播放开机动画，
 * 点「进入宝典」或倒计时结束通过 Android.finishSplash() 通知进入 MainActivity。
 */
class SplashActivity : ComponentActivity() {

    private var finished = false
    private var web: WebView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val fallback = Runnable { goMain() }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val coverColor = Color.parseColor("#F2BC5B")
        window.statusBarColor = coverColor
        window.navigationBarColor = coverColor

        val w = WebView(this)
        web = w
        w.setBackgroundColor(coverColor)
        w.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
        }
        w.webViewClient = object : WebViewClient() {
            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) goMain()
            }
        }
        w.addJavascriptInterface(object {
            @JavascriptInterface
            fun finishSplash() {
                runOnUiThread { goMain() }
            }

            /** 启动页版本号与 BuildConfig 同步，避免写死旧版本 */
            @JavascriptInterface
            fun getVersion(): String = BuildConfig.VERSION_NAME
        }, "Android")
        setContentView(w)
        w.loadUrl("file:///android_asset/splash/index.html")
        // 兜底：WebView 异常或页面未回调时自动进入首页，避免卡在启动页
        handler.postDelayed(fallback, 9000)
    }

    private fun goMain() {
        if (finished) return
        finished = true
        handler.removeCallbacks(fallback)
        startActivity(Intent(this, MainActivity::class.java))
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacks(fallback)
        web?.removeJavascriptInterface("Android")
        web?.destroy()
        web = null
        super.onDestroy()
    }
}
