package com.wc.cwtrainer.core

import android.content.Context

/**
 * 功能停留 / 有效使用时长追踪（进程内单例，随 APP 生命周期结算）。
 *
 * 口径：
 *  - 停留时长 = 进入功能到离开（切页/退后台）的墙钟跨度；
 *  - 有效时长 = 前台且 30 秒内有触摸/按键交互时，每 10 秒累计一次；
 *    纯挂起、无操作的时间不计入有效时长。
 * 由 MainActivity 的生命周期与触摸事件驱动，[tick] 在守护线程周期调用。
 */
object UsageTracker {

    private const val IDLE_MS = 30_000L
    private const val TICK_MS = 10_000L

    @Volatile private var lastInteract = 0L
    @Volatile private var paused = false

    @Volatile private var feature: String? = null
    @Volatile private var featureStart = 0L
    @Volatile private var featureActive = 0L

    @Volatile private var sessionStart = 0L
    @Volatile private var sessionActive = 0L

    fun touch() {
        lastInteract = System.currentTimeMillis()
    }

    fun startSession() {
        paused = false
        val now = System.currentTimeMillis()
        if (sessionStart == 0L) {
            sessionStart = now
            sessionActive = 0L
        }
        touch()
    }

    /** 退到后台：结算会话与当前功能，并暂停计时 */
    fun endSession(context: Context) {
        if (!paused) {
            flushFeature(context)
            val now = System.currentTimeMillis()
            if (sessionStart > 0L && now - sessionStart >= 3_000L) {
                Telemetry.sessionEnd(context, now - sessionStart, sessionActive)
            }
            sessionStart = 0L
            sessionActive = 0L
            paused = true
        }
    }

    /** 前台轮询：仅在活跃交互时累计有效时长 */
    fun tick(context: Context) {
        if (paused) return
        val now = System.currentTimeMillis()
        if (now - lastInteract > IDLE_MS) return
        sessionActive += TICK_MS
        if (feature != null) featureActive += TICK_MS
    }

    /** 切换功能：先结算上一个功能（停留/有效），再打开新功能 */
    fun openFeature(context: Context, name: String?) {
        flushFeature(context)
        if (name.isNullOrBlank()) return
        feature = name
        featureStart = System.currentTimeMillis()
        featureActive = 0L
        Telemetry.featureOpen(context, name)
    }

    private fun flushFeature(context: Context) {
        val name = feature ?: return
        val now = System.currentTimeMillis()
        Telemetry.featureClose(context, name, now - featureStart, featureActive)
        feature = null
        featureStart = 0L
        featureActive = 0L
    }

    /** 启动后台计时线程（daemon，不阻止进程退出） */
    fun startTicker(context: Context) {
        val appContext = context.applicationContext
        Thread({
            while (true) {
                try {
                    Thread.sleep(TICK_MS)
                    tick(appContext)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }, "wc-usage").apply { isDaemon = true }.start()
    }
}
