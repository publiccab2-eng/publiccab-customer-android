package online.publiccab.app

import android.Manifest
import android.app.Activity
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.LocaleManager
import android.content.res.Configuration
import android.os.LocaleList
import java.util.Locale
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import android.widget.*
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.View
import android.view.WindowManager
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var backButton: TextView
    private lateinit var loading: LinearLayout
    private lateinit var imagePicker: NativeImagePicker
    private lateinit var nativeDownloads: NativeDownloadHandler
    private val configUrl = "https://public-service-11054-default-rtdb.firebaseio.com/settings/appLinks/driver.json"
    private val prefs by lazy { getSharedPreferences("pc_driver_app_state", MODE_PRIVATE) }
    private val refreshEveryMs = 10_000L
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var configRequestRunning = false
    private var currentWebsiteUrl = ""
    private var currentAllowedHost: String? = null
    private var maintenanceMode = false
    private var hasLoadedWebsite = false
    private var pendingWebViewState: Bundle? = null
    private val configRefresh = object : Runnable {
        override fun run() {
            refreshPublishedConfig()
            handler.postDelayed(this, refreshEveryMs)
        }
    }
    private val locationRequest = 710
    private var pendingLocationStart = false
    private var pendingGeoCallback: GeolocationPermissions.Callback? = null
    private var pendingGeoOrigin: String? = null
    private var pendingCameraPermissionRequest: PermissionRequest? = null
    private val cameraWebPermissionRequestCode = 715
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DriverLocationService.ACTION_LOCATION) return
            val lat=intent.getDoubleExtra("lat",0.0); val lng=intent.getDoubleExtra("lng",0.0); val accuracy=intent.getFloatExtra("accuracy",0f)
            web.evaluateJavascript("window.dispatchEvent(new CustomEvent('publiccab:native-location',{detail:{latitude:$lat,longitude:$lng,accuracy:$accuracy}}))",null)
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
        window.statusBarColor=Color.rgb(16,27,53); window.navigationBarColor=Color.rgb(16,27,53)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        WebView.setWebContentsDebuggingEnabled(false)
        imagePicker = NativeImagePicker(this)
        buildScreen()
        nativeDownloads = NativeDownloadHandler(this)
        nativeDownloads.attach(web)
        val filter=IntentFilter(DriverLocationService.ACTION_LOCATION)
        if(Build.VERSION.SDK_INT>=33) registerReceiver(receiver,filter,RECEIVER_NOT_EXPORTED) else registerReceiver(receiver,filter)
web.visibility = View.GONE
        loading.visibility = View.VISIBLE
        refreshPublishedConfig()
        if (prefs.getBoolean("driver_location_online", false)) {
            val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (fine || coarse) {
                val serviceIntent = Intent(this, DriverLocationService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ContextCompat.startForegroundService(this, serviceIntent) else startService(serviceIntent)
            } else prefs.edit().putBoolean("driver_location_online", false).apply()
        }
    }
    private fun buildScreen() {
        val root=FrameLayout(this)
        web=WebView(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.WHITE); settings.javaScriptEnabled=true; settings.domStorageEnabled=true; settings.databaseEnabled=true
            settings.mediaPlaybackRequiresUserGesture=true; settings.javaScriptCanOpenWindowsAutomatically=false; settings.setSupportMultipleWindows(false)
            settings.allowFileAccess=false; settings.allowContentAccess=false; settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        CookieManager.getInstance().setAcceptCookie(true); CookieManager.getInstance().setAcceptThirdPartyCookies(web,false)
        web.addJavascriptInterface(PublicCabBridge(this),"PublicCabNative")
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
                val u=request.url
                if(u.scheme=="https"&&isAllowedHost(u.host)) return false
                if(u.scheme=="https"||u.scheme=="mailto"||u.scheme=="tel"||u.scheme=="sms"||u.scheme=="whatsapp") try{
                    val action=when(u.scheme?.lowercase()){ "tel"->Intent.ACTION_DIAL; "sms","mailto"->Intent.ACTION_SENDTO; else->Intent.ACTION_VIEW }
                    startActivity(Intent(action,u))
                }catch(_:Exception){Toast.makeText(this@MainActivity,"এই লিংকটি খোলা যাচ্ছে না",Toast.LENGTH_SHORT).show()}
                return true
            }
            override fun onPageStarted(view:WebView?,url:String?,favicon:android.graphics.Bitmap?){if(!maintenanceMode)loading.visibility=View.VISIBLE}
            override fun onPageFinished(view:WebView?,url:String?){if(::nativeDownloads.isInitialized)nativeDownloads.injectBlobSupport(web);if(!maintenanceMode){loading.visibility=View.GONE;web.visibility=View.VISIBLE};updateBackButton()}
            override fun onReceivedError(view:WebView?,request:WebResourceRequest?,error:WebResourceError?){if(request?.isForMainFrame==true)showInternetError()}
            override fun onReceivedHttpError(view:WebView?,request:WebResourceRequest?,errorResponse:WebResourceResponse?){if(request?.isForMainFrame==true&&(errorResponse?.statusCode?:200)>=400)showInternetError()}
            override fun onReceivedSslError(view:WebView?,handler:SslErrorHandler?,error:SslError?){handler?.cancel();showInternetError()}
        }
        web.settings.setGeolocationEnabled(true)
        web.webChromeClient=object:WebChromeClient(){
            override fun onShowFileChooser(view:WebView?, filePathCallback:ValueCallback<Array<Uri>>?, fileChooserParams:WebChromeClient.FileChooserParams?):Boolean {
                if(filePathCallback==null)return false
                return imagePicker.show(web,filePathCallback)
            }
            override fun onPermissionRequest(request:PermissionRequest){
                val originHost=runCatching{request.origin.host?.lowercase()}.getOrNull()
                if(!isAllowedHost(originHost)||!request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)){request.deny();return}
                if(ContextCompat.checkSelfPermission(this@MainActivity,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED){request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))}
                else{pendingCameraPermissionRequest?.deny();pendingCameraPermissionRequest=request;ActivityCompat.requestPermissions(this@MainActivity,arrayOf(Manifest.permission.CAMERA),cameraWebPermissionRequestCode)}
            }
            override fun onPermissionRequestCanceled(request:PermissionRequest){if(pendingCameraPermissionRequest===request)pendingCameraPermissionRequest=null}
            override fun onGeolocationPermissionsShowPrompt(origin:String,callback:GeolocationPermissions.Callback){
                val host=runCatching{Uri.parse(origin).host}.getOrNull()
                if(!isAllowedHost(host)){callback.invoke(origin,false,false);return}
                val fine=ContextCompat.checkSelfPermission(this@MainActivity,Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
                val coarse=ContextCompat.checkSelfPermission(this@MainActivity,Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED
                if(fine||coarse) callback.invoke(origin,true,false) else {
                    pendingGeoCallback=callback;pendingGeoOrigin=origin
                    ActivityCompat.requestPermissions(this@MainActivity,arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION),712)
                }
            }
        }
        root.addView(web,FrameLayout.LayoutParams(-1,-1))
        loading=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;gravity=android.view.Gravity.CENTER;background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,intArrayOf(Color.rgb(8,22,52),Color.rgb(16,52,91),Color.rgb(9,25,54)))
            val brandLogo = ImageView(this@MainActivity).apply {
                setImageBitmap(makeCircularLogo(BitmapFactory.decodeResource(resources, R.drawable.driver_brand)))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1.45f
                ).apply { setMargins(12, 8, 12, 4) }
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                setBackgroundColor(Color.TRANSPARENT)
            }
            addView(brandLogo)
            ObjectAnimator.ofPropertyValuesHolder(brandLogo, PropertyValuesHolder.ofFloat(View.SCALE_X, 0.94f, 1.04f, 0.94f), PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.94f, 1.04f, 0.94f)).apply { duration = 1500L; repeatCount = ObjectAnimator.INFINITE; start() }
            addView(TextView(this@MainActivity).apply{text="PUBLIC CAB DRIVER";gravity=android.view.Gravity.CENTER;textSize=36f;letterSpacing=0.08f;setTextColor(Color.rgb(255,214,64));setTypeface(null,1);setPadding(24,0,24,8)})
            addView(TextView(this@MainActivity).apply{text="কলকাতার নিজের অ্যাপ";gravity=android.view.Gravity.CENTER;textSize=26f;setTextColor(Color.rgb(90,205,255));setTypeface(null,1);setPadding(18,12,18,4)})
            addView(TextView(this@MainActivity).apply{text="নিজের ও যাত্রীর নিরাপত্তা আগে—সতর্কভাবে গাড়ি চালান।";gravity=android.view.Gravity.CENTER;textSize=15f;setTextColor(Color.WHITE);setTypeface(null,1);setPadding(20,4,20,6)})
            addView(TextView(this@MainActivity).apply{text="আপনাদের যাত্রা আমাদের দায়িত্ব";gravity=android.view.Gravity.CENTER;textSize=20f;setTextColor(Color.WHITE);setTypeface(null,1);setShadowLayer(8f,0f,2f,Color.rgb(150,20,85));setPadding(18,2,18,8)})
            addView(ProgressBar(this@MainActivity).apply{indeterminateTintList=android.content.res.ColorStateList.valueOf(Color.rgb(245,196,0));layoutParams=LinearLayout.LayoutParams(48,48).apply{topMargin=4;bottomMargin=4}})
            addView(TextView(this@MainActivity).apply{text="Loading...";gravity=android.view.Gravity.CENTER;textSize=15f;letterSpacing=0.18f;setTextColor(Color.rgb(255,214,64));setTypeface(null,1);setPadding(0,0,0,24)})
        }
        root.addView(loading,FrameLayout.LayoutParams(-1,-1))
        backButton = TextView(this).apply {
            text = "← Back"
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = android.view.Gravity.CENTER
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
            android.view.Gravity.TOP or android.view.Gravity.START
        ).apply {
            val margin = (12 * resources.displayMetrics.density).toInt()
            setMargins(margin, margin, 0, 0)
        })
        setContentView(root)
    }
    private fun safeHttpsUrl(value: String?): String? {
        if (value.isNullOrBlank()) return null
        return try {
            val uri = Uri.parse(value.trim())
            if (uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) uri.toString() else null
        } catch (_: Exception) { null }
    }

    private fun isAllowedHost(host: String?): Boolean {
        val configured = currentAllowedHost ?: return false
        val candidate = host?.lowercase() ?: return false
        return candidate == configured || candidate.endsWith(".$configured")
    }

    private fun refreshPublishedConfig() {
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
                            if (data.optBoolean("enabled", false)) acceptedUrl = safeHttpsUrl(data.optString("url", ""))
                        }
                    }
                } finally { connection.disconnect() }
            } catch (_: Exception) {
                // Never open a cached or hard-coded website when config is unavailable.
            }
            runOnUiThread {
                configRequestRunning = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!configResponseReceived) {
                    if (!hasLoadedWebsite || web.visibility != View.VISIBLE) showInternetError()
                    return@runOnUiThread
                }
                val next = acceptedUrl
                if (next.isNullOrBlank()) {
                    currentWebsiteUrl = ""
                    currentAllowedHost = null
                    hasLoadedWebsite = false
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
                web.visibility = View.VISIBLE
                if (changed || !hasLoadedWebsite) {
                    hasLoadedWebsite = true
                    val savedState = pendingWebViewState
                    pendingWebViewState = null
                    val restored = savedState?.let { web.restoreState(it) != null } == true
                    if (!restored || !isAllowedHost(Uri.parse(web.url ?: "").host)) {
                        web.clearHistory()
                        web.loadUrl(next)
                    }
                    updateBackButton()
                }
            }
        }
    }

    private fun showInternetError(){
        if(!::loading.isInitialized||!::web.isInitialized)return
        maintenanceMode=false;hasLoadedWebsite=false;web.stopLoading();web.visibility=View.GONE
        loading.removeAllViews();loading.visibility=View.VISIBLE
        loading.addView(TextView(this).apply{text="ইন্টারনেট সংযোগে সমস্যা। অনুগ্রহ করে ইন্টারনেট সংযোগ ঠিক করুন।";gravity=android.view.Gravity.CENTER;textSize=17f;setTextColor(Color.WHITE);setPadding(28,20,28,20)})
    }
    private fun showMaintenance() {
        if (!::loading.isInitialized || !::web.isInitialized) return
        if (maintenanceMode) {
            web.visibility = View.GONE
            loading.visibility = View.VISIBLE
            return
        }
        maintenanceMode = true
        hasLoadedWebsite = false
        web.stopLoading()
        web.visibility = View.GONE
        loading.removeAllViews()
        loading.visibility = View.VISIBLE
        loading.addView(ImageView(this).apply {
            setImageBitmap(makeCircularLogo(BitmapFactory.decodeResource(resources, R.drawable.driver_brand)))
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(180, 180).apply { bottomMargin = 18 }
        })
        loading.addView(TextView(this).apply {
            text = "PUBLIC CAB DRIVER"; gravity = android.view.Gravity.CENTER; textSize = 29f
            letterSpacing = 0.06f; setTextColor(Color.rgb(255, 214, 64))
            setTypeface(null, android.graphics.Typeface.BOLD); setPadding(20, 8, 20, 8)
        })
        loading.addView(TextView(this).apply {
            text = "MAINTENANCE MODE"; gravity = android.view.Gravity.CENTER; textSize = 21f
            setTextColor(Color.WHITE); setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(20, 18, 20, 8)
        })
        loading.addView(TextView(this).apply {
            text = "Service Not Available"; gravity = android.view.Gravity.CENTER; textSize = 17f
            setTextColor(Color.rgb(255, 214, 64)); setPadding(20, 4, 20, 8)
        })
        loading.addView(TextView(this).apply {
            text = "Public Cab পরিষেবা সাময়িকভাবে বন্ধ রয়েছে। পরে আবার চেষ্টা করুন।"
            gravity = android.view.Gravity.CENTER; textSize = 14f; setTextColor(Color.WHITE)
            setPadding(28, 4, 28, 20)
        })
    }

    private fun makeCircularLogo(source: Bitmap?): Bitmap? {
        if (source == null) return null
        val size = minOf(source.width, source.height)
        val left = (source.width - size) / 2
        val top = (source.height - size) / 2
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val radius = size / 2.0
        val pixels = IntArray(size * size)
        source.getPixels(pixels, 0, source.width, left, top, size, size)
        for (y in 0 until size) for (x in 0 until size) {
            val dx = x + 0.5 - radius
            val dy = y + 0.5 - radius
            if (dx * dx + dy * dy > (radius - 2.0) * (radius - 2.0)) {
                val i = y * size + x
                pixels[i] = pixels[i] and 0x00FFFFFF
            }
        }
        output.setPixels(pixels, 0, size, 0, 0, size, size)
        return output
    }
    fun requestNotificationPermission(){
        if(Build.VERSION.SDK_INT>=33 && ContextCompat.checkSelfPermission(this,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            ActivityCompat.requestPermissions(this,arrayOf(Manifest.permission.POST_NOTIFICATIONS),711)
    }
    fun startDriverLocation(){
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED&&ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
            pendingLocationStart=true;ActivityCompat.requestPermissions(this,arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION),locationRequest);return
        }
        prefs.edit().putBoolean("driver_location_online",true).apply()
        val i=Intent(this,DriverLocationService::class.java)
        if(Build.VERSION.SDK_INT>=26)ContextCompat.startForegroundService(this,i) else startService(i)
        web.evaluateJavascript("window.dispatchEvent(new CustomEvent('publiccab:native-location-status',{detail:{active:true}}))",null)
    }
    fun stopDriverLocation(){
        prefs.edit().putBoolean("driver_location_online",false).apply()
        stopService(Intent(this,DriverLocationService::class.java))
        if(::web.isInitialized) web.evaluateJavascript("window.dispatchEvent(new CustomEvent('publiccab:native-location-status',{detail:{active:false}}))",null)
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        imagePicker.onPermissionResult(requestCode,grantResults)
        if(requestCode==cameraWebPermissionRequestCode){
            val pending=pendingCameraPermissionRequest;pendingCameraPermissionRequest=null
            val granted=grantResults.any{it==PackageManager.PERMISSION_GRANTED}
            val trusted=pending?.let{isAllowedHost(it.origin.host?.lowercase())}==true
            if(pending!=null&&granted&&trusted&&pending.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE))pending.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) else pending?.deny()
        }
        if(requestCode==712){pendingGeoCallback?.invoke(pendingGeoOrigin?:currentWebsiteUrl,grantResults.any{it==PackageManager.PERMISSION_GRANTED},false);pendingGeoCallback=null;pendingGeoOrigin=null}
        if(requestCode==locationRequest&&pendingLocationStart){pendingLocationStart=false;if(grantResults.any{it==PackageManager.PERMISSION_GRANTED})startDriverLocation() else Toast.makeText(this,"Location permission is required for driver tracking",Toast.LENGTH_LONG).show()}
    }
    @Deprecated("Deprecated on newer Android")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        imagePicker.onActivityResult(requestCode,resultCode,data)
    }
    override fun onResume(){super.onResume();handler.removeCallbacks(configRefresh);refreshPublishedConfig();handler.postDelayed(configRefresh,refreshEveryMs)}
    override fun onPause(){handler.removeCallbacks(configRefresh);super.onPause()}
    override fun onDestroy(){handler.removeCallbacksAndMessages(null);try{unregisterReceiver(receiver)}catch(_:Exception){};io.shutdownNow();if(::web.isInitialized){web.stopLoading();web.destroy()};super.onDestroy()}
    override fun onSaveInstanceState(outState: Bundle) {
        if (::web.isInitialized && web.url != null) {
            val webState = Bundle()
            web.saveState(webState)
            outState.putBundle("public_cab_webview_state", webState)
        }
        super.onSaveInstanceState(outState)
    }
    private fun updateBackButton() {
        if (!::backButton.isInitialized || !::web.isInitialized) return
        backButton.visibility = if (web.visibility == View.VISIBLE && web.canGoBack()) View.VISIBLE else View.GONE
    }
    private fun navigateBack() {
        if (!::web.isInitialized || web.visibility != View.VISIBLE) return
        if (web.canGoBack()) web.goBack()
        updateBackButton()
    }
    override fun onBackPressed(){if(::web.isInitialized&&web.visibility==View.VISIBLE&&web.canGoBack())navigateBack()else super.onBackPressed()}
}