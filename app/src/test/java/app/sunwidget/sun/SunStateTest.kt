package app.sunwidget.sun

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class SunStateTest {

    private val taipei = ZoneId.of("Asia/Taipei")
    private val lat = 25.0330
    private val lon = 121.5654

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(year, month, day, hour, minute).atZone(taipei).toInstant()

    @Test
    fun middayIsDaytimeAroundHalfway() {
        val state = SunState.compute(at(2026, 6, 21, 11, 55), taipei, lat, lon)
        assertEquals(SunPhase.DAY, state.phase)
        assertEquals(0.5, state.progress, 0.03)
        val today = SunCalculator.solarDayFor(LocalDate.of(2026, 6, 21), taipei, lat, lon)
        assertEquals(today.sunrise, state.phaseStart)
        assertEquals(today.sunset, state.phaseEnd)
        assertNotNull(state.markerFraction)
    }

    @Test
    fun lateEveningIsNightFromTodaysSunsetToTomorrowsSunrise() {
        val state = SunState.compute(at(2026, 6, 21, 23), taipei, lat, lon)
        assertEquals(SunPhase.NIGHT, state.phase)
        val today = SunCalculator.solarDayFor(LocalDate.of(2026, 6, 21), taipei, lat, lon)
        val tomorrow = SunCalculator.solarDayFor(LocalDate.of(2026, 6, 22), taipei, lat, lon)
        assertEquals(today.sunset, state.phaseStart)
        assertEquals(tomorrow.sunrise, state.phaseEnd)
        assertTrue(state.progress in 0.0..0.5)
    }

    @Test
    fun earlyMorningIsNightFromYesterdaysSunset() {
        val state = SunState.compute(at(2026, 6, 21, 3), taipei, lat, lon)
        assertEquals(SunPhase.NIGHT, state.phase)
        val yesterday = SunCalculator.solarDayFor(LocalDate.of(2026, 6, 20), taipei, lat, lon)
        val today = SunCalculator.solarDayFor(LocalDate.of(2026, 6, 21), taipei, lat, lon)
        assertEquals(yesterday.sunset, state.phaseStart)
        assertEquals(today.sunrise, state.phaseEnd)
        assertTrue(state.progress in 0.5..1.0)
    }

    @Test
    fun exactlyAtSunriseStartsTheDay() {
        val sunrise = SunCalculator.solarDayFor(LocalDate.of(2026, 6, 21), taipei, lat, lon).sunrise!!
        val state = SunState.compute(sunrise, taipei, lat, lon)
        assertEquals(SunPhase.DAY, state.phase)
        assertEquals(0.0, state.progress, 1e-9)
    }

    @Test
    fun remainingCountsDownToPhaseEnd() {
        val now = at(2026, 6, 21, 17, 47)
        val state = SunState.compute(now, taipei, lat, lon)
        assertEquals(SunPhase.DAY, state.phase)
        assertEquals(Duration.between(now, state.phaseEnd), state.remaining)
        // 18:47 左右日落，剩約一小時
        assertEquals(60.0, state.remaining.toMinutes().toDouble(), 3.0)
    }

    @Test
    fun polarNightUsesLocalDayProgress() {
        val oslo = ZoneId.of("Europe/Oslo")
        val noon = LocalDateTime.of(2026, 12, 21, 12, 0).atZone(oslo).toInstant()
        val state = SunState.compute(noon, oslo, 69.6492, 18.9553)
        assertEquals(SunPhase.POLAR_NIGHT, state.phase)
        assertEquals(0.5, state.progress, 0.01)
        assertTrue(!state.isDaylight)
    }

    @Test
    fun midnightSunIsPolarDay() {
        val oslo = ZoneId.of("Europe/Oslo")
        val midnight = LocalDateTime.of(2026, 6, 21, 0, 30).atZone(oslo).toInstant()
        val state = SunState.compute(midnight, oslo, 69.6492, 18.9553)
        assertEquals(SunPhase.POLAR_DAY, state.phase)
        assertTrue(state.isDaylight)
    }

    @Test
    fun progressIsMonotonicThroughADay() {
        var previousPhase: SunPhase? = null
        var previousProgress = -1.0
        for (minute in 0 until 24 * 60 step 7) {
            val state = SunState.compute(at(2026, 9, 1, 0).plusSeconds(minute * 60L), taipei, lat, lon)
            assertTrue(state.progress in 0.0..1.0)
            if (state.phase == previousPhase) {
                assertTrue("progress went backwards at minute $minute", state.progress >= previousProgress)
            }
            previousPhase = state.phase
            previousProgress = state.progress
        }
    }
}
