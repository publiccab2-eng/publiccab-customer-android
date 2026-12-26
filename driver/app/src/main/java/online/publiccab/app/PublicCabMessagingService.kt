package online.publiccab.app
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
/** Plays the device's standard notification tone for backend-authorized alerts. */
class PublicCabMessagingService:FirebaseMessagingService(){
 override fun onNewToken(token:String){getSharedPreferences("public_cab_push",Context.MODE_PRIVATE).edit().putString("fcm_token",token).apply()}
 override fun onMessageReceived(message:RemoteMessage){
  val title=message.notification?.title?:message.data["title"]?:"Public Cab"
  val body=message.notification?.body?:message.data["body"]?:"You have a new update."
  val manager=getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
  val channel=CHANNEL
  if(Build.VERSION.SDK_INT>=26&&manager.getNotificationChannel(channel)==null){
   val sound=RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
   val attrs=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
   manager.createNotificationChannel(NotificationChannel(channel,"Public Cab sound alerts",NotificationManager.IMPORTANCE_HIGH).apply{setSound(sound,attrs);enableVibration(true);vibrationPattern=longArrayOf(0,350,180,350)})
  }
  val pending=packageManager.getLaunchIntentForPackage(packageName)?.let{PendingIntent.getActivity(this,0,it,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)}
  val n=NotificationCompat.Builder(this,channel).setSmallIcon(applicationInfo.icon).setContentTitle(title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body)).setPriority(NotificationCompat.PRIORITY_MAX).setCategory(NotificationCompat.CATEGORY_EVENT).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setDefaults(NotificationCompat.DEFAULT_ALL).setAutoCancel(true).setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)).setVibrate(longArrayOf(0,350,180,350)).apply{if(pending!=null)setContentIntent(pending)}.build()
  manager.notify((System.currentTimeMillis()%Int.MAX_VALUE).toInt(),n)
 }
 companion object{const val CHANNEL="public_cab_alerts_v2"}
}