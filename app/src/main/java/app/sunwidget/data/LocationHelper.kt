package app.sunwidget.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.Locale

/**
 * 只用系統 LocationManager 取得概略位置（不依賴 Google Play 服務）。
 * 計算日出日落只需要公里等級的精度，所以只申請 ACCESS_COARSE_LOCATION。
 */
class LocationHelper(context: Context) {
    private val appContext = context.applicationContext
    private val locationManager: LocationManager? = appContext.getSystemService(LocationManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 進行中的定位請求。cancel() 必須在主執行緒呼叫，呼叫後回呼不會再被觸發。 */
    interface Request {
        fun cancel()
    }

    fun hasPermission(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun isLocationEnabled(): Boolean {
        val lm = locationManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm.isLocationEnabled
        } else {
            candidateProviders(lm).isNotEmpty()
        }
    }

    /**
     * 取得目前位置。[callback] 一定在主執行緒、而且最多被呼叫一次；
     * 拿不到新位置時，會退回最後已知位置（可能為 null）。
     */
    fun requestCurrentLocation(timeoutMs: Long = 20_000L, callback: (Location?) -> Unit): Request {
        val lm = locationManager
        if (lm == null || !hasPermission()) {
            return PendingRequest(null, null, callback).also { it.finishLater(null) }
        }
        val lastKnown = bestLastKnownLocation(lm)
        val request = PendingRequest(lm, lastKnown, callback)
        if (lastKnown != null && ageMillis(lastKnown) < FRESH_ENOUGH_MS) {
            request.finishLater(lastKnown)
        } else {
            request.start(timeoutMs)
        }
        return request
    }

    /** 單次定位請求；所有狀態都只在主執行緒存取。 */
    private inner class PendingRequest(
        private val lm: LocationManager?,
        private val fallback: Location?,
        private val callback: (Location?) -> Unit,
    ) : Request {
        private var finished = false
        private val cancellation = CancellationSignal()
        private var legacyListener: LocationListener? = null
        private val timeout = Runnable { finish(null) }

        @SuppressLint("MissingPermission")
        fun start(timeoutMs: Long) {
            val manager = lm ?: return finishLater(null)
            val provider = candidateProviders(manager).firstOrNull() ?: return finishLater(null)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    manager.getCurrentLocation(provider, cancellation, appContext.mainExecutor) { finish(it) }
                } else {
                    val listener = object : LocationListener {
                        override fun onLocationChanged(location: Location) = finish(location)

                        @Deprecated("Deprecated in Java")
                        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                        override fun onProviderEnabled(provider: String) = Unit
                        override fun onProviderDisabled(provider: String) = Unit
                    }
                    legacyListener = listener
                    @Suppress("DEPRECATION")
                    manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                }
                mainHandler.postDelayed(timeout, timeoutMs)
            } catch (e: SecurityException) {
                // 例如 Android 12 以前只有概略定位權限、卻只剩 GPS 可用
                finishLater(null)
            } catch (e: IllegalArgumentException) {
                finishLater(null)
            }
        }

        fun finishLater(location: Location?) {
            mainHandler.post { finish(location) }
        }

        private fun finish(location: Location?) {
            if (finished) return
            finished = true
            cleanup()
            callback(location ?: fallback)
        }

        override fun cancel() {
            if (finished) return
            finished = true
            cleanup()
        }

        private fun cleanup() {
            mainHandler.removeCallbacks(timeout)
            if (!cancellation.isCanceled) cancellation.cancel()
            legacyListener?.let { listener -> runCatching { lm?.removeUpdates(listener) } }
            legacyListener = null
        }
    }

    /** 反查地名（例如「台北市」）。[callback] 在主執行緒呼叫，失敗時給 null。 */
    fun reverseGeocode(latitude: Double, longitude: Double, callback: (String?) -> Unit) {
        if (!Geocoder.isPresent()) {
            mainHandler.post { callback(null) }
            return
        }
        val geocoder = Geocoder(appContext, Locale.getDefault())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                geocoder.getFromLocation(latitude, longitude, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        val name = placeName(addresses.firstOrNull())
                        mainHandler.post { callback(name) }
                    }

                    override fun onError(errorMessage: String?) {
                        mainHandler.post { callback(null) }
                    }
                })
            } catch (e: Exception) {
                mainHandler.post { callback(null) }
            }
        } else {
            Thread {
                val name = try {
                    @Suppress("DEPRECATION")
                    placeName(geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull())
                } catch (e: Exception) {
                    null
                }
                mainHandler.post { callback(name) }
            }.start()
        }
    }

    @SuppressLint("MissingPermission")
    private fun bestLastKnownLocation(lm: LocationManager): Location? =
        lm.allProviders.mapNotNull { provider ->
            try {
                lm.getLastKnownLocation(provider)
            } catch (e: SecurityException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
        }.minByOrNull { ageMillis(it) }

    private fun candidateProviders(lm: LocationManager): List<String> {
        val preferred = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }
        val all = lm.allProviders
        return preferred.filter { it in all && runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
    }

    private fun ageMillis(location: Location): Long =
        (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L

    private fun placeName(address: Address?): String? =
        address?.locality ?: address?.subAdminArea ?: address?.adminArea ?: address?.countryName

    companion object {
        /** 十分鐘內的最後已知位置就直接使用，不再重新定位。 */
        private const val FRESH_ENOUGH_MS = 10 * 60 * 1000L
    }
}
