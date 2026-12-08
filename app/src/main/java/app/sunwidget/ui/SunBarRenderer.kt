package app.sunwidget.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import app.sunwidget.sun.SunState
import java.time.Duration
import java.time.Instant

/**
 * 畫出日出日落進度條：半透明軌道 + 依時段變色的漸層填滿 + 太陽／月亮標記。
 * 小工具（畫成 Bitmap）與 App 內的 [SunBarView] 共用同一套繪圖程式，外觀保持一致。
 */
class SunBarRenderer(private val density: Float) {

    /** 繪圖需要的最少資訊。 */
    data class Visual(
        val progress: Float,
        /** 漸層配色：true = 白晝（橘→金→珊瑚），false = 夜晚（藍紫）。 */
        val daylight: Boolean,
        /** 太陽正中／下中天在進度條上的位置（0~1）：決定漸層中段，沒有 [eventTicks] 時也畫成中線。 */
        val tickFraction: Float?,
        /** 標記：true = 太陽，false = 月亮（依太陽實際位置）。 */
        val sunUp: Boolean = daylight,
        /**
         * 自訂時間軸時，日出、日落落在進度條上的位置（0~1）。
         * 不為 null 時改畫這些刻度、不畫中線。
         */
        val eventTicks: List<Float>? = null,
        /**
         * 自訂時間軸時，依太陽實際升落切成的白晝／夜晚區段。
         * 不為 null 時，填滿改成白晝段用白晝配色、夜晚段用夜晚配色。
         */
        val segments: List<Segment>? = null,
    ) {
        /**
         * 進度條上的一段 [start]~[end]（0~1），整段都是白晝或都是夜晚。
         * [phaseFrom]／[phaseTo] 是這段在整個白晝（日出→日落）或整個夜晚（日落→日出）裡的位置，
         * [phaseMid] 是正中／下中天在那整段裡的位置，用來對應漸層顏色。
         */
        data class Segment(
            val start: Float,
            val end: Float,
            val daylight: Boolean,
            val phaseFrom: Float = 0f,
            val phaseTo: Float = 1f,
            val phaseMid: Float = 0.5f,
        )

        companion object {
            fun from(state: SunState) = Visual(
                progress = state.progress.toFloat().coerceIn(0f, 1f),
                daylight = state.isDaylight,
                tickFraction = state.markerFraction?.toFloat(),
                sunUp = state.isSunUp,
                eventTicks = if (state.timeline.isDefault) null else sunEventFractions(state),
                segments = if (state.timeline.isDefault) null else daySegments(state),
            )

            /** 依日出、日落把進度條切成白晝／夜晚區段。 */
            fun daySegments(state: SunState): List<Segment> {
                val start = state.phaseStart
                val end = state.phaseEnd
                val total = Duration.between(start, end).toMillis().toDouble()
                if (total <= 0.0) return listOf(Segment(0f, 1f, state.isSunUp))
                fun frac(t: Instant) = (Duration.between(start, t).toMillis() / total).toFloat().coerceIn(0f, 1f)

                val days = listOf(state.yesterday, state.today, state.tomorrow)
                // true = 日出，false = 日落
                val events = days
                    .flatMap { listOfNotNull(it.sunrise?.let { t -> t to true }, it.sunset?.let { t -> t to false }) }
                    .sortedBy { it.first }
                val inside = events.filter { it.first.isAfter(start) && it.first.isBefore(end) }
                // 範圍內沒有日出日落時整段同一狀態；「現在」必定在範圍內，用目前太陽是否在天上即可
                var daylight = inside.firstOrNull()?.let { !it.second } ?: state.isSunUp
                val bounds = listOf(start) + inside.map { it.first } + listOf(end)

                return bounds.zipWithNext { segStart, segEnd ->
                    // 這段所屬的整個白晝（日出→日落）或夜晚（日落→日出）
                    val periodStart = events.lastOrNull { it.second == daylight && !it.first.isAfter(segStart) }?.first
                    val periodEnd = events.firstOrNull { it.second != daylight && !it.first.isBefore(segEnd) }?.first
                    val segment = if (periodStart != null && periodEnd != null && periodEnd.isAfter(periodStart)) {
                        val len = Duration.between(periodStart, periodEnd).toMillis().toDouble()
                        fun pos(t: Instant) = (Duration.between(periodStart, t).toMillis() / len).toFloat()
                        val transit = days
                            .map { if (daylight) it.solarNoon else it.solarNoon.plus(Duration.ofHours(12)) }
                            .firstOrNull { it.isAfter(periodStart) && it.isBefore(periodEnd) }
                        Segment(
                            start = frac(segStart), end = frac(segEnd), daylight = daylight,
                            phaseFrom = pos(segStart), phaseTo = pos(segEnd),
                            phaseMid = transit?.let { pos(it) } ?: 0.5f,
                        )
                    } else {
                        Segment(frac(segStart), frac(segEnd), daylight)
                    }
                    daylight = !daylight
                    segment
                }
            }

            /** 進度條範圍內的日出、日落時刻，換算成 0~1 的位置。 */
            fun sunEventFractions(state: SunState): List<Float> {
                val start = state.phaseStart.toEpochMilli()
                val total = (state.phaseEnd.toEpochMilli() - start).toDouble()
                if (total <= 0.0) return emptyList()
                return listOf(state.yesterday, state.today, state.tomorrow)
                    .flatMap { listOfNotNull(it.sunrise, it.sunset) }
                    .map { ((it.toEpochMilli() - start) / total).toFloat() }
                    .filter { it > EDGE_MARGIN && it < 1f - EDGE_MARGIN }
                    .distinct()
                    .sorted()
            }
        }
    }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x8CFFFFFF.toInt()
        strokeCap = Paint.Cap.ROUND
    }
    private val eventTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6FFFFFF.toInt()
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = RectF()
    private val trackPath = Path()
    private val moonPath = Path()
    private val cutPath = Path()

    fun draw(canvas: Canvas, bounds: RectF, visual: Visual) {
        val h = bounds.height()
        if (h <= 0f || bounds.width() <= h) return

        val glowR = h / 2f
        val markerR = h * 0.31f
        val trackH = h * 0.40f
        val cy = bounds.centerY()

        // 標記中心的可移動範圍：左右各留一個光暈半徑，確保標記不會被裁掉
        val startX = bounds.left + glowR
        val endX = bounds.right - glowR
        track.set(startX - trackH / 2f, cy - trackH / 2f, endX + trackH / 2f, cy + trackH / 2f)
        val radius = trackH / 2f

        // 軌道
        canvas.drawRoundRect(track, radius, radius, trackPaint)

        // 填滿：漸層橫跨整條軌道，顏色代表一天中的時段（清晨橘 → 正午金 → 黃昏珊瑚）
        val progress = visual.progress.coerceIn(0f, 1f)
        val markerX = startX + (endX - startX) * progress
        val segments = visual.segments
        fillPaint.shader = if (!segments.isNullOrEmpty()) {
            // 自訂時間軸：白晝段用白晝配色、夜晚段用夜晚配色，在日出日落處直接換色
            val (colors, positions) = segmentStops(segments)
            LinearGradient(startX, 0f, endX, 0f, colors, positions, Shader.TileMode.CLAMP)
        } else {
            val mid = (visual.tickFraction ?: 0.5f).coerceIn(0.05f, 0.95f)
            val colors = if (visual.daylight) DAY_COLORS else NIGHT_COLORS
            LinearGradient(
                track.left, 0f, track.right, 0f,
                colors, floatArrayOf(0f, mid, 1f), Shader.TileMode.CLAMP,
            )
        }
        trackPath.reset()
        trackPath.addRoundRect(track, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(trackPath)
        canvas.drawRect(track.left, track.top, markerX, track.bottom, fillPaint)
        canvas.restore()

        val ticks = visual.eventTicks
        if (ticks != null) {
            // 自訂時間軸：標出日出、日落的位置（比中線長、略超出軌道，容易辨認）
            eventTickPaint.strokeWidth = 2f * density
            for (f in ticks) {
                val x = startX + (endX - startX) * f
                canvas.drawLine(x, track.top - trackH * 0.25f, x, track.bottom + trackH * 0.25f, eventTickPaint)
            }
        } else {
            // 預設時間軸：太陽正中（或午夜）刻度
            visual.tickFraction?.let { f ->
                if (f in 0f..1f) {
                    val x = startX + (endX - startX) * f
                    tickPaint.strokeWidth = 1.5f * density
                    canvas.drawLine(x, track.top + trackH * 0.2f, x, track.bottom - trackH * 0.2f, tickPaint)
                }
            }
        }

        if (visual.sunUp) drawSun(canvas, markerX, cy, markerR, glowR) else drawMoon(canvas, markerX, cy, markerR, glowR)
    }

    private fun segmentStops(segments: List<Visual.Segment>): Pair<IntArray, FloatArray> {
        val colors = ArrayList<Int>()
        val positions = ArrayList<Float>()
        fun add(pos: Float, color: Int) {
            colors += color
            positions += pos.coerceIn(positions.lastOrNull() ?: 0f, 1f)
        }
        for (seg in segments) {
            val palette = if (seg.daylight) DAY_COLORS else NIGHT_COLORS
            val mid = seg.phaseMid.coerceIn(0.05f, 0.95f)
            add(seg.start, paletteColor(palette, mid, seg.phaseFrom))
            val span = seg.phaseTo - seg.phaseFrom
            if (span > 0f && mid > seg.phaseFrom && mid < seg.phaseTo) {
                add(seg.start + (seg.end - seg.start) * (mid - seg.phaseFrom) / span, palette[1])
            }
            add(seg.end, paletteColor(palette, mid, seg.phaseTo))
        }
        return colors.toIntArray() to positions.toFloatArray()
    }

    private fun drawSun(canvas: Canvas, x: Float, y: Float, r: Float, glowR: Float) {
        glowPaint.shader = RadialGradient(
            x, y, glowR,
            intArrayOf(0xAAFFE38A.toInt(), 0x00FFE38A),
            floatArrayOf(0.45f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(x, y, glowR, glowPaint)
        markerPaint.shader = RadialGradient(
            x - r * 0.3f, y - r * 0.3f, r * 1.3f,
            intArrayOf(0xFFFFF8D6.toInt(), 0xFFFFC93C.toInt()),
            null, Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(x, y, r, markerPaint)
    }

    private fun drawMoon(canvas: Canvas, x: Float, y: Float, r: Float, glowR: Float) {
        glowPaint.shader = RadialGradient(
            x, y, glowR,
            intArrayOf(0x77DCE4FF, 0x00DCE4FF),
            floatArrayOf(0.45f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(x, y, glowR, glowPaint)
        // 月亮比太陽稍大一點，在小尺寸的小工具上也能清楚辨認
        val moonR = r * 1.15f
        // 新月形：大圓減去往右上偏移的圓（缺口較小，月牙夠粗）
        moonPath.reset()
        moonPath.addCircle(x, y, moonR, Path.Direction.CW)
        cutPath.reset()
        cutPath.addCircle(x + moonR * 0.48f, y - moonR * 0.32f, moonR * 0.74f, Path.Direction.CW)
        moonPath.op(cutPath, Path.Op.DIFFERENCE)
        markerPaint.shader = RadialGradient(
            x - moonR * 0.4f, y + moonR * 0.2f, moonR * 1.2f,
            intArrayOf(0xFFFFFBEA.toInt(), 0xFFE8E2B8.toInt()),
            null, Shader.TileMode.CLAMP,
        )
        canvas.drawPath(moonPath, markerPaint)
    }

    /** 給小工具用：畫成指定像素大小的 Bitmap。 */
    fun renderBitmap(widthPx: Int, heightPx: Int, visual: Visual): Bitmap {
        val w = widthPx.coerceIn(heightPx + 2, MAX_BITMAP_WIDTH)
        val bitmap = Bitmap.createBitmap(w, heightPx, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap), RectF(0f, 0f, w.toFloat(), heightPx.toFloat()), visual)
        return bitmap
    }

    companion object {
        private const val MAX_BITMAP_WIDTH = 2000
        /** 太貼近兩端的日出日落不畫，避免和進度條頭尾重疊。 */
        private const val EDGE_MARGIN = 0.005f

        /** 三色漸層（位置 0、[mid]、1）在 [t] 處的顏色。 */
        private fun paletteColor(palette: IntArray, mid: Float, t: Float): Int {
            val x = t.coerceIn(0f, 1f)
            return if (x <= mid) lerpColor(palette[0], palette[1], x / mid)
            else lerpColor(palette[1], palette[2], (x - mid) / (1f - mid))
        }

        private fun lerpColor(a: Int, b: Int, t: Float): Int {
            fun ch(shift: Int): Int {
                val ca = (a ushr shift) and 0xFF
                val cb = (b ushr shift) and 0xFF
                return (ca + (cb - ca) * t).toInt().coerceIn(0, 255) shl shift
            }
            return ch(24) or ch(16) or ch(8) or ch(0)
        }

        private val DAY_COLORS = intArrayOf(
            0xFFFF9A5A.toInt(), // 清晨
            0xFFFFD86B.toInt(), // 正午
            0xFFFF7A59.toInt(), // 黃昏
        )
        private val NIGHT_COLORS = intArrayOf(
            0xFF9C8FE6.toInt(), // 入夜
            0xFF5468C9.toInt(), // 午夜
            0xFF7FB2F0.toInt(), // 破曉前
        )
    }
}
