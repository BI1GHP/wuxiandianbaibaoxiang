package com.wc.cwtrainer.core

/** 原生库回调：libusb 读取线程把 I/Q 块送回 JVM */
fun interface RtlSdrCallback {
    fun onData(data: ByteArray)
}

/**
 * librtlsdr + libusb JNI 桥。
 *
 * 设备通过 Android UsbHost 打开后，把 UsbDeviceConnection 的 fd 交给原生层，
 * 由 libusb_wrap_sys_device 接管控制/批量传输。
 */
internal object RtlSdrNative {
    init {
        System.loadLibrary("rtlsdr")
    }

    external fun nativeOpen(fd: Int): Long
    external fun nativeClose(handle: Long): Int
    external fun nativeSetSampleRate(handle: Long, rate: Int): Int
    external fun nativeSetCenterFreq(handle: Long, hz: Long): Int
    external fun nativeSetGainMode(handle: Long, manual: Int): Int
    external fun nativeSetGain(handle: Long, tenthDb: Int): Int
    external fun nativeSetFreqCorrection(handle: Long, ppm: Int): Int
    external fun nativeResetBuffer(handle: Long): Int
    external fun nativeGetTunerType(handle: Long): Int
    external fun nativeGetActualSampleRate(handle: Long): Int
    external fun nativeGetActualCenterFreq(handle: Long): Long
    external fun nativeReadAsync(handle: Long, callback: RtlSdrCallback): Int
    external fun nativeCancel(handle: Long): Int
}
