package app.sunwidget.ui

import android.content.Context
import android.text.format.DateFormat
import app.sunwidget.R
import app.sunwidget.sun.SunPhase
import app.sunwidget.sun.SunState
import app.sunwidget.sun.TimelineAnchor
import app.sunwidget.sun.TimelineEdge
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** 畫面與小工具共用的文字格式。 */
object Formats {

    /** 依手機的 12／24 小時制設定格式化時間；null 顯示「—」。 */
    fun time(context: Context, instant: Instant?, zone: ZoneId): String {
        if (instant == null) return context.getString(R.string.no_value)
        val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "a h:mm"
        return instant.atZone(zone).format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    }

    /** 「10 小時 51 分」或「45 分鐘」。 */
    fun hoursMinutes(context: Context, duration: Duration): String {
        val totalMinutes = duration.toMinutes().coerceAtLeast(0)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return if (hours > 0) {
            context.getString(R.string.duration_hm, hours.toInt(), minutes.toInt())
        } else {
            context.getString(R.string.duration_m, minutes.toInt())
        }
    }

    /** 「1 分 12 秒」或「40 秒」，給「比昨天長／短」用。 */
    fun minutesSeconds(context: Context, duration: Duration): String {
        val totalSeconds = abs(duration.seconds)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return if (minutes > 0) {
            context.getString(R.string.duration_ms, minutes.toInt(), seconds.toInt())
        } else {
            context.getString(R.string.duration_s, seconds.toInt())
        }
    }

    /** 倒數計時「3:05:12」或「05:12」（與 Chronometer 的格式一致）。 */
    fun countdown(duration: Duration): String {
        val total = duration.seconds.coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", m, s)
        }
    }

    /** 進度百分比，無條件捨去，只有真的走完才會顯示 100%。 */
    fun percent(state: SunState): Int = floor(state.progress * 100).toInt().coerceIn(0, 100)

    /**
     * 階段名稱。時間軸兩端都跟著太陽（日出日落、曙暮光，含偏移）時叫「白晝／夜晚」；
     * 有任一端是固定時刻（例如 00:00→23:59）就改用中性的「時段內／時段外」。
     */
    fun phaseName(context: Context, state: SunState): String {
        val sunBased = state.timeline.start.isSunBased && state.timeline.end.isSunBased
        if (!sunBased && !state.isPolar) {
            return context.getString(
                if (state.phase == SunPhase.DAY) R.string.phase_window_in else R.string.phase_window_out,
            )
        }
        return phaseName(context, state.phase)
    }

    fun phaseName(context: Context, phase: SunPhase): String = context.getString(
        when (phase) {
            SunPhase.DAY -> R.string.phase_day
            SunPhase.NIGHT -> R.string.phase_night
            SunPhase.POLAR_DAY -> R.string.phase_polar_day
            SunPhase.POLAR_NIGHT -> R.string.phase_polar_night
        },
    )

    /** 參考點名稱，例如「日出」「民用暮光」「開始」。 */
    fun anchorName(context: Context, anchor: TimelineAnchor, isStart: Boolean): String = context.getString(
        when (anchor) {
            TimelineAnchor.SUN -> if (isStart) R.string.label_sunrise else R.string.label_sunset
            TimelineAnchor.CIVIL -> if (isStart) R.string.anchor_civil_dawn else R.string.anchor_civil_dusk
            TimelineAnchor.NAUTICAL -> if (isStart) R.string.anchor_nautical_dawn else R.string.anchor_nautical_dusk
            TimelineAnchor.ASTRONOMICAL -> if (isStart) R.string.anchor_astro_dawn else R.string.anchor_astro_dusk
            TimelineAnchor.FIXED -> if (isStart) R.string.anchor_fixed_start else R.string.anchor_fixed_end
        },
    )

    /** 端點標籤，含偏移，例如「日落」「日落+30分」「日出−15分」。 */
    fun edgeLabel(context: Context, edge: TimelineEdge, isStart: Boolean): String {
        val name = anchorName(context, edge.anchor, isStart)
        if (!edge.isSunBased || edge.offsetMinutes == 0) return name
        val sign = if (edge.offsetMinutes > 0) "+" else "−"
        return context.getString(R.string.edge_with_offset, name, sign, abs(edge.offsetMinutes))
    }

    /** 進度條左端與右端的標籤：白晝為 開始→結束，夜晚為 結束→開始。 */
    fun barEndLabels(context: Context, state: SunState): Pair<String, String> {
        val start = edgeLabel(context, state.timeline.start, true)
        val end = edgeLabel(context, state.timeline.end, false)
        return if (state.phase == SunPhase.NIGHT) end to start else start to end
    }

    /** 「距日落」「距民用暮光」或「距日出」。 */
    fun countdownLabel(context: Context, state: SunState): String {
        val target = if (state.phase == SunPhase.DAY) {
            edgeLabel(context, state.timeline.end, false)
        } else {
            edgeLabel(context, state.timeline.start, true)
        }
        return context.getString(R.string.countdown_to, target)
    }

    /** 每天固定時刻的顯示文字（依 12／24 小時制）。 */
    fun minuteOfDay(context: Context, minuteOfDay: Int): String {
        val time = LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)
        val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "a h:mm"
        return time.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    }

    /** 極晝／極夜時取代倒數的說明文字。 */
    fun polarStatus(context: Context, state: SunState): String = context.getString(
        if (state.phase == SunPhase.POLAR_DAY) R.string.polar_day_status else R.string.polar_night_status,
    )

    fun coordinates(latitude: Double, longitude: Double): String {
        val ns = if (latitude >= 0) "N" else "S"
        val ew = if (longitude >= 0) "E" else "W"
        return String.format(Locale.ROOT, "%.4f°%s, %.4f°%s", abs(latitude), ns, abs(longitude), ew)
    }
}
