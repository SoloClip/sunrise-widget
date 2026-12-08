package app.sunwidget.sun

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
