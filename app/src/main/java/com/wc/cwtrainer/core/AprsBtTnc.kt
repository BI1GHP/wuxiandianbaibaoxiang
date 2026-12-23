package com.wc.cwtrainer.core

import java.util.Locale

/** 蓝牙 KISS TNC 收到的一条完整 APRS 信息（可能带位置，也可能是消息/状态） */
data class BtAprsPacket(
    val call: String,
    val dest: String = "APRS",
    val path: List<String> = emptyList(),
    val info: String = "",
    val rawLine: String = "",
    val position: AprsPosition? = null,
    val message: String? = null,
    val messageTo: String? = null,
    val time: Long = System.currentTimeMillis(),
    val fromKiss: Boolean = true
)

/** KISS TNC 协议编解码（FEND/FESC 转义、数据帧与参数命令） */
object KissCodec {
    const val FEND = 0xC0
    const val FESC = 0xDB
    const val TFEND = 0xDC
    const val TFESC = 0xDD

    fun encodeFrame(data: ByteArray, cmd: Int = 0, port: Int = 0): ByteArray {
        val out = ArrayList<Byte>(data.size + 8)
        out.add(FEND.toByte())
        out.add((((port and 0x0F) shl 4) or (cmd and 0x0F)).toByte())
        for (b in data) {
            val v = b.toInt() and 0xFF
            when (v) {
                FEND -> {
                    out.add(FESC.toByte()); out.add(TFEND.toByte())
                }
                FESC -> {
                    out.add(FESC.toByte()); out.add(TFESC.toByte())
                }
                else -> out.add(v.toByte())
            }
        }
        out.add(FEND.toByte())
        return out.toByteArray()
    }

    fun command(cmd: Int, value: Int): ByteArray =
        byteArrayOf(FEND.toByte(), (cmd and 0x0F).toByte(), (value and 0xFF).toByte(), FEND.toByte())

    /** 进入 KISS 模式并设置常用参数：TXDELAY / PERSIST / SLOTTIME / PACLEN */
    fun initSequence(): ByteArray {
        val out = ArrayList<Byte>()
        repeat(3) { out.add(FEND.toByte()) }
        out.addAll(command(0x01, 30).toList())   // TXDELAY 300ms
        out.addAll(command(0x02, 63).toList())   // PERSIST
        out.addAll(command(0x03, 10).toList())   // SLOTTIME 100ms
        out.addAll(command(0x05, 128).toList())  // PACLEN
        return out.toByteArray()
    }
}

/** AX.25 UI 帧构造：用于通过 KISS TNC 发射本机 APRS 位置 */
object AprsAx25 {
    fun positionInfo(pos: AprsPosition): String {
        val lat = String.format(
            Locale.US, "%02d%05.2f%c",
            kotlin.math.abs(pos.lat).toInt(),
            (kotlin.math.abs(pos.lat) - kotlin.math.abs(pos.lat).toInt()) * 60.0,
            if (pos.lat >= 0) 'N' else 'S'
        )
        val lon = String.format(
            Locale.US, "%03d%05.2f%c",
            kotlin.math.abs(pos.lon).toInt(),
            (kotlin.math.abs(pos.lon) - kotlin.math.abs(pos.lon).toInt()) * 60.0,
            if (pos.lon >= 0) 'E' else 'W'
        )
        val table = pos.table.takeIf { it.length == 1 } ?: "/"
        val symbol = pos.symbol.takeIf { it.length == 1 } ?: ">"
        val comment = pos.comment
            .replace(Regex("[\r\n]"), " ")
            .map { if (it.code in 0x20..0x7E) it else '?' }
            .joinToString("")
            .take(40)
        return "!$lat$table$lon$symbol$comment"
    }

    fun buildUiFrame(
        srcCall: String,
        dest: String = "APRS",
        path: List<String> = listOf("WIDE1-1"),
        info: String
    ): ByteArray {
        val addrs = ArrayList<Pair<String, Int>>()
        addrs.add(dest to 0)
        addrs.add(srcCall to 0)
        for (p in path) {
            val clean = p.trim().uppercase().removeSuffix("*")
            if (clean.isEmpty()) continue
            addrs.add(clean to 0)
        }
        val out = ArrayList<Byte>()
        for (i in addrs.indices) {
            val (call, ssid) = splitCall(addrs[i].first)
            val last = i == addrs.size - 1
            val base = call.padEnd(6, ' ').take(6)
            for (c in base) out.add(((c.code shl 1) and 0xFE).toByte())
            var s = 0x60 or ((ssid and 0x0F) shl 1)
            if (last) s = s or 0x01
            out.add(s.toByte())
        }
        out.add(0x03) // UI frame
        out.add(0xF0.toByte()) // PID no layer 3
        out.addAll(info.toByteArray(Charsets.ISO_8859_1).toList())
        return out.toByteArray()
    }

    /** 生成 KISS 数据帧（可直接写入蓝牙串口） */
    fun buildKissPositionFrame(
        pos: AprsPosition,
        dest: String = "APRS",
        path: List<String> = listOf("WIDE1-1")
    ): ByteArray {
        val frame = buildUiFrame(pos.call, dest, path, positionInfo(pos))
        return KissCodec.encodeFrame(frame, cmd = 0)
    }

    fun splitCall(call: String): Pair<String, Int> {
        val c = call.trim().uppercase()
        val idx = c.lastIndexOf('-')
        if (idx > 0) {
            val ssid = c.substring(idx + 1).toIntOrNull()?.coerceIn(0, 15)
            if (ssid != null) return c.substring(0, idx) to ssid
        }
        return c to 0
    }
}

/**
 * 蓝牙串口 / BLE / 文本行的 APRS 流解析器：
 * - KISS 数据帧 → AX.25 UI 帧 → 呼号 / 目的 / 中继路径 / APRS 信息；
 * - 支持位置包、APRS 消息（:CALL:text）以及 TNC2 文本行、NMEA 语句；
 * - 同时保留原始报文行，便于上传服务端后转发到网页与其他 APP 地图。
 */
class AprsBtDecoder(private val defaultCall: String = "BI1GHP") {
    private val buf = ArrayList<Byte>()

    fun reset() {
        buf.clear()
    }

    fun feed(data: ByteArray, length: Int = data.size): List<BtAprsPacket> {
        for (i in 0 until length) buf.add(data[i])
        val out = ArrayList<BtAprsPacket>()

        // 1) 提取 KISS 帧
        while (true) {
            val start = indexOfFrom(KissCodec.FEND.toByte(), 0)
            if (start < 0) break
            val end = indexOfFrom(KissCodec.FEND.toByte(), start + 1)
            if (end < 0) {
                if (start > 0) buf.subList(0, start).clear()
                break
            }
            if (end > start + 1) {
                extractKiss(start + 1, end)?.let { frame ->
                    parseAx25(frame)?.let { out.add(it) }
                }
            }
            buf.subList(0, end + 1).clear()
        }

        // 2) 非 KISS 数据：按 TNC2 文本行 / NMEA 处理
        if (buf.isNotEmpty() && !buf.contains(KissCodec.FEND.toByte())) {
            val text = String(buf.toByteArray(), Charsets.UTF_8)
            val lastBreak = maxOf(text.lastIndexOf('\n'), text.lastIndexOf('\r'))
            if (lastBreak >= 0) {
                val complete = text.substring(0, lastBreak)
                val rest = text.substring(lastBreak + 1)
                buf.clear()
                rest.toByteArray(Charsets.UTF_8).forEach { buf.add(it) }
                for (line in complete.split('\n', '\r')) {
                    val t = line.trim()
                    if (t.isEmpty()) continue
                    parseTextLine(t)?.let { out.add(it) }
                }
            } else if (buf.size > 1024) {
                buf.clear()
            }
        }
        if (buf.size > 4096) buf.clear()
        return out
    }

    private fun indexOfFrom(b: Byte, from: Int): Int {
        for (i in from until buf.size) if (buf[i] == b) return i
        return -1
    }

    private fun extractKiss(start: Int, end: Int): ByteArray? {
        if (end - start < 1) return null
        val cmdByte = buf[start].toInt() and 0xFF
        if ((cmdByte and 0x0F) != 0) return null // 仅数据帧
        val out = ArrayList<Byte>()
        var i = start + 1
        while (i < end) {
            val v = buf[i].toInt() and 0xFF
            if (v == KissCodec.FESC && i + 1 < end) {
                val nv = buf[i + 1].toInt() and 0xFF
                i += 2
                when (nv) {
                    KissCodec.TFEND -> out.add(KissCodec.FEND.toByte())
                    KissCodec.TFESC -> out.add(KissCodec.FESC.toByte())
                    else -> out.add(nv.toByte())
                }
            } else {
                out.add(v.toByte())
                i++
            }
        }
        if (out.size < 17) return null
        return out.toByteArray()
    }

    private fun parseTextLine(line: String): BtAprsPacket? {
        val gt = line.indexOf('>')
        val colon = line.indexOf(':')
        if (gt > 0 && colon > gt) {
            val src = line.substring(0, gt).trim().uppercase()
            val header = line.substring(gt + 1, colon).split(',')
            val dest = header.firstOrNull()?.trim()?.uppercase() ?: "APRS"
            val path = header.drop(1).map { it.trim().uppercase() }.filter { it.isNotEmpty() }
            val info = line.substring(colon + 1)
            return buildPacket(src, dest, path, info, line, fromKiss = false)
        }
        // NMEA 兜底（部分手台以 NMEA 输出 GPS）
        val nmea = AprsParser.parseNmea(line, defaultCall)
        if (nmea != null) {
            return BtAprsPacket(
                call = nmea.call, dest = "NMEA", info = line, rawLine = line,
                position = nmea, fromKiss = false
            )
        }
        return null
    }

    private fun parseAx25(frame: ByteArray): BtAprsPacket? {
        if (frame.size < 17) return null
        val addrs = ArrayList<String>()
        var off = 0
        var last = false
        while (!last && off + 7 <= frame.size && addrs.size < 10) {
            val sb = StringBuilder()
            for (i in 0 until 6) {
                val c = (frame[off + i].toInt() and 0xFF) shr 1
                if (c == 0x20) continue
                if (c < 0x20 || c > 0x7E) return null
                sb.append(c.toChar())
            }
            if (sb.isEmpty()) return null
            val ssidByte = frame[off + 6].toInt() and 0xFF
            val ssid = (ssidByte shr 1) and 0x0F
            val repeated = (ssidByte and 0x80) != 0
            var call = sb.toString().uppercase()
            if (ssid > 0) call = "$call-$ssid"
            if (addrs.size >= 2 && repeated) call = "$call*"
            addrs.add(call)
            last = (ssidByte and 0x01) != 0
            off += 7
        }
        if (addrs.size < 2) return null
        if (off + 2 > frame.size) return null
        val control = frame[off].toInt() and 0xFF
        val pid = frame[off + 1].toInt() and 0xFF
        if (control != 0x03 || pid != 0xF0) return null
        val info = String(frame, off + 2, frame.size - off - 2, Charsets.ISO_8859_1)
        val dest = addrs[0]
        val src = addrs[1]
        val path = addrs.drop(2)
        val line = "$src>$dest${if (path.isNotEmpty()) "," + path.joinToString(",") else ""}:$info"
        return buildPacket(src, dest, path, info, line, fromKiss = true)
    }

    private fun buildPacket(
        src: String,
        dest: String,
        path: List<String>,
        info: String,
        rawLine: String,
        fromKiss: Boolean
    ): BtAprsPacket {
        val pos = AprsParser.parsePayload(src, info, rawLine)
        var msg: String? = null
        var msgTo: String? = null
        if (info.startsWith(":") && info.length >= 11) {
            msgTo = info.substring(1, 10).trim().uppercase()
            var text = info.substring(11)
            // 去除消息编号与确认
            text = text.trim()
            if (text.isNotEmpty()) msg = text
        }
        return BtAprsPacket(
            call = src,
            dest = dest,
            path = path,
            info = info,
            rawLine = rawLine,
            position = pos,
            message = msg,
            messageTo = msgTo,
            time = System.currentTimeMillis(),
            fromKiss = fromKiss
        )
    }
}
