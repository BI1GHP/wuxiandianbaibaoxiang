package com.wc.cwtrainer.core

/**
 * 泉盛 UV-K10 Pro（Quansheng K10 Pro）私有 BLE 协议解析。
 *
 * 电台不是标准 TNC，BLE 串口上跑的是泉盛自定义帧：
 *   `AB CD len_lo len_hi payload... crc_lo crc_hi DC BA`
 * - 长度 little-endian；CRC-16/X.25（初值 0xFFFF、多项式 0x8408、结果取反）little-endian；
 * - payload 可能是 APRS TNC2 文本、裸 AX.25 帧，或 0x02E1 命令帧（8 字节头 + 128 字节数据区，
 *   其中前 frameLength 字节为 AX.25 帧）；
 * - 部分固件分支会对 payload 做 16 字节 XOR，两种都尝试。
 *
 * 协议参考：开源项目 APRSLocus 的 UvK10Framing（lib/tnc_framing.dart）与 BLE 特征定义。
 */
object K10Protocol {
    /** 逆向得到的 16 字节 XOR 密钥 */
    private val XOR_KEY = intArrayOf(
        0x7D, 0x18, 0x20, 0x7F, 0x0E, 0xD1, 0x41, 0xEE,
        0xA3, 0x4D, 0x29, 0x2E, 0x84, 0xF2, 0xA8, 0x71
    )

    /** AX.25 帧（不含 FCS）转 TNC2 文本：SRC>DEST,PATH:info */
    fun ax25ToTnc2(frame: ByteArray): String? {
        if (frame.size < 16) return null
        val dest = readAddr(frame, 0) ?: return null
        if (dest.last) return null
        var off = 7
        if (off + 7 > frame.size) return null
        val src = readAddr(frame, off) ?: return null
        off += 7
        val digis = ArrayList<String>()
        var last = dest.last || src.last
        while (!last && off + 7 <= frame.size && digis.size < 8) {
            val d = readAddr(frame, off) ?: break
            val used = (frame[off + 6].toInt() and 0x80) != 0
            off += 7
            last = d.last
            var s = d.call
            if (d.ssid > 0) s = "$s-${d.ssid}"
            if (used) s = "$s*"
            digis.add(s)
        }
        if (!last || off + 2 > frame.size) return null
        val ctrl = frame[off].toInt() and 0xFF
        off++
        // 只认 UI 帧（0x03 及其 PF 变体）
        if ((ctrl and 0xEF) != 0x03) return null
        off++ // 跳过 PID
        if (off > frame.size) return null
        val info = decodeInfo(frame.copyOfRange(off, frame.size))
        val srcFull = if (src.ssid > 0) "${src.call}-${src.ssid}" else src.call
        val destFull = if (dest.ssid > 0) "${dest.call}-${dest.ssid}" else dest.call
        val head = if (digis.isEmpty()) "$srcFull>$destFull" else "$srcFull>$destFull,${digis.joinToString(",")}"
        return "$head:$info"
    }

    private data class Addr(val call: String, val ssid: Int, val last: Boolean)

    private fun readAddr(buf: ByteArray, off: Int): Addr? {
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
        val last = (buf[off + 6].toInt() and 0x80) != 0
        return Addr(sb.toString().uppercase(), ssid, last)
    }

    private fun decodeInfo(bytes: ByteArray): String {
        var end = bytes.size
        while (end > 0 && bytes[end - 1].toInt() == 0) end--
        val b = if (end == bytes.size) bytes else bytes.copyOfRange(0, end)
        return try {
            val s = String(b, Charsets.UTF_8)
            if (s.contains('\uFFFD')) String(b, Charsets.ISO_8859_1) else s
        } catch (e: Exception) {
            String(b, Charsets.ISO_8859_1)
        }
    }

    internal fun xorKey(): IntArray = XOR_KEY

    /** 编码 K10 私有帧：AB CD len_lo len_hi payload crc_lo crc_hi DC BA */
    fun encodeFrame(payload: ByteArray): ByteArray {
        val out = ByteArray(4 + payload.size + 4)
        out[0] = 0xAB.toByte()
        out[1] = 0xCD.toByte()
        out[2] = (payload.size and 0xFF).toByte()
        out[3] = ((payload.size shr 8) and 0xFF).toByte()
        System.arraycopy(payload, 0, out, 4, payload.size)
        val crc = AprsParser.crc16(payload, payload.size)
        out[4 + payload.size] = (crc and 0xFF).toByte()
        out[5 + payload.size] = ((crc shr 8) and 0xFF).toByte()
        out[out.size - 2] = 0xDC.toByte()
        out[out.size - 1] = 0xBA.toByte()
        return out
    }

    /** 构造 K10 读取/握手请求帧（0x02BC），手动读取时用于唤醒电台数据通道 */
    fun buildReadRequest(): ByteArray {
        val payload = ByteArray(28)
        payload[0] = 0xBC.toByte()
        payload[1] = 0x02
        payload[2] = 24
        payload[3] = 0
        val nonce = (System.nanoTime() and 0x7FFFFFFF).toInt().coerceAtLeast(1)
        payload[4] = (nonce and 0xFF).toByte()
        payload[5] = ((nonce shr 8) and 0xFF).toByte()
        payload[6] = ((nonce shr 16) and 0xFF).toByte()
        payload[7] = ((nonce shr 24) and 0xFF).toByte()
        val sec = (System.currentTimeMillis() / 1000).toInt()
        payload[8] = (sec and 0xFF).toByte()
        payload[9] = ((sec shr 8) and 0xFF).toByte()
        payload[10] = ((sec shr 16) and 0xFF).toByte()
        payload[11] = ((sec shr 24) and 0xFF).toByte()
        return encodeFrame(payload)
    }
}

/**
 * K10 私有帧流解析器：喂入 BLE 通知字节，输出解析出的 APRS 位置信标。
 */
class K10FrameParser(private val defaultCall: String = "K10") {
    private val buf = ArrayList<Byte>()

    fun reset() {
        buf.clear()
    }

    /** 兼容旧调用：只返回位置信标 */
    fun feed(data: ByteArray): List<AprsPosition> = feedPackets(data).mapNotNull { it.position }

    /** 解析 K10 收到的完整 APRS 信息（位置 / 消息 / 手台 GPRS·GPS 定位） */
    fun feedPackets(data: ByteArray): List<BtAprsPacket> {
        for (b in data) buf.add(b)
        val out = ArrayList<BtAprsPacket>()
        while (true) {
            val start = headerIndex()
            if (start < 0) {
                if (buf.size > 1) buf.subList(0, buf.size - 1).clear()
                break
            }
            if (start > 0) buf.subList(0, start).clear()
            if (buf.size < 4) break
            val len = (buf[2].toInt() and 0xFF) or ((buf[3].toInt() and 0xFF) shl 8)
            if (len <= 0 || len > MAX_PAYLOAD) {
                buf.removeAt(0)
                continue
            }
            val total = 4 + len + 4
            if (buf.size < total) break
            val payload = ByteArray(len) { buf[4 + it] }
            val crc = (buf[4 + len].toInt() and 0xFF) or ((buf[5 + len].toInt() and 0xFF) shl 8)
            val tail0 = buf[total - 2].toInt() and 0xFF
            val tail1 = buf[total - 1].toInt() and 0xFF
            val ok = tail0 == 0xDC && tail1 == 0xBA && crc == AprsParser.crc16(payload, len)
            if (!ok) {
                buf.removeAt(0)
                continue
            }
            buf.subList(0, total).clear()
            if (isCpsReply(payload)) continue
            decodePayload(payload)?.let { out.add(it) }
        }
        if (buf.size > 8192) buf.clear()
        return out
    }

    private fun headerIndex(): Int {
        for (i in 0 until buf.size - 1) {
            if ((buf[i].toInt() and 0xFF) == 0xAB && (buf[i + 1].toInt() and 0xFF) == 0xCD) return i
        }
        return -1
    }

    /** 写频/CPS 应答帧不是 APRS 数据，跳过避免误解析 */
    private fun isCpsReply(body: ByteArray): Boolean {
        if (body.size < 4) return false
        val cmdLen = (body[2].toInt() and 0xFF) or ((body[3].toInt() and 0xFF) shl 8)
        if (cmdLen != body.size - 4) return false
        val cmd = (body[0].toInt() and 0xFF) or ((body[1].toInt() and 0xFF) shl 8)
        return when (cmd) {
            0x02BD -> body.size == 56
            0x02C4 -> body.size in 13..140
            0x02C6, 0x02DE -> body.size == 8
            else -> false
        }
    }

    private fun decodePayload(payload: ByteArray): BtAprsPacket? {
        val candidates = listOf(payload, xor(payload))
        for (c in candidates) {
            // 0x02E1：电台收到的 APRS 报文（8 字节头 + 最多 128 字节 AX.25 帧）
            if (c.size >= 8 && (c[0].toInt() and 0xFF) == 0xE1 && (c[1].toInt() and 0xFF) == 0x02) {
                val cmdLen = (c[2].toInt() and 0xFF) or ((c[3].toInt() and 0xFF) shl 8)
                val frameLen = (c[4].toInt() and 0xFF) or ((c[5].toInt() and 0xFF) shl 8)
                if (cmdLen == c.size - 4 && frameLen in 1..128 && 8 + frameLen <= c.size) {
                    // 原厂固件超长会被截断到 128，无法保证完整，跳过
                    if (frameLen < 128) {
                        val frame = c.copyOfRange(8, 8 + frameLen)
                        val tnc2 = K10Protocol.ax25ToTnc2(frame)
                        if (tnc2 != null) tnc2Packet(tnc2)?.let { return it }
                    }
                }
                continue
            }
            // TNC2 文本
            val text = asText(c)
            if (text.contains('>') && text.contains(':')) {
                tnc2Packet(text)?.let { return it }
            }
            // 手台 GPRS / GPS 定位（NMEA 或 lat,lon 文本）
            parseGprsLocation(text)?.let { return it }
            // 裸 AX.25 帧
            val tnc2 = K10Protocol.ax25ToTnc2(c)
            if (tnc2 != null) tnc2Packet(tnc2)?.let { return it }
        }
        return null
    }

    private fun tnc2Packet(line: String): BtAprsPacket? {
        val s = line.trim()
        val gt = s.indexOf('>')
        val colon = s.indexOf(':')
        if (gt <= 0 || colon <= gt) return null
        val src = s.substring(0, gt).trim().uppercase()
        val header = s.substring(gt + 1, colon).split(',')
        val dest = header.firstOrNull()?.trim()?.uppercase() ?: "APRS"
        val path = header.drop(1).map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        val info = s.substring(colon + 1)
        val pos = AprsParser.parsePayload(src, info, s)
        var msg: String? = null
        var msgTo: String? = null
        if (info.startsWith(":") && info.length >= 11) {
            msgTo = info.substring(1, 10).trim().uppercase()
            msg = info.substring(11).trim().takeIf { it.isNotEmpty() }
        }
        return BtAprsPacket(
            call = src,
            dest = dest,
            path = path,
            info = info,
            rawLine = s,
            position = pos,
            message = msg,
            messageTo = msgTo,
            time = System.currentTimeMillis(),
            fromKiss = false
        )
    }

    /** 手台 GPRS / GPS 定位数据：支持 NMEA RMC/GGA 与 lat/lon 文本 */
    private fun parseGprsLocation(text: String): BtAprsPacket? {
        val t = text.trim()
        if (t.isEmpty() || t.length > 400) return null
        val upper = t.uppercase()
        val nmea = if (upper.contains("RMC") || upper.contains("GGA") || upper.startsWith("\$GP") || upper.startsWith("\$GN")) {
            AprsParser.parseNmea(t, defaultCall)
        } else null
        if (nmea != null) {
            return BtAprsPacket(
                call = nmea.call,
                dest = "NMEA",
                info = t,
                rawLine = t,
                position = nmea.copy(comment = nmea.comment.ifBlank { "K10 GPRS/GPS" }),
                fromKiss = false
            )
        }
        // lat=39.9042, lon=116.4074 / GPRS:39.9042,116.4074
        val latLon = Regex("""(?i)(?:lat|纬度)\s*[:=]?\s*(-?\d{1,2}\.\d+)[,;\s]+(?:lon|lng|经度)\s*[:=]?\s*(-?\d{1,3}\.\d+)""").find(t)
        val pair = latLon ?: Regex("""(?i)(?:gprs|gps|loc|position)\s*[:=]?\s*(-?\d{1,2}\.\d+)\s*[,/\s]\s*(-?\d{1,3}\.\d+)""").find(t)
        val m = pair ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) return null
        val pos = AprsPosition(
            call = defaultCall.uppercase(),
            lat = lat,
            lon = lon,
            comment = "K10 GPRS/GPS 定位",
            raw = t
        )
        return BtAprsPacket(
            call = pos.call,
            dest = "K10-GPS",
            info = t,
            rawLine = t,
            position = pos,
            fromKiss = false
        )
    }

    private fun xor(data: ByteArray): ByteArray {
        val key = K10Protocol.xorKey()
        val out = ByteArray(data.size)
        for (i in data.indices) {
            out[i] = (data[i].toInt() xor key[i % key.size]).toByte()
        }
        return out
    }

    private fun asText(data: ByteArray): String {
        var end = data.size
        while (end > 0 && data[end - 1].toInt() == 0) end--
        val b = if (end == data.size) data else data.copyOfRange(0, end)
        return String(b, Charsets.ISO_8859_1).trim()
    }

    companion object {
        private const val MAX_PAYLOAD = 1024
    }
}
