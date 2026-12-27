package online.publiccab.app

import android.app.Activity
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
import android.util.Base64
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class NativeDownloadHandler(private val activity: Activity) {
    private val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val notificationManager = activity.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val channelId = "public_cab_downloads"
    private val ids = AtomicInteger(5100)

    fun attach(webView: WebView) {
        createChannel()
        webView.addJavascriptInterface(BlobDownloadBridge(), "PublicCabDownload")
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            enqueue(url, userAgent, contentDisposition, mimeType)
        }
    }

    fun injectBlobSupport(webView: WebView) {
        val script = """
            (function(){
              if(window.__pcDownloadHookInstalled) return;
              window.__pcDownloadHookInstalled = true;
              document.addEventListener('click', function(ev){
                var a = ev.target && ev.target.closest ? ev.target.closest('a[download]') : null;
                if(!a || !a.href || !a.href.startsWith('blob:')) return;
                ev.preventDefault();
                var name = a.getAttribute('download') || 'PublicCab-Download';
                fetch(a.href).then(function(r){return r.blob();}).then(function(blob){
                  var reader = new FileReader();
                  reader.onloadend = function(){
                    var data = String(reader.result || '').split(',')[1] || '';
                    if(window.PublicCabDownload) window.PublicCabDownload.saveBase64File(name, blob.type || 'application/octet-stream', data);
                  };
                  reader.readAsDataURL(blob);
                }).catch(function(){});
              }, true);
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
    }

    private fun enqueue(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        try {
            val uri = Uri.parse(url)
            if (uri.scheme != "https" && uri.scheme != "http") {
                Toast.makeText(activity, "এই ফাইলটি ডাউনলোড করা যাচ্ছে না", Toast.LENGTH_SHORT).show()
                return
            }
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val request = DownloadManager.Request(uri).apply {
                setTitle(fileName)
                setDescription("Public Cab — ডাউনলোড চলছে")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(false)
                mimeType?.takeIf { it.isNotBlank() }?.let { setMimeType(it) }
                userAgent?.takeIf { it.isNotBlank() }?.let { addRequestHeader("User-Agent", it) }
                CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
            }
            manager.enqueue(request)
            Toast.makeText(activity, "ডাউনলোড শুরু হয়েছে", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(activity, "ডাউনলোড শুরু করা যায়নি", Toast.LENGTH_LONG).show()
        }
    }

    private inner class BlobDownloadBridge {
        @JavascriptInterface
        fun saveBase64File(fileName: String, mimeType: String, base64: String) {
            Thread {
                try {
                    val bytes = Base64.decode(base64, Base64.DEFAULT)
                    val safeName = fileName.ifBlank { "PublicCab-Download" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                        put(MediaStore.Downloads.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    val uri = activity.contentResolver.insert(collection, values) ?: error("Cannot create download")
                    activity.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Cannot write download")
                    if (Build.VERSION.SDK_INT >= 29) {
                        val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                        activity.contentResolver.update(uri, done, null, null)
                    }
                    activity.runOnUiThread { showCompleted(uri, mimeType, safeName) }
                } catch (_: Exception) {
                    activity.runOnUiThread { Toast.makeText(activity, "ডাউনলোড সম্পূর্ণ করা যায়নি", Toast.LENGTH_LONG).show() }
                }
            }.start()
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            notificationManager.createNotificationChannel(
                NotificationChannel(channelId, "Public Cab Downloads", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }

    private fun showCompleted(uri: Uri, mimeType: String, name: String) {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType.ifBlank { "*/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val pending = PendingIntent.getActivity(activity, ids.incrementAndGet(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(activity, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("ডাউনলোড সম্পূর্ণ")
            .setContentText(name)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        if (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) notificationManager.notify(ids.incrementAndGet(), notification)
        Toast.makeText(activity, "ডাউনলোড সম্পূর্ণ হয়েছে: $name", Toast.LENGTH_SHORT).show()
    }
}
