package app.sunwidget.data

import android.content.Context

/** 位置來源：自動定位或手動輸入。 */
enum class LocationMode { AUTO, MANUAL }

data class SavedLocation(
    val latitude: Double,
    val longitude: Double,
    /** 反查到的地名；可能為 null。 */
    val name: String?,
    val mode: LocationMode,
    /** 尚未設定過位置，目前用的是預設的台北。 */
    val isDefault: Boolean,
)

/**
 * 以 SharedPreferences 保存位置。
 * 小工具在背景更新時無法要求定位權限，所以一律使用這裡保存的最後位置。
 */
class LocationStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): SavedLocation {
        val mode = runCatching { LocationMode.valueOf(prefs.getString(KEY_MODE, null) ?: "") }
            .getOrDefault(LocationMode.AUTO)
        val lat = prefs.getString(KEY_LAT, null)?.toDoubleOrNull()
        val lon = prefs.getString(KEY_LON, null)?.toDoubleOrNull()
        if (lat == null || lon == null || !isValid(lat, lon)) {
            return SavedLocation(DEFAULT_LAT, DEFAULT_LON, null, mode, isDefault = true)
        }
        return SavedLocation(lat, lon, prefs.getString(KEY_NAME, null), mode, isDefault = false)
    }

    fun save(latitude: Double, longitude: Double, mode: LocationMode, name: String? = null) {
        prefs.edit()
            .putString(KEY_LAT, latitude.toString())
            .putString(KEY_LON, longitude.toString())
            .putString(KEY_MODE, mode.name)
            .apply {
                if (name == null) remove(KEY_NAME) else putString(KEY_NAME, name)
            }
            .apply()
    }

    fun setMode(mode: LocationMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    /** 反查地名完成時呼叫；若期間位置已被改掉就不寫入，避免地名對不上座標。 */
    fun updateNameIfUnchanged(latitude: Double, longitude: Double, name: String) {
        val current = load()
        if (!current.isDefault && current.latitude == latitude && current.longitude == longitude) {
            prefs.edit().putString(KEY_NAME, name).apply()
        }
    }

    var hasAskedPermission: Boolean
        get() = prefs.getBoolean(KEY_ASKED_PERMISSION, false)
        set(value) = prefs.edit().putBoolean(KEY_ASKED_PERMISSION, value).apply()

    companion object {
        private const val PREFS_NAME = "sun_widget"
        private const val KEY_LAT = "lat"
        private const val KEY_LON = "lon"
        private const val KEY_NAME = "name"
        private const val KEY_MODE = "mode"
        private const val KEY_ASKED_PERMISSION = "asked_permission"

        /** 預設位置：台北 101 附近。 */
        const val DEFAULT_LAT = 25.0330
        const val DEFAULT_LON = 121.5654

        fun isValid(latitude: Double, longitude: Double): Boolean =
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
                !latitude.isNaN() && !longitude.isNaN()
    }
}
