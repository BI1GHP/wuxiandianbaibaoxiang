package com.wc.cwtrainer.core

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.wc.cwtrainer.MainActivity
import java.time.ZonedDateTime

/**
 * 卫星过境提醒。
 *
 * APP 内没有 TLE 与算轨能力，无法离线算出精确过境时刻，
 * 因此这里只做「本地每日定时通知」：到点提醒用户去卫星页看当晚预报。
 * 时间存在 SharedPreferences（-1 表示关闭），重启后由开机广播补排。
 */
object SatelliteReminder {

    private const val PREFS = "wc_trainer"
    private const val KEY_HOUR = "satRemindHour"
    private const val KEY_MINUTE = "satRemindMinute"
    private const val REQUEST_CODE = 3001

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 提醒小时；-1 表示未开启 */
    fun hour(ctx: Context): Int = sp(ctx).getInt(KEY_HOUR, -1)

    fun minute(ctx: Context): Int = sp(ctx).getInt(KEY_MINUTE, 0)

    fun isEnabled(ctx: Context): Boolean = hour(ctx) >= 0

    /** 设置每日提醒时间并立即排程 */
    fun set(ctx: Context, hour: Int, minute: Int) {
        sp(ctx).edit().putInt(KEY_HOUR, hour).putInt(KEY_MINUTE, minute).apply()
        schedule(ctx, hour, minute)
    }

    /** 关闭提醒并撤销已有排程 */
    fun disable(ctx: Context) {
        val old = hour(ctx)
        val oldMinute = minute(ctx)
        sp(ctx).edit().putInt(KEY_HOUR, -1).putInt(KEY_MINUTE, 0).apply()
        if (old >= 0) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            am.cancel(pending(ctx, old, oldMinute))
        }
    }

    /** 应用启动或开机后补排一次，避免系统回收后提醒静默失效 */
    fun reschedule(ctx: Context) {
        val h = hour(ctx)
        if (h < 0) return
        schedule(ctx, h, minute(ctx))
    }

    private fun schedule(ctx: Context, hour: Int, minute: Int) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pending(ctx, hour, minute)
        val now = ZonedDateTime.now()
        var next = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        am.cancel(pi)
        // 用非精确重复闹钟，避免 Android 12+ 精确闹钟权限问题
        am.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            next.toInstant().toEpochMilli(),
            AlarmManager.INTERVAL_DAY,
            pi
        )
    }

    private fun pending(ctx: Context, hour: Int, minute: Int): PendingIntent {
        val intent = Intent(ctx, SatelliteReminderReceiver::class.java).apply {
            action = SatelliteReminderReceiver.ACTION_REMIND
            putExtra("hour", hour)
            putExtra("minute", minute)
        }
        return PendingIntent.getBroadcast(
            ctx,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

/** 接收每日提醒与开机广播：发通知或补排闹钟 */
class SatelliteReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> SatelliteReminder.reschedule(context)
            ACTION_REMIND -> notifyPass(context)
        }
    }

    private fun notifyPass(ctx: Context) {
        // Android 13+ 未授予通知权限时直接跳过，不影响 App 其它功能
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "卫星过境提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "每日固定时间提醒查看业余卫星过境预报"
            }
        )
        val open = Intent(ctx, MainActivity::class.java).apply {
            putExtra("screen", "SATELLITE")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            ctx,
            NOTIFICATION_ID,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("该看过境了")
            .setContentText("打开卫星追踪，查看今晚的过境时刻与仰角")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }

    companion object {
        const val ACTION_REMIND = "com.wc.cwtrainer.action.SAT_REMIND"
        private const val CHANNEL_ID = "sat_remind"
        private const val NOTIFICATION_ID = 3002
    }
}
