package io.github.argoos

import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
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

    @JavascriptInterface fun openSettings() {
        act.runOnUiThread { act.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---------- Atualização pelo GitHub ----------
    @JavascriptInterface fun checkUpdate() = updater.check()
}
