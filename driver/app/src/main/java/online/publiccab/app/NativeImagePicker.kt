package online.publiccab.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ClipData
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

class NativeImagePicker(private val activity: Activity) {
    private var callback: ValueCallback<Array<Uri>>? = null
    private var cameraUri: Uri? = null
    private val requestCamera = 821
    private val requestPicker = 822

    fun show(webView: WebView, fileCallback: ValueCallback<Array<Uri>>): Boolean {
        callback?.onReceiveValue(null)
        callback = fileCallback
        AlertDialog.Builder(activity)
            .setTitle("ছবি যোগ করুন / Add photo")
            .setItems(arrayOf("ক্যামেরা দিয়ে ছবি তুলুন / Take photo", "গ্যালারি থেকে বাছুন / Choose from gallery")) { _, which ->
                if (which == 0) openCamera() else openGallery()
            }
            .setOnCancelListener { finish(null) }
            .show()
        return true
    }

    private fun openCamera() {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.CAMERA), requestCamera)
            return
        }
        launchCamera()
    }

    private fun launchCamera() {
        try {
            val dir = File(activity.cacheDir, "registration-photos").apply { mkdirs() }
            val file = File.createTempFile("publiccab-", ".jpg", dir)
            cameraUri = FileProvider.getUriForFile(activity, activity.packageName + ".fileprovider", file)
            val outputUri = cameraUri ?: throw IllegalStateException("Camera output URI unavailable")
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, outputUri)
                clipData = ClipData.newUri(activity.contentResolver, "Public Cab photo", outputUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            activity.startActivityForResult(intent, requestPicker)
        } catch (_: Exception) {
            finish(null)
        }
    }

    private fun openGallery() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        try { activity.startActivityForResult(intent, requestPicker) } catch (_: Exception) { finish(null) }
    }

    fun onPermissionResult(requestCode: Int, grants: IntArray) {
        if (requestCode == requestCamera) {
            if (grants.any { it == PackageManager.PERMISSION_GRANTED }) launchCamera() else finish(null)
        }
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != requestPicker) return
        val selected = if (resultCode == Activity.RESULT_OK) {
            data?.data ?: cameraUri
        } else null
        finish(selected?.let { arrayOf(it) })
    }

    private fun finish(value: Array<Uri>?) {
        callback?.onReceiveValue(value)
        callback = null
        cameraUri = null
    }
}