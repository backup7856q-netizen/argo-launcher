package io.github.argoos

import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import android.os.Build
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject

/** Funções que a página chama como window.ArgoNative.xxx(). */
class Bridge(private val act: MainActivity) {

    private val audio = act.getSystemService(AudioManager::class.java)
    private val updater = Updater(act)

    @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME

    // ---------- Tela inicial ----------
    @JavascriptInterface fun isDefaultHome(): Boolean = act.isDefaultHome()
    @JavascriptInterface fun setDefaultHome() { act.runOnUiThread { act.requestHome() } }

    // ---------- abrir sozinha ao ligar ----------
    @JavascriptInterface fun autoOpenState(): String = act.bridgeAuto()
    @JavascriptInterface fun setAutoOpen(on: Boolean) = AutoOpen.set(act, on)
    /** Abre a permissão "Sobrepor a outros apps" (necessária no Android 10+ para abrir sozinha). */
    @JavascriptInterface fun openOverlayPermission() {
        act.runOnUiThread {
            try { act.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + act.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (_: Exception) { try { act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + act.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} }
        }
    }
    /** Deixa de ser tela inicial (volta o launcher de fábrica). */
    @JavascriptInterface fun clearHome() { act.runOnUiThread { try { AutoOpen.setHome(act, false) } catch (_: Exception) {} ; act.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

    // ---------- Volume ----------
    @JavascriptInterface fun getVolume(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    @JavascriptInterface fun getMaxVolume(): Int = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    @JavascriptInterface fun setVolume(v: Int) {
        val max = getMaxVolume()
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, v.coerceIn(0, max), 0)
    }

    /** Igual ao botão físico de volume: passa pelo caminho que a central usa (e mostra a barra dela). */
    @JavascriptInterface fun volumeStep(dir: Int) {
        act.runOnUiThread {
            audio.adjustSuggestedStreamVolume(
                if (dir > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                AudioManager.STREAM_MUSIC, AudioManager.FLAG_SHOW_UI
            )
            act.sendVolume()
        }
    }

    private var duckSteps = 0
    /** Abaixa o volume na notificação e depois devolve, em passos (funciona mesmo quando o volume é da MCU). */
    @JavascriptInterface fun duck(on: Boolean) {
        act.runOnUiThread {
            if (on && duckSteps == 0) {
                val v = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                duckSteps = maxOf(3, (v * 0.6).toInt())
                repeat(duckSteps) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0) }
            } else if (!on && duckSteps > 0) {
                repeat(duckSteps) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0) }
                duckSteps = 0
            }
            act.sendVolume()
        }
    }

    // ---------- Música (Spotify do celular pelo Bluetooth) ----------
    @JavascriptInterface fun mediaSources(): String = PhoneListenerService.sources()
    @JavascriptInterface fun setMediaSource(pkg: String) {
        act.runOnUiThread { PhoneListenerService.pin(act, pkg.ifEmpty { null }) }
    }
    @JavascriptInterface fun mediaCmd(cmd: String) {
        act.runOnUiThread { PhoneListenerService.command(act, cmd) }
    }
    /** Relê sessões e notificações de música agora. */
    @JavascriptInterface fun mediaRefresh() { act.runOnUiThread { PhoneListenerService.refresh() } }
    /** Pula para o segundo [sec] da música (só se o app aceitar: ver "seek" no evento media). */
    @JavascriptInterface fun mediaSeek(sec: Double) { act.runOnUiThread { PhoneListenerService.seek(sec) } }
    // ---------- Partida da tela (diagnóstico e modo seguro) ----------
    @JavascriptInterface fun ready() { act.onPageReady() }
    @JavascriptInterface fun jsError(m: String) = act.logErr(m)
    @JavascriptInterface fun bootFailed(m: String) { act.onBootFailed(m) }
    @JavascriptInterface fun safeMode() { act.reloadSafe(true) }
    @JavascriptInterface fun safeOff() { act.reloadSafe(false) }
    @JavascriptInterface fun isSafe(): Boolean = act.safe
    /** {granted, connected}: acesso liberado e serviço ligado (religa se preciso). */
    @JavascriptInterface fun mediaStatus(): String = PhoneListenerService.status(act).toString()

    @JavascriptInterface fun hasNotifAccess(): Boolean {
        val flat = Settings.Secure.getString(act.contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(act, PhoneListenerService::class.java).flattenToString()
        return flat.split(":").any { it == me }
    }

    @JavascriptInterface fun openNotifAccess() {
        act.runOnUiThread {
            try {
                act.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            } catch (_: Exception) {
                act.startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    // ---------- Apps ----------
    @JavascriptInterface fun listApps(): String {
        val pm = act.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val arr = JSONArray()
        pm.queryIntentActivities(i, 0)
            .filter { it.activityInfo.packageName != act.packageName }
            .distinctBy { it.activityInfo.packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
            .forEach {
                val o = JSONObject().put("label", it.loadLabel(pm).toString()).put("pkg", it.activityInfo.packageName)
                try { o.put("icon", iconData(it.loadIcon(pm))) } catch (_: Exception) {}
                arr.put(o)
            }
        return arr.toString()
    }

    /** Ícone do app como imagem pequena (PNG em base64) para a grade de apps. */
    private fun iconData(d: android.graphics.drawable.Drawable): String {
        val n = 96
        val bmp = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, n, n); d.draw(android.graphics.Canvas(bmp))
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out); bmp.recycle()
        return "data:image/png;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    @JavascriptInterface fun launchApp(pkg: String): Boolean {
        val i = act.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        act.runOnUiThread { act.startActivity(i) }
        return true
    }

    // ---------- CarLink ----------
    /** Apps de CarLink instalados: [{pkg,label}]. */
    @JavascriptInterface fun linkApps(): String = try { CarLink.installed(act).toString() } catch (_: Exception) { "[]" }

    /** Última rota vinda do celular (Maps/Waze/CarLink) ou "". */
    /** CarPlay/CarLink conectado agora: pacote ou "". */
    @JavascriptInterface fun linkState(): String = PhoneListenerService.linkState() ?: ""

    @JavascriptInterface fun phoneNav(): String = NavWidget.lastNav ?: PhoneListenerService.lastNav ?: ""

    /** Widget de navegação do CarLink: "none", "off", "wait" ou "on". */
    /** "Mandar destino do celular": endereço na rede local e QR code. */
    @JavascriptInterface fun phoneLink(): String = try { act.phone.info().toString() } catch (_: Exception) { "{}" }

    /** Teste da central: placa, redes, tela dividida e o que o ZLink/MCU escrevem no registro. */
    @JavascriptInterface fun probe(): String = try { HeadUnitProbe.run(act).toString() } catch (e: Exception) { JSONObject().put("error", e.message).toString() }

    @JavascriptInterface fun saveReport(t: String) { HeadUnitProbe.lastReport = t }

    /** Dirigir pelo ZLink: qual app, se está ligado, se abre ao ligar e se o botão flutuante tem permissão. */
    @JavascriptInterface fun driveInfo(): String {
        val p = Projection.pkg(act)
        val label = p?.let { try { act.packageManager.getApplicationLabel(act.packageManager.getApplicationInfo(it, 0)).toString() } catch (_: Exception) { it } } ?: ""
        return JSONObject().put("pkg", p ?: "").put("label", label).put("link", Projection.driveIsLink(act))
            .put("boot", Projection.onBoot(act)).put("overlay", AutoOpen.canOverlay(act)).toString()
    }
    @JavascriptInterface fun setDriveLink(on: Boolean) = Projection.setDriveLink(act, on)
    @JavascriptInterface fun setDriveBoot(on: Boolean) = Projection.setOnBoot(act, on)
    @JavascriptInterface fun openDrive(): Boolean = Projection.open(act)

    @JavascriptInterface fun navWidgetState(): String = NavWidget.state(act)
    @JavascriptInterface fun navWidgetError(): String = NavWidget.error ?: ""
    @JavascriptInterface fun navWidgetConnect() { act.runOnUiThread { NavWidget.connect(act) } }
    @JavascriptInterface fun navWidgetOff() { act.runOnUiThread { NavWidget.stop(act) } }

    /** Tudo que os apps de CarLink publicam na central (sessões de mídia e notificações), para ajustar a leitura. */
    @JavascriptInterface fun linkInfo(): String {
        val o = JSONObject()
        try { o.put("apps", CarLink.installed(act)) } catch (_: Exception) {}
        o.put("access", PhoneListenerService.status(act))
        o.put("sessions", JSONArray(PhoneListenerService.sources()))
        o.put("notifs", CarLink.recorded())
        o.put("broadcasts", CarLink.broadcasts())
        o.put("linkOn", PhoneListenerService.linkState() ?: "")
        (NavWidget.lastNav ?: PhoneListenerService.lastNav)?.let { o.put("nav", JSONObject(it)) }
        o.put("widget", JSONObject().put("state", NavWidget.state(act)).put("error", NavWidget.error ?: "").put("read", NavWidget.raw ?: JSONObject()))
        return o.toString()
    }

    @JavascriptInterface fun openSettings() {
        act.runOnUiThread { act.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---------- Maximizar a central ----------
    @JavascriptInterface fun sysInfo(): String {
        val am = act.getSystemService(android.app.ActivityManager::class.java)
        val mi = android.app.ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
        val st = android.os.StatFs(android.os.Environment.getDataDirectory().path)
        return JSONObject().put("ramFree", mi.availMem / 1048576).put("ramTotal", mi.totalMem / 1048576).put("low", mi.lowMemory)
            .put("storFree", st.availableBytes / 1048576).put("storTotal", st.totalBytes / 1048576).toString()
    }

    /** Apps que nunca fecha: Bluetooth/telefone (música e ligações do celular), CarLink, teclado, sistema, rádio, GPS. */
    private val keep = listOf("bluetooth", "phone", "dialer", "telecom", "inputmethod", "keyboard", "systemui",
        "launcher", "settings", "mcu", "radio", "gps", "carservice", "android.car", "music", "player",
        "carlink", "zlink", "autokit", "carplay", "androidauto", "link", "mirror", "easyconn", "carbit")

    /** Fecha os apps parados em segundo plano (os que estão tocando ou em uso não são afetados). */
    @JavascriptInterface fun boost() {
        Thread {
            val am = act.getSystemService(android.app.ActivityManager::class.java)
            val mi = android.app.ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
            val before = mi.availMem
            val pkgs = act.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName }.distinct()
                .filter { p -> p != act.packageName && keep.none { p.lowercase().contains(it) } && !CarLink.isLink(act, p) }
            var n = 0
            for (p in pkgs) try { am.killBackgroundProcesses(p); n++ } catch (_: Exception) {}
            try { Thread.sleep(900) } catch (_: Exception) {}
            am.getMemoryInfo(mi)
            Bus.emit("boost", JSONObject().put("freed", maxOf(0L, (mi.availMem - before) / 1048576)).put("apps", n))
        }.start()
    }

    @JavascriptInterface fun openDevOptions() = open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
    @JavascriptInterface fun openAppList() = open(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS)
    private fun open(action: String) {
        act.runOnUiThread {
            try { act.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (_: Exception) { try { act.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} }
        }
    }

    // ---------- Atualização pelo GitHub ----------
    @JavascriptInterface fun checkUpdate() = updater.check()
    // brilho só desta janela (-1 = o da central); usado no modo noite
    @JavascriptInterface fun setBrightness(v: Float) { act.runOnUiThread { try { val w = act.window; val lp = w.attributes; lp.screenBrightness = if (v < 0f) -1f else v.coerceIn(0.05f, 1f); w.attributes = lp } catch (_: Exception) {} } }
    @JavascriptInterface fun callAct(i: Int) { act.runOnUiThread { Calls.act(i) } }
    @JavascriptInterface fun btBattery(): String { Calls.watchBattery(act); return Calls.battery(act).toString() }

    /** Rede atual: tipo, se é tarifada (roteador de celular) e o nome do Wi-Fi (precisa da localização). */
    @Suppress("DEPRECATION")
    @JavascriptInterface fun netInfo(): String {
        val o = JSONObject()
        try {
            val cm = act.getSystemService(android.net.ConnectivityManager::class.java)
            val n = cm.activeNetwork
            val c = if (n != null) cm.getNetworkCapabilities(n) else null
            val type = when {
                c == null || !c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) -> "none"
                c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                else -> "other"
            }
            o.put("type", type).put("metered", cm.isActiveNetworkMetered)
            if (type == "wifi") {
                val wm = act.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
                var ssid = wm?.connectionInfo?.ssid ?: ""
                if (ssid.startsWith("\"") && ssid.endsWith("\"") && ssid.length >= 2) ssid = ssid.substring(1, ssid.length - 1)
                if (ssid == "<unknown ssid>") ssid = ""
                o.put("ssid", ssid)
            }
        } catch (e: Exception) { o.put("type", "unknown").put("err", e.message ?: "") }
        return o.toString()
    }
}
