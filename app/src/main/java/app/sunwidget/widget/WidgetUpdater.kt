package app.sunwidget.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import app.sunwidget.MainActivity
import app.sunwidget.R
import app.sunwidget.data.LocationStore
import app.sunwidget.data.SavedLocation
import app.sunwidget.data.TimelineStore
import app.sunwidget.data.WidgetStyleStore
import app.sunwidget.sun.SunPhase
import app.sunwidget.sun.SunState
import app.sunwidget.ui.Formats
import app.sunwidget.ui.SunBarRenderer
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * 產生並推送小工具畫面，並排程下一次更新。
 *
 * 更新策略：
 * - 倒數用 Chronometer，由桌面每秒自行跳動，不需要 App 喚醒。
 * - 進度條與百分比每 [REFRESH_INTERVAL_MS] 重畫一次；若日出／日落更早到來，就在那一刻更新。
 * - 使用非喚醒（RTC）的鬧鐘：螢幕關閉時不會叫醒手機，亮屏後才補更新，幾乎不耗電。
 */
object WidgetUpdater {
    const val ACTION_REFRESH = "app.sunwidget.action.REFRESH"

    private const val REFRESH_INTERVAL_MS = 5 * 60 * 1000L
    private const val REQUEST_REFRESH = 1
    private const val REQUEST_OPEN_APP = 2

    /** 高度達到這個值（dp）就改用顯示更多資訊的大版面。 */
    private const val LARGE_LAYOUT_MIN_HEIGHT_DP = 120f

    /** 取不到小工具尺寸時使用的預設值（4×1）。 */
    private const val FALLBACK_WIDTH_DP = 250f
    private const val FALLBACK_HEIGHT_DP = 60f

    fun widgetIds(context: Context): IntArray =
        AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, SunWidgetProvider::class.java))

    /** 更新所有小工具並排程下一次更新；沒有小工具時取消排程。 */
    fun updateAll(context: Context) {
        val ids = widgetIds(context)
        if (ids.isEmpty()) {
            cancelRefresh(context)
            return
        }
        update(context, ids)
    }

    /** 更新指定的小工具，並重新排程。 */
    fun update(context: Context, ids: IntArray) {
        val manager = AppWidgetManager.getInstance(context)
        val location = LocationStore(context).load()
        val timeline = TimelineStore(context).load()
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        // 太陽本身的狀態（日出→日落）決定標題、倒數、圖示與背景；
        // 自訂時間軸只影響進度條與百分比
        val sun = SunState.compute(now, zone, location.latitude, location.longitude)
        val bar = if (timeline.isDefault) sun else SunState.compute(now, zone, location.latitude, location.longitude, timeline)
        val states = Pair(sun, bar)
        val bgAlpha = (WidgetStyleStore(context).backgroundOpacity * 255 / 100f).roundToInt()
        for (id in ids) {
            val views = buildViews(context, manager.getAppWidgetOptions(id), states, location, bgAlpha)
            manager.updateAppWidget(id, views)
        }
        scheduleRefresh(context, minOf(sun.phaseEnd, bar.phaseEnd))
    }

    private fun buildViews(
        context: Context,
        options: Bundle?,
        state: Pair<SunState, SunState>,
        location: SavedLocation,
        bgAlpha: Int,
    ): RemoteViews {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sizes = reportedSizes(options)
            if (sizes.isNotEmpty()) {
                // Android 12+：為每個實際尺寸（直向／橫向）各準備一份畫面，系統自動挑選
                return RemoteViews(sizes.associateWith { viewsForSize(context, state, location, bgAlpha, it.width, it.height) })
            }
        }
        val (width, height) = legacySize(context, options)
        return viewsForSize(context, state, location, bgAlpha, width, height)
    }

    private fun reportedSizes(options: Bundle?): List<SizeF> {
        if (options == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyList()
        val sizes: List<SizeF>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
        } else {
            @Suppress("DEPRECATION")
            options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES)
        }
        return sizes.orEmpty()
            .filter { it.width > 0f && it.height > 0f }
            .distinct()
            .take(MAX_SIZE_MAPPINGS)
    }

    /** Android 11 以前：直向用最小寬度＋最大高度，橫向用最大寬度＋最小高度。 */
    private fun legacySize(context: Context, options: Bundle?): Pair<Float, Float> {
        val portrait = context.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0
        val maxW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH) ?: 0
        val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) ?: 0
        val maxH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
        val w = (if (portrait) minW else maxW).takeIf { it > 0 }?.toFloat() ?: FALLBACK_WIDTH_DP
        val h = (if (portrait) maxH else minH).takeIf { it > 0 }?.toFloat() ?: FALLBACK_HEIGHT_DP
        return w to h
    }

    private fun viewsForSize(
        context: Context,
        states: Pair<SunState, SunState>,
        location: SavedLocation,
        bgAlpha: Int,
        widthDp: Float,
        heightDp: Float,
    ): RemoteViews {
        val (state, bar) = states
        val large = heightDp >= LARGE_LAYOUT_MIN_HEIGHT_DP
        val res = context.resources
        val views = RemoteViews(context.packageName, if (large) R.layout.widget_sun_large else R.layout.widget_sun)
        val zone = ZoneId.systemDefault()

        // 背景：依太陽實際位置，白天藍天、夜晚深藍；透明度可在 App 內調整
        views.setImageViewResource(
            R.id.widget_bg,
            if (state.isSunUp) R.drawable.widget_bg_day else R.drawable.widget_bg_night,
        )
        views.setInt(R.id.widget_bg, "setImageAlpha", bgAlpha)

        // 進度條 Bitmap：寬度 = 小工具寬度 − 左右內距
        val density = res.displayMetrics.density
        val paddingPx = res.getDimensionPixelSize(R.dimen.widget_padding_horizontal) * 2
        val barWidthPx = (widthDp * density).roundToInt() - paddingPx
        val barHeightPx = res.getDimensionPixelSize(
            if (large) R.dimen.widget_bar_height_large else R.dimen.widget_bar_height,
        )
        val bitmap = SunBarRenderer(density).renderBitmap(barWidthPx, barHeightPx, SunBarRenderer.Visual.from(bar))
        views.setImageViewBitmap(R.id.bar, bitmap)
        // 百分比：目前白晝（日出→日落）或夜晚（日落→日出）已經過的比例，不受自訂時間軸影響
        val percent = Formats.percent(state)
        val phaseName = Formats.phaseName(context, state)
        views.setContentDescription(R.id.bar, context.getString(R.string.bar_content_description, phaseName, percent))

        // 日出固定在左邊、日落固定在右邊。
        // 白晝顯示這次的日出與日落；夜晚顯示剛過的日落與下一次日出（與倒數一致）
        val (sunriseAt, sunsetAt) = when {
            state.isPolar -> state.today.sunrise to state.today.sunset
            state.phase == SunPhase.NIGHT -> state.phaseEnd to state.phaseStart
            else -> state.phaseStart to state.phaseEnd
        }
        val startTime = Formats.time(context, sunriseAt, zone)
        val endTime = Formats.time(context, sunsetAt, zone)
        views.setImageViewResource(R.id.start_icon, R.drawable.ic_sunrise)
        views.setImageViewResource(R.id.end_icon, R.drawable.ic_sunset)
        if (large) {
            views.setTextViewText(R.id.start_time, "${context.getString(R.string.label_sunrise)} $startTime")
            views.setTextViewText(R.id.end_time, "${context.getString(R.string.label_sunset)} $endTime")
            views.setTextViewText(R.id.phase_title, phaseName)
            views.setTextViewText(R.id.percent, context.getString(R.string.percent_format, percent))
            val dayLength = context.getString(R.string.day_length_format, Formats.hoursMinutes(context, state.today.dayLength))
            val place = location.name ?: if (location.isDefault) context.getString(R.string.default_location_name) else null
            views.setTextViewText(R.id.footer, listOfNotNull(dayLength, place).joinToString(" · "))
        } else {
            views.setTextViewText(R.id.start_time, startTime)
            views.setTextViewText(R.id.end_time, endTime)
        }

        // 倒數：Chronometer 由桌面自行每秒更新；極晝／極夜改顯示說明文字
        if (state.isPolar) {
            views.setViewVisibility(R.id.countdown, View.GONE)
            views.setViewVisibility(R.id.status_text, View.VISIBLE)
            val status = Formats.polarStatus(context, state)
            views.setTextViewText(R.id.status_text, if (large) status else "$phaseName · $status")
            views.setChronometer(R.id.countdown, SystemClock.elapsedRealtime(), null, false)
        } else {
            views.setViewVisibility(R.id.countdown, View.VISIBLE)
            views.setViewVisibility(R.id.status_text, View.GONE)
            val base = SystemClock.elapsedRealtime() + (state.phaseEnd.toEpochMilli() - System.currentTimeMillis())
            val label = Formats.countdownLabel(context, state)
            // Chronometer 的格式字串會經過 String.format，所以百分比符號要寫成 %%
            val format = if (large) "$label %s" else "$percent%% · $label %s"
            views.setChronometer(R.id.countdown, base, format, true)
            views.setChronometerCountDown(R.id.countdown, true)
        }

        views.setOnClickPendingIntent(R.id.widget_root, openAppIntent(context))
        return views
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            REQUEST_OPEN_APP,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun refreshIntent(context: Context, flags: Int): PendingIntent? {
        val intent = Intent(context, SunWidgetProvider::class.java).setAction(ACTION_REFRESH)
        return PendingIntent.getBroadcast(context, REQUEST_REFRESH, intent, PendingIntent.FLAG_IMMUTABLE or flags)
    }

    private fun scheduleRefresh(context: Context, nextEvent: Instant) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val now = System.currentTimeMillis()
        var next = now + REFRESH_INTERVAL_MS
        // 日出／日落（或極晝極夜的午夜）比下一次例行更新早，就提前到那一刻（多留 1 秒緩衝）
        val phaseEnd = nextEvent.toEpochMilli() + 1000L
        if (phaseEnd in (now + 1)..<next) next = phaseEnd
        val pendingIntent = refreshIntent(context, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        // 非精準、非喚醒鬧鐘：不需要 SCHEDULE_EXACT_ALARM 權限，也不會在螢幕關閉時叫醒手機
        alarmManager.set(AlarmManager.RTC, next, pendingIntent)
    }

    fun cancelRefresh(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        refreshIntent(context, PendingIntent.FLAG_NO_CREATE)?.let {
            alarmManager.cancel(it)
            it.cancel()
        }
    }

    /** RemoteViews 尺寸對應表最多 16 組。 */
    private const val MAX_SIZE_MAPPINGS = 16
}
