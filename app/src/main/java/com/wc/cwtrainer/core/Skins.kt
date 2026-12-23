package com.wc.cwtrainer.core

/** 皮肤商店条目：主题、名称、卖点、兑换所需训练积分 */
data class SkinInfo(
    val mode: ThemeMode,
    val name: String,
    val tagline: String,
    val cost: Int
)

val Skins = listOf(
    SkinInfo(ThemeMode.FROG, "蛤蟆电台", "默认主题 · 琥珀纸感 · 蛙绿电台橙", 0),
    SkinInfo(ThemeMode.SPACE, "深空科技", "深空玻璃 · 青蓝辉光", 0),
    SkinInfo(ThemeMode.FIELD, "野战电台", "军规金属面板 · 琥珀 LED", 200),
    SkinInfo(ThemeMode.CREAM, "奶油手帐", "纸感珊瑚 · 柔美主题", 200),
    SkinInfo(ThemeMode.OLIVE, "丛林军绿", "哑光军绿 · 野战电台", 300),
    SkinInfo(ThemeMode.SAND, "沙漠黄沙", "暖沙面板 · 强光可读", 600),
    SkinInfo(ThemeMode.OCEAN, "深海蓝调", "冷蓝背光 · 夜间守听", 900),
    SkinInfo(ThemeMode.LED, "LED 灯珠", "点阵荧光 · 夜训高对比", 1200),
    SkinInfo(ThemeMode.CYBER, "赛博霓虹", "洋红青蓝 · 未来电台", 1500)
)

fun skinOf(mode: ThemeMode): SkinInfo = Skins.first { it.mode == mode }

/**
 * 训练积分：完全由本地练习数据换算，不需要账号与支付。
 * 背码题数 + 听抄最佳正确率 ×2 + 赛事答题加分。
 */
fun trainingPoints(stats: StatsStore): Int =
    stats.learnTotal + (stats.copyBest * 100).toInt() * 2 + stats.contestBest
