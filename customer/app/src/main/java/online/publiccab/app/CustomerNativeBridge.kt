package online.publiccab.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.core.content.ContextCompat

/** Narrow WebView bridge: only starts/stops the native customer trip-location service. */
class CustomerNativeBridge(private val activity: MainActivity) {
    @JavascriptInterface
    fun startCustomerLocation() {
        activity.runOnUiThread {
            val fine = ContextCompat.checkSelfPermission(activity, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(activity, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!fine && !coarse) {
                Toast.makeText(activity, "লোকেশন অনুমতি দিন", Toast.LENGTH_LONG).show()
                activity.requestCustomerLocationPermission()
                return@runOnUiThread
            }
            val intent = Intent(activity, CustomerLocationService::class.java)
            ContextCompat.startForegroundService(activity, intent)
        }
    }

    @JavascriptInterface
    fun requestNotificationPermission() {
        activity.runOnUiThread { activity.requestNotificationPermission() }
    }

    @JavascriptInterface
    fun stopCustomerLocation() {
        activity.runOnUiThread { activity.stopService(Intent(activity, CustomerLocationService::class.java)) }
    }
}