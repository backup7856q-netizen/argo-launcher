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
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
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
import androidx.webkit.WebViewCompat
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    var webOrNull: WebView? = null
        private set
    val phone by lazy { PhoneServer(this) }
    private lateinit var root: FrameLayout
    private var splash: TextView? = null
    private var diag: View? = null
    private var ready = false
    private var crashes = 0
    private var blackChecks = 0
    private val errs = ArrayDeque<String>()
    private val prefs by lazy { getSharedPreferences("argo", MODE_PRIVATE) }
    /** Modo seguro: a página abre sem o 3D (WebGL), para centrais com WebView/GPU problemáticos. */
    var safe: Boolean
        get() = prefs.getBoolean("safe", false)
        set(v) { prefs.edit().putBoolean("safe", v).apply() }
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
                .put("p", if (l.provider == LocationManager.GPS_PROVIDER) "gps" else (l.provider ?: "net"))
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

        // erro fatal do app: guarda o motivo para mostrar na próxima abertura (em vez de só tela preta)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                prefs.edit().putString("fatal", sw.toString().take(1500)).putBoolean("safe", true).commit()
            } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
        root = TapRoot(this) { showDiag("Diagnóstico aberto pelo atalho (5 toques no canto de cima à esquerda).") }
            .apply { setBackgroundColor(0xFF000000.toInt()) }
        setContentView(root)
        splash = TextView(this).apply {
            // capa preta até a página abrir; texto só no modo seguro (aí ele diz algo útil)
            text = if (safe) "Argo OS " + BuildConfig.VERSION_NAME + "\n(modo seguro)" else ""
            textSize = 22f; setTextColor(0xFF9A9CA5.toInt()); gravity = Gravity.CENTER
            setBackgroundColor(0xFF000000.toInt())
        }
        root.addView(splash, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        Bus.sink = { type, data -> push(type, data) }

        // a última abertura não chegou ao fim: abre no modo seguro desta vez
        val failedBoots = prefs.getInt("failedBoots", 0)
        if (failedBoots >= 2 && !safe) { safe = true; logErr("as últimas aberturas não terminaram: modo seguro ligado") }
        prefs.edit().putInt("failedBoots", failedBoots + 1).apply()
        prefs.getString("fatal", null)?.let { f ->
            prefs.edit().remove("fatal").apply()
            logErr(f)
            main.postDelayed({ showDiag("O app fechou com erro na última vez (detalhes abaixo). Foi ligado o modo seguro.") }, 300)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (diag != null) { hideDiag(); return }
                val w = webOrNull ?: return
                // Fecha painéis / volta ao Início; se já estiver no Início, sai do app.
                w.evaluateJavascript("window.argoBack?argoBack():false") { r ->
                    if (r != "true") moveTaskToBack(true)
                }
            }
        })
        createWeb()
        // serviços do celular, do widget e do áudio sobem depois que o WebView começou a abrir a tela
        main.post {
            // versão leve: sem o controle pelo celular (PhoneServer) e sem o widget de rota do CarLink
            try { AudioWatch.start(this) } catch (_: Exception) {}
        }
        askLocation()
    }

    /** Cria o WebView e carrega a central. Sem WebView no Android, mostra a tela de socorro. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun createWeb() {
        pageReady = false; ready = false
        webOrNull?.let { root.removeView(it); try { it.destroy() } catch (_: Exception) {} }
        webOrNull = null
        val w = try { WebView(this) } catch (e: Throwable) {
            logErr("WebView não abriu: " + e.javaClass.simpleName + ": " + e.message)
            showDiag("O Android System WebView desta central não abriu. Atualize ou ative o \"Android System WebView\" (ou o Chrome) nas configurações de apps.")
            return
        }
        webOrNull = w
        root.addView(w, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        w.setBackgroundColor(0xFF000000.toInt())
        // sem camada extra: a página desenha direto na tela (a camada era da época do 3D e copiava a tela inteira a cada quadro)
        w.setLayerType(View.LAYER_TYPE_NONE, null)
        w.settings.offscreenPreRaster = false
        // A página da Argo OS tem prioridade na memória (o Android mata outras coisas antes)
        if (Build.VERSION.SDK_INT >= 26) w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        w.settings.apply {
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
        w.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR)
                    logErr(m.message() + " (" + (m.sourceId() ?: "").substringAfterLast('/') + ":" + m.lineNumber() + ")")
                return false
            }
        }
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(r.url)

            override fun onPageFinished(v: WebView, url: String) {
                pageReady = true
                onResumeState()
                Bus.lastMedia?.let { push("media", it) }
                sendVolume()
            }

            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                // o motor da página caiu (falta de memória ou GPU): recria em vez de ficar preto
                crashes++
                logErr("motor da página caiu (" + (if (d.didCrash()) "travou" else "sem memória") + "), vez " + crashes)
                if (crashes >= 2 && !safe) safe = true
                main.post {
                    if (crashes >= 4) { root.removeView(v); webOrNull = null; showDiag("A tela da central caiu várias vezes seguidas.") }
                    else createWeb()
                }
                return true
            }
        }
        w.addJavascriptInterface(Bridge(this), "ArgoNative")
        w.loadUrl("https://appassets.androidplatform.net/assets/web/index.html" + if (safe) "?safe=1" else "")
        // se a página não avisar que abriu em 45 s, mostra o diagnóstico (com opção de continuar esperando)
        main.postDelayed({ if (!ready && webOrNull === w && diag == null) showDiag("A tela da central não terminou de abrir.") }, 45_000)
    }

    // ---------- Partida da tela e socorro ----------
    fun logErr(m: String) {
        main.post { errs.addLast(m); while (errs.size > 12) errs.removeFirst() }
        android.util.Log.w("ArgoOS", m)
    }

    fun onPageReady() = main.post {
        ready = true; crashes = 0; hideDiag()
        prefs.edit().putInt("failedBoots", 0).apply()
        splash?.let { root.removeView(it) }; splash = null
        sendLastKnown()
        main.postDelayed({ checkBlack() }, 2500)
    }

    fun onBootFailed(m: String) = main.post { logErr(m); showDiag(m) }
    fun reloadSafe(on: Boolean) = main.post { safe = on; blackChecks = 0; hideDiag(); createWeb() }

    /** Confere se a tela realmente aparece: algumas centrais montam a página mas a GPU desenha tudo preto. */
    private fun checkBlack() {
        if (Build.VERSION.SDK_INT < 26 || diag != null || webOrNull == null) return
        val w = window.decorView.width; val hh = window.decorView.height
        if (w <= 0 || hh <= 0) return
        val bmp = android.graphics.Bitmap.createBitmap(w / 4, hh / 4, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            android.view.PixelCopy.request(window, bmp, { res ->
                if (res != android.view.PixelCopy.SUCCESS) return@request
                var lit = 0
                val px = IntArray(bmp.width * bmp.height); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                for (c in px) { val l = ((c shr 16) and 255) + ((c shr 8) and 255) + (c and 255); if (l > 240) lit++ }
                bmp.recycle()
                if (lit * 1000 < px.size) onBlack() else blackChecks = 0
            }, main)
        } catch (e: Throwable) { logErr("PixelCopy: " + e.message) }
    }

    private fun onBlack() {
        blackChecks++
        logErr("a página abriu mas a tela ficou preta (tentativa $blackChecks)")
        when (blackChecks) {
            1 -> if (!safe) { safe = true; createWeb() } else { webOrNull?.setLayerType(View.LAYER_TYPE_SOFTWARE, null); main.postDelayed({ checkBlack() }, 2500) }
            2 -> { webOrNull?.setLayerType(View.LAYER_TYPE_SOFTWARE, null); main.postDelayed({ checkBlack() }, 2500) }
            else -> showDiag("A página abriu, mas a central desenha a tela toda preta.")
        }
    }

    private fun hideDiag() { diag?.let { root.removeView(it) }; diag = null }

    private fun webViewInfo(): String = try {
        val p = WebViewCompat.getCurrentWebViewPackage(this)
        if (p == null) "nenhum" else p.packageName + " " + p.versionName
    } catch (e: Throwable) { "?" }

    /** Tela nativa de socorro: nunca deixa a central presa numa tela preta. */
    private fun showDiag(why: String) {
        hideDiag()
        val d = 1.coerceAtLeast(resources.displayMetrics.density.toInt())
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32 * d, 24 * d, 32 * d, 24 * d)
            setBackgroundColor(0xFF0B0B0D.toInt())
        }
        fun txt(s: String, size: Float, color: Int) = TextView(this).apply { text = s; textSize = size; setTextColor(color); setPadding(0, 4 * d, 0, 4 * d) }
        box.addView(txt("Argo OS " + BuildConfig.VERSION_NAME, 26f, 0xFFFFFFFF.toInt()))
        box.addView(txt(why, 18f, 0xFFFF5A5F.toInt()))
        val info = StringBuilder()
            .append("Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(") · ")
            .append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n")
            .append("WebView: ").append(webViewInfo()).append("\n")
            .append("Modo seguro: ").append(if (safe) "ligado" else "desligado").append(" · quedas: ").append(crashes)
        if (errs.isNotEmpty()) info.append("\n\nÚltimos erros:\n").append(errs.joinToString("\n"))
        box.addView(txt(info.toString(), 14f, 0xFFB8BAC2.toInt()))
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12 * d, 0, 0) }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(row: LinearLayout, label: String, act: () -> Unit) = row.addView(Button(this).apply {
            text = label; isAllCaps = false; textSize = 16f
            setOnClickListener { try { act() } catch (_: Exception) {} }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(4 * d, 4 * d, 4 * d, 4 * d) })
        btn(row1, "Tentar de novo") { hideDiag(); crashes = 0; blackChecks = 0; createWeb() }
        btn(row1, if (safe) "Abrir no modo normal" else "Abrir no modo seguro") { crashes = 0; reloadSafe(!safe) }
        if (webOrNull != null && !ready) btn(row1, "Continuar esperando") { hideDiag() }
        else if (webOrNull != null) btn(row1, "Fechar") { hideDiag() }
        btn(row2, "Ajustes do Android") { startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        btn(row2, "Trocar tela inicial") { startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        btn(row2, "Atualizar WebView") {
            val pk = try { WebViewCompat.getCurrentWebViewPackage(this)?.packageName } catch (_: Throwable) { null } ?: "com.google.android.webview"
            try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$pk")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (_: Exception) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pk")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        box.addView(row1); box.addView(row2)
        val sv = ScrollView(this).apply { setBackgroundColor(0xFF0B0B0D.toInt()); addView(box) }
        root.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        diag = sv
    }

    /** Estado de "abrir sozinha" para a tela de Ajustes. */
    fun bridgeAuto(): String = JSONObject().put("on", AutoOpen.enabled(this)).put("overlay", AutoOpen.canOverlay(this))
        .put("homeAlias", AutoOpen.homeEnabled(this)).put("home", isDefaultHome()).toString()

    fun isDefaultHome(): Boolean {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val r = packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
        return r?.activityInfo?.packageName == packageName
    }

    /** Abre o pedido do Android para escolher a Argo OS como tela inicial. */
    fun requestHome() {
        try { AutoOpen.setHome(this, true) } catch (_: Exception) {}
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
        AutoOpen.foreground = true
        Projection.onArgoShown()
        push("autoOpen", JSONObject(bridgeAuto()))
        ContextCompat.registerReceiver(
            this, volReceiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
            ContextCompat.RECEIVER_EXPORTED
        )
        sendVolume()
        startLocation()
        webOrNull?.onResume()
        webOrNull?.resumeTimers()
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
        AutoOpen.foreground = false
        Projection.onArgoHidden(this)
        // Em segundo plano a tela 3D para de desenhar (economiza a central).
        webOrNull?.onPause()
        webOrNull?.pauseTimers()
        try { unregisterReceiver(volReceiver) } catch (_: Exception) {}
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

    }

    override fun onDestroy() {
        Bus.sink = null
        NavWidget.destroy()
        phone.stop()
        stopLocation()
        webOrNull?.destroy()
        super.onDestroy()
    }

    // ---------- Eventos para a página ----------
    fun push(type: String, data: JSONObject) {
        main.post {
            if (!pageReady) return@post
            webOrNull?.evaluateJavascript("window.argoNativeEvent&&argoNativeEvent('$type',$data)", null)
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
        } else if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
            // bateria do celular pelo Bluetooth (Android 12+)
            requestPermissions(arrayOf("android.permission.BLUETOOTH_CONNECT"), 8)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(req, res, data)
        if (req == NavWidget.REQ_BIND) NavWidget.onResult(this, res == RESULT_OK)
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(code: Int, perms: Array<String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 7) startLocation()
    }

    @SuppressLint("MissingPermission")
    private var aidSent = false

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (locStarted) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) return
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        // GPS da central "frio" depois de horas desligado: pede ao Android a hora e os dados de apoio dos satélites
        // pela internet (quando tem), o que encurta a espera pelo primeiro sinal. Uma vez por abertura do app.
        if (!aidSent) {
            aidSent = true
            try { lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", null) } catch (_: Exception) {}
            try { lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_xtra_injection", null) } catch (_: Exception) {}
        }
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

    /** Assim que a página abre: a última posição que o Android guardou (o carro aparece no lugar certo enquanto o GPS procura sinal). */
    @SuppressLint("MissingPermission")
    private fun sendLastKnown() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        var best: Location? = null
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            val l = try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } ?: continue
            if (best == null || l.time > best.time) best = l
        }
        val l = best ?: return
        push("loc", JSONObject().put("lat", l.latitude).put("lon", l.longitude)
            .put("acc", if (l.hasAccuracy()) l.accuracy.toDouble() else 99.0).put("p", "last")
            .put("age", (System.currentTimeMillis() - l.time) / 1000))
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

/** Raiz da tela: 5 toques rápidos no canto de cima à esquerda abrem o diagnóstico (saída de emergência). */
class TapRoot(ctx: Context, private val onSecret: () -> Unit) : FrameLayout(ctx) {
    private var n = 0
    private var t0 = 0L
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val lim = 120 * resources.displayMetrics.density
            if (e.x < lim && e.y < lim) {
                val now = System.currentTimeMillis()
                if (now - t0 > 3000) { n = 0; t0 = now }
                if (++n >= 5) { n = 0; post { onSecret() } }
            }
        }
        return false
    }
}
