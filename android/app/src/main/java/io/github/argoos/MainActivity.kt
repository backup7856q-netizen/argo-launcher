package io.github.argoos

import android.Manifest
import android.app.role.RoleManager
import android.provider.Settings
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private lateinit var audio: AudioManager
    private val main = Handler(Looper.getMainLooper())
    private var pageReady = false
    private var locStarted = false

    private val volReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = sendVolume()
    }

    private val locListener = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            val o = JSONObject()
                .put("lat", l.latitude).put("lon", l.longitude)
                .put("spd", if (l.hasSpeed()) l.speed.toDouble() else 0.0)
                .put("brg", if (l.hasBearing()) l.bearing.toDouble() else JSONObject.NULL)
                .put("alt", if (l.hasAltitude()) l.altitude else JSONObject.NULL)
                .put("acc", if (l.hasAccuracy()) l.accuracy.toDouble() else 99.0)
            Bus.emit("loc", o)
        }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    private val gnssCallback by lazy {
        if (Build.VERSION.SDK_INT >= 24) object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(st: GnssStatus) {
                var used = 0
                for (i in 0 until st.satelliteCount) if (st.usedInFix(i)) used++
                Bus.emit("sats", JSONObject().put("used", used).put("seen", st.satelliteCount))
            }
        } else null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        immersive()

        web = WebView(this)
        setContentView(web)
        web.setBackgroundColor(0xFF000000.toInt())
        web.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
        web.settings.offscreenPreRaster = false
        // A página da Argo OS tem prioridade na memória (o Android mata outras coisas antes)
        if (Build.VERSION.SDK_INT >= 26) web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = 100
        }
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(r.url)

            override fun onPageFinished(v: WebView, url: String) {
                pageReady = true
                onResumeState()
                Bus.lastMedia?.let { push("media", it) }
                sendVolume()
            }
        }
        web.addJavascriptInterface(Bridge(this), "ArgoNative")

        Bus.sink = { type, data -> push(type, data) }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Fecha painéis / volta ao Início; se já estiver no Início, sai do app.
                web.evaluateJavascript("window.argoBack?argoBack():false") { r ->
                    if (r != "true") moveTaskToBack(true)
                }
            }
        })

        web.loadUrl("https://appassets.androidplatform.net/assets/web/index.html")
        askLocation()
    }

    fun isDefaultHome(): Boolean {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val r = packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
        return r?.activityInfo?.packageName == packageName
    }

    /** Abre o pedido do Android para escolher a Argo OS como tela inicial. */
    fun requestHome() {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val rm = getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                    @Suppress("DEPRECATION")
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 9)
                    return
                }
            }
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) {}
        }
    }

    private fun onResumeState() {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        val ok = flat.split(":").any { it == android.content.ComponentName(this, PhoneListenerService::class.java).flattenToString() }
        push("mediaAccess", JSONObject().put("ok", ok))
    }

    private fun immersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    override fun onResume() {
        super.onResume()
        ContextCompat.registerReceiver(
            this, volReceiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
            ContextCompat.RECEIVER_EXPORTED
        )
        sendVolume()
        startLocation()
        web.onResume()
        web.resumeTimers()
        // Estado do acesso à música/notificações (a tela mostra o aviso se faltar)
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        val cn = android.content.ComponentName(this, PhoneListenerService::class.java)
        val ok = flat.split(":").any { it == cn.flattenToString() }
        push("mediaAccess", JSONObject().put("ok", ok))
        if (ok && PhoneListenerService.instance == null && Build.VERSION.SDK_INT >= 24) {
            try { android.service.notification.NotificationListenerService.requestRebind(cn) } catch (_: Exception) {}
        }
    }

    override fun onPause() {
        super.onPause()
        // Em segundo plano a tela 3D para de desenhar (economiza a central).
        web.onPause()
        web.pauseTimers()
        try { unregisterReceiver(volReceiver) } catch (_: Exception) {}
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

    }

    override fun onDestroy() {
        Bus.sink = null
        stopLocation()
        web.destroy()
        super.onDestroy()
    }

    // ---------- Eventos para a página ----------
    fun push(type: String, data: JSONObject) {
        main.post {
            if (!pageReady) return@post
            web.evaluateJavascript("window.argoNativeEvent&&argoNativeEvent('$type',$data)", null)
        }
    }

    fun sendVolume() {
        val o = JSONObject()
            .put("v", audio.getStreamVolume(AudioManager.STREAM_MUSIC))
            .put("max", audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        push("vol", o)
    }

    // ---------- GPS ----------
    private fun askLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 7
            )
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(code: Int, perms: Array<String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 7) startLocation()
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (locStarted) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) return
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locListener, Looper.getMainLooper())
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 0f, locListener, Looper.getMainLooper())
            if (Build.VERSION.SDK_INT >= 24) gnssCallback?.let { lm.registerGnssStatusCallback(it, main) }
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { locListener.onLocationChanged(it) }
            locStarted = true
        } catch (_: Exception) {
        }
    }

    private fun stopLocation() {
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        try {
            lm.removeUpdates(locListener)
            if (Build.VERSION.SDK_INT >= 24) gnssCallback?.let { lm.unregisterGnssStatusCallback(it) }
        } catch (_: Exception) {
        }
        locStarted = false
    }
}
