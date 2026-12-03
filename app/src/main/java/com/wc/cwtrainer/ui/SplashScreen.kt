package com.wc.cwtrainer.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.wc.cwtrainer.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

// 与启动图底色一致，避免窗口首帧白闪
private val SplashPaper = Color(0xFFECB260)
private val SplashTrack = Color(0x55301F08)
private val SplashBar = Color(0xFF3B2A10)

/**
 * 冷启动品牌页（5 秒）：蛤蟆HAM宝典插图铺满屏幕，
 * 底部进度条按时间推进，小蛤蟆沿进度条跳跃前进。
 */
@Composable
fun SplashScreen() {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(durationMillis = 4800, easing = LinearEasing))
    }

    Box(Modifier.fillMaxSize().background(SplashPaper)) {
        Image(
            painter = painterResource(R.drawable.splash_art),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )

        BoxWithConstraints(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 34.dp, end = 34.dp, bottom = 56.dp)
                .height(78.dp)
        ) {
            val barHeight = 9.dp
            Canvas(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(barHeight)
            ) {
                val r = size.height / 2f
                drawLine(
                    color = SplashTrack,
                    start = Offset(r, r),
                    end = Offset(size.width - r, r),
                    strokeWidth = size.height,
                    cap = StrokeCap.Round
                )
                val endX = (size.width * progress.value).coerceIn(r, size.width - r)
                drawLine(
                    color = SplashBar,
                    start = Offset(r, r),
                    end = Offset(endX, r),
                    strokeWidth = size.height,
                    cap = StrokeCap.Round
                )
            }

            val density = LocalDensity.current
            // 抠出的整只青蛙，宽高比约 480:448
            val frogWidth = 56.dp
            val frogHeight = 52.dp
            val frogWpx = with(density) { frogWidth.toPx() }
            val frogHpx = with(density) { frogHeight.toPx() }
            val hopHeight = with(density) { 14.dp.toPx() }
            val travel = (constraints.maxWidth - frogWpx).coerceAtLeast(0f)
            val hop = abs(sin(progress.value * 9f * PI)).toFloat() * hopHeight

            Image(
                painter = painterResource(R.drawable.splash_frog),
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset {
                        IntOffset(
                            (travel * progress.value).roundToInt(),
                            -(frogHpx + hop).roundToInt()
                        )
                    }
                    .size(width = frogWidth, height = frogHeight)
            )
        }
    }
}
