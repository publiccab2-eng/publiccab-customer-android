
package online.publiccab.app

import android.Manifest
import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var backButton: TextView
    private lateinit var loading: LinearLayout
    private lateinit var logoView: ImageView
    private lateinit var imagePicker: NativeImagePicker
    private lateinit var nativeDownloads: NativeDownloadHandler

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private val refreshEveryMs = 10_000L
    private val configUrl =
        "https://public-service-11054-default-rtdb.firebaseio.com/settings/appLinks/customer.json"

    private val prefs by lazy {
        getSharedPreferences("pc_customer_app_config", MODE_PRIVATE)
    }

    private var currentWebsiteUrl = ""
    private var currentAllowedHost: String? = null
    private var configRequestRunning = false
    private var maintenanceMode = false
    private var hasLoadedWebsite = false
    private var pendingWebViewState: Bundle? = null

    private var pendingGeoCallback:
        android.webkit.GeolocationPermissions.Callback? = null

    private var pendingGeoOrigin: String? = null
    private var pendingCustomerLocationStart = false
    private var pendingCameraPermissionRequest: android.webkit.PermissionRequest? = null
    private val cameraWebPermissionRequestCode = 715

    private val configRefresh = object : Runnable {
        override fun run() {
            refreshPublishedConfig(reloadIfChanged = true)
            handler.postDelayed(this, refreshEveryMs)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        if (Build.VERSION.SDK_INT < 33) {
            val config = Configuration(newBase.resources.configuration)
            config.setLocale(Locale("bn", "BD"))
            super.attachBaseContext(newBase.createConfigurationContext(config))
        } else super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (Build.VERSION.SDK_INT >= 33) {
            val localeManager = getSystemService(LocaleManager::class.java)
            if (localeManager.applicationLocales.isEmpty) localeManager.applicationLocales = LocaleList.forLanguageTags("bn-BD")
        }
        super.onCreate(savedInstanceState)
        pendingWebViewState = savedInstanceState?.getBundle("public_cab_webview_state")
window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )

        window.statusBarColor = Color.rgb(16, 27, 53)
        window.navigationBarColor = Color.rgb(16, 27, 53)

        WebView.setWebContentsDebuggingEnabled(false)

        imagePicker = NativeImagePicker(this)
        buildScreen()
        nativeDownloads = NativeDownloadHandler(this)
        nativeDownloads.attach(webView)

        webView.visibility = View.GONE
        loading.visibility = View.VISIBLE
        loadCachedLogo()
        refreshPublishedConfig(reloadIfChanged = true)
    }

    private fun buildScreen() {
        val root = FrameLayout(this)

        webView = WebView(this).apply {
            setBackgroundColor(Color.WHITE)

            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = false
            settings.textZoom = 100
            settings.mediaPlaybackRequiresUserGesture = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode =
                WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }

        webView.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {

                val uri = request.url

                return when (uri.scheme?.lowercase()) {

                    "https" -> {
                        val host = uri.host?.lowercase()
                        if (isAllowedHost(host)) {
                            false
                        } else {
                            try { startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: Exception) {
                                Toast.makeText(this@MainActivity, "এই অ্যাপটি খোলা যাচ্ছে না", Toast.LENGTH_SHORT).show()
                            }
                            true
                        }
                    }

                    "tel", "mailto", "sms", "whatsapp" -> {
                        try {
                            val action = when (uri.scheme?.lowercase()) {
                                "tel" -> Intent.ACTION_DIAL
                                "sms", "mailto" -> Intent.ACTION_SENDTO
                                else -> Intent.ACTION_VIEW
                            }
                            startActivity(Intent(action, uri))
                        } catch (_: Exception) {
                            Toast.makeText(
                                this@MainActivity,
                                "এই লিংকটি খোলা যাচ্ছে না",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        true
                    }

                    else -> true
                }
            }

            override fun onPageStarted(
                view: WebView?,
                url: String?,
                favicon: android.graphics.Bitmap?
            ) {
                loading.visibility = View.VISIBLE
            }

            override fun onPageFinished(
                view: WebView?,
                url: String?
            ) {
                updateBackButton()
                if (::nativeDownloads.isInitialized) nativeDownloads.injectBlobSupport(webView)
                if (!maintenanceMode) {
                    loading.visibility = View.GONE
                    webView.visibility = View.VISIBLE
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                if (request?.isForMainFrame == true) showInternetError()
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: android.webkit.WebResourceResponse?
            ) {
                if (request?.isForMainFrame == true &&
                    (errorResponse?.statusCode ?: 200) >= 400
                ) showInternetError()
            }

            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                handler?.cancel()
                showInternetError()
            }
        }

        webView.settings.setGeolocationEnabled(true)

        webView.addJavascriptInterface(CustomerNativeBridge(this), "PublicCabNative")

        webView.webChromeClient = object : WebChromeClient() {

            override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                val originHost = runCatching { request.origin.host?.lowercase() }.getOrNull()
                if (!isAllowedHost(originHost) || !request.resources.contains(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE)) {
                    request.deny()
                    return
                }
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    request.grant(arrayOf(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                } else {
                    pendingCameraPermissionRequest?.deny()
                    pendingCameraPermissionRequest = request
                    ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.CAMERA), cameraWebPermissionRequestCode)
                }
            }

            override fun onPermissionRequestCanceled(request: android.webkit.PermissionRequest) {
                if (pendingCameraPermissionRequest === request) pendingCameraPermissionRequest = null
            }

            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: android.webkit.ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                if (filePathCallback == null) return false
                return imagePicker.show(webView, filePathCallback)
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: android.webkit.GeolocationPermissions.Callback
            ) {

                val host = runCatching {
                    Uri.parse(origin).host
                }.getOrNull()

                if (!isAllowedHost(host)) {
                    callback.invoke(origin, false, false)
                    return
                }

                val fine =
                    ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED

                val coarse =
                    ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED

                if (fine || coarse) {
                    callback.invoke(origin, true, false)
                } else {
                    pendingGeoCallback = callback
                    pendingGeoOrigin = origin

                    ActivityCompat.requestPermissions(
                        this@MainActivity,
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ),
                        712
                    )
                }
            }
        }

        root.addView(
            webView,
            FrameLayout.LayoutParams(-1, -1)
        )

        loading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(8, 22, 52), Color.rgb(16, 52, 91), Color.rgb(9, 25, 54))).apply { cornerRadius = 0f }

            logoView = ImageView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1.45f
                ).apply {
                    setMargins(12, 8, 12, 4)
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                setBackgroundColor(Color.TRANSPARENT)
                setImageBitmap(makeCircularLogo(BitmapFactory.decodeResource(resources, R.drawable.customer_brand)))
                visibility = View.VISIBLE
            }

            addView(logoView)
            ObjectAnimator.ofPropertyValuesHolder(logoView, PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1.04f, 0.94f), PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.04f, 0.94f)).apply { duration = 1500L; repeatCount = ObjectAnimator.INFINITE; start() }

            addView(
                TextView(this@MainActivity).apply {
                    text = "PUBLIC CAB"
                    gravity = Gravity.CENTER
                    textSize = 36f
                    letterSpacing = 0.08f
                    setTextColor(Color.rgb(255, 214, 64))
                    setTypeface(
                        null,
                        android.graphics.Typeface.BOLD
                    )
                }
            )

            addView(TextView(this@MainActivity).apply {
                text = "কলকাতার নিজের অ্যাপ"
                gravity = Gravity.CENTER
                textSize = 26f
                setTextColor(Color.rgb(90, 205, 255))
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(18, 12, 18, 4)
            })
            addView(TextView(this@MainActivity).apply {
                text = "আপনাদের যাত্রা আমাদের দায়িত্ব"
                gravity = Gravity.CENTER
                textSize = 20f
                setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
                setShadowLayer(8f, 0f, 2f, Color.rgb(150, 20, 85))
                setPadding(18, 2, 18, 8)
            })

            addView(
                ProgressBar(this@MainActivity).apply {
                    indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.rgb(245, 196, 0))
                    layoutParams = LinearLayout.LayoutParams(42, 42).apply { topMargin = 4; bottomMargin = 4 }
                }
            )
            addView(TextView(this@MainActivity).apply { text = "Loading..."; gravity = Gravity.CENTER; textSize = 15f; letterSpacing = 0.18f; setTextColor(Color.rgb(255, 214, 64)); setTypeface(null, android.graphics.Typeface.BOLD); setPadding(0, 0, 0, 24) })
        }

        root.addView(
            loading,
            FrameLayout.LayoutParams(-1, -1)
        )

        backButton = TextView(this).apply {
            text = "← Back"
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(16, 8, 16, 8)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(16, 35, 61))
                cornerRadius = 28f
                setStroke(2, Color.rgb(245, 196, 0))
            }
            elevation = 12f
            visibility = View.GONE
            setOnClickListener { navigateBack() }
        }
        root.addView(backButton, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ).apply {
            val margin = (12 * resources.displayMetrics.density).toInt()
            setMargins(margin, margin, 0, 0)
        })

        setContentView(root)
    }

    private fun makeCircularLogo(source: android.graphics.Bitmap?): android.graphics.Bitmap? {
        if (source == null) return null
        val size = minOf(source.width, source.height)
        val left = (source.width - size) / 2
        val top = (source.height - size) / 2
        val output = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val radius = size / 2.0
        val pixels = IntArray(size * size)
        source.getPixels(pixels, 0, source.width, left, top, size, size)
        for (y in 0 until size) for (x in 0 until size) {
            val dx = x + 0.5 - radius; val dy = y + 0.5 - radius
            if (dx * dx + dy * dy > (radius - 1.0) * (radius - 1.0)) pixels[y * size + x] = pixels[y * size + x] and 0x00FFFFFF
        }
        output.setPixels(pixels, 0, size, 0, 0, size, size)
        return output
    }

    private fun refreshPublishedConfig(reloadIfChanged: Boolean) {
        if (configRequestRunning || isFinishing || isDestroyed) return
        configRequestRunning = true
        io.execute {
            var acceptedUrl: String? = null
            var configResponseReceived = false
            try {
                val connection = URL(configUrl).openConnection() as HttpURLConnection
                connection.apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                    useCaches = false
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Cache-Control", "no-cache")
                }
                try {
                    if (connection.responseCode in 200..299) {
                        configResponseReceived = true
                        val body = connection.inputStream.bufferedReader().use { it.readText() }.trim()
                        if (body.isNotEmpty() && body != "null") {
                            val data = JSONObject(body)
                            if (data.optBoolean("enabled", false)) {
                                acceptedUrl = safeHttpsUrl(data.optString("url", ""))
                            }
                        }
                    }
                } finally { connection.disconnect() }
            } catch (_: Exception) {
                // Never fall back to a cached or hard-coded website.
            }
            runOnUiThread {
                configRequestRunning = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!configResponseReceived) {
                    if (!hasLoadedWebsite || webView.visibility != View.VISIBLE) showInternetError()
                    return@runOnUiThread
                }
                val next = acceptedUrl
                if (next.isNullOrBlank()) {
                    currentWebsiteUrl = ""
                    currentAllowedHost = null
                    hasLoadedWebsite = false
                    prefs.edit().remove("url").apply()
                    showMaintenance()
                    return@runOnUiThread
                }
                val host = Uri.parse(next).host?.lowercase()
                if (host.isNullOrBlank()) { showMaintenance(); return@runOnUiThread }
                val changed = next != currentWebsiteUrl
                currentWebsiteUrl = next
                currentAllowedHost = host
                maintenanceMode = false
                loading.visibility = View.GONE
                webView.visibility = View.VISIBLE
                if (reloadIfChanged && (changed || !hasLoadedWebsite)) {
                    hasLoadedWebsite = true
                    val savedState = pendingWebViewState
                    pendingWebViewState = null
                    val restored = savedState?.let { webView.restoreState(it) != null } == true
                    if (!restored || !isAllowedHost(Uri.parse(webView.url ?: "").host)) {
                        webView.clearHistory()
                        webView.loadUrl(next)
                    }
                    updateBackButton()
                }
            }
        }
    }

    private fun isAllowedHost(host: String?): Boolean {
        val configured = currentAllowedHost ?: return false
        val candidate = host?.lowercase() ?: return false
        return candidate == configured || candidate.endsWith(".$configured")
    }

    private fun updateBackButton() {
        if (!::backButton.isInitialized || !::webView.isInitialized) return
        backButton.visibility = if (webView.visibility == View.VISIBLE && webView.canGoBack()) View.VISIBLE else View.GONE
    }

    private fun navigateBack() {
        if (!::webView.isInitialized || webView.visibility != View.VISIBLE) return
        if (webView.canGoBack()) webView.goBack()
        updateBackButton()
    }

    private fun showInternetError() {
        if (!::loading.isInitialized || !::webView.isInitialized) return
        maintenanceMode = false
        hasLoadedWebsite = false
        webView.stopLoading()
        webView.visibility = View.GONE
        loading.removeAllViews()
        loading.visibility = View.VISIBLE
        loading.addView(TextView(this).apply {
            text = "ইন্টারনেট সংযোগে সমস্যা। অনুগ্রহ করে ইন্টারনেট সংযোগ ঠিক করুন।"
            gravity = Gravity.CENTER
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(28, 20, 28, 20)
        })
    }

    private fun showMaintenance() {
        if (!::loading.isInitialized || !::webView.isInitialized) return
        if (maintenanceMode) {
            webView.visibility = View.GONE
            loading.visibility = View.VISIBLE
            return
        }
        maintenanceMode = true
        hasLoadedWebsite = false
        webView.stopLoading()
        webView.visibility = View.GONE
        loading.removeAllViews()
        loading.visibility = View.VISIBLE
        loading.addView(ImageView(this).apply {
            setImageBitmap(makeCircularLogo(BitmapFactory.decodeResource(resources, R.drawable.customer_brand)))
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(180, 180).apply { bottomMargin = 18 }
        })
        loading.addView(TextView(this).apply {
            text = "PUBLIC CAB"; gravity = Gravity.CENTER; textSize = 30f
            letterSpacing = 0.08f; setTextColor(Color.rgb(255, 214, 64))
            setTypeface(null, android.graphics.Typeface.BOLD); setPadding(20, 8, 20, 8)
        })
        loading.addView(TextView(this).apply {
            text = "MAINTENANCE MODE"; gravity = Gravity.CENTER; textSize = 21f
            setTextColor(Color.WHITE); setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(20, 18, 20, 8)
        })
        loading.addView(TextView(this).apply {
            text = "Service Not Available"; gravity = Gravity.CENTER; textSize = 17f
            setTextColor(Color.rgb(255, 214, 64)); setPadding(20, 4, 20, 8)
        })
        loading.addView(TextView(this).apply {
            text = "Public Cab পরিষেবা সাময়িকভাবে বন্ধ রয়েছে। পরে আবার চেষ্টা করুন।"
            gravity = Gravity.CENTER; textSize = 14f; setTextColor(Color.WHITE)
            setPadding(28, 4, 28, 20)
        })
    }

    private fun applyLauncherIcon(variant: String) {

        val aliases = mapOf(
            "classic" to ComponentName(
                this,
                "$packageName.LauncherClassic"
            ),
            "yellow" to ComponentName(
                this,
                "$packageName.LauncherYellow"
            ),
            "midnight" to ComponentName(
                this,
                "$packageName.LauncherMidnight"
            )
        )

        val selected =
            aliases[variant] ?: aliases.getValue("classic")

        try {
            aliases.values
                .filter { it != selected }
                .forEach {
                    packageManager.setComponentEnabledSetting(
                        it,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }

            packageManager.setComponentEnabledSetting(
                selected,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )

            prefs.edit()
                .putString("iconVariant", variant)
                .apply()

        } catch (_: Exception) {
            // Some launchers may update later.
        }
    }

    private fun safeHttpsUrl(value: String?): String? {

        if (value.isNullOrBlank()) return null

        return try {
            val uri = Uri.parse(value.trim())

            if (
                uri.scheme == "https" &&
                !uri.host.isNullOrBlank() &&
                uri.userInfo == null
            ) {
                uri.toString()
            } else {
                null
            }

        } catch (_: Exception) {
            null
        }
    }

    private fun loadCachedLogo() {

        val cached = safeHttpsUrl(
            prefs.getString("logo", null)
        ) ?: return

        loadLogo(cached)
    }

    private fun loadLogo(logoUrl: String) {

        io.execute {

            try {
                val connection =
                    URL(logoUrl).openConnection() as HttpURLConnection

                connection.apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                }

                val bitmap = try {
                    connection.inputStream.use {
                        BitmapFactory.decodeStream(it)
                    }
                } finally {
                    connection.disconnect()
                }

                if (bitmap != null) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            logoView.setImageBitmap(bitmap)
                            logoView.visibility = View.VISIBLE
                        }
                    }
                }

            } catch (_: Exception) {
                // Keep existing branding.
            }
        }
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 713)
        }
    }

    fun requestCustomerLocationPermission() {
        pendingCustomerLocationStart = true
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            714
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {

        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        imagePicker.onPermissionResult(requestCode, grantResults)

        if (requestCode == cameraWebPermissionRequestCode) {
            val pending = pendingCameraPermissionRequest
            pendingCameraPermissionRequest = null
            val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
            val trusted = pending?.let { isAllowedHost(it.origin.host?.lowercase()) } == true
            if (pending != null && granted && trusted && pending.resources.contains(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE)) {
                pending.grant(arrayOf(android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE))
            } else pending?.deny()
        }

        if (requestCode == 714) {
            val allowed = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
            if (pendingCustomerLocationStart && allowed) {
                ContextCompat.startForegroundService(this, Intent(this, CustomerLocationService::class.java))
            } else if (pendingCustomerLocationStart) {
                Toast.makeText(this, "লোকেশন অনুমতি ছাড়া ট্রিপ লোকেশন চালু হবে না", Toast.LENGTH_LONG).show()
            }
            pendingCustomerLocationStart = false
        }

        if (requestCode == 712) {

            val allowed = grantResults.any {
                it == PackageManager.PERMISSION_GRANTED
            }

            pendingGeoCallback?.invoke(
                pendingGeoOrigin ?: currentWebsiteUrl,
                allowed,
                false
            )

            pendingGeoCallback = null
            pendingGeoOrigin = null
        }
    }

    @Deprecated("Deprecated on newer Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        imagePicker.onActivityResult(requestCode, resultCode, data)
    }

    override fun onResume() {
        super.onResume()

        handler.removeCallbacks(configRefresh)
        refreshPublishedConfig(reloadIfChanged = true)
        handler.postDelayed(configRefresh, refreshEveryMs)
    }

    override fun onPause() {
        handler.removeCallbacks(configRefresh)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {

        if (::webView.isInitialized && webView.url != null) {
            val webState = Bundle()
            webView.saveState(webState)
            outState.putBundle("public_cab_webview_state", webState)
        }
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated on newer Android")
    override fun onBackPressed() {

        if (::webView.isInitialized && webView.visibility == View.VISIBLE && webView.canGoBack()) {
            navigateBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {

        handler.removeCallbacksAndMessages(null)

        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }

        io.shutdownNow()
        super.onDestroy()
    }
}
