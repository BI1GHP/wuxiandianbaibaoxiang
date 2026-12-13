package com.wc.cwtrainer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wc.cwtrainer.core.Handbook
import com.wc.cwtrainer.core.HandbookEntry
import com.wc.cwtrainer.ui.Amber
import com.wc.cwtrainer.ui.Bg
import com.wc.cwtrainer.ui.Line
import com.wc.cwtrainer.ui.ScreenHeader
import com.wc.cwtrainer.ui.Surface1
import com.wc.cwtrainer.ui.TextDim
import com.wc.cwtrainer.ui.TextMain

/**
 * 帮助与说明：外部按键接入 + 常用术语。
 * 内容与通联手册「帮助」分类同源（Handbook.HELP），设置页不再重复堆大段文档。
 */
@Composable
fun HelpScreen(onBack: () -> Unit) {
    var expanded by remember { mutableStateOf<String?>("外部按键接入") }

    Column(Modifier.fillMaxSize().background(Bg)) {
        ScreenHeader("帮助与说明", onBack, subtitle = "HELP · GUIDE")
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "外部按键接法与常用术语；同一份内容已并入通联手册「帮助」分类，可在手册内按关键词检索。",
                color = TextDim,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
            Spacer(Modifier.height(10.dp))
            Handbook.helpEntries.forEach { item ->
                HelpCard(
                    item = item,
                    expanded = expanded == item.title
                ) { expanded = if (expanded == item.title) null else item.title }
                Spacer(Modifier.height(8.dp))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun HelpCard(item: HandbookEntry, expanded: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Surface1)
            .border(1.dp, if (expanded) Amber.copy(alpha = 0.55f) else Line, RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.title,
                color = if (expanded) Amber else TextMain,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (expanded) "收起 ⌃" else "展开 ⌄",
                color = TextDim,
                fontSize = 10.sp
            )
        }
        if (expanded) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = item.body,
                color = TextMain.copy(alpha = 0.88f),
                fontSize = 12.sp,
                lineHeight = 19.sp
            )
        }
    }
}
