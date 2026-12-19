package com.wc.cwtrainer.core

import kotlin.math.floor

/** 解析后的 APRS 位置信标 */
data class AprsPosition(
    val call: String,
    val lat: Double,
    val lon: Double,
    val speedKmh: Double? = null,
    val course: Double? = null,
    val altM: Double? = null,
    val comment: String = "",
    val table: String = "/",
    val symbol: String = ">",
    val time: Long = System.currentTimeMillis(),
    val raw: String = ""
)

/**
 * APRS 报文解析：文本行（SRC>DEST,PATH:info）、APRS 定位载荷、AX.25 UI 帧、NMEA。
 * 与网页端/服务端解析规则保持一致。
 */
object AprsParser {
    private val CALL_RE = Regex("""^[A-Z0-9]{2,9}(-[0-9]{1,2})?$""")
    private val POS_RE = Regex("""^(\d{2})(\d{2}\.\d{2})([NS])(.)(\d{3})(\d{2}\.\d{2})([EW])""")
    private val CS_RE = Regex("""^(\d{3})/(\d{3})""")
    private val ALT_RE = Regex("""/A=(-?\d{5,6})""")
    private val COMMENT_ALT_RE = Regex("""/A=-?\d{5,6}""")
    private val TELEM_RE = Regex("""[|~].*$""")

    /** 解析一条原始 APRS 文本行：SRC>DEST,PATH:info */
    fun parseLine(line: String): AprsPosition? {
        val s = line.trim()
        val gt = s.indexOf('>')
        val colon = s.indexOf(':')
        if (gt <= 0 || colon <= gt) return null
        val src = s.substring(0, gt).trim().uppercase()
        if (!CALL_RE.matches(src)) return null
        return parsePayload(src, s.substring(colon + 1), s)
    }

    /** 解析 APRS 信息字段（以 ! = @ / 开头的定位包） */
    fun parsePayload(call: String, info: String, raw: String = ""): AprsPosition? {
        if (info.isEmpty()) return null
        val ind = info[0]
        if (ind != '!' && ind != '=' && ind != '@' && ind != '/') return null
        var rest = info.substring(1)
        if (ind == '@' || ind == '/') {
            if (rest.length < 7) return null
            rest = rest.substring(7)
        }
        val lat: Double
        val lon: Double
        val table: String
        val tail: String
        val m = POS_RE.find(rest)
        if (m != null) {
            var la = m.groupValues[1].toDouble() + m.groupValues[2].toDouble() / 60.0
            if (m.groupValues[3] == "S") la = -la
            var lo = m.groupValues[5].toDouble() + m.groupValues[6].toDouble() / 60.0
            if (m.groupValues[7] == "W") lo = -lo
            lat = la
            lon = lo
            table = m.groupValues[4]
            tail = rest.substring(m.value.length)
        } else {
            // 压缩位置格式：/YYYYXXXX$csT
            if (rest.length < 9) return null
            val b = IntArray(4)
            for (i in 0 until 4) {
                val c = rest[i + 1].code
                if (c < 0x21 || c > 0x7b) return null
                b[i] = c - 33
            }
            var v1 = 0.0
            for (i in 0 until 4) v1 = v1 * 91.0 + b[i]
            for (i in 0 until 4) {
                val c = rest[i + 5].code
                if (c < 0x21 || c > 0x7b) return null
                b[i] = c - 33
            }
            var v2 = 0.0
            for (i in 0 until 4) v2 = v2 * 91.0 + b[i]
            lat = 90.0 - v1 / 380926.0
            lon = -180.0 + v2 / 190463.0
            table = rest.substring(0, 1)
            tail = rest.substring(9)
        }
        if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return null
        if (tail.isEmpty()) {
            return AprsPosition(call, lat, lon, table = table, symbol = ">", raw = raw)
        }
        val sym = tail.substring(0, 1)
        var body = tail.substring(1)
        var course: Double? = null
        var speed: Double? = null
        var alt: Double? = null
        val cs = CS_RE.find(body)
        if (cs != null) {
            course = cs.groupValues[1].toDouble()
            speed = cs.groupValues[2].toDouble() * 1.852
            body = body.substring(cs.value.length)
        }
        val altM = ALT_RE.find(body)
        if (altM != null) alt = altM.groupValues[1].toDouble() * 0.3048
        var comment = body.replace(COMMENT_ALT_RE, "").replace(TELEM_RE, "").trim()
        if (comment.length > 160) comment = comment.substring(0, 160)
        return AprsPosition(call, lat, lon, speed, course, alt, comment, table, sym, System.currentTimeMillis(), raw)
    }

    /** 解析 NMEA GPRMC/GPGGA/GNRMC/GNGGA */
    fun parseNmea(line: String, call: String): AprsPosition? {
        val s = line.trim()
        if (!s.startsWith("$")) return null
        val parts = s.split(',')
        if (parts.size < 6) return null
        val type = parts[0].substringAfterLast('$')
        return try {
            when {
                type.endsWith("RMC") && parts.size >= 9 && parts[2] == "A" -> {
                    val lat = nmeaCoord(parts[3], parts[4], "S") ?: return null
                    val lon = nmeaCoord(parts[5], parts[6], "W") ?: return null
                    AprsPosition(
                        call, lat, lon,
                        speedKmh = parts[7].toDoubleOrNull()?.times(1.852),
                        course = parts[8].toDoubleOrNull(),
                        comment = "NMEA $type",
                        raw = s
                    )
                }
                type.endsWith("GGA") && parts.size >= 10 -> {
                    val lat = nmeaCoord(parts[2], parts[3], "S") ?: return null
                    val lon = nmeaCoord(parts[4], parts[5], "W") ?: return null
                    AprsPosition(
                        call, lat, lon,
                        altM = parts[9].toDoubleOrNull(),
                        comment = "NMEA $type",
                        raw = s
                    )
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun nmeaCoord(v: String, hemi: String, negative: String): Double? {
        val d = v.toDoubleOrNull() ?: return null
        val deg = floor(d / 100.0)
        val min = d - deg * 100.0
        var out = deg + min / 60.0
        if (hemi.uppercase() == negative) out = -out
        return out
    }

    /** 解析 AX.25 UI 帧（已去掉 KISS/HDLC 封装） */
    fun parseAx25(frame: ByteArray): AprsPosition? {
        if (frame.size < 17) return null
        val src = callFromAddr(frame, 7) ?: return null
        val control = frame[14].toInt() and 0xFF
        if (control != 0x03) return null
        val pid = frame[15].toInt() and 0xFF
        if (pid != 0xF0) return null
        val info = String(frame, 16, frame.size - 16, Charsets.US_ASCII)
        return parsePayload(src, info, "$src>APRS:$info")
    }

    private fun callFromAddr(buf: ByteArray, off: Int): String? {
        if (off + 7 > buf.size) return null
        val sb = StringBuilder()
        for (i in 0 until 6) {
            val c = (buf[off + i].toInt() and 0xFF) shr 1
            if (c == 0x20) break
            if (c < 0x20 || c > 0x7E) return null
            sb.append(c.toChar())
        }
        if (sb.isEmpty()) return null
        val ssid = (buf[off + 6].toInt() and 0xFE) shr 1
        val call = sb.toString().uppercase()
        return if (ssid > 0) "$call-$ssid" else call
    }

    /** AX.25 FCS（CRC-16/X.25 反射） */
    fun crc16(data: ByteArray, len: Int): Int {
        var crc = 0xFFFF
        for (i in 0 until len) {
            var v = data[i].toInt() and 0xFF
            for (b in 0 until 8) {
                if (((crc xor v) and 1) != 0) crc = (crc shr 1) xor 0x8408 else crc = crc shr 1
                v = v shr 1
            }
        }
        return crc xor 0xFFFF
    }
}

/**
 * HDLC 解帧器：输入 NRZI 解码后的电平位（0/1），输出通过 FCS 校验的 AX.25 帧。
 * 采用 0x7E 标志位切分帧，帧内去掉 5 个连续 1 后的填充 0。
 */
class HdlcDeframer {
    private val bits = ArrayList<Int>()
    private var lastFlagEnd = -1
    private var pending = ArrayList<ByteArray>()

    fun feedLevelBit(bit: Int): List<ByteArray> {
        bits.add(bit and 1)
        val n = bits.size
        if (n >= 8) {
            val isFlag = bits[n - 8] == 0 && bits[n - 7] == 1 && bits[n - 6] == 1 && bits[n - 5] == 1 &&
                bits[n - 4] == 1 && bits[n - 3] == 1 && bits[n - 2] == 1 && bits[n - 1] == 0
            if (isFlag) {
                if (lastFlagEnd >= 0 && n - 8 > lastFlagEnd) {
                    val frame = decode(bits, lastFlagEnd, n - 8)
                    if (frame != null) pending.add(frame)
                }
                lastFlagEnd = n
                // 丢弃已经消费的历史位，避免无限增长
                if (bits.size > 8192) {
                    val cut = lastFlagEnd - 8
                    if (cut > 0) {
                        bits.subList(0, cut).clear()
                        lastFlagEnd -= cut
                    }
                }
            }
        }
        if (pending.isEmpty()) return emptyList()
        val out = ArrayList(pending)
        pending = ArrayList()
        return out
    }

    private fun decode(src: ArrayList<Int>, from: Int, to: Int): ByteArray? {
        if (to - from < 16) return null
        val out = ArrayList<Byte>()
        var ones = 0
        var acc = 0
        var count = 0
        var i = from
        while (i < to) {
            val bit = src[i]
            if (ones == 5) {
                if (bit == 0) { // 填充位，跳过
                    ones = 0
                    i++
                    continue
                }
                // 超过 5 个 1 视为异常，丢弃该帧
                return null
            }
            if (bit == 1) ones++ else ones = 0
            acc = (acc shl 1) or bit
            count++
            if (count == 8) {
                out.add((acc and 0xFF).toByte())
                acc = 0
                count = 0
                if (out.size > 512) return null
            }
            i++
        }
        if (count != 0 || out.size < 2) return null
        val arr = out.toByteArray()
        val n = arr.size
        val fcs = AprsParser.crc16(arr, n - 2)
        val got = (arr[n - 2].toInt() and 0xFF) or ((arr[n - 1].toInt() and 0xFF) shl 8)
        if (fcs != got) return null
        return arr.copyOfRange(0, n - 2)
    }
}

/**
 * 蓝牙串口 / BLE 字节流解析：自动识别 KISS 帧、APRS 文本行、NMEA 语句。
 */
class AprsStreamParser(private val defaultCall: String = "BI1GHP") {
    private val buf = ArrayList<Byte>()

    fun feed(data: ByteArray, length: Int = data.size): List<AprsPosition> {
        for (i in 0 until length) buf.add(data[i])
        val out = ArrayList<AprsPosition>()
        // 先尝试提取 KISS 帧（0xC0 ... 0xC0）
        var idx = buf.indexOf(0xC0.toByte())
        while (idx >= 0) {
            val next = indexOfFrom(0xC0.toByte(), idx + 1)
            if (next < 0) break
            if (next > idx + 1) {
                val frame = extractKiss(idx + 1, next)
                if (frame != null) {
                    AprsParser.parseAx25(frame)?.let { out.add(it) }
                }
            }
            // 移除到该帧结束
            buf.subList(0, next + 1).clear()
            idx = buf.indexOf(0xC0.toByte())
        }
        // 再按文本行解析
        if (buf.isNotEmpty() && !buf.contains(0xC0.toByte())) {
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
                    AprsParser.parseLine(t)?.let { out.add(it) }
                    if (!out.any { it.raw == t }) {
                        AprsParser.parseNmea(t, defaultCall)?.let { out.add(it) }
                    }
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
        val cmd = buf[start].toInt() and 0x0F
        if (cmd != 0) return null // 只处理数据帧
        val out = ArrayList<Byte>()
        var i = start + 1
        while (i < end) {
            val v = buf[i].toInt() and 0xFF
            if (v == 0xDB && i + 1 < end) {
                val nv = buf[i + 1].toInt() and 0xFF
                i += 2
                when (nv) {
                    0xDC -> out.add(0xC0.toByte())
                    0xDD -> out.add(0xDB.toByte())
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
}
