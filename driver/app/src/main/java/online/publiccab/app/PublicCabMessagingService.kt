package online.publiccab.app
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
/** Displays backend-authorized FCM messages; targeting is never decided by this client. */
class PublicCabMessagingService:FirebaseMessagingService(){
 override fun onNewToken(token:String){getSharedPreferences("public_cab_push",Context.MODE_PRIVATE).edit().putString("fcm_token",token).apply()}
 override fun onMessageReceived(message:RemoteMessage){
  val title=message.notification?.title?:message.data["title"]?:"Public Cab"
  val body=message.notification?.body?:message.data["body"]?:"You have a new update."
  val manager=getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
  val channel="public_cab_updates"
  if(Build.VERSION.SDK_INT>=26&&manager.getNotificationChannel(channel)==null)manager.createNotificationChannel(NotificationChannel(channel,"Public Cab updates",NotificationManager.IMPORTANCE_HIGH))
  val pending=packageManager.getLaunchIntentForPackage(packageName)?.let{PendingIntent.getActivity(this,0,it,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)}
  val n=NotificationCompat.Builder(this,channel).setSmallIcon(applicationInfo.icon).setContentTitle(title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body)).setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).apply{if(pending!=null)setContentIntent(pending)}.build()
  manager.notify((System.currentTimeMillis()%Int.MAX_VALUE).toInt(),n)
 }
}