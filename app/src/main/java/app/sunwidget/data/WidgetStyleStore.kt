package app.sunwidget.data

import android.content.Context

/** 小工具外觀設定。 */
class WidgetStyleStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 背景不透明度，0（全透明）~ 100（不透明）。 */
    var backgroundOpacity: Int
        get() = prefs.getInt(KEY_BG_OPACITY, DEFAULT_BG_OPACITY).coerceIn(0, 100)
        set(value) {
            prefs.edit().putInt(KEY_BG_OPACITY, value.coerceIn(0, 100)).apply()
        }

    companion object {
        private const val PREFS_NAME = "sun_widget_style"
        private const val KEY_BG_OPACITY = "background_opacity"
        const val DEFAULT_BG_OPACITY = 100
    }
}
