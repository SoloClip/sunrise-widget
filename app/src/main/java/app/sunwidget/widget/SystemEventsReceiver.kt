package app.sunwidget.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 系統事件後立刻重畫小工具：
 * 開機（鬧鐘會被清除）、手動調整時間、切換時區、變更語言、App 更新後。
 */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_LOCALE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> WidgetUpdater.updateAll(context)
        }
    }
}
