package com.wc.cwtrainer

import com.wc.cwtrainer.core.CwSdrEngine
import com.wc.cwtrainer.core.Fist
import com.wc.cwtrainer.core.Seg
import com.wc.cwtrainer.core.buildSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import java.util.Random

class CwSdrEngineTest {

    /** 一路仿真 CW 载波：频率 + 点划门控 */
    private class CwTone(
        val freqHz: Double,
        val amplitude: Double,
        text: String,
        wpm: Double,
        val startMs: Double = 300.0,
        private val continuous: Boolean = false
    ) {
        private val segs: List<Seg> = buildSegments(text, Fist(wpm = wpm))
        private val ends: DoubleArray
        val totalMs: Double

        init {
            ends = DoubleArray(segs.size)
            var acc = startMs
            for (i in segs.indices) {
                acc += segs[i].ms
                ends[i] = acc
            }
            totalMs = if (continuous) startMs + 1000.0 else acc + 800.0
        }

        fun onAt(tMs: Double): Boolean {
            if (tMs < startMs) return false
            if (continuous) return true
            for (i in segs.indices) {
                if (tMs < ends[i]) return segs[i].on
            }
            return false
        }
    }

    private fun feedTones(
        engine: CwSdrEngine,
        tones: List<CwTone>,
        rate: Int,
        noise: Double = 2.0
    ) {
        val block = 240 // 10 ms 一块，模拟流式
        val buf = DoubleArray(block * 2)
        val phases = DoubleArray(tones.size)
        val rand = Random(42)
        val totalMs = tones.maxOf { it.totalMs }
        val totalSamples = (totalMs * rate / 1000.0).toLong()
        var produced = 0L
        while (produced < totalSamples) {
            val n = minOf(block.toLong(), totalSamples - produced).toInt()
            for (k in 0 until n) {
                val tMs = (produced + k) * 1000.0 / rate
                var i = 0.0
                var q = 0.0
                for ((idx, tone) in tones.withIndex()) {
                    if (tone.onAt(tMs)) {
                        phases[idx] += 2.0 * PI * tone.freqHz / rate
                        i += tone.amplitude * cos(phases[idx])
                        q += tone.amplitude * sin(phases[idx])
                    }
                }
                buf[k * 2] = i + rand.nextGaussian() * noise
                buf[k * 2 + 1] = q + rand.nextGaussian() * noise
            }
            engine.feedBaseband(buf, n)
            produced += n
        }
    }

    @Test
    fun assignsChannelsAcrossFullBandwidth() {
        val engine = CwSdrEngine(24000, 0.6f, maxChannels = 16)
        val tones = (-2..2).map { k ->
            CwTone(k * 3000.0, 50.0, "E", 20.0, continuous = true)
        }
        feedTones(engine, tones, 24000)
        val states = engine.channelStates()
        assertTrue("全带宽应分配至少 5 路通道，实际 ${states.size}", states.size >= 5)
        val offsets = states.map { it.offsetHz }
        for (k in -2..2) {
            val target = k * 3000.0
            assertTrue(
                "应有通道锁定在 $target Hz 附近，实际 $offsets",
                offsets.any { kotlin.math.abs(it - target) < 200.0 }
            )
        }
    }

    @Test
    fun spectrumFindsTwoTones() {
        val engine = CwSdrEngine(24000, 0.6f)
        feedTones(
            engine,
            listOf(
                CwTone(2000.0, 60.0, "E", 20.0, continuous = true),
                CwTone(-3000.0, 45.0, "E", 20.0, continuous = true)
            ),
            24000
        )
        val frame = engine.spectrumFrame()
        assertNotNull("应产生频谱帧", frame)
        val peaks = frame!!.peaks
        assertTrue(
            "应检测到 +2000 Hz 峰，实际 $peaks",
            peaks.any { kotlin.math.abs(it.freqHz - 2000.0) < 90.0 }
        )
        assertTrue(
            "应检测到 -3000 Hz 峰，实际 $peaks",
            peaks.any { kotlin.math.abs(it.freqHz + 3000.0) < 90.0 }
        )
    }

    @Test
    fun decodesTwoSignalsInParallel() {
        val engine = CwSdrEngine(24000, 0.6f)
        feedTones(
            engine,
            listOf(
                CwTone(1800.0, 60.0, "SOS", 20.0),
                CwTone(-2400.0, 50.0, "CQ", 18.0)
            ),
            24000
        )
        engine.commit()
        val states = engine.channelStates()
        val texts = states.map { it.text }
        assertTrue("至少两路通道，实际 $texts", states.size >= 2)
        assertTrue("应解出 SOS，实际 $texts", texts.any { it.contains("SOS") })
        assertTrue("应解出 CQ，实际 $texts", texts.any { it.contains("CQ") })
    }

    @Test
    fun decimationKeepsToneFrequency() {
        val rate = 1200000
        val engine = CwSdrEngine(rate, 0.6f)
        val seconds = 0.4
        val samples = (rate * seconds).toInt()
        val buf = ByteArray(samples * 2)
        var phase = 0.0
        val rand = Random(7)
        for (n in 0 until samples) {
            phase += 2.0 * PI * 700.0 / rate
            val i = 60.0 * cos(phase) + rand.nextGaussian()
            val q = 60.0 * sin(phase) + rand.nextGaussian()
            buf[n * 2] = (i + 127.5).toInt().coerceIn(0, 255).toByte()
            buf[n * 2 + 1] = (q + 127.5).toInt().coerceIn(0, 255).toByte()
        }
        engine.feedIq(buf)
        val frame0 = engine.spectrumFrame()
        assertNotNull(frame0)
        val frame = frame0!!
        assertTrue(
            "宽带显示带宽应大于解码带宽，实际 ${frame.outputRate}/${frame.decodeRate}",
            frame.outputRate > frame.decodeRate
        )
        val peaks = frame.peaks
        assertTrue(
            "抽取后应检测到 +700 Hz 峰，实际 $peaks",
            peaks.any { kotlin.math.abs(it.freqHz - 700.0) < 100.0 }
        )
    }

    @Test
    fun audioTapCarriesDemodulatedTone() {
        val engine = CwSdrEngine(24000, 0.6f)
        val captured = java.util.Collections.synchronizedList(ArrayList<Float>())
        engine.audioSink = { samples, sr ->
            assertEquals(8000, sr)
            captured.addAll(samples.toList())
        }
        feedTones(
            engine,
            listOf(CwTone(700.0, 60.0, "E", 20.0, startMs = 100.0, continuous = true)),
            24000
        )
        assertTrue("应收到解调音频块，实际 ${captured.size}", captured.size > 1000)
        val peak = captured.maxOf { kotlin.math.abs(it) }
        assertTrue("tap 幅度应归一化在 ±1 内（防削波），实际峰值 $peak", peak <= 1.05f)
        // 过零法估频：应有约 700Hz 正弦（±80Hz 容差，覆盖抽取/滤波误差）
        var crossings = 0
        var prev = captured[0]
        for (i in 1 until captured.size) {
            val v = captured[i]
            if (prev <= 0f && v > 0f) crossings++
            prev = v
        }
        val freq = crossings.toDouble() * 8000.0 / (2.0 * captured.size)
        assertTrue("tap 频率应接近 700Hz，实际 $freq", kotlin.math.abs(freq - 700.0) < 90.0)
    }

    @Test
    fun manualSelectionLocksSingleChannel() {
        val engine = CwSdrEngine(24000, 0.6f)
        engine.selectFrequency(1800.0)
        feedTones(
            engine,
            listOf(
                CwTone(1800.0, 60.0, "SOS", 20.0),
                CwTone(-2400.0, 50.0, "CQ", 18.0)
            ),
            24000
        )
        engine.commit()
        val states = engine.channelStates()
        assertTrue("手动模式只有一路，实际 ${states.size}", states.size == 1)
        assertTrue("应只解出 SOS，实际 ${states.map { it.text }}", states[0].text.contains("SOS"))
    }
}
