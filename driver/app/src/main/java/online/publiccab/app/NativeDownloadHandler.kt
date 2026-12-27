package online.publiccab.app

import android.app.Activity
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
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

              function saveBlobUrl(url, name) {
                if (!url || !(url.indexOf('blob:') === 0 || url.indexOf('data:') === 0)) return false;
                try {
                  fetch(url).then(function(response) {
                    if (!response.ok && url.indexOf('blob:') !== 0) throw new Error('Unable to read file');
                    return response.blob();
                  }).then(function(blob) {
                    var reader = new FileReader();
                    reader.onloadend = function() {
                      var result = String(reader.result || '');
                      var data = result.indexOf(',') >= 0 ? result.substring(result.indexOf(',') + 1) : '';
                      if (data && window.PublicCabDownload) {
                        window.PublicCabDownload.saveBase64File(
                          name || 'PublicCab-Download.pdf',
                          blob.type || 'application/pdf',
                          data
                        );
                      }
                    };
                    reader.readAsDataURL(blob);
                  }).catch(function() {
                    if (window.PublicCabDownload) window.PublicCabDownload.reportDownloadError();
                  });
                  return true;
                } catch (_) { return false; }
              }

              // Intercept the usual PDF pattern: createObjectURL(blob), then anchor.click().
              var originalAnchorClick = HTMLAnchorElement.prototype.click;
              HTMLAnchorElement.prototype.click = function() {
                var href = this.href || this.getAttribute('href') || '';
                if (saveBlobUrl(href, this.getAttribute('download') || 'PublicCab-Download.pdf')) return;
                return originalAnchorClick.apply(this, arguments);
              };

              // Also handle user-tapped blob/data links, whether or not they have download="".
              document.addEventListener('click', function(event) {
                var anchor = event.target && event.target.closest ? event.target.closest('a[href]') : null;
                if (!anchor) return;
                var href = anchor.href || '';
                if (href.indexOf('blob:') === 0 || href.indexOf('data:') === 0) {
                  event.preventDefault();
                  event.stopImmediatePropagation();
                  saveBlobUrl(href, anchor.getAttribute('download') || 'PublicCab-Download.pdf');
                }
              }, true);

              // Some PDF exporters open the generated Blob in a new window instead of using an anchor.
              var originalWindowOpen = window.open;
              window.open = function(url) {
                if (typeof url === 'string' && (url.indexOf('blob:') === 0 || url.indexOf('data:') === 0)) {
                  saveBlobUrl(url, 'PublicCab-Download.pdf');
                  return null;
                }
                return originalWindowOpen.apply(this, arguments);
              };
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
    }

    private fun enqueue(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        try {
            val uri = Uri.parse(url)
            if (uri.scheme == "blob" || uri.scheme == "data") {
                // Blob/data URLs are saved by the injected JavaScript bridge, not DownloadManager.
                Toast.makeText(activity, "ফাইল প্রস্তুত হচ্ছে, একটু অপেক্ষা করুন", Toast.LENGTH_SHORT).show()
                return
            }
            if (uri.scheme != "https" && uri.scheme != "http") {
                Toast.makeText(activity, "এই ফাইলের লিংকটি সমর্থিত নয়", Toast.LENGTH_SHORT).show()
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
            activity.runOnUiThread {
                Toast.makeText(activity, "ডাউনলোড চলছে…", Toast.LENGTH_SHORT).show()
            }
            Thread {
                var savedUri: Uri? = null
                try {
                    val bytes = Base64.decode(base64, Base64.DEFAULT)
                    val safeName = fileName.ifBlank { "PublicCab-Download.pdf" }
                        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    val safeMime = mimeType.ifBlank { "application/pdf" }
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                        put(MediaStore.Downloads.MIME_TYPE, safeMime)
                        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    savedUri = activity.contentResolver.insert(collection, values) ?: error("Cannot create download")
                    activity.contentResolver.openOutputStream(savedUri!!)?.use { it.write(bytes) }
                        ?: error("Cannot write download")
                    if (Build.VERSION.SDK_INT >= 29) {
                        val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                        activity.contentResolver.update(savedUri!!, done, null, null)
                    }
                    activity.runOnUiThread { showCompleted(savedUri!!, safeMime, safeName) }
                } catch (_: Exception) {
                    savedUri?.let { runCatching { activity.contentResolver.delete(it, null, null) } }
                    activity.runOnUiThread {
                        Toast.makeText(activity, "ডাউনলোড সম্পূর্ণ করা যায়নি", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }

        @JavascriptInterface
        fun reportDownloadError() {
            activity.runOnUiThread {
                Toast.makeText(activity, "PDF ফাইল তৈরি করা যায়নি। আবার চেষ্টা করুন।", Toast.LENGTH_LONG).show()
            }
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
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType)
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
