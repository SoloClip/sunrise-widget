package app.sunwidget.sun

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/** 一天的類型：一般、極晝（太陽整天不落）、極夜（太陽整天不升）。 */
enum class DayType { NORMAL, POLAR_DAY, POLAR_NIGHT }

/**
 * 以某次「太陽正中」為中心的一個太陽日。
 *
 * [sunrise]／[sunset] 為 null 代表這天沒有日出／日落（極晝或極夜）。
 * [civilDawn]／[civilDusk] 為民用曙暮光（太陽在地平線下 6°），高緯度夏季可能不存在。
 */
data class SolarDay(
    val solarNoon: Instant,
    val sunrise: Instant?,
    val sunset: Instant?,
    val civilDawn: Instant?,
    val civilDusk: Instant?,
    val type: DayType,
) {
    /** 日照長度；極晝為 24 小時，極夜為 0。 */
    val dayLength: Duration
        get() = when (type) {
            DayType.POLAR_DAY -> Duration.ofHours(24)
            DayType.POLAR_NIGHT -> Duration.ZERO
            DayType.NORMAL -> Duration.between(sunrise, sunset)
        }
}

/**
 * NOAA 太陽位置演算法（General Solar Position Calculations / NOAA Solar Calculator）。
 * 在緯度 ±72° 內，日出日落時間誤差約 1 分鐘以內。
 * 純 Kotlin + java.time，不依賴 Android，可直接在 JVM 單元測試中驗證。
 */
object SunCalculator {
    /** 日出／日落：太陽上緣切齊地平線，含標準大氣折射（0.833°）。 */
    const val SUNRISE_ZENITH = 90.833

    /** 民用曙暮光：太陽中心在地平線下 6°。 */
    const val CIVIL_ZENITH = 96.0

    /** 航海曙暮光：太陽中心在地平線下 12°。 */
    const val NAUTICAL_ZENITH = 102.0

    /** 天文曙暮光：太陽中心在地平線下 18°。 */
    const val ASTRONOMICAL_ZENITH = 108.0

    /** 日出／日落對應的太陽高度角（度）。 */
    const val SUNRISE_ELEVATION = 90.0 - SUNRISE_ZENITH

    /** 太陽升到／降到某天頂角的時刻；該天沒有發生（例如極區、白夜）則為 null。 */
    data class RiseSet(val rise: Instant?, val set: Instant?)

    /** 以 UTC 日期 [utcDate] 的太陽正中為中心，求太陽通過天頂角 [zenith] 的升、降時刻。 */
    fun riseSetUtc(utcDate: LocalDate, latitude: Double, longitude: Double, zenith: Double): RiseSet {
        val lat = latitude.coerceIn(-89.999, 89.999)
        val midnightMs = utcDate.toEpochDay() * MS_PER_DAY
        val rise = eventMinutes(midnightMs, lat, longitude, zenith, rising = true)
        val set = eventMinutes(midnightMs, lat, longitude, zenith, rising = false)
        return if (rise is EventResult.At && set is EventResult.At) {
            RiseSet(toInstant(midnightMs, rise.minutes), toInstant(midnightMs, set.minutes))
        } else {
            RiseSet(null, null)
        }
    }

    private const val MS_PER_DAY = 86_400_000.0
    private const val MS_PER_MINUTE = 60_000.0

    /**
     * 回傳太陽正中落在當地日期 [localDate] 的那個太陽日。
     * 一般情況下就是 UTC 同一天；但時區與經度差距很大（例如 UTC+14 的吉里巴斯）時，
     * 會落在 UTC 前一天或後一天，所以三天都檢查。
     */
    fun solarDayFor(localDate: LocalDate, zone: ZoneId, latitude: Double, longitude: Double): SolarDay {
        for (offset in longArrayOf(0, -1, 1)) {
            val day = solarDayUtc(localDate.plusDays(offset), latitude, longitude)
            if (day.solarNoon.atZone(zone).toLocalDate() == localDate) return day
        }
        return solarDayUtc(localDate, latitude, longitude)
    }

    /**
     * 計算以 UTC 日期 [utcDate] 的太陽正中為中心的太陽日。
     * 太陽正中一定落在該 UTC 日內（720 − 4×經度 分鐘，經度 ±180° → 0~1440 分鐘）。
     */
    fun solarDayUtc(utcDate: LocalDate, latitude: Double, longitude: Double): SolarDay {
        val lat = latitude.coerceIn(-89.999, 89.999)
        val midnightMs = utcDate.toEpochDay() * MS_PER_DAY

        // 太陽正中：用該時刻的均時差反覆修正兩次
        var noonMin = 720.0 - 4.0 * longitude
        repeat(2) {
            noonMin = 720.0 - 4.0 * longitude - solarParams(midnightMs + noonMin * MS_PER_MINUTE).equationOfTime
        }

        val rise = eventMinutes(midnightMs, lat, longitude, SUNRISE_ZENITH, rising = true)
        val set = eventMinutes(midnightMs, lat, longitude, SUNRISE_ZENITH, rising = false)
        val dawn = eventMinutes(midnightMs, lat, longitude, CIVIL_ZENITH, rising = true)
        val dusk = eventMinutes(midnightMs, lat, longitude, CIVIL_ZENITH, rising = false)

        val type = when {
            rise is EventResult.At && set is EventResult.At -> DayType.NORMAL
            rise is EventResult.AlwaysAbove || set is EventResult.AlwaysAbove -> DayType.POLAR_DAY
            else -> DayType.POLAR_NIGHT
        }
        // 只在日出、日落同時存在時才視為一般日，避免只剩一個事件的不一致狀態
        val normal = type == DayType.NORMAL
        val dawnAndDusk = dawn is EventResult.At && dusk is EventResult.At
        return SolarDay(
            solarNoon = toInstant(midnightMs, noonMin),
            sunrise = if (normal) toInstant(midnightMs, (rise as EventResult.At).minutes) else null,
            sunset = if (normal) toInstant(midnightMs, (set as EventResult.At).minutes) else null,
            civilDawn = if (dawnAndDusk) toInstant(midnightMs, (dawn as EventResult.At).minutes) else null,
            civilDusk = if (dawnAndDusk) toInstant(midnightMs, (dusk as EventResult.At).minutes) else null,
            type = type,
        )
    }

    /** 某時刻的太陽高度角（度，未含大氣折射修正）。 */
    fun solarElevation(instant: Instant, latitude: Double, longitude: Double): Double {
        val lat = latitude.coerceIn(-89.999, 89.999)
        val ms = instant.toEpochMilli().toDouble()
        val p = solarParams(ms)
        val utcMinutes = (ms - floor(ms / MS_PER_DAY) * MS_PER_DAY) / MS_PER_MINUTE
        val trueSolarMinutes = utcMinutes + p.equationOfTime + 4.0 * longitude
        val hourAngle = trueSolarMinutes / 4.0 - 180.0
        val latRad = Math.toRadians(lat)
        val declRad = Math.toRadians(p.declination)
        val cosZenith = sin(latRad) * sin(declRad) +
            cos(latRad) * cos(declRad) * cos(Math.toRadians(hourAngle))
        return 90.0 - Math.toDegrees(acos(cosZenith.coerceIn(-1.0, 1.0)))
    }

    private sealed interface EventResult {
        data class At(val minutes: Double) : EventResult
        data object AlwaysAbove : EventResult
        data object AlwaysBelow : EventResult
    }

    /**
     * 求太陽到達天頂角 [zenith] 的時刻（距 UTC 午夜的分鐘數）。
     * 先用正中時的太陽參數估算，再用估算時刻的參數修正（NOAA 的兩段式做法）。
     */
    private fun eventMinutes(
        midnightMs: Double,
        lat: Double,
        lon: Double,
        zenith: Double,
        rising: Boolean,
    ): EventResult {
        var minutes = 720.0 - 4.0 * lon
        repeat(3) {
            val p = solarParams(midnightMs + minutes * MS_PER_MINUTE)
            val cosH = hourAngleCos(lat, p.declination, zenith)
            if (cosH > 1.0) return EventResult.AlwaysBelow
            if (cosH < -1.0) return EventResult.AlwaysAbove
            val haMinutes = 4.0 * Math.toDegrees(acos(cosH))
            val noon = 720.0 - 4.0 * lon - p.equationOfTime
            minutes = if (rising) noon - haMinutes else noon + haMinutes
        }
        return EventResult.At(minutes)
    }

    private fun hourAngleCos(latDeg: Double, declDeg: Double, zenithDeg: Double): Double {
        val lat = Math.toRadians(latDeg)
        val decl = Math.toRadians(declDeg)
        return cos(Math.toRadians(zenithDeg)) / (cos(lat) * cos(decl)) - tan(lat) * tan(decl)
    }

    private fun toInstant(midnightMs: Double, minutes: Double): Instant =
        Instant.ofEpochMilli((midnightMs + minutes * MS_PER_MINUTE).toLong())

    private class SolarParams(val declination: Double, val equationOfTime: Double)

    /** 依 NOAA 公式計算太陽赤緯（度）與均時差（分鐘）。 */
    private fun solarParams(epochMs: Double): SolarParams {
        val julianDay = epochMs / MS_PER_DAY + 2440587.5
        val t = (julianDay - 2451545.0) / 36525.0

        val l0 = normalizeDegrees(280.46646 + t * (36000.76983 + t * 0.0003032))
        val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val mRad = Math.toRadians(m)
        val center = sin(mRad) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(2 * mRad) * (0.019993 - 0.000101 * t) +
            sin(3 * mRad) * 0.000289
        val trueLong = l0 + center
        val omega = Math.toRadians(125.04 - 1934.136 * t)
        val apparentLong = trueLong - 0.00569 - 0.00478 * sin(omega)
        val seconds = 21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))
        val meanObliquity = 23.0 + (26.0 + seconds / 60.0) / 60.0
        val obliquity = meanObliquity + 0.00256 * cos(omega)
        val obliquityRad = Math.toRadians(obliquity)

        val declination = Math.toDegrees(asin(sin(obliquityRad) * sin(Math.toRadians(apparentLong))))

        val y = tan(obliquityRad / 2).pow(2)
        val l0Rad = Math.toRadians(l0)
        val eqTime = 4.0 * Math.toDegrees(
            y * sin(2 * l0Rad) -
                2 * e * sin(mRad) +
                4 * e * y * sin(mRad) * cos(2 * l0Rad) -
                0.5 * y * y * sin(4 * l0Rad) -
                1.25 * e * e * sin(2 * mRad),
        )
        return SolarParams(declination, eqTime)
    }

    private fun normalizeDegrees(value: Double): Double {
        val r = value % 360.0
        return if (r < 0) r + 360.0 else r
    }
}
