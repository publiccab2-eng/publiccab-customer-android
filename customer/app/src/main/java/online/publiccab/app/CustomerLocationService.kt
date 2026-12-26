package online.publiccab.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat

/**
 * Native foreground location collector for an active customer trip/share session.
 * The website must explicitly start it after the user enables the relevant feature.
 * It does not upload coordinates: authenticated backend sync must be added only
 * after the server-side customer ownership rules are confirmed.
 */
class CustomerLocationService : Service(), LocationListener {
    private lateinit var locationManager: LocationManager

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val open = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(this, 710, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Public Cab — Location active")
            .setContentText("Location is active for your trip")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pending)
            .build()
        startForeground(NOTIFICATION_ID, notification)

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        try {
            val fine = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val coarse = checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!fine && !coarse) { stopSelf(); return }
            if (fine) locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5000L, 10f, this, Looper.getMainLooper())
            locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10000L, 25f, this, Looper.getMainLooper())
        } catch (_: SecurityException) {
            stopSelf()
        } catch (_: Exception) {
            stopSelf()
        }
    }

    override fun onLocationChanged(location: Location) {
        sendBroadcast(Intent(ACTION_LOCATION).setPackage(packageName)
            .putExtra("lat", location.latitude)
            .putExtra("lng", location.longitude)
            .putExtra("accuracy", location.accuracy)
            .putExtra("timestamp", location.time))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        if (::locationManager.isInitialized) {
            try { locationManager.removeUpdates(this) } catch (_: Exception) {}
        }
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Customer trip location", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL = "publiccab_customer_location"
        const val ACTION_LOCATION = "online.publiccab.customer.LOCATION"
        const val NOTIFICATION_ID = 710
    }
}