package app.sunwidget.sun

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** 目前所處的階段。 */
enum class SunPhase { DAY, NIGHT, POLAR_DAY, POLAR_NIGHT }

/**
 * 某一刻的時間軸進度。
 *
 * - [SunPhase.DAY]：從時間軸的「開始」（預設日出，0）走到「結束」（預設日落，1）。
 * - [SunPhase.NIGHT]：從上一次「結束」（0）走到下一次「開始」（1）。
 * - 極晝／極夜：找不到成對的開始與結束，改用當地這一天 00:00 → 24:00 的經過比例。
 */
data class SunState(
    val now: Instant,
    val phase: SunPhase,
    /** 目前階段已經過的比例，0.0 ~ 1.0。 */
    val progress: Double,
    /** 進度條起點。 */
    val phaseStart: Instant,
    /** 進度條終點。 */
    val phaseEnd: Instant,
    /** 太陽正中（白晝）或太陽下中天（夜晚）在進度條上的位置，用來畫刻度。 */
    val markerFraction: Double?,
    /** 今天（當地日期）的太陽日，給畫面顯示今天的日出日落等時間。 */
    val today: SolarDay,
    val yesterday: SolarDay,
    val tomorrow: SolarDay,
    /** 目前太陽高度角（度）。 */
    val elevation: Double,
    /** 計算時使用的時間軸設定。 */
    val timeline: TimelineSettings = TimelineSettings.DEFAULT,
) {
    /** 時間軸目前在「開始→結束」區段內（預設即白晝）。決定進度條的漸層色。 */
    val isDaylight: Boolean get() = phase == SunPhase.DAY || phase == SunPhase.POLAR_DAY

    /**
     * 太陽實際在地平線上。決定標記是太陽還是月亮、以及背景是白天還是夜晚，
     * 與時間軸設定無關（例如設成 00:00→23:59 時，晚上仍顯示月亮）。
     */
    val isSunUp: Boolean get() = elevation > SunCalculator.SUNRISE_ELEVATION
    val isPolar: Boolean get() = phase == SunPhase.POLAR_DAY || phase == SunPhase.POLAR_NIGHT

    /** 距離本階段結束還有多久（不會是負值）。 */
    val remaining: Duration
        get() = Duration.between(now, phaseEnd).let { if (it.isNegative) Duration.ZERO else it }

    companion object {
        private data class Event(val time: Instant, val isStart: Boolean)

        fun compute(
            now: Instant,
            zone: ZoneId,
            latitude: Double,
            longitude: Double,
            timeline: TimelineSettings = TimelineSettings.DEFAULT,
        ): SunState {
            val localDate = now.atZone(zone).toLocalDate()
            // 取前後各兩天，足以涵蓋任何時區、經度與 ±12 小時偏移的組合
            val dates = (-2L..2L).map { localDate.plusDays(it) }
            val solarDays = dates.map { SunCalculator.solarDayUtc(it, latitude, longitude) }

            val events = (
                edgeTimes(timeline.start, true, dates, solarDays, zone, latitude, longitude).map { Event(it, true) } +
                    edgeTimes(timeline.end, false, dates, solarDays, zone, latitude, longitude).map { Event(it, false) }
                ).sortedBy { it.time }

            val today = SunCalculator.solarDayFor(localDate, zone, latitude, longitude)
            val yesterday = SunCalculator.solarDayFor(localDate.minusDays(1), zone, latitude, longitude)
            val tomorrow = SunCalculator.solarDayFor(localDate.plusDays(1), zone, latitude, longitude)
            val elevation = SunCalculator.solarElevation(now, latitude, longitude)

            val prev = events.lastOrNull { !it.time.isAfter(now) }
            val next = events.firstOrNull { it.time.isAfter(now) }

            if (prev != null && next != null && prev.isStart != next.isStart) {
                val totalMs = Duration.between(prev.time, next.time).toMillis().toDouble()
                val progress = (Duration.between(prev.time, now).toMillis() / totalMs).coerceIn(0.0, 1.0)
                val isDay = prev.isStart
                // 白晝標出太陽正中；夜晚標出太陽下中天（正中 + 12 小時）
                val markers = solarDays.map {
                    if (isDay) it.solarNoon else it.solarNoon.plus(Duration.ofHours(12))
                }
                val marker = markers.firstOrNull { it.isAfter(prev.time) && it.isBefore(next.time) }
                val markerFraction = marker?.let { Duration.between(prev.time, it).toMillis() / totalMs }
                return SunState(
                    now = now,
                    phase = if (isDay) SunPhase.DAY else SunPhase.NIGHT,
                    progress = progress,
                    phaseStart = prev.time,
                    phaseEnd = next.time,
                    markerFraction = markerFraction,
                    today = today,
                    yesterday = yesterday,
                    tomorrow = tomorrow,
                    elevation = elevation,
                    timeline = timeline,
                )
            }

            // 極晝／極夜：以當地日期的午夜到午夜作為進度範圍
            val dayStart = localDate.atStartOfDay(zone).toInstant()
            val dayEnd = localDate.plusDays(1).atStartOfDay(zone).toInstant()
            val totalMs = Duration.between(dayStart, dayEnd).toMillis().toDouble()
            val progress = (Duration.between(dayStart, now).toMillis() / totalMs).coerceIn(0.0, 1.0)
            val noonFraction = (Duration.between(dayStart, today.solarNoon).toMillis() / totalMs)
                .takeIf { it in 0.0..1.0 }
            val threshold = 90.0 - (timeline.start.anchor.zenith ?: SunCalculator.SUNRISE_ZENITH)
            return SunState(
                now = now,
                phase = if (elevation > threshold) SunPhase.POLAR_DAY else SunPhase.POLAR_NIGHT,
                progress = progress,
                phaseStart = dayStart,
                phaseEnd = dayEnd,
                markerFraction = noonFraction,
                today = today,
                yesterday = yesterday,
                tomorrow = tomorrow,
                elevation = elevation,
                timeline = timeline,
            )
        }

        /** 某一端在這幾天內的所有時刻。 */
        private fun edgeTimes(
            edge: TimelineEdge,
            isStart: Boolean,
            dates: List<LocalDate>,
            solarDays: List<SolarDay>,
            zone: ZoneId,
            latitude: Double,
            longitude: Double,
        ): List<Instant> {
            val offset = Duration.ofMinutes(edge.offsetMinutes.toLong())
            return when (edge.anchor) {
                TimelineAnchor.FIXED -> {
                    val minute = edge.fixedMinuteOfDay.coerceIn(0, 24 * 60 - 1)
                    val time = LocalTime.of(minute / 60, minute % 60)
                    // 夏令時間跳過的時刻，atZone 會自動往後順延
                    dates.map { LocalDateTime.of(it, time).atZone(zone).toInstant() }
                }

                TimelineAnchor.SUN -> solarDays
                    .mapNotNull { if (isStart) it.sunrise else it.sunset }
                    .map { it.plus(offset) }

                else -> dates
                    .map { SunCalculator.riseSetUtc(it, latitude, longitude, edge.anchor.zenith!!) }
                    .mapNotNull { if (isStart) it.rise else it.set }
                    .map { it.plus(offset) }
            }
        }
    }
}
