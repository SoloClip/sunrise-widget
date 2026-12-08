package app.sunwidget.data

import android.content.Context
import app.sunwidget.sun.TimelineAnchor
import app.sunwidget.sun.TimelineEdge
import app.sunwidget.sun.TimelineSettings

/** 以 SharedPreferences 保存時間軸頭尾設定，App 與小工具共用。 */
class TimelineStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): TimelineSettings {
        val default = TimelineSettings.DEFAULT
        return TimelineSettings(
            start = loadEdge("start", default.start),
            end = loadEdge("end", default.end),
        )
    }

    fun save(settings: TimelineSettings) {
        prefs.edit().apply {
            putEdge("start", settings.start)
            putEdge("end", settings.end)
        }.apply()
    }

    private fun loadEdge(prefix: String, fallback: TimelineEdge): TimelineEdge {
        val anchor = runCatching { TimelineAnchor.valueOf(prefs.getString("${prefix}_anchor", null) ?: "") }
            .getOrDefault(fallback.anchor)
        val max = TimelineSettings.MAX_OFFSET_MINUTES
        return TimelineEdge(
            anchor = anchor,
            offsetMinutes = prefs.getInt("${prefix}_offset", fallback.offsetMinutes).coerceIn(-max, max),
            fixedMinuteOfDay = prefs.getInt("${prefix}_fixed", fallback.fixedMinuteOfDay).coerceIn(0, 24 * 60 - 1),
        )
    }

    private fun android.content.SharedPreferences.Editor.putEdge(prefix: String, edge: TimelineEdge) {
        putString("${prefix}_anchor", edge.anchor.name)
        putInt("${prefix}_offset", edge.offsetMinutes)
        putInt("${prefix}_fixed", edge.fixedMinuteOfDay)
    }

    companion object {
        private const val PREFS_NAME = "sun_widget_timeline"
    }
}
