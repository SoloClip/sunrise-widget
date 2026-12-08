package app.sunwidget.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** 主畫面「日出日落進度」小工具。 */
class SunWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WidgetUpdater.ACTION_REFRESH) {
            WidgetUpdater.updateAll(context)
            return
        }
        super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        // 一律更新全部，讓所有小工具顯示同一時刻的狀態，也只排一個鬧鐘
        WidgetUpdater.updateAll(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        // 使用者調整了小工具大小：重畫進度條以符合新的寬度
        WidgetUpdater.update(context, intArrayOf(appWidgetId))
    }

    override fun onDisabled(context: Context) {
        // 最後一個小工具被移除
        WidgetUpdater.cancelRefresh(context)
    }
}
