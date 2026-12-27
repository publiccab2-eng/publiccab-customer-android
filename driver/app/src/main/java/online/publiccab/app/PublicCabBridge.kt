package online.publiccab.app
import android.content.Context
import android.webkit.JavascriptInterface
import android.widget.Toast
class PublicCabBridge(private val context:Context){
 @JavascriptInterface fun startDriverLocation(){(context as? MainActivity)?.runOnUiThread{(context as MainActivity).startDriverLocation()}}
 @JavascriptInterface fun requestNotificationPermission(){(context as? MainActivity)?.runOnUiThread{(context as MainActivity).requestNotificationPermission()}}
 @JavascriptInterface fun stopDriverLocation(){(context as? MainActivity)?.runOnUiThread{(context as MainActivity).stopDriverLocation()}}
 @JavascriptInterface fun showLocalMessage(message:String){(context as? MainActivity)?.runOnUiThread{Toast.makeText(context,message.take(160),Toast.LENGTH_SHORT).show()}}
}