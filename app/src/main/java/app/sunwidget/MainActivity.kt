package app.sunwidget

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import app.sunwidget.data.LocationHelper
import app.sunwidget.data.LocationMode
import app.sunwidget.data.LocationStore
import app.sunwidget.data.SavedLocation
import app.sunwidget.data.TimelineStore
import app.sunwidget.data.WidgetStyleStore
import app.sunwidget.sun.TimelineAnchor
import app.sunwidget.sun.TimelineEdge
import app.sunwidget.sun.TimelineSettings
import app.sunwidget.sun.SunState
import app.sunwidget.ui.Formats
import app.sunwidget.ui.SunBarRenderer
import app.sunwidget.ui.SunBarView
import app.sunwidget.widget.SunWidgetProvider
import app.sunwidget.widget.WidgetUpdater
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * App 主畫面：即時顯示進度條、今天的日照資訊，並設定小工具使用的位置。
 */
class MainActivity : Activity() {

    private lateinit var store: LocationStore
    private lateinit var timelineStore: TimelineStore
    private lateinit var locationHelper: LocationHelper

    private lateinit var scrollRoot: View
    private lateinit var content: View
    private lateinit var placeText: TextView
    private lateinit var phaseTitle: TextView
    private lateinit var countdownText: TextView
    private lateinit var sunBar: SunBarView
    private lateinit var barStart: TextView
    private lateinit var barPercent: TextView
    private lateinit var barEnd: TextView
    private lateinit var locationDetail: TextView
    private lateinit var inputLat: EditText
    private lateinit var inputLon: EditText
    private lateinit var useLocationButton: Button

    private val handler = Handler(Looper.getMainLooper())
    private var locationRequest: LocationHelper.Request? = null
    private var locating = false
    private var lastDaylight: Boolean? = null
    private var contentPadding = 0

    private val ticker = object : Runnable {
        override fun run() {
            render()
            // 對齊到下一個整秒，倒數才不會跳秒
            handler.postDelayed(this, 1000L - System.currentTimeMillis() % 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = LocationStore(this)
        timelineStore = TimelineStore(this)
        locationHelper = LocationHelper(this)

        scrollRoot = findViewById(R.id.scroll_root)
        content = findViewById(R.id.content)
        placeText = findViewById(R.id.place)
        phaseTitle = findViewById(R.id.phase_title)
        countdownText = findViewById(R.id.countdown)
        sunBar = findViewById(R.id.sun_bar)
        barStart = findViewById(R.id.bar_start)
        barPercent = findViewById(R.id.bar_percent)
        barEnd = findViewById(R.id.bar_end)
        locationDetail = findViewById(R.id.location_detail)
        inputLat = findViewById(R.id.input_lat)
        inputLon = findViewById(R.id.input_lon)
        useLocationButton = findViewById(R.id.btn_use_location)

        setupEdgeToEdge()

        useLocationButton.setOnClickListener { onUseCurrentLocation() }
        findViewById<Button>(R.id.btn_save_manual).setOnClickListener { onSaveManual() }

        val addWidgetButton = findViewById<Button>(R.id.btn_add_widget)
        val widgetManager = AppWidgetManager.getInstance(this)
        if (widgetManager.isRequestPinAppWidgetSupported) {
            addWidgetButton.setOnClickListener {
                widgetManager.requestPinAppWidget(ComponentName(this, SunWidgetProvider::class.java), null, null)
            }
        } else {
            addWidgetButton.visibility = View.GONE
            findViewById<View>(R.id.add_widget_hint).visibility = View.VISIBLE
        }

        setupTimelineEditor(savedInstanceState)
        setupWidgetStyle()

        if (savedInstanceState == null) {
            fillManualInputs(store.load())
            startupLocation()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_START_ANCHOR, draftTimeline.start.anchor.name)
        outState.putInt(STATE_START_FIXED, draftTimeline.start.fixedMinuteOfDay)
        outState.putString(STATE_END_ANCHOR, draftTimeline.end.anchor.name)
        outState.putInt(STATE_END_FIXED, draftTimeline.end.fixedMinuteOfDay)
    }

    // region 小工具外觀

    private fun setupWidgetStyle() {
        val styleStore = WidgetStyleStore(this)
        val seek = findViewById<SeekBar>(R.id.seek_bg_opacity)
        val value = findViewById<TextView>(R.id.bg_opacity_value)
        fun show(opacity: Int) {
            value.text = getString(R.string.percent_format, opacity)
        }
        seek.progress = styleStore.backgroundOpacity
        show(seek.progress)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                show(progress)
                // 拖曳中不每一格都重畫小工具，放開時再套用；鍵盤／無障礙調整則立即套用
                if (fromUser && !dragging) applyOpacity(progress)
            }

            private var dragging = false

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                dragging = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                dragging = false
                applyOpacity(seekBar.progress)
            }

            private fun applyOpacity(opacity: Int) {
                styleStore.backgroundOpacity = opacity
                WidgetUpdater.updateAll(this@MainActivity)
            }
        })
    }

    // endregion

    // region 時間軸頭尾

    /**
     * 編輯中的設定：參考點與固定時刻用按鈕選，存在這裡；偏移分鐘直接讀輸入框。
     * 按「套用」才會寫入並更新小工具。
     */
    private var draftTimeline = TimelineSettings.DEFAULT

    private fun setupTimelineEditor(savedInstanceState: Bundle?) {
        val saved = timelineStore.load()
        draftTimeline = if (savedInstanceState == null) {
            saved
        } else {
            fun anchor(key: String, fallback: TimelineAnchor) =
                runCatching { TimelineAnchor.valueOf(savedInstanceState.getString(key) ?: "") }.getOrDefault(fallback)
            TimelineSettings(
                start = saved.start.copy(
                    anchor = anchor(STATE_START_ANCHOR, saved.start.anchor),
                    fixedMinuteOfDay = savedInstanceState.getInt(STATE_START_FIXED, saved.start.fixedMinuteOfDay),
                ),
                end = saved.end.copy(
                    anchor = anchor(STATE_END_ANCHOR, saved.end.anchor),
                    fixedMinuteOfDay = savedInstanceState.getInt(STATE_END_FIXED, saved.end.fixedMinuteOfDay),
                ),
            )
        }
        if (savedInstanceState == null) fillOffsetInputs(saved)

        findViewById<Button>(R.id.btn_start_anchor).setOnClickListener { chooseAnchor(isStart = true) }
        findViewById<Button>(R.id.btn_end_anchor).setOnClickListener { chooseAnchor(isStart = false) }
        findViewById<Button>(R.id.btn_start_time).setOnClickListener { chooseFixedTime(isStart = true) }
        findViewById<Button>(R.id.btn_end_time).setOnClickListener { chooseFixedTime(isStart = false) }
        findViewById<Button>(R.id.btn_timeline_apply).setOnClickListener { applyTimeline() }
        findViewById<Button>(R.id.btn_timeline_full_day).setOnClickListener {
            draftTimeline = FULL_DAY_TIMELINE
            fillOffsetInputs(draftTimeline)
            saveTimeline(draftTimeline, R.string.toast_timeline_full_day)
        }
        findViewById<Button>(R.id.btn_timeline_reset).setOnClickListener {
            draftTimeline = TimelineSettings.DEFAULT
            fillOffsetInputs(draftTimeline)
            saveTimeline(draftTimeline, R.string.toast_timeline_reset)
        }
        bindTimelineEditor()
    }

    private fun bindTimelineEditor() {
        bindEdge(draftTimeline.start, true, R.id.btn_start_anchor, R.id.input_start_offset, R.id.btn_start_time)
        bindEdge(draftTimeline.end, false, R.id.btn_end_anchor, R.id.input_end_offset, R.id.btn_end_time)
    }

    private fun bindEdge(edge: TimelineEdge, isStart: Boolean, anchorId: Int, offsetId: Int, timeId: Int) {
        findViewById<Button>(anchorId).text = anchorOptionName(edge.anchor, isStart)
        val fixed = edge.anchor == TimelineAnchor.FIXED
        findViewById<View>(offsetId).visibility = if (fixed) View.GONE else View.VISIBLE
        findViewById<Button>(timeId).apply {
            visibility = if (fixed) View.VISIBLE else View.GONE
            text = Formats.minuteOfDay(this@MainActivity, edge.fixedMinuteOfDay)
        }
    }

    private fun anchorOptionName(anchor: TimelineAnchor, isStart: Boolean): String =
        if (anchor == TimelineAnchor.FIXED) getString(R.string.anchor_fixed_option) else Formats.anchorName(this, anchor, isStart)

    private fun fillOffsetInputs(settings: TimelineSettings) {
        findViewById<EditText>(R.id.input_start_offset).setText(String.format(Locale.ROOT, "%d", settings.start.offsetMinutes))
        findViewById<EditText>(R.id.input_end_offset).setText(String.format(Locale.ROOT, "%d", settings.end.offsetMinutes))
    }

    private fun chooseAnchor(isStart: Boolean) {
        val anchors = TimelineAnchor.entries
        val current = if (isStart) draftTimeline.start.anchor else draftTimeline.end.anchor
        AlertDialog.Builder(this)
            .setTitle(if (isStart) R.string.timeline_start else R.string.timeline_end)
            .setSingleChoiceItems(
                anchors.map { anchorOptionName(it, isStart) }.toTypedArray(),
                anchors.indexOf(current),
            ) { dialog, which ->
                draftTimeline = if (isStart) {
                    draftTimeline.copy(start = draftTimeline.start.copy(anchor = anchors[which]))
                } else {
                    draftTimeline.copy(end = draftTimeline.end.copy(anchor = anchors[which]))
                }
                bindTimelineEditor()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun chooseFixedTime(isStart: Boolean) {
        val minute = if (isStart) draftTimeline.start.fixedMinuteOfDay else draftTimeline.end.fixedMinuteOfDay
        TimePickerDialog(
            this,
            { _, hour, min ->
                val value = hour * 60 + min
                draftTimeline = if (isStart) {
                    draftTimeline.copy(start = draftTimeline.start.copy(fixedMinuteOfDay = value))
                } else {
                    draftTimeline.copy(end = draftTimeline.end.copy(fixedMinuteOfDay = value))
                }
                bindTimelineEditor()
            },
            minute / 60,
            minute % 60,
            DateFormat.is24HourFormat(this),
        ).show()
    }

    private fun applyTimeline() {
        val max = TimelineSettings.MAX_OFFSET_MINUTES
        fun readOffset(id: Int): Int? {
            val text = findViewById<EditText>(id).text.toString().trim().replace('−', '-')
            if (text.isEmpty()) return 0
            return text.toIntOrNull()?.takeIf { it in -max..max }
        }
        val startOffset = readOffset(R.id.input_start_offset)
        val endOffset = readOffset(R.id.input_end_offset)
        if (startOffset == null || endOffset == null) {
            toast(R.string.toast_invalid_offset)
            return
        }
        val settings = draftTimeline.copy(
            start = draftTimeline.start.copy(offsetMinutes = startOffset),
            end = draftTimeline.end.copy(offsetMinutes = endOffset),
        )
        if (settings.start.anchor == TimelineAnchor.FIXED && settings.end.anchor == TimelineAnchor.FIXED &&
            settings.start.fixedMinuteOfDay == settings.end.fixedMinuteOfDay
        ) {
            toast(R.string.toast_same_fixed_time)
            return
        }
        draftTimeline = settings
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(content.windowToken, 0)
        currentFocus?.clearFocus()
        saveTimeline(settings, R.string.toast_timeline_applied)
    }

    private fun saveTimeline(settings: TimelineSettings, messageRes: Int) {
        timelineStore.save(settings)
        bindTimelineEditor()
        render()
        WidgetUpdater.updateAll(this)
        toast(messageRes)
    }

    // endregion

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    override fun onDestroy() {
        locationRequest?.cancel()
        locationRequest = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // region 位置

    /** 第一次開啟時詢問定位權限；自動模式下每次開啟 App 都更新一次位置。 */
    private fun startupLocation() {
        val saved = store.load()
        if (saved.mode != LocationMode.AUTO) return
        when {
            locationHelper.hasPermission() -> fetchLocation(userInitiated = false)
            !store.hasAskedPermission -> requestLocationPermission()
        }
    }

    private fun onUseCurrentLocation() {
        store.setMode(LocationMode.AUTO)
        if (locationHelper.hasPermission()) {
            fetchLocation(userInitiated = true)
        } else {
            requestLocationPermission()
        }
    }

    private fun requestLocationPermission() {
        store.hasAskedPermission = true
        requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), REQUEST_LOCATION_PERMISSION)
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_LOCATION_PERMISSION) return
        if (grantResults.isNotEmpty() && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
            fetchLocation(userInitiated = true)
        } else {
            toast(R.string.toast_permission_denied)
        }
    }

    private fun fetchLocation(userInitiated: Boolean) {
        if (locating) return
        if (!locationHelper.isLocationEnabled()) {
            if (userInitiated) toast(R.string.toast_location_disabled)
            return
        }
        locating = true
        useLocationButton.isEnabled = false
        useLocationButton.setText(R.string.button_locating)
        locationRequest = locationHelper.requestCurrentLocation { location ->
            locationRequest = null
            locating = false
            if (isDestroyed) return@requestCurrentLocation
            useLocationButton.isEnabled = true
            useLocationButton.setText(R.string.button_use_location)
            if (location == null) {
                if (userInitiated) toast(R.string.toast_location_failed)
                return@requestCurrentLocation
            }
            // 使用者可能在定位期間改成手動座標，此時不覆蓋
            if (store.load().mode != LocationMode.AUTO) return@requestCurrentLocation
            applyLocation(location.latitude, location.longitude, LocationMode.AUTO)
            if (userInitiated) toast(R.string.toast_location_updated)
        }
    }

    private fun onSaveManual() {
        val lat = inputLat.text.toString().trim().replace(',', '.').toDoubleOrNull()
        val lon = inputLon.text.toString().trim().replace(',', '.').toDoubleOrNull()
        if (lat == null || lon == null || !LocationStore.isValid(lat, lon)) {
            toast(R.string.toast_invalid_coordinates)
            return
        }
        locationRequest?.cancel()
        locationRequest = null
        locating = false
        useLocationButton.isEnabled = true
        useLocationButton.setText(R.string.button_use_location)
        applyLocation(lat, lon, LocationMode.MANUAL)
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(inputLon.windowToken, 0)
        currentFocus?.clearFocus()
        toast(R.string.toast_location_saved)
    }

    /** 保存位置 → 立即重畫畫面與所有小工具 → 背景反查地名。 */
    private fun applyLocation(latitude: Double, longitude: Double, mode: LocationMode) {
        store.save(latitude, longitude, mode, name = null)
        fillManualInputs(store.load())
        render()
        WidgetUpdater.updateAll(this)
        locationHelper.reverseGeocode(latitude, longitude) { name ->
            if (name.isNullOrBlank()) return@reverseGeocode
            store.updateNameIfUnchanged(latitude, longitude, name)
            if (!isDestroyed) render()
            WidgetUpdater.updateAll(applicationContext)
        }
    }

    private fun fillManualInputs(location: SavedLocation) {
        inputLat.setText(String.format(Locale.ROOT, "%.4f", location.latitude))
        inputLon.setText(String.format(Locale.ROOT, "%.4f", location.longitude))
    }

    // endregion

    // region 畫面

    private fun render() {
        val location = store.load()
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val timeline = timelineStore.load()
        // 太陽本身的狀態（日出→日落）決定標題、倒數與背景；自訂時間軸只影響進度條
        val state = SunState.compute(now, zone, location.latitude, location.longitude)
        val bar = if (timeline.isDefault) state else SunState.compute(now, zone, location.latitude, location.longitude, timeline)
        // 百分比是目前白晝或夜晚已經過的比例，不受自訂時間軸影響
        val percent = Formats.percent(state)
        val phaseName = Formats.phaseName(this, state)

        placeText.text = placeName(location)
        phaseTitle.text = phaseName
        countdownText.text = if (state.isPolar) {
            Formats.polarStatus(this, state)
        } else {
            getString(
                R.string.countdown_long,
                Formats.countdownLabel(this, state),
                Formats.countdown(state.remaining),
            )
        }

        sunBar.setVisual(SunBarRenderer.Visual.from(bar))
        sunBar.contentDescription = getString(R.string.bar_content_description, phaseName, percent)
        barPercent.text = getString(R.string.percent_format, percent)
        if (bar.isPolar) {
            barStart.text = getString(R.string.bar_polar_start)
            barEnd.text = getString(R.string.bar_polar_end)
        } else {
            val (startLabel, endLabel) = Formats.barEndLabels(this, bar)
            barStart.text = getString(R.string.bar_label, startLabel, Formats.time(this, bar.phaseStart, zone))
            barEnd.text = getString(R.string.bar_label, endLabel, Formats.time(this, bar.phaseEnd, zone))
        }

        val today = state.today
        setRow(R.id.row_sunrise, R.string.row_sunrise, Formats.time(this, today.sunrise, zone))
        setRow(R.id.row_sunset, R.string.row_sunset, Formats.time(this, today.sunset, zone))
        setRow(R.id.row_noon, R.string.row_noon, Formats.time(this, today.solarNoon, zone))
        setRow(R.id.row_day_length, R.string.row_day_length, Formats.hoursMinutes(this, today.dayLength))
        setRow(R.id.row_vs_yesterday, R.string.row_vs_yesterday, dayLengthChange(today.dayLength, state.yesterday.dayLength))
        setRow(R.id.row_civil_dawn, R.string.row_civil_dawn, Formats.time(this, today.civilDawn, zone))
        setRow(R.id.row_civil_dusk, R.string.row_civil_dusk, Formats.time(this, today.civilDusk, zone))
        setRow(R.id.row_elevation, R.string.row_elevation, String.format(Locale.ROOT, "%.1f°", state.elevation))
        setRow(R.id.row_tomorrow_sunrise, R.string.row_tomorrow_sunrise, Formats.time(this, state.tomorrow.sunrise, zone))

        val coords = Formats.coordinates(location.latitude, location.longitude)
        val modeText = getString(
            when {
                location.isDefault -> R.string.mode_default
                location.mode == LocationMode.AUTO -> R.string.mode_auto
                else -> R.string.mode_manual
            },
        )
        locationDetail.text = getString(R.string.location_detail, placeName(location), coords, modeText)

        if (lastDaylight != state.isSunUp) {
            lastDaylight = state.isSunUp
            scrollRoot.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (state.isSunUp) DAY_BACKGROUND else NIGHT_BACKGROUND,
            )
        }
    }

    private fun placeName(location: SavedLocation): String = when {
        location.name != null -> location.name
        location.isDefault -> getString(R.string.default_location_name)
        else -> getString(R.string.unnamed_location)
    }

    private fun dayLengthChange(today: Duration, yesterday: Duration): String {
        val diff = today.minus(yesterday)
        return when {
            diff.seconds == 0L -> getString(R.string.day_length_same)
            diff.isNegative -> getString(R.string.day_length_shorter, Formats.minutesSeconds(this, diff))
            else -> getString(R.string.day_length_longer, Formats.minutesSeconds(this, diff))
        }
    }

    private fun setRow(rowId: Int, labelRes: Int, value: String) {
        val row = findViewById<View>(rowId)
        row.findViewById<TextView>(R.id.row_label).setText(labelRes)
        row.findViewById<TextView>(R.id.row_value).text = value
    }

    /** 讓漸層背景延伸到狀態列與導覽列下方，再用 insets 把內容推回安全範圍。 */
    private fun setupEdgeToEdge() {
        contentPadding = content.paddingTop
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // Android 15+ 的 targetSdk 35 以上 App 一律 edge-to-edge，不需額外設定
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        scrollRoot.setOnApplyWindowInsetsListener { _, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
                )
                left = bars.left; top = bars.top; right = bars.right; bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            content.setPadding(contentPadding + left, contentPadding + top, contentPadding + right, contentPadding + bottom)
            insets
        }
    }

    private fun toast(messageRes: Int) {
        Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()
    }

    // endregion

    companion object {
        private const val REQUEST_LOCATION_PERMISSION = 1
        /** 一鍵預設：一整天 00:00 → 23:59。 */
        private val FULL_DAY_TIMELINE = TimelineSettings(
            start = TimelineEdge(TimelineAnchor.FIXED, fixedMinuteOfDay = 0),
            end = TimelineEdge(TimelineAnchor.FIXED, fixedMinuteOfDay = 23 * 60 + 59),
        )
        private const val STATE_START_ANCHOR = "start_anchor"
        private const val STATE_START_FIXED = "start_fixed"
        private const val STATE_END_ANCHOR = "end_anchor"
        private const val STATE_END_FIXED = "end_fixed"

        private val DAY_BACKGROUND = intArrayOf(0xFF1E5799.toInt(), 0xFF2E7BC0.toInt(), 0xFF5AA6D6.toInt())
        private val NIGHT_BACKGROUND = intArrayOf(0xFF0B1026.toInt(), 0xFF16204A.toInt(), 0xFF2B3A6E.toInt())
    }
}
