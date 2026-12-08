package app.sunwidget.sun

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs

class SunCalculatorTest {

    private val taipei = ZoneId.of("Asia/Taipei")
    private val london = ZoneId.of("Europe/London")

    private fun assertTimeNear(expected: LocalTime, actual: ZonedDateTime?, toleranceMinutes: Long = 2) {
        assertNotNull("expected a time near $expected", actual)
        val diff = abs(Duration.between(expected, actual!!.toLocalTime()).toMinutes())
        assertTrue("expected ~$expected but was ${actual.toLocalTime()}", diff <= toleranceMinutes)
    }

    @Test
    fun taipeiSummerSolstice() {
        val day = SunCalculator.solarDayFor(LocalDate.of(2026, 6, 21), taipei, 25.0330, 121.5654)
        assertEquals(DayType.NORMAL, day.type)
        assertTimeNear(LocalTime.of(5, 4), day.sunrise?.atZone(taipei))
        assertTimeNear(LocalTime.of(18, 47), day.sunset?.atZone(taipei))
        assertTimeNear(LocalTime.of(11, 55), day.solarNoon.atZone(taipei))
    }

    @Test
    fun londonWinterSolstice() {
        val day = SunCalculator.solarDayFor(LocalDate.of(2026, 12, 21), london, 51.5074, -0.1278)
        assertEquals(DayType.NORMAL, day.type)
        assertTimeNear(LocalTime.of(8, 4), day.sunrise?.atZone(london))
        assertTimeNear(LocalTime.of(15, 53), day.sunset?.atZone(london))
    }

    @Test
    fun tromsoPolarNightAndMidnightSun() {
        val zone = ZoneId.of("Europe/Oslo")
        val winter = SunCalculator.solarDayFor(LocalDate.of(2026, 12, 21), zone, 69.6492, 18.9553)
        assertEquals(DayType.POLAR_NIGHT, winter.type)
        assertNull(winter.sunrise)
        assertNull(winter.sunset)
        assertEquals(Duration.ZERO, winter.dayLength)

        val summer = SunCalculator.solarDayFor(LocalDate.of(2026, 6, 21), zone, 69.6492, 18.9553)
        assertEquals(DayType.POLAR_DAY, summer.type)
        assertEquals(Duration.ofHours(24), summer.dayLength)
    }

    @Test
    fun solarNoonFallsOnRequestedLocalDateEvenFarFromUtc() {
        // 聖誕島（吉里巴斯）UTC+14、經度 −157°：太陽正中落在 UTC 前一天
        val zone = ZoneId.of("Pacific/Kiritimati")
        val date = LocalDate.of(2026, 3, 10)
        val day = SunCalculator.solarDayFor(date, zone, 1.87, -157.40)
        assertEquals(date, day.solarNoon.atZone(zone).toLocalDate())
        assertEquals(date, day.sunrise!!.atZone(zone).toLocalDate())
        assertEquals(date, day.sunset!!.atZone(zone).toLocalDate())
    }

    @Test
    fun civilTwilightBracketsSunriseAndSunset() {
        val day = SunCalculator.solarDayFor(LocalDate.of(2026, 3, 20), taipei, 25.0330, 121.5654)
        assertTrue(day.civilDawn!!.isBefore(day.sunrise))
        assertTrue(day.civilDusk!!.isAfter(day.sunset))
        // 接近春分，日照約 12 小時多一點
        val minutes = day.dayLength.toMinutes()
        assertTrue("day length $minutes", minutes in 725..735)
    }

    @Test
    fun elevationIsHighAtNoonAndNegativeAtMidnight() {
        val noon = LocalDateTime.of(2026, 6, 21, 11, 55).atZone(taipei).toInstant()
        val midnight = LocalDateTime.of(2026, 6, 21, 0, 0).atZone(taipei).toInstant()
        // 台北夏至正午太陽幾乎在頭頂（90 − |25.03 − 23.44| ≈ 88.4°）
        assertEquals(88.4, SunCalculator.solarElevation(noon, 25.0330, 121.5654), 0.5)
        assertTrue(SunCalculator.solarElevation(midnight, 25.0330, 121.5654) < -30)
    }
}
