package com.wc.cwtrainer.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.LruCache
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.wc.cwtrainer.core.AprsStation
import com.wc.cwtrainer.core.AprsTrackPoint
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * APP 原生 APRS 标准地图（不依赖 WebView / 网页版）：
 * - 直接加载高德标准栅格瓦片（style=8，标准道路地图）；
 * - 支持拖动、双指缩放、双击放大、点击信标；
 * - WGS-84 数据自动转 GCJ-02 与瓦片对齐；
 * - 绘制信标、选中轨迹、新信标跳跃与接收/转发路径动画。
 */
class AprsNativeMapView(context: Context) : View(context) {

    var onSelect: ((AprsStation?) -> Unit)? = null
    var onNewBeacon: ((AprsStation) -> Unit)? = null
    var onCenterChanged: ((Double, Double) -> Unit)? = null
    private var lastCenterNotify = 0L

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private var stations: List<AprsStation> = emptyList()
    private var stationMap: HashMap<String, AprsStation> = HashMap()
    private var prevMap: HashMap<String, AprsStation> = HashMap()
    private var track: List<AprsTrackPoint> = emptyList()
    private var selectedCall: String? = null
    // 锁定查看：仅显示并居中某台站，其余信标与本机位置隐藏
    private var lockCall: String? = null
    private var lockStation: AprsStation? = null
    private var myLat: Double? = null
    private var myLon: Double? = null
    private var pinLat: Double? = null
    private var pinLon: Double? = null
    private val pinCancelRect = RectF()

    // 地图中心与缩放（中心使用 GCJ-02 坐标，与高德瓦片一致）
    private var centerLatGcj = 39.9056
    private var centerLonGcj = 116.4106
    private var zoom = 4.0
    private var nightMode = false
    private var gridShow = false
    private var cqShow = false
    private var ituShow = false
    private val zoneData: AprsZones.Data? by lazy {
        runCatching { AprsZones.get(context) }.getOrNull()
    }

    private var anim: AnimState? = null

    private data class GeoPoint(val lat: Double, val lon: Double)

    private data class AnimLine(
        val points: List<GeoPoint>,
        val color: Int,
        val widthDp: Float,
        val dashed: Boolean
    )

    private data class AnimState(
        val call: String,
        val startedAt: Long,
        val duration: Long,
        val lines: List<AnimLine>,
        val lat: Double,
        val lon: Double
    )

    // 官方 APRS 符号集（来源：https://github.com/hessu/aprs-symbols/，16 列 x 6 行精灵图）
    private val symPrimary: Bitmap? by lazy { loadAssetBitmap("aprs/sym0.png") }
    private val symSecondary: Bitmap? by lazy { loadAssetBitmap("aprs/sym1.png") }
    private val symPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    // 夜间黑底标准地图：对浅色标准瓦片做反色 + 压暗 + 冷色调色
    private val nightTilePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply {
            set(floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            ))
            postConcat(ColorMatrix().apply { setSaturation(0.55f) })
            postConcat(ColorMatrix().apply { setScale(0.80f, 0.84f, 0.90f, 1f) })
            postConcat(ColorMatrix(floatArrayOf(
                1f, 0f, 0f, 0f, 14f,
                0f, 1f, 0f, 0f, 18f,
                0f, 0f, 1f, 0f, 26f,
                0f, 0f, 0f, 1f, 0f
            )))
        })
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(205, 2, 8, 18)
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#22D3EE")
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(238, 255, 255, 255)
    }
    private val headFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val headStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val coordBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(190, 13, 17, 23)
    }
    private val coordTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        color = Color.parseColor("#E6EDF7")
        textSize = 10f * scaledDensity
        textAlign = Paint.Align.LEFT
    }
    private val gridHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val gridLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val gridLabelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val gridLabelStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val gridTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val zoneFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val zoneHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val zoneLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val zoneLabelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val zoneLabelBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val zoneTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val aimHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(230, 255, 255, 255)
    }
    private val aimLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(235, 2, 132, 199)
    }
    private val aimDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(245, 2, 132, 199)
    }
    private val pinFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#0EA5E9")
    }
    private val pinStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val pinInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val pinShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(70, 0, 0, 0)
    }
    private val bubbleBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(246, 255, 255, 255)
    }
    private val bubbleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#38BDF8")
    }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = Color.parseColor("#0F172A")
        textAlign = Paint.Align.LEFT
    }
    private val bubbleSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        color = Color.parseColor("#0369A1")
        textAlign = Paint.Align.LEFT
    }
    private val bubbleCancelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val bubbleCancelStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#38BDF8")
    }
    private val bubbleCancelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = Color.parseColor("#0369A1")
        textAlign = Paint.Align.CENTER
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (scaleDetector.isInProgress) return false
            panBy(distanceX, distanceY)
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (pinLat != null && pinCancelRect.contains(e.x, e.y)) {
                clearPin()
                return true
            }
            performClick()
            handleTap(e.x, e.y)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            val g = screenToGeoGcj(e.x, e.y)
            val w = gcj02ToWgs84(g.first, g.second)
            pinLat = w.first
            pinLon = w.second
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            zoomAround(e.x, e.y, 1.6f)
            return true
        }
    })

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomAround(detector.focusX, detector.focusY, detector.scaleFactor)
            return true
        }
    })

    init {
        isClickable = true
        val g = wgs84ToGcj02(39.9042, 116.4074)
        centerLatGcj = g.first
        centerLonGcj = g.second
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    /** 更新信标列表：识别新数据并触发跳跃/路径动画 */
    fun setStations(list: List<AprsStation>) {
        val next = HashMap<String, AprsStation>()
        for (st in list) next[st.call.uppercase()] = st
        val oldMap = stationMap
        val now = System.currentTimeMillis()
        val fresh = ArrayList<Pair<AprsStation, AprsStation>>()
        if (oldMap.isNotEmpty()) {
            for ((call, st) in next) {
                val old = oldMap[call] ?: continue
                if (st.time > old.time && now - st.time < 10 * 60_000L) {
                    fresh.add(st to old)
                }
            }
        }
        if (fresh.isNotEmpty()) {
            fresh.sortByDescending { it.first.time }
            for ((st, old) in fresh.take(3)) {
                triggerAnim(st, old)
                onNewBeacon?.invoke(st)
            }
        }
        prevMap = oldMap
        stationMap = next
        stations = list
        val lc = lockCall
        if (lc != null) {
            lockStation = next[lc] ?: lockStation
        }
        invalidate()
    }

    /** 锁定查看某信标：地图居中并拉近，仅单独显示该信标 */
    fun focusStation(st: AprsStation) {
        lockCall = st.call.uppercase()
        lockStation = st
        selectedCall = lockCall
        anim = null
        pinLat = null
        pinLon = null
        pinCancelRect.setEmpty()
        val g = wgs84ToGcj02(st.lat, st.lon)
        centerLatGcj = g.first.coerceIn(-85.0, 85.0)
        centerLonGcj = normalizeLon(g.second)
        zoom = 14.0
        invalidate()
        notifyCenter(true)
    }

    /** 取消锁定查看，恢复显示全部信标 */
    fun clearLockView() {
        if (lockCall == null && lockStation == null) return
        lockCall = null
        lockStation = null
        selectedCall = null
        anim = null
        invalidate()
    }

    fun setTrack(list: List<AprsTrackPoint>) {
        track = list
        invalidate()
    }

    fun setMyLocation(lat: Double?, lon: Double?) {
        myLat = lat
        myLon = lon
        invalidate()
    }

    /** 清除长按图钉 */
    fun clearPin() {
        if (pinLat == null && pinLon == null) return
        pinLat = null
        pinLon = null
        pinCancelRect.setEmpty()
        invalidate()
    }

    fun selectStation(call: String?, replay: Boolean = true) {
        selectedCall = call?.uppercase()
        if (call == null) {
            track = emptyList()
            invalidate()
            return
        }
        if (replay) {
            val st = stationMap[call.uppercase()]
            if (st != null) triggerAnim(st, prevMap[call.uppercase()])
        }
        invalidate()
    }

    fun centerOn(lat: Double, lon: Double, zoomTo: Double? = null) {
        val g = wgs84ToGcj02(lat, lon)
        centerLatGcj = g.first.coerceIn(-85.0, 85.0)
        centerLonGcj = normalizeLon(g.second)
        if (zoomTo != null) zoom = zoomTo.coerceIn(2.0, 18.0)
        invalidate()
        notifyCenter(true)
    }

    fun currentZoom(): Double = zoom

    fun currentCenterWgs(): Pair<Double, Double> = gcj02ToWgs84(centerLatGcj, centerLonGcj)

    private fun notifyCenter(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastCenterNotify < 90L) return
        lastCenterNotify = now
        val w = gcj02ToWgs84(centerLatGcj, centerLonGcj)
        onCenterChanged?.invoke(w.first, w.second)
    }

    fun zoomBy(delta: Double) {
        zoom = (zoom + delta).coerceIn(2.0, 18.0)
        invalidate()
    }

    /** 切换夜间黑底标准地图 */
    fun setNightMode(enabled: Boolean) {
        if (nightMode == enabled) return
        nightMode = enabled
        invalidate()
    }

    /** 显示 / 隐藏梅登海德网格 */
    fun setGridVisible(visible: Boolean) {
        if (gridShow == visible) return
        gridShow = visible
        invalidate()
    }

    /** 显示 / 隐藏 CQ 分区 */
    fun setCqZonesVisible(visible: Boolean) {
        if (cqShow == visible) return
        cqShow = visible
        invalidate()
    }

    /** 显示 / 隐藏 ITU 分区 */
    fun setItuZonesVisible(visible: Boolean) {
        if (ituShow == visible) return
        ituShow = visible
        invalidate()
    }

    private fun normalizeLon(lon: Double): Double {
        var v = lon
        while (v > 180.0) v -= 360.0
        while (v < -180.0) v += 360.0
        return v
    }

    private fun panBy(dx: Float, dy: Float) {
        val z = zoom
        val cx = lonToX(centerLonGcj, z) + dx
        val cy = latToY(centerLatGcj, z) + dy
        val world = worldSize(z)
        centerLonGcj = xToLon(cx, z)
        centerLatGcj = yToLat(cy.coerceIn(0.0, world), z).coerceIn(-85.0, 85.0)
        invalidate()
        notifyCenter()
    }

    private fun zoomAround(focusX: Float, focusY: Float, factor: Float) {
        if (factor <= 0f) return
        val before = screenToGeoGcj(focusX, focusY)
        val nextZoom = (zoom + ln(factor.toDouble()) / ln(2.0)).coerceIn(2.0, 18.0)
        zoom = nextZoom
        val wx = lonToX(before.second, zoom)
        val wy = latToY(before.first, zoom)
        val cx = wx - (focusX - width / 2.0)
        val cy = wy - (focusY - height / 2.0)
        val world = worldSize(zoom)
        centerLonGcj = normalizeLon(xToLon(cx, zoom))
        centerLatGcj = yToLat(cy.coerceIn(0.0, world), zoom).coerceIn(-85.0, 85.0)
        invalidate()
        notifyCenter()
    }

    private fun screenToGeoGcj(x: Float, y: Float): Pair<Double, Double> {
        val z = zoom
        val cx = lonToX(centerLonGcj, z)
        val cy = latToY(centerLatGcj, z)
        val lon = xToLon(cx + (x - width / 2.0), z)
        val lat = yToLat(cy + (y - height / 2.0), z)
        return Pair(lat, lon)
    }

    private fun geoToScreen(latWgs: Double, lonWgs: Double): OffsetF {
        val g = wgs84ToGcj02(latWgs, lonWgs)
        val z = zoom
        val wx = lonToX(g.second, z)
        val wy = latToY(g.first, z)
        val cx = lonToX(centerLonGcj, z)
        val cy = latToY(centerLatGcj, z)
        return OffsetF((width / 2.0 + wx - cx).toFloat(), (height / 2.0 + wy - cy).toFloat())
    }

    private data class OffsetF(val x: Float, val y: Float)

    private fun handleTap(x: Float, y: Float) {
        if (lockCall != null) {
            val st = lockStation
            if (st != null) {
                val p = geoToScreen(st.lat, st.lon)
                val dx = p.x - x
                val dy = p.y - y
                if (dx * dx + dy * dy < (44f * density) * (44f * density)) {
                    onSelect?.invoke(st)
                    return
                }
            }
            // 锁定状态下点击空白处：交由界面取消锁定
            onSelect?.invoke(null)
            return
        }
        var best: AprsStation? = null
        var bestD = (30f * density) * (30f * density)
        for (st in stations) {
            val p = geoToScreen(st.lat, st.lon)
            val dx = p.x - x
            val dy = p.y - y
            val d2 = dx * dx + dy * dy
            if (d2 < bestD) {
                bestD = d2
                best = st
            }
        }
        if (best != null) {
            selectStation(best.call, true)
            onSelect?.invoke(best)
        } else {
            selectStation(null, false)
            onSelect?.invoke(null)
        }
    }

    private fun triggerAnim(st: AprsStation, old: AprsStation?) {
        val digis = digiWaypoints(st)
        val receive = ArrayList<GeoPoint>()
        val moved = old != null && (abs(st.lat - old.lat) > 1e-5 || abs(st.lon - old.lon) > 1e-5)
        if (moved && old != null) {
            receive.add(GeoPoint(old.lat, old.lon))
            receive.add(GeoPoint(st.lat, st.lon))
        } else if (digis.isNotEmpty()) {
            receive.add(digis.last())
            receive.add(GeoPoint(st.lat, st.lon))
        }
        val forward = ArrayList<GeoPoint>()
        if (digis.isNotEmpty()) {
            forward.add(GeoPoint(st.lat, st.lon))
            forward.addAll(digis)
        }
        val lines = ArrayList<AnimLine>()
        if (receive.size > 1) lines.add(AnimLine(receive, Color.parseColor("#22D3EE"), 4.5f, false))
        if (forward.size > 1) lines.add(AnimLine(forward, Color.parseColor("#FBBF24"), 3.6f, true))
        anim = AnimState(st.call.uppercase(), System.currentTimeMillis(), 2000L, lines, st.lat, st.lon)
        postInvalidateOnAnimation()
    }

    private fun digiWaypoints(st: AprsStation): List<GeoPoint> {
        val out = ArrayList<GeoPoint>()
        for (token in st.path) {
            val raw = token.replace("*", "").trim().uppercase()
            if (raw.isEmpty()) continue
            if (Regex("^(WIDE|RELAY|TRACE|TCPIP|TCPXX|APRS|APZ|CW|IGATE|NOGATE|RFONLY|Q[A-Z]{2}).*").matches(raw)) continue
            val base = raw.substringBefore('-')
            val found = stations.firstOrNull {
                it.call.equals(raw, true) || it.call.substringBefore('-').equals(base, true)
            }
            if (found != null) out.add(GeoPoint(found.lat, found.lon))
        }
        return out
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        canvas.drawColor(if (nightMode) Color.rgb(10, 16, 27) else Color.rgb(232, 237, 242))
        val now = System.currentTimeMillis()
        drawTiles(canvas)
        if (gridShow) drawMaidenheadGrid(canvas)
        if (cqShow || ituShow) drawRadioZones(canvas)
        drawTrack(canvas)
        drawAnim(canvas, now)
        if (lockCall == null) drawMyLocation(canvas)
        drawStations(canvas, now)
        if (lockCall == null) drawCenterAim(canvas)
        drawPin(canvas)
        if (anim != null) postInvalidateOnAnimation()
    }

    /** 屏幕中心准星：明确当前地图指向位置 */
    private fun drawCenterAim(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = 8f * density
        val inner = 2f * density
        val outer = 13f * density
        aimHaloPaint.strokeWidth = 4.2f * density
        aimLinePaint.strokeWidth = 1.7f * density

        // 外圈光晕与主环
        canvas.drawCircle(cx, cy, r, aimHaloPaint)
        canvas.drawCircle(cx, cy, r, aimLinePaint)
        // 四向刻度
        val dirs = arrayOf(
            floatArrayOf(cx + r + inner, cy, cx + outer, cy),
            floatArrayOf(cx - r - inner, cy, cx - outer, cy),
            floatArrayOf(cx, cy + r + inner, cx, cy + outer),
            floatArrayOf(cx, cy - r - inner, cx, cy - outer)
        )
        for (d in dirs) {
            canvas.drawLine(d[0], d[1], d[2], d[3], aimHaloPaint)
            canvas.drawLine(d[0], d[1], d[2], d[3], aimLinePaint)
        }
        // 中心点
        canvas.drawCircle(cx, cy, 3.6f * density, aimHaloPaint.apply { style = Paint.Style.FILL })
        canvas.drawCircle(cx, cy, 2.2f * density, aimDotPaint)
        aimHaloPaint.style = Paint.Style.STROKE
    }

    /** 长按图钉：显示坐标 / 网格 / 分区标签，右上角 × 可取消 */
    private fun drawPin(canvas: Canvas) {
        val lat = pinLat ?: return
        val lon = pinLon ?: return
        val p = geoToScreen(lat, lon)
        val headR = 7f * density
        val headCy = p.y - 21f * density

        // 底部阴影
        canvas.drawOval(
            RectF(p.x - 5f * density, p.y - 2f * density, p.x + 5f * density, p.y + 2f * density),
            pinShadowPaint
        )
        // 针尖 + 圆头
        val tri = Path().apply {
            moveTo(p.x - headR * 0.72f, headCy + headR * 0.5f)
            lineTo(p.x + headR * 0.72f, headCy + headR * 0.5f)
            lineTo(p.x, p.y)
            close()
        }
        pinStrokePaint.strokeWidth = 2.2f * density
        canvas.drawPath(tri, pinFillPaint)
        canvas.drawPath(tri, pinStrokePaint)
        canvas.drawCircle(p.x, headCy, headR, pinFillPaint)
        canvas.drawCircle(p.x, headCy, headR, pinStrokePaint)
        canvas.drawCircle(p.x, headCy, 2.8f * density, pinInnerPaint)

        // 标签文字
        val coordTxt = "图钉 %.5f°%s %.5f°%s".format(
            abs(lat), if (lat >= 0) "N" else "S",
            abs(lon), if (lon >= 0) "E" else "W"
        )
        val zones = runCatching { zoneData?.zonesAt(lat, lon) }.getOrNull()
        val subTxt = "${latLonToGrid(lat, lon).uppercase()} · CQ ${zones?.first ?: "--"} · ITU ${zones?.second ?: "--"}"
        bubbleTextPaint.textSize = 10.5f * scaledDensity
        bubbleSubPaint.textSize = 9.5f * scaledDensity
        val tw1 = bubbleTextPaint.measureText(coordTxt)
        val tw2 = bubbleSubPaint.measureText(subTxt)
        val padX = 9f * density
        val padY = 7f * density
        val gap = 3f * density
        val line1H = bubbleTextPaint.textSize
        val line2H = bubbleSubPaint.textSize
        val bubbleW = max(tw1, tw2) + padX * 2 + 8f * density
        val bubbleH = padY * 2 + line1H + gap + line2H

        var bx = p.x - bubbleW / 2f
        bx = bx.coerceIn(6f * density, (width - 6f * density - bubbleW).coerceAtLeast(6f * density))
        var by = headCy - headR - 12f * density - bubbleH
        val below = by < 6f * density
        if (below) by = p.y + 14f * density

        val rect = RectF(bx, by, bx + bubbleW, by + bubbleH)
        val rr = 10f * density
        canvas.drawRoundRect(RectF(rect.left, rect.top + 1.5f * density, rect.right, rect.bottom + 1.5f * density), rr, rr, pinShadowPaint)
        canvas.drawRoundRect(rect, rr, rr, bubbleBgPaint)
        bubbleBorderPaint.strokeWidth = 1.3f * density
        canvas.drawRoundRect(rect, rr, rr, bubbleBorderPaint)

        // 指向图钉的小三角
        val tip = Path()
        if (below) {
            tip.moveTo(p.x - 6f * density, rect.top + 1f * density)
            tip.lineTo(p.x + 6f * density, rect.top + 1f * density)
            tip.lineTo(p.x, rect.top - 7f * density)
        } else {
            tip.moveTo(p.x - 6f * density, rect.bottom - 1f * density)
            tip.lineTo(p.x + 6f * density, rect.bottom - 1f * density)
            tip.lineTo(p.x, rect.bottom + 7f * density)
        }
        tip.close()
        canvas.drawPath(tip, bubbleBgPaint)

        val tx = rect.left + padX
        canvas.drawText(coordTxt, tx, rect.top + padY - bubbleTextPaint.fontMetrics.ascent, bubbleTextPaint)
        canvas.drawText(
            subTxt,
            tx,
            rect.top + padY + line1H + gap - bubbleSubPaint.fontMetrics.ascent,
            bubbleSubPaint
        )

        // 取消按钮 ×
        val cr = 10f * density
        val ccx = rect.right
        val ccy = rect.top
        pinCancelRect.set(ccx - cr - 4f * density, ccy - cr - 4f * density, ccx + cr + 4f * density, ccy + cr + 4f * density)
        canvas.drawCircle(ccx, ccy, cr + 1.5f * density, pinShadowPaint)
        canvas.drawCircle(ccx, ccy, cr, bubbleCancelBgPaint)
        bubbleCancelStrokePaint.strokeWidth = 1.4f * density
        canvas.drawCircle(ccx, ccy, cr, bubbleCancelStrokePaint)
        bubbleCancelTextPaint.textSize = 14f * scaledDensity
        val fm = bubbleCancelTextPaint.fontMetrics
        canvas.drawText("×", ccx, ccy - (fm.ascent + fm.descent) / 2f, bubbleCancelTextPaint)
    }

    private fun drawTiles(canvas: Canvas) {
        // 使用 floor 而不是 round：缩放过程中始终等比放大当前层级瓦片，
        // 跨层级时用上级瓦片局部放大兜底，避免放大闪白屏。
        val zInt = floor(zoom).toInt().coerceIn(2, 18)
        val scale = 2.0.pow(zoom - zInt).toFloat()
        val tilePx = 256f * scale
        val worldTiles = 1 shl zInt
        val centerTileX = lonToX(centerLonGcj, zInt.toDouble()) / 256.0
        val centerTileY = latToY(centerLatGcj, zInt.toDouble()) / 256.0
        val originX = width / 2f - (centerTileX * tilePx).toFloat()
        val originY = height / 2f - (centerTileY * tilePx).toFloat()
        val minTX = floor((-originX) / tilePx).toInt() - 1
        val maxTX = floor((width - originX) / tilePx).toInt() + 1
        val minTY = floor((-originY) / tilePx).toInt() - 1
        val maxTY = floor((height - originY) / tilePx).toInt() + 1
        for (ty in minTY..maxTY) {
            if (ty < 0 || ty >= worldTiles) continue
            for (tx in minTX..maxTX) {
                val wrappedX = ((tx % worldTiles) + worldTiles) % worldTiles
                val left = originX + tx * tilePx
                val top = originY + ty * tilePx
                drawTileOrParent(canvas, zInt, wrappedX, ty, RectF(left, top, left + tilePx, top + tilePx))
            }
        }
    }

    private fun drawTileOrParent(canvas: Canvas, z: Int, x: Int, y: Int, dst: RectF): Boolean {
        val tp = if (nightMode) nightTilePaint else tilePaint
        val bmp = getTile(z, x, y)
        if (bmp != null) {
            canvas.drawBitmap(bmp, null, dst, tp)
            return true
        }
        for (dz in 1..2) {
            val pz = z - dz
            if (pz < 2) break
            val factor = 1 shl dz
            val parent = getTile(pz, x / factor, y / factor) ?: continue
            val subW = parent.width / factor
            val subH = parent.height / factor
            val ox = (x % factor) * subW
            val oy = (y % factor) * subH
            val src = Rect(ox, oy, ox + subW, oy + subH)
            canvas.drawBitmap(parent, src, dst, tp)
            return true
        }
        return false
    }

    /** 绘制梅登海德网格：标准浅色底图用深蓝描边线，夜间底图用琥珀色，标签带底片保证可读 */
    private fun drawMaidenheadGrid(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val swG = screenToGeoGcj(0f, height.toFloat())
        val neG = screenToGeoGcj(width.toFloat(), 0f)
        val sw = gcj02ToWgs84(swG.first, swG.second)
        val ne = gcj02ToWgs84(neG.first, neG.second)
        val west = min(sw.second, ne.second)
        val east = max(sw.second, ne.second)
        val south = min(sw.first, ne.first)
        val north = max(sw.first, ne.first)
        if (east - west > 180.0) return

        val dLon: Double
        val dLat: Double
        val level: Int
        val maxLabels: Int
        when {
            zoom < 4.5 -> { dLon = 20.0; dLat = 10.0; level = 0; maxLabels = 24 }
            zoom < 9.0 -> { dLon = 2.0; dLat = 1.0; level = 1; maxLabels = 36 }
            zoom < 13.0 -> { dLon = 2.0 / 24.0; dLat = 1.0 / 24.0; level = 2; maxLabels = 36 }
            else -> { dLon = 2.0 / 240.0; dLat = 1.0 / 240.0; level = 3; maxLabels = 36 }
        }
        val lonStart = floor(west / dLon) * dLon
        val lonEnd = ceil(east / dLon) * dLon
        val latStart = floor(south / dLat) * dLat
        val latEnd = ceil(north / dLat) * dLat
        val nLon = ((lonEnd - lonStart) / dLon).roundToInt() + 1
        val nLat = ((latEnd - latStart) / dLat).roundToInt() + 1
        if (nLon < 2 || nLat < 2 || nLon > 80 || nLat > 80) return

        val light = !nightMode
        gridLinePaint.strokeWidth = (if (light) 1.5f else 1.55f) * density
        gridLinePaint.color = if (light) Color.argb(210, 24, 64, 124) else Color.argb(240, 255, 214, 102)
        val dash = floatArrayOf(7f * density, 4f * density)
        gridLinePaint.pathEffect = DashPathEffect(dash, 0f)
        gridHaloPaint.strokeWidth = gridLinePaint.strokeWidth + 2.6f * density
        gridHaloPaint.color = if (light) Color.argb(150, 255, 255, 255) else Color.argb(215, 2, 8, 18)
        gridHaloPaint.pathEffect = gridLinePaint.pathEffect

        for (i in 0 until nLon) {
            val lon = lonStart + i * dLon
            if (lon < -180.0 || lon > 180.0) continue
            val a = geoToScreen(south, lon)
            val b = geoToScreen(north, lon)
            canvas.drawLine(a.x, a.y, b.x, b.y, gridHaloPaint)
            canvas.drawLine(a.x, a.y, b.x, b.y, gridLinePaint)
        }
        for (j in 0 until nLat) {
            val lat = latStart + j * dLat
            if (lat < -85.0 || lat > 85.0) continue
            val a = geoToScreen(lat, west)
            val b = geoToScreen(lat, east)
            canvas.drawLine(a.x, a.y, b.x, b.y, gridHaloPaint)
            canvas.drawLine(a.x, a.y, b.x, b.y, gridLinePaint)
        }

        gridTextPaint.textSize = (if (level == 0) 11.5f else 10.5f) * scaledDensity
        gridLabelStrokePaint.strokeWidth = 1.2f * density
        var labels = 0
        for (a in 0 until nLon - 1) {
            if (labels >= maxLabels) break
            val cLon = lonStart + (a + 0.5) * dLon
            if (cLon < west || cLon > east) continue
            for (b in 0 until nLat - 1) {
                if (labels >= maxLabels) break
                val cLat = latStart + (b + 0.5) * dLat
                if (cLat < south || cLat > north || cLat < -85.0 || cLat > 85.0) continue
                val p = geoToScreen(cLat, cLon)
                if (p.x < -40f || p.x > width + 40f || p.y < -30f || p.y > height + 30f) continue
                val full = latLonToGrid(cLat, cLon).uppercase()
                val label = when (level) {
                    0 -> full.take(2)
                    1 -> full.take(4)
                    else -> full
                }
                val tw = gridTextPaint.measureText(label)
                val padX = 6f * density
                val boxH = gridTextPaint.textSize + 7f * density
                val rect = RectF(p.x - tw / 2f - padX, p.y - boxH / 2f, p.x + tw / 2f + padX, p.y + boxH / 2f)
                if (light) {
                    gridLabelBgPaint.color = Color.argb(246, 255, 251, 235)
                    gridLabelStrokePaint.color = Color.argb(150, 24, 64, 124)
                    gridTextPaint.color = Color.parseColor("#12325A")
                } else {
                    gridLabelBgPaint.color = Color.argb(246, 8, 15, 28)
                    gridLabelStrokePaint.color = Color.argb(220, 255, 214, 102)
                    gridTextPaint.color = Color.parseColor("#FFF1C2")
                }
                val rr = 5f * density
                canvas.drawRoundRect(rect, rr, rr, gridLabelBgPaint)
                canvas.drawRoundRect(rect, rr, rr, gridLabelStrokePaint)
                val fm = gridTextPaint.fontMetrics
                canvas.drawText(label, p.x, p.y - (fm.ascent + fm.descent) / 2f, gridTextPaint)
                labels++
            }
        }
    }

    private fun drawRadioZones(canvas: Canvas) {
        val data = zoneData ?: return
        val light = !nightMode
        val placed = ArrayList<RectF>()
        val textSize = 10.5f * scaledDensity
        zoneTextPaint.textSize = textSize
        zoneLabelBorderPaint.strokeWidth = 1f * density

        val tlG = screenToGeoGcj(0f, 0f)
        val brG = screenToGeoGcj(width.toFloat(), height.toFloat())
        val tl = gcj02ToWgs84(tlG.first, tlG.second)
        val br = gcj02ToWgs84(brG.first, brG.second)
        val vMinLat = min(tl.first, br.first) - 4.0
        val vMaxLat = max(tl.first, br.first) + 4.0
        val vMinLon = min(tl.second, br.second) - 4.0
        val vMaxLon = max(tl.second, br.second) + 4.0
        val wideLon = (vMaxLon - vMinLon) > 180.0

        fun layer(list: List<AprsZones.Zone>, isCq: Boolean) {
            val fill = if (isCq) {
                if (light) Color.argb(18, 14, 165, 233) else Color.argb(16, 56, 189, 248)
            } else {
                if (light) Color.argb(16, 147, 51, 234) else Color.argb(14, 192, 132, 252)
            }
            val line = if (isCq) {
                if (light) Color.argb(218, 2, 132, 199) else Color.argb(242, 56, 189, 248)
            } else {
                if (light) Color.argb(210, 126, 34, 206) else Color.argb(242, 216, 180, 254)
            }
            val halo = if (light) Color.argb(200, 255, 255, 255) else Color.argb(210, 2, 8, 18)
            val labelBg = if (light) Color.argb(240, 255, 255, 255) else Color.argb(240, 8, 15, 28)
            val labelBorder = if (isCq) {
                if (light) Color.argb(166, 2, 132, 199) else Color.argb(218, 56, 189, 248)
            } else {
                if (light) Color.argb(154, 126, 34, 206) else Color.argb(218, 216, 180, 254)
            }
            val labelText = if (isCq) {
                if (light) Color.parseColor("#075985") else Color.parseColor("#BAE6FD")
            } else {
                if (light) Color.parseColor("#6B21A8") else Color.parseColor("#E9D5FF")
            }

            zoneFillPaint.color = fill
            zoneHaloPaint.color = halo
            zoneLinePaint.color = line
            zoneHaloPaint.strokeWidth = 3.6f * density
            zoneLinePaint.strokeWidth = 1.5f * density
            zoneLinePaint.pathEffect = if (isCq) null else DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)

            for (z in list) {
                if (z.maxLat < vMinLat || z.minLat > vMaxLat) continue
                if (!wideLon) {
                    val lonOverlap = (z.maxLng >= vMinLon && z.minLng <= vMaxLon) ||
                        (z.maxLng + 360.0 >= vMinLon && z.minLng + 360.0 <= vMaxLon) ||
                        (z.maxLng - 360.0 >= vMinLon && z.minLng - 360.0 <= vMaxLon)
                    if (!lonOverlap) continue
                }
                val n = z.pts.size / 2
                if (n < 3) continue
                val path = Path()
                var minX = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE
                var minY = Float.MAX_VALUE
                var maxY = -Float.MAX_VALUE
                for (i in 0 until n) {
                    val p = geoToScreen(z.pts[i * 2], z.pts[i * 2 + 1])
                    if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                    if (p.x < minX) minX = p.x
                    if (p.x > maxX) maxX = p.x
                    if (p.y < minY) minY = p.y
                    if (p.y > maxY) maxY = p.y
                }
                if (maxX < -80f || minX > width + 80f || maxY < -80f || minY > height + 80f) continue
                path.close()
                canvas.drawPath(path, zoneFillPaint)
                canvas.drawPath(path, zoneHaloPaint)
                canvas.drawPath(path, zoneLinePaint)
            }

            zoneTextPaint.color = labelText
            zoneLabelBgPaint.color = labelBg
            zoneLabelBorderPaint.color = labelBorder
            for (z in list) {
                if (z.maxLat < vMinLat || z.minLat > vMaxLat) continue
                val p = geoToScreen(z.labelLat, z.labelLng)
                if (p.x < 14f * density || p.x > width - 14f * density ||
                    p.y < 14f * density || p.y > height - 14f * density
                ) continue
                val label = (if (isCq) "CQ " else "ITU ") + z.num
                val tw = zoneTextPaint.measureText(label)
                val padX = 5f * density
                val boxH = textSize + 7f * density
                val rect = RectF(
                    p.x - tw / 2f - padX,
                    p.y - boxH / 2f,
                    p.x + tw / 2f + padX,
                    p.y + boxH / 2f
                )
                var hit = false
                for (r in placed) {
                    if (!(rect.right < r.left || rect.left > r.right || rect.bottom < r.top || rect.top > r.bottom)) {
                        hit = true
                        break
                    }
                }
                if (hit) continue
                placed.add(rect)
                val rr = 4f * density
                canvas.drawRoundRect(rect, rr, rr, zoneLabelBgPaint)
                canvas.drawRoundRect(rect, rr, rr, zoneLabelBorderPaint)
                val fm = zoneTextPaint.fontMetrics
                canvas.drawText(label, p.x, p.y - (fm.ascent + fm.descent) / 2f, zoneTextPaint)
            }
        }

        if (cqShow) layer(data.cq, true)
        if (ituShow) layer(data.itu, false)
    }

    private fun drawTrack(canvas: Canvas) {
        if (track.size < 2 || selectedCall == null) return
        val path = Path()
        var started = false
        for (p in track) {
            val sp = geoToScreen(p.lat, p.lon)
            if (!started) {
                path.moveTo(sp.x, sp.y)
                started = true
            } else {
                path.lineTo(sp.x, sp.y)
            }
        }
        trackOutlinePaint.strokeWidth = 7.5f * density
        canvas.drawPath(path, trackOutlinePaint)
        trackPaint.strokeWidth = 4f * density
        canvas.drawPath(path, trackPaint)
        val start = geoToScreen(track.first().lat, track.first().lon)
        val end = geoToScreen(track.last().lat, track.last().lon)
        fillPaint.color = Color.parseColor("#4ADE80")
        canvas.drawCircle(start.x, start.y, 5f * density, fillPaint)
        fillPaint.color = Color.parseColor("#22D3EE")
        canvas.drawCircle(end.x, end.y, 6f * density, fillPaint)
        strokePaint.color = Color.WHITE
        strokePaint.strokeWidth = 1.5f * density
        canvas.drawCircle(end.x, end.y, 6f * density, strokePaint)
    }

    private fun drawAnim(canvas: Canvas, now: Long) {
        val a = anim ?: return
        val elapsed = now - a.startedAt
        if (elapsed > a.duration + 1400L && elapsed > 2400L) {
            anim = null
            return
        }
        val p = (elapsed.toFloat() / a.duration.toFloat()).coerceIn(0f, 1f)
        for (line in a.lines) {
            val partial = partialGeo(line.points, p)
            if (partial.size < 2) continue
            val path = Path()
            for (i in partial.indices) {
                val sp = geoToScreen(partial[i].lat, partial[i].lon)
                if (i == 0) path.moveTo(sp.x, sp.y) else path.lineTo(sp.x, sp.y)
            }
            outlinePaint.strokeWidth = (line.widthDp + 4f) * density
            outlinePaint.color = Color.argb(215, 2, 8, 18)
            outlinePaint.pathEffect = null
            canvas.drawPath(path, outlinePaint)
            linePaint.color = line.color
            linePaint.strokeWidth = line.widthDp * density
            linePaint.pathEffect = if (line.dashed) {
                DashPathEffect(floatArrayOf(9f * density, 6f * density), 0f)
            } else {
                null
            }
            canvas.drawPath(path, linePaint)
            val last = partial.last()
            val hp = geoToScreen(last.lat, last.lon)
            canvas.drawCircle(hp.x, hp.y, 5f * density, headFillPaint)
            headStrokePaint.color = line.color
            canvas.drawCircle(hp.x, hp.y, 5f * density, headStrokePaint)
        }
        if (elapsed < a.duration + 1400L || elapsed < 2400L) postInvalidateOnAnimation()
    }

    private fun partialGeo(points: List<GeoPoint>, p: Float): List<GeoPoint> {
        if (points.isEmpty()) return emptyList()
        if (p >= 1f) return points
        var total = 0.0
        val lens = ArrayList<Double>(points.size)
        for (i in 1 until points.size) {
            val dx = points[i].lon - points[i - 1].lon
            val dy = points[i].lat - points[i - 1].lat
            val d = sqrt(dx * dx + dy * dy)
            lens.add(d)
            total += d
        }
        if (total <= 0.0) return listOf(points[0])
        val target = total * p
        var acc = 0.0
        val out = ArrayList<GeoPoint>()
        out.add(points[0])
        for (j in lens.indices) {
            if (acc + lens[j] <= target) {
                out.add(points[j + 1])
                acc += lens[j]
            } else {
                val f = if (lens[j] > 0.0) (target - acc) / lens[j] else 0.0
                out.add(
                    GeoPoint(
                        points[j].lat + (points[j + 1].lat - points[j].lat) * f,
                        points[j].lon + (points[j + 1].lon - points[j].lon) * f
                    )
                )
                break
            }
        }
        return out
    }

    private fun drawMyLocation(canvas: Canvas) {
        val lat = myLat ?: return
        val lon = myLon ?: return
        val p = geoToScreen(lat, lon)
        if (p.x < -40 || p.x > width + 40 || p.y < -40 || p.y > height + 40) return
        fillPaint.color = Color.argb(45, 59, 130, 246)
        canvas.drawCircle(p.x, p.y, 16f * density, fillPaint)
        fillPaint.color = Color.WHITE
        canvas.drawCircle(p.x, p.y, 6.5f * density, fillPaint)
        fillPaint.color = Color.parseColor("#3B82F6")
        canvas.drawCircle(p.x, p.y, 4.5f * density, fillPaint)
    }

    private fun drawStations(canvas: Canvas, now: Long) {
        if (lockCall != null) {
            val locked = lockStation ?: return
            drawBeacon(canvas, locked, geoToScreen(locked.lat, locked.lon), true, now, 1)
            return
        }
        if (stations.isEmpty()) return
        val visible = ArrayList<Pair<AprsStation, OffsetF>>(stations.size)
        for (st in stations) {
            val p = geoToScreen(st.lat, st.lon)
            if (p.x < -50 || p.x > width + 50 || p.y < -50 || p.y > height + 50) continue
            visible.add(st to p)
        }
        for ((st, p) in visible) {
            if (st.call.equals(selectedCall, true)) continue
            drawBeacon(canvas, st, p, false, now, visible.size)
        }
        val sel = visible.firstOrNull { it.first.call.equals(selectedCall, true) }
        if (sel != null) drawBeacon(canvas, sel.first, sel.second, true, now, visible.size)
    }

    private fun drawBeacon(
        canvas: Canvas,
        st: AprsStation,
        p: OffsetF,
        selected: Boolean,
        now: Long,
        visibleCount: Int
    ) {
        val bounce = markerBounceY(st.call, now)
        val cx = p.x
        val cy = p.y + bounce
        val iconSize = (when {
            selected -> 36f
            zoom < 6.0 -> 20f
            else -> 28f
        }) * density
        val half = iconSize / 2f
        if (selected) {
            fillPaint.color = Color.argb(65, 34, 211, 238)
            canvas.drawCircle(cx, cy, half + 8f * density, fillPaint)
            strokePaint.color = Color.parseColor("#22D3EE")
            strokePaint.strokeWidth = 2.6f * density
            canvas.drawCircle(cx, cy, half + 4f * density, strokePaint)
        }
        val sprite = if (st.table == "\\") symSecondary else symPrimary
        val ch = st.symbol.firstOrNull()?.code ?: '>'.code
        val idx = (ch - 33).coerceIn(0, 95)
        var drawn = false
        if (sprite != null) {
            val cell = sprite.width / 16
            val col = idx % 16
            val row = idx / 16
            if (row * cell + cell <= sprite.height) {
                val src = Rect(col * cell, row * cell, (col + 1) * cell, (row + 1) * cell)
                val dst = RectF(cx - half, cy - half, cx + half, cy + half)
                canvas.drawBitmap(sprite, src, dst, symPaint)
                drawn = true
            }
        }
        if (!drawn) {
            fillPaint.color = if (selected) Color.parseColor("#0F2530") else Color.argb(232, 20, 27, 38)
            canvas.drawCircle(cx, cy, half, fillPaint)
            strokePaint.color = if (selected) Color.parseColor("#22D3EE") else Color.parseColor("#FFC857")
            strokePaint.strokeWidth = 2f * density
            canvas.drawCircle(cx, cy, half, strokePaint)
            textPaint.textSize = 12f * scaledDensity
            textPaint.color = Color.WHITE
            textPaint.textAlign = Paint.Align.CENTER
            val fm = textPaint.fontMetrics
            canvas.drawText(st.symbol.take(1).ifEmpty { "•" }, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
        }
        val showLabel = selected || (zoom >= 8.0 && visibleCount <= 140)
        if (showLabel) {
            textPaint.textSize = (if (selected) 10.5f else 9.5f) * scaledDensity
            textPaint.color = Color.parseColor("#0F172A")
            textPaint.textAlign = Paint.Align.CENTER
            val tw = textPaint.measureText(st.call)
            val ly = cy + half + 13f * density
            canvas.drawRoundRect(
                RectF(cx - tw / 2f - 5f * density, ly - 11f * density, cx + tw / 2f + 5f * density, ly + 4f * density),
                5f * density, 5f * density, labelBgPaint
            )
            canvas.drawText(st.call, cx, ly, textPaint)
        }
    }

    private fun loadAssetBitmap(name: String): Bitmap? {
        return try {
            context.assets.open(name).use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun markerBounceY(call: String, now: Long): Float {
        val a = anim ?: return 0f
        if (!a.call.equals(call, true)) return 0f
        val elapsed = now - a.startedAt
        if (elapsed < 0 || elapsed > 2400L) return 0f
        val phase = (elapsed % 950L) / 950.0
        val decay = (1.0 - elapsed / 2400.0).coerceIn(0.0, 1.0)
        return (-16f * density * sin(phase * Math.PI) * decay).toFloat()
    }

    private fun drawCoordReadout(canvas: Canvas) {
        val wgs = gcj02ToWgs84(centerLatGcj, centerLonGcj)
        val lat = wgs.first
        val lon = wgs.second
        val grid = latLonToGrid(lat, lon)
        val text = "WGS84 %.4f°%s  %.4f°%s · 梅登黑德 %s".format(
            abs(lat), if (lat >= 0) "N" else "S",
            abs(lon), if (lon >= 0) "E" else "W",
            grid
        )
        val tw = coordTextPaint.measureText(text)
        val pad = 6f * density
        val h = 20f * density
        val left = 10f * density
        val top = 50f * density
        canvas.drawRoundRect(RectF(left, top, left + tw + pad * 2, top + h), 6f * density, 6f * density, coordBgPaint)
        canvas.drawText(text, left + pad, top + h - 6f * density, coordTextPaint)
    }

    private fun aprsGlyph(st: AprsStation): String = when (st.symbol) {
        ">" -> "车"
        "[" -> "人"
        "b" -> "骑"
        "k" -> "卡"
        "-" -> "屋"
        "s" -> "船"
        "^" -> "机"
        "y" -> "中"
        "r" -> "站"
        "u" -> "中"
        else -> st.symbol.take(1).ifEmpty { "•" }
    }

    // ---------------- 瓦片加载 ----------------

    private fun getTile(z: Int, x: Int, y: Int): Bitmap? {
        val key = "$z/$x/$y"
        memCache.get(key)?.let { return it }
        val failAt = failedUntil[key]
        if (failAt != null && System.currentTimeMillis() < failAt) return null
        if (!pending.add(key)) return null
        tilePool.execute {
            val bmp = loadTile(z, x, y)
            if (bmp != null) {
                memCache.put(key, bmp)
                failedUntil.remove(key)
            } else {
                failedUntil[key] = System.currentTimeMillis() + 30_000L
            }
            pending.remove(key)
            post { postInvalidateOnAnimation() }
        }
        return null
    }

    private fun loadTile(z: Int, x: Int, y: Int): Bitmap? {
        val file = File(File(File(tileDir, z.toString()), x.toString()), "$y.png")
        if (file.exists() && file.length() > 0) {
            val cached = BitmapFactory.decodeFile(file.absolutePath)
            if (cached != null) return cached
        }
        val sub = 1 + ((x + y) % 4)
        val url = "https://webrd0$sub.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=$x&y=$y&z=$z"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android) CW-APRS")
                setRequestProperty("Accept", "image/png,image/*")
            }
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            try {
                file.parentFile?.mkdirs()
                FileOutputStream(file).use { it.write(bytes) }
            } catch (_: Exception) { /* ignore cache write */ }
            bmp
        } catch (_: Exception) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) { /* ignore */ }
        }
    }

    private val tileDir: File = File(context.applicationContext.cacheDir, "aprs_tiles")

    companion object {
        private val tilePool = Executors.newFixedThreadPool(4)
        private val memCache = LruCache<String, Bitmap>(160)
        private val pending: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val failedUntil = ConcurrentHashMap<String, Long>()

        private const val PI = Math.PI
        private const val A = 6378245.0
        private const val EE = 0.00669342162296594323

        fun wgs84ToGcj02(lat: Double, lon: Double): Pair<Double, Double> {
            if (outOfChina(lat, lon)) return Pair(lat, lon)
            var dLat = transformLat(lon - 105.0, lat - 35.0)
            var dLon = transformLon(lon - 105.0, lat - 35.0)
            val radLat = lat / 180.0 * PI
            var magic = sin(radLat)
            magic = 1 - EE * magic * magic
            val sqrtMagic = sqrt(magic)
            dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * PI)
            dLon = (dLon * 180.0) / (A / sqrtMagic * cos(radLat) * PI)
            return Pair(lat + dLat, lon + dLon)
        }

        fun gcj02ToWgs84(lat: Double, lon: Double): Pair<Double, Double> {
            if (outOfChina(lat, lon)) return Pair(lat, lon)
            val g = wgs84ToGcj02(lat, lon)
            return Pair(lat * 2 - g.first, lon * 2 - g.second)
        }

        private fun outOfChina(lat: Double, lon: Double): Boolean =
            lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271

        private fun transformLat(x: Double, y: Double): Double {
            var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
            ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
            ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
            ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
            return ret
        }

        private fun transformLon(x: Double, y: Double): Double {
            var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
            ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
            ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
            ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
            return ret
        }

        private fun worldSize(z: Double): Double = 256.0 * 2.0.pow(z)

        private fun lonToX(lon: Double, z: Double): Double = (lon + 180.0) / 360.0 * worldSize(z)

        private fun latToY(lat: Double, z: Double): Double {
            val rad = Math.toRadians(lat)
            val y = ln(kotlin.math.tan(PI / 4.0 + rad / 2.0))
            return (0.5 - y / (2.0 * PI)) * worldSize(z)
        }

        private fun xToLon(x: Double, z: Double): Double = x / worldSize(z) * 360.0 - 180.0

        private fun yToLat(y: Double, z: Double): Double {
            val n = PI - 2.0 * PI * y / worldSize(z)
            return Math.toDegrees(atan2(kotlin.math.sinh(n), 1.0))
        }

        private fun distKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
            return r * 2 * atan2(sqrt(a), sqrt(1 - a))
        }

        fun latLonToGrid(lat: Double, lon: Double): String {
            val adjLon = ((lon + 180.0) % 360.0 + 360.0) % 360.0
            val adjLat = lat + 90.0
            val fieldLon = (adjLon / 20.0).toInt().coerceIn(0, 17)
            val fieldLat = (adjLat / 10.0).toInt().coerceIn(0, 17)
            val sqLon = ((adjLon % 20.0) / 2.0).toInt().coerceIn(0, 9)
            val sqLat = ((adjLat % 10.0) / 1.0).toInt().coerceIn(0, 9)
            val subLon = (((adjLon % 2.0) / 2.0) * 24.0).toInt().coerceIn(0, 23)
            val subLat = (((adjLat % 1.0) / 1.0) * 24.0).toInt().coerceIn(0, 23)
            return "${('A' + fieldLon)}${('A' + fieldLat)}$sqLon$sqLat${('a' + subLon)}${('a' + subLat)}"
        }
    }
}
