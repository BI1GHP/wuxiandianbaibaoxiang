package com.wc.cwtrainer.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 基 2 复数 FFT（Cooley-Tukey，原位计算）。
 * 用于 SDR 基带频谱分析，N 取 2 的幂。
 */
internal class ComplexFft(val size: Int) {
    init {
        require(size > 0 && size and (size - 1) == 0) { "FFT size 必须是 2 的幂" }
    }

    private val levels = Integer.numberOfTrailingZeros(size)
    private val cosTable = DoubleArray(size / 2)
    private val sinTable = DoubleArray(size / 2)
    private val rev = IntArray(size)

    init {
        for (i in 0 until size / 2) {
            cosTable[i] = cos(2.0 * PI * i / size)
            sinTable[i] = sin(2.0 * PI * i / size)
        }
        for (i in 0 until size) {
            rev[i] = Integer.reverse(i) ushr (32 - levels)
        }
    }

    /** re / im 为长度 size 的输入输出数组，变换后覆盖原数据 */
    fun transform(re: DoubleArray, im: DoubleArray) {
        for (i in 0 until size) {
            val j = rev[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var half = 1
        while (half < size) {
            val step = size / (half * 2)
            var j = 0
            while (j < half) {
                val c = cosTable[j * step]
                val s = -sinTable[j * step]
                var k = j
                while (k < size) {
                    val l = k + half
                    val tre = re[l] * c - im[l] * s
                    val tim = re[l] * s + im[l] * c
                    re[l] = re[k] - tre
                    im[l] = im[k] - tim
                    re[k] += tre
                    im[k] += tim
                    k += half * 2
                }
                j++
            }
            half *= 2
        }
    }
}
