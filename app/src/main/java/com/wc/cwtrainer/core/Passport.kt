package com.wc.cwtrainer.core

/**
 * 训练护照段位：按累计训练积分划分。
 * 积分只用于段位展示，不扣除已消费，避免兑换皮肤后段位倒退。
 */
data class PassportRank(
    val name: String,
    val en: String,
    val minPoints: Int
)

val PassportRanks = listOf(
    PassportRank("见习报务员", "SWL", 0),
    PassportRank("三级报务员", "CLASS III", 100),
    PassportRank("二级报务员", "CLASS II", 300),
    PassportRank("一级报务员", "CLASS I", 800),
    PassportRank("竞赛台", "CONTEST", 1500),
    PassportRank("传奇电台", "LEGEND", 3000)
)

/** 当前段位 */
fun rankOf(points: Int): PassportRank =
    PassportRanks.lastOrNull { points >= it.minPoints } ?: PassportRanks.first()

/** 下一段位；已达最高段位返回 null */
fun nextRankOf(points: Int): PassportRank? =
    PassportRanks.firstOrNull { it.minPoints > points }

/** 当前段位内的进度（0~1）；满级返回 1 */
fun rankProgress(points: Int): Float {
    val cur = rankOf(points)
    val next = nextRankOf(points) ?: return 1f
    val span = (next.minPoints - cur.minPoints).coerceAtLeast(1)
    return ((points - cur.minPoints).toFloat() / span).coerceIn(0f, 1f)
}
