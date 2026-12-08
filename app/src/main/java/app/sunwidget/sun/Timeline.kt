package app.sunwidget.sun

/**
 * 時間軸端點的參考點。
 * 前四種跟著太陽走（每天不同），[FIXED] 是每天固定的時刻。
 */
enum class TimelineAnchor(val zenith: Double?) {
    /** 日出（開始）／日落（結束）。 */
    SUN(SunCalculator.SUNRISE_ZENITH),

    /** 民用曙光／暮光（太陽在地平線下 6°）。 */
    CIVIL(SunCalculator.CIVIL_ZENITH),

    /** 航海曙光／暮光（地平線下 12°）。 */
    NAUTICAL(SunCalculator.NAUTICAL_ZENITH),

    /** 天文曙光／暮光（地平線下 18°）。 */
    ASTRONOMICAL(SunCalculator.ASTRONOMICAL_ZENITH),

    /** 每天固定時刻。 */
    FIXED(null),
}

/**
 * 時間軸的一端。
 * @param offsetMinutes 相對於參考點的偏移（分鐘，可為負數）；[TimelineAnchor.FIXED] 時不使用。
 * @param fixedMinuteOfDay [TimelineAnchor.FIXED] 時使用的當地時刻（從 00:00 起算的分鐘數）。
 */
data class TimelineEdge(
    val anchor: TimelineAnchor,
    val offsetMinutes: Int = 0,
    val fixedMinuteOfDay: Int = 6 * 60,
) {
    val isSunBased: Boolean get() = anchor != TimelineAnchor.FIXED
}

/**
 * 進度條的頭（[start]）與尾（[end]）。
 * 白晝 = start → end；夜晚 = end → 下一個 start。
 * 預設為「日出 → 日落」。
 */
data class TimelineSettings(
    val start: TimelineEdge = TimelineEdge(TimelineAnchor.SUN, fixedMinuteOfDay = 6 * 60),
    val end: TimelineEdge = TimelineEdge(TimelineAnchor.SUN, fixedMinuteOfDay = 18 * 60),
) {
    val isDefault: Boolean
        get() = start.anchor == TimelineAnchor.SUN && start.offsetMinutes == 0 &&
            end.anchor == TimelineAnchor.SUN && end.offsetMinutes == 0

    companion object {
        val DEFAULT = TimelineSettings()

        /** 偏移允許範圍：±12 小時。 */
        const val MAX_OFFSET_MINUTES = 12 * 60
    }
}
