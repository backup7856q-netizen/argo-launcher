package io.github.ceratoos

import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject

/** Funções que a página chama como window.CeratoNative.xxx(). */
class Bridge(private val act: MainActivity) {

    private val audio = act.getSystemService(AudioManager::class.java)
    private val updater = Updater(act)

    @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME

    // ---------- Tela inicial ----------
    @JavascriptInterface fun isDefaultHome(): Boolean = act.isDefaultHome()
    @JavascriptInterface fun setDefaultHome() { act.runOnUiThread { act.requestHome() } }

    // ---------- Volume ----------
    @JavascriptInterface fun getVolume(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    @JavascriptInterface fun getMaxVolume(): Int = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    @JavascriptInterface fun setVolume(v: Int) {
        val max = getMaxVolume()
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, v.coerceIn(0, max), 0)
    }

    // ---------- Música (Spotify do celular pelo Bluetooth) ----------
    @JavascriptInterface fun mediaSeek(sec: Double) {
        act.runOnUiThread { PhoneListenerService.seek(sec) }
    }

    @JavascriptInterface fun mediaCmd(cmd: String) {
        act.runOnUiThread { PhoneListenerService.command(act, cmd) }
    }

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
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
            .forEach { arr.put(JSONObject().put("label", it.first).put("pkg", it.second)) }
        return arr.toString()
    }

    @JavascriptInterface fun launchApp(pkg: String): Boolean {
        val i = act.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        act.runOnUiThread { act.startActivity(i) }
        return true
    }

    @JavascriptInterface fun openSettings() {
        act.runOnUiThread { act.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---------- Mapa do RS ----------
    @JavascriptInterface fun mapaInfo(): String = act.mapPack.info()
    @JavascriptInterface fun mapaImportar() { act.runOnUiThread { act.pickMapFile() } }
    @JavascriptInterface fun mapaBaixar(url: String) = act.mapPack.download(url)

    // ---------- Atualização pelo GitHub ----------
    @JavascriptInterface fun checkUpdate() = updater.check()
}
