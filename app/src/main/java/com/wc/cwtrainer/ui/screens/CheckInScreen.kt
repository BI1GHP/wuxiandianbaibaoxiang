package com.wc.cwtrainer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wc.cwtrainer.AppState
import com.wc.cwtrainer.core.CheckInStore
import com.wc.cwtrainer.core.trainingPoints
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Bg
import com.wc.cwtrainer.ui.Green
import com.wc.cwtrainer.ui.Line
import com.wc.cwtrainer.ui.ScreenHeader
import com.wc.cwtrainer.ui.SectionCard
import com.wc.cwtrainer.ui.SectionTitle
import com.wc.cwtrainer.ui.Surface2
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.core.UiSounds
import java.time.LocalDate

/**
 * 每日签到：签到领取训练积分，连续签到每天递增（5 → 10 分封顶），
 * 断签后重新从 5 分开始。积分与背码 / 听抄 / 赛事积分共用同一余额。
 */
@Composable
fun CheckInScreen(app: AppState, onBack: () -> Unit) {
    val store = app.checkIn
    val today = LocalDate.now()
    val checked = store.isCheckedInToday()
    val streak = store.currentStreak()
    val total = store.totalPoints
    val balance = (trainingPoints(app.stats, total) - app.prefs.data.spentPoints).coerceAtLeast(0)
    var justGot by remember { mutableStateOf(0) }

    val signedDays = store.checkedDaysOfMonth(today.year, today.monthValue)
    val monthPoints = store.pointsOfMonth(today.year, today.monthValue)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
    ) {
        ScreenHeader("每日签到", onBack, subtitle = "CHECK-IN · DAILY")

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "连续签到",
                            color = TextDim,
                            fontSize = 10.sp,
                            letterSpacing = 2.sp
                        )
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = "$streak",
                                color = Amber,
                                fontSize = 38.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = " 天",
                                color = TextDim,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(bottom = 7.dp)
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(text = "累计签到积分", color = TextDim, fontSize = 10.sp)
                        Text(
                            text = "+$total",
                            color = Green,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "可用 $balance",
                            color = TextDim,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (checked) Surface2 else Amber)
                        .clickable(enabled = !checked) {
                            val got = store.checkIn()
                            if (got > 0) {
                                justGot = got
                                UiSounds.click()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (checked) {
                            "今日已签到 · +${store.pointsOfToday()} 积分"
                        } else {
                            "签到领取 +${store.nextReward()} 积分"
                        },
                        color = if (checked) TextDim else MaterialTheme.colorScheme.onPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }

                if (justGot > 0) {
                    Text(
                        text = "签到成功，训练积分 +$justGot",
                        color = Green,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }

                Text(
                    text = "每日签到可获训练积分，连续签到每天 +1，最高 10 分；断签后从 5 分重新开始。积分可在皮肤商店兑换皮肤。",
                    color = TextDim,
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }

            Spacer(Modifier.height(10.dp))
            SectionCard {
                SectionTitle("连续签到加成", trailing = "最高 10 分")
                Spacer(Modifier.height(10.dp))
                val highlighted = if (checked) streak.coerceIn(1, 7) else (streak + 1).coerceIn(1, 7)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (d in 1..7) {
                        val active = d == highlighted
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) Amber.copy(alpha = 0.16f) else Surface2)
                                .border(1.dp, if (active) Amber else Line, RoundedCornerShape(8.dp))
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = if (d == 7) "7+" else "$d",
                                color = if (active) Amber else TextDim,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = "+${CheckInStore.rewardFor(d)}",
                                color = if (active) Green else TextDim,
                                fontSize = 10.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            SectionCard {
                SectionTitle(
                    "签到日历",
                    trailing = "${today.year}-${"%02d".format(today.monthValue)} · 本月 ${signedDays.size} 天 +$monthPoints"
                )
                Spacer(Modifier.height(10.dp))

                Row {
                    listOf("一", "二", "三", "四", "五", "六", "日").forEach {
                        Text(
                            text = it,
                            color = TextDim,
                            fontSize = 10.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))

                val offset = today.withDayOfMonth(1).dayOfWeek.value - 1
                val cells: List<Int?> = List(offset) { null } + (1..today.lengthOfMonth()).toList()
                cells.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        week.forEach { day ->
                            DayCell(
                                modifier = Modifier.weight(1f),
                                day = day,
                                signed = day != null && day in signedDays,
                                isToday = day == today.dayOfMonth
                            )
                        }
                        repeat(7 - week.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Green.copy(alpha = 0.18f))
                            .border(1.dp, Green.copy(alpha = 0.5f), CircleShape)
                    )
                    Text(
                        text = " 已签到",
                        color = TextDim,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .border(1.dp, Amber, CircleShape)
                    )
                    Text(text = " 今天", color = TextDim, fontSize = 10.sp)
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun DayCell(
    modifier: Modifier,
    day: Int?,
    signed: Boolean,
    isToday: Boolean
) {
    Box(modifier.height(36.dp), contentAlignment = Alignment.Center) {
        if (day != null) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (signed) Green.copy(alpha = 0.18f) else Color.Transparent)
                    .border(
                        1.dp,
                        when {
                            isToday -> Amber
                            signed -> Green.copy(alpha = 0.5f)
                            else -> Color.Transparent
                        },
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$day",
                    color = when {
                        signed -> Green
                        isToday -> Amber
                        else -> TextDim
                    },
                    fontSize = 11.sp,
                    fontWeight = if (signed || isToday) FontWeight.Bold else FontWeight.Normal,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}
