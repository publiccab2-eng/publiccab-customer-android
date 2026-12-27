package online.publiccab.app
import android.app.*
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.*
import androidx.core.app.NotificationCompat
class DriverLocationService:Service(),LocationListener{
 private lateinit var manager:LocationManager
 override fun onCreate(){
  super.onCreate();createChannel()
  val pending=PendingIntent.getActivity(this,1,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  startForeground(901,NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_mylocation).setContentTitle("Public Cab — Driver is online").setContentText("Location service is active for trip operations").setOngoing(true).setContentIntent(pending).build())
  manager=getSystemService(Context.LOCATION_SERVICE) as LocationManager
  try{
   if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED||checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED){
    manager.requestLocationUpdates(LocationManager.GPS_PROVIDER,5000L,10f,this,Looper.getMainLooper())
    manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER,10000L,25f,this,Looper.getMainLooper())
   }else stopSelf()
  }catch(_:Exception){stopSelf()}
 }
 override fun onLocationChanged(location:Location){
  getSharedPreferences("pc_driver_app_state",Context.MODE_PRIVATE).edit()
   .putLong("last_lat_bits",java.lang.Double.doubleToRawLongBits(location.latitude))
   .putLong("last_lng_bits",java.lang.Double.doubleToRawLongBits(location.longitude))
   .putFloat("last_accuracy",location.accuracy)
   .putLong("last_location_at",System.currentTimeMillis())
   .apply()
  sendBroadcast(Intent(ACTION_LOCATION).setPackage(packageName).putExtra("lat",location.latitude).putExtra("lng",location.longitude).putExtra("accuracy",location.accuracy))
 }
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int = START_STICKY
 override fun onBind(intent:Intent?)=null
 override fun onDestroy(){try{manager.removeUpdates(this)}catch(_:Exception){};super.onDestroy()}
 private fun createChannel(){if(Build.VERSION.SDK_INT>=26)(getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(NotificationChannel(CHANNEL,"Driver location",NotificationManager.IMPORTANCE_LOW))}
 companion object{const val CHANNEL="publiccab_driver_location";const val ACTION_LOCATION="online.publiccab.app.LOCATION"}
}