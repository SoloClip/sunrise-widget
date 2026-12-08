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
    ) {
        companion object {
            fun from(state: SunState) = Visual(
                progress = state.progress.toFloat().coerceIn(0f, 1f),
                daylight = state.isDaylight,
                tickFraction = state.markerFraction?.toFloat(),
                sunUp = state.isSunUp,
                eventTicks = if (state.timeline.isDefault) null else sunEventFractions(state),
            )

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
        val mid = (visual.tickFraction ?: 0.5f).coerceIn(0.05f, 0.95f)
        val colors = if (visual.daylight) DAY_COLORS else NIGHT_COLORS
        fillPaint.shader = LinearGradient(
            track.left, 0f, track.right, 0f,
            colors, floatArrayOf(0f, mid, 1f), Shader.TileMode.CLAMP,
        )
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
