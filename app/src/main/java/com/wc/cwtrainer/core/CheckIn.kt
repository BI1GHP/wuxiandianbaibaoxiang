package com.wc.cwtrainer.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.time.LocalDate

/**
 * 每日签到：本地记录每天领取的积分，连续签到逐日递增，断签后从基础分重新计算。
 * 签到积分计入训练积分余额，可在皮肤商店兑换皮肤。
 */
class CheckInStore(context: Context) {

    private val sp = context.getSharedPreferences("wc_checkin", Context.MODE_PRIVATE)

    /** 日期（yyyy-MM-dd）→ 当日获得的签到积分 */
    var records by mutableStateOf(load())
        private set

    /** 累计签到积分 */
    val totalPoints: Int get() = records.values.sum()

    fun isCheckedInToday(): Boolean = records.containsKey(LocalDate.now().toString())

    /** 今日已签到则返回今日所得，否则返回 0 */
    fun pointsOfToday(): Int = records[LocalDate.now().toString()] ?: 0

    /** 连续签到天数：今天还没签时从昨天往前算 */
    fun currentStreak(): Int {
        var day = LocalDate.now()
        if (!records.containsKey(day.toString())) day = day.minusDays(1)
        var n = 0
        while (records.containsKey(day.toString())) {
            n++
            day = day.minusDays(1)
        }
        return n
    }

    /** 今天签到可获得的积分；已签到时返回实际所得 */
    fun nextReward(): Int =
        if (isCheckedInToday()) pointsOfToday() else rewardFor(currentStreak() + 1)

    /** 执行签到，返回获得的积分；今日已签到返回 0 */
    fun checkIn(): Int {
        val today = LocalDate.now().toString()
        if (records.containsKey(today)) return 0
        val got = rewardFor(currentStreak() + 1)
        records = records + (today to got)
        save()
        return got
    }

    /** 指定月份已签到的日期（1..31） */
    fun checkedDaysOfMonth(year: Int, month: Int): Set<Int> {
        val prefix = "%04d-%02d-".format(year, month)
        return records.keys.asSequence()
            .filter { it.startsWith(prefix) }
            .mapNotNull { it.takeLast(2).toIntOrNull() }
            .toSet()
    }

    /** 指定月份获得的签到积分 */
    fun pointsOfMonth(year: Int, month: Int): Int {
        val prefix = "%04d-%02d-".format(year, month)
        return records.filterKeys { it.startsWith(prefix) }.values.sum()
    }

    fun reload() {
        records = load()
    }

    private fun save() {
        val obj = JSONObject()
        records.toSortedMap().forEach { (date, points) -> obj.put(date, points) }
        sp.edit().putString("records", obj.toString()).apply()
    }

    private fun load(): Map<String, Int> {
        val raw = sp.getString("records", null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            obj.keys().asSequence()
                .associate { key -> key to obj.optInt(key, 0) }
                .filterValues { it > 0 }
        }.getOrDefault(emptyMap())
    }

    companion object {
        private const val BASE_REWARD = 5
        private const val MAX_BONUS_DAYS = 5

        /** 连续第 day 天的签到积分：5 分起每天 +1，最高 10 分 */
        fun rewardFor(day: Int): Int =
            BASE_REWARD + (day - 1).coerceIn(0, MAX_BONUS_DAYS)
    }
}
