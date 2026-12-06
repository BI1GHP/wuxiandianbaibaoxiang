package com.wc.cwtrainer.core

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.Writer
import java.net.InetSocketAddress
import java.net.Socket

/**
 * hamlib rigctld 客户端（TCP），用于 CAT 频率同步。
 *
 * 手机端不交叉编译 hamlib：在 PC / 树莓派上运行
 *   rigctld -m <机型号> -r /dev/ttyUSB0 -s 38400 -t 4532
 * 手机通过 TCP 复用 hamlib 的电台驱动，实现频率轮询与 QSY。
 *
 * 协议（rigctld 默认非扩展模式）：
 *   f            查询频率 → 返回 Hz
 *   F <hz>       设置频率 → RPRT 0
 *   M CW <hz>    切换 CW 模式并设置滤波带宽
 */
class RigCtlClient {

    @Volatile
    var connected = false
        private set

    @Volatile
    var status = "未连接"
        private set

    @Volatile
    var freqHz: Long? = null
        private set

    private var running = false
    private var socket: Socket? = null
    private var worker: Thread? = null

    @Volatile
    private var pendingFreq: Long? = null

    @Volatile
    private var pendingMode: Int? = null

    fun connect(host: String, port: Int, cwBwHz: Int? = null) {
        disconnect()
        running = true
        pendingMode = cwBwHz
        status = "连接 rigctld $host:$port …"
        worker = Thread { loop(host.trim(), port) }.also {
            it.isDaemon = true
            it.name = "rigctld"
            it.start()
        }
    }

    fun disconnect() {
        running = false
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        try {
            worker?.join(600)
        } catch (_: InterruptedException) {
        }
        worker = null
        socket = null
        connected = false
        freqHz = null
        pendingFreq = null
        pendingMode = null
        if (status != "未连接") status = "已断开"
    }

    /** 请求 QSY（绝对频率 Hz），由后台线程串行发送 */
    fun setFreq(hz: Long) {
        if (connected && hz > 0) pendingFreq = hz
    }

    /** 切换 CW 模式并设置滤波带宽（Hz） */
    fun setCwMode(bandwidthHz: Int) {
        if (connected) pendingMode = bandwidthHz
    }

    private fun loop(host: String, port: Int) {
        var sock: Socket? = null
        try {
            sock = Socket()
            socket = sock
            sock.connect(InetSocketAddress(host, port), 4000)
            sock.soTimeout = 2500
            sock.tcpNoDelay = true
            val writer = OutputStreamWriter(sock.getOutputStream(), Charsets.US_ASCII)
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.US_ASCII))
            connected = true
            status = "CAT 已连接"

            while (running) {
                pendingFreq?.let { hz ->
                    pendingFreq = null
                    send(writer, "F $hz")
                    reader.readLine()
                }
                pendingMode?.let { bw ->
                    pendingMode = null
                    send(writer, "M CW $bw")
                    reader.readLine()
                }
                send(writer, "f")
                val line = reader.readLine()
                val v = line?.let { Regex("(\\d{4,})").find(it)?.groupValues?.get(1)?.toLongOrNull() }
                if (v != null && v > 0) {
                    freqHz = v
                    status = "CAT 同步 · %.5f MHz".format(v / 1e6)
                } else if (line != null) {
                    status = "CAT 响应：${line.trim().take(40)}"
                }
                Thread.sleep(700)
            }
        } catch (e: Exception) {
            if (running) status = "CAT 连接失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            running = false
            connected = false
            try {
                sock?.close()
            } catch (_: Exception) {
            }
            if (socket === sock) socket = null
            pendingFreq = null
            pendingMode = null
        }
    }

    private fun send(writer: Writer, cmd: String) {
        writer.write(cmd)
        writer.write("\n")
        writer.flush()
    }
}
