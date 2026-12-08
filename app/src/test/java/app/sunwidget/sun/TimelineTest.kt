package app.sunwidget.sun

import app.sunwidget.ui.SunBarRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class TimelineTest {

    private val taipei = ZoneId.of("Asia/Taipei")
    private val lat = 25.0330
    private val lon = 121.5654

    private fun at(hour: Int, minute: Int = 0, day: Int = 21) =
        LocalDateTime.of(2026, 6, day, hour, minute).atZone(taipei).toInstant()

    private val today get() = SunCalculator.solarDayFor(LocalDate.of(2026, 6, 21), taipei, lat, lon)

    @Test
    fun defaultTimelineIsSunriseToSunset() {
        val state = SunState.compute(at(12), taipei, lat, lon, TimelineSettings.DEFAULT)
        assertEquals(today.sunrise, state.phaseStart)
        assertEquals(today.sunset, state.phaseEnd)
    }

    @Test
    fun offsetsShiftBothEnds() {
        val timeline = TimelineSettings(
            start = TimelineEdge(TimelineAnchor.SUN, offsetMinutes = -30),
            end = TimelineEdge(TimelineAnchor.SUN, offsetMinutes = 45),
        )
        val state = SunState.compute(at(12), taipei, lat, lon, timeline)
        assertEquals(SunPhase.DAY, state.phase)
        assertEquals(today.sunrise!!.minus(Duration.ofMinutes(30)), state.phaseStart)
        assertEquals(today.sunset!!.plus(Duration.ofMinutes(45)), state.phaseEnd)
    }

    @Test
    fun civilTwilightAnchorsMatchCalculator() {
        val timeline = TimelineSettings(
            start = TimelineEdge(TimelineAnchor.CIVIL),
            end = TimelineEdge(TimelineAnchor.CIVIL),
        )
        val state = SunState.compute(at(12), taipei, lat, lon, timeline)
        assertEquals(today.civilDawn, state.phaseStart)
        assertEquals(today.civilDusk, state.phaseEnd)
    }

    @Test
    fun nightBetweenSunsetPlusOffsetAndNextStart() {
        // 日落後 30 分鐘才算夜晚：日落後 10 分鐘仍屬白晝
        val timeline = TimelineSettings(end = TimelineEdge(TimelineAnchor.SUN, offsetMinutes = 30))
        val tenAfterSunset = today.sunset!!.plus(Duration.ofMinutes(10))
        assertEquals(SunPhase.DAY, SunState.compute(tenAfterSunset, taipei, lat, lon, timeline).phase)
        val hourAfterSunset = today.sunset!!.plus(Duration.ofMinutes(60))
        val night = SunState.compute(hourAfterSunset, taipei, lat, lon, timeline)
        assertEquals(SunPhase.NIGHT, night.phase)
        assertEquals(today.sunset!!.plus(Duration.ofMinutes(30)), night.phaseStart)
    }

    @Test
    fun fixedClockTimes() {
        val timeline = TimelineSettings(
            start = TimelineEdge(TimelineAnchor.FIXED, fixedMinuteOfDay = 6 * 60),
            end = TimelineEdge(TimelineAnchor.FIXED, fixedMinuteOfDay = 18 * 60),
        )
        val noon = SunState.compute(at(12), taipei, lat, lon, timeline)
        assertEquals(SunPhase.DAY, noon.phase)
        assertEquals(0.5, noon.progress, 1e-9)
        assertEquals(at(6), noon.phaseStart)
        assertEquals(at(18), noon.phaseEnd)

        val midnight = SunState.compute(at(0), taipei, lat, lon, timeline)
        assertEquals(SunPhase.NIGHT, midnight.phase)
        assertEquals(0.5, midnight.progress, 1e-9)
        assertEquals(at(18, day = 20), midnight.phaseStart)
    }

    @Test
    fun fullDayMidnightTo2359() {
        val timeline = TimelineSettings(
            start = TimelineEdge(TimelineAnchor.FIXED, fixedMinuteOfDay = 0),
            end = TimelineEdge(TimelineAnchor.FIXED, fixedMinuteOfDay = 23 * 60 + 59),
        )
        val noon = SunState.compute(at(12), taipei, lat, lon, timeline)
        assertEquals(SunPhase.DAY, noon.phase)
        assertEquals(at(0), noon.phaseStart)
        assertEquals(at(23, 59), noon.phaseEnd)
        assertEquals(12.0 * 60 / (23 * 60 + 59), noon.progress, 1e-9)
        assertTrue(noon.isSunUp)

        // 晚上 22:00 仍在時段內，但太陽已下山 → 應顯示月亮
        val evening = SunState.compute(at(22), taipei, lat, lon, timeline)
        assertEquals(SunPhase.DAY, evening.phase)
        assertTrue(!evening.isSunUp)

        // 23:59:30 是 23:59 → 00:00 之間的短暫空檔
        val gap = SunState.compute(at(23, 59).plusSeconds(30), taipei, lat, lon, timeline)
        assertEquals(SunPhase.NIGHT, gap.phase)
        assertEquals(at(0, day = 22), gap.phaseEnd)
    }

    @Test
    fun fullDayBarMarksSunriseAndSunset() {
        val timeline = TimelineSettings(
            start = TimelineEdge(TimelineAnchor.FIXED, fixedMinuteOfDay = 0),
            end = TimelineEdge(TimelineAnchor.FIXED, fixedMinuteOfDay = 23 * 60 + 59),
        )
        val state = SunState.compute(at(12), taipei, lat, lon, timeline)
        val visual = SunBarRenderer.Visual.from(state)
        val ticks = visual.eventTicks!!
        val span = (23 * 60 + 59) * 60_000.0
        val rise = Duration.between(at(0), today.sunrise).toMillis() / span
        val set = Duration.between(at(0), today.sunset).toMillis() / span
        assertEquals(2, ticks.size)
        assertEquals(rise, ticks[0].toDouble(), 1e-4)
        assertEquals(set, ticks[1].toDouble(), 1e-4)

        // 填滿配色：00:00~日出 夜晚、日出~日落 白晝、日落~23:59 夜晚
        val segments = visual.segments!!
        assertEquals(listOf(false, true, false), segments.map { it.daylight })
        assertEquals(0f, segments[0].start)
        assertEquals(ticks[0], segments[0].end, 1e-4f)
        assertEquals(ticks[1], segments[1].end, 1e-4f)
        assertEquals(1f, segments[2].end)
        // 00:00 已在夜晚中段之後（過了下中天附近），日出時夜晚結束
        assertTrue(segments[0].phaseFrom > 0.3f && segments[0].phaseFrom < 0.7f)
        assertEquals(1f, segments[0].phaseTo, 1e-4f)
        // 白晝段是完整的日出→日落
        assertEquals(0f, segments[1].phaseFrom, 1e-4f)
        assertEquals(1f, segments[1].phaseTo, 1e-4f)
        // 日落開始的夜晚，23:59 約在夜晚中段（台北的下中天約 23:56）
        assertEquals(0f, segments[2].phaseFrom, 1e-4f)
        assertEquals(segments[2].phaseMid, segments[2].phaseTo, 0.02f)

        // 預設時間軸（日出→日落）不畫日出日落刻度，維持原本的中線與單一配色
        val default = SunBarRenderer.Visual.from(SunState.compute(at(12), taipei, lat, lon))
        assertEquals(null, default.eventTicks)
        assertEquals(null, default.segments)
    }

    @Test
    fun mixedFixedStartAndSunsetEnd() {
        val timeline = TimelineSettings(
            start = TimelineEdge(TimelineAnchor.FIXED, fixedMinuteOfDay = 7 * 60),
            end = TimelineEdge(TimelineAnchor.SUN),
        )
        val state = SunState.compute(at(12), taipei, lat, lon, timeline)
        assertEquals(at(7), state.phaseStart)
        assertEquals(today.sunset, state.phaseEnd)
        assertTrue(state.markerFraction != null)
    }
}
