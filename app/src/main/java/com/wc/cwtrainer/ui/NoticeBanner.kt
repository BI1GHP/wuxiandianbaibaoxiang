package com.wc.cwtrainer.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.wc.cwtrainer.core.AppNotice
import com.wc.cwtrainer.core.NoticeClient

/**
 * 首页站点公告横幅：同步网站后台发布的公告（网站公告 + 会员公告）。
 * 每条可关闭并按 id 本地记忆；多条时点击「查看全部」弹窗列出。
 */
@Composable
fun NoticeBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var notices by remember { mutableStateOf<List<AppNotice>>(emptyList()) }
    var dismissed by remember {
        mutableStateOf(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getStringSet(KEY_DISMISSED, emptySet()) ?: emptySet()
        )
    }
    var showAll by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        notices = runCatching { NoticeClient.fetch(context) }.getOrDefault(emptyList())
    }

    val visible = notices.filter { it.id !in dismissed }
    if (visible.isEmpty()) return

    val current = visible.first()
    val (accent, tag) = levelStyle(current.level)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(accent.copy(alpha = 0.10f))
            .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .clickable { showAll = true }
            .padding(start = 12.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            Modifier
                .padding(top = 2.dp)
                .size(8.dp)
                .clip(RoundedCornerShape(50))
                .background(accent)
        )
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "公告",
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp
                )
                if (current.scope == "member") {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "会员",
                        color = Surface1,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(accent)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
                if (visible.size > 1) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${visible.size} 条 · 查看全部",
                        color = accent,
                        fontSize = 10.sp
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = current.text,
                color = TextMain,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                maxLines = 2
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable {
                    val next = dismissed + current.id
                    dismissed = next
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .edit().putStringSet(KEY_DISMISSED, next).apply()
                }
                .padding(6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("×", color = TextDim, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }

    if (showAll) {
        Dialog(onDismissRequest = { showAll = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Surface1)
                    .border(2.dp, Line, RoundedCornerShape(18.dp))
                    .padding(20.dp)
            ) {
                Text("站点公告", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    visible.forEach { n ->
                        val (a, _) = levelStyle(n.level)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(a.copy(alpha = 0.08f))
                                .border(1.dp, a.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                .padding(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(a)
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = when (n.level) {
                                        "important" -> "重要公告"
                                        "warning" -> "警示"
                                        else -> "普通公告"
                                    },
                                    color = a,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (n.scope == "member") {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "会员",
                                        color = a,
                                        fontSize = 9.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .border(1.dp, a, RoundedCornerShape(4.dp))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(n.text, color = TextMain, fontSize = 13.sp, lineHeight = 20.sp)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        "知道了",
                        color = Surface1,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Amber)
                            .clickable { showAll = false }
                            .padding(horizontal = 20.dp, vertical = 9.dp)
                    )
                }
            }
        }
    }
}

private fun levelStyle(level: String): Pair<Color, String> = when (level) {
    "important" -> Red to "重要"
    "warning" -> Color(0xFFB7791F) to "警示"
    else -> Amber to "公告"
}

private const val PREFS = "wc_notice"
private const val KEY_DISMISSED = "dismissed_ids"
