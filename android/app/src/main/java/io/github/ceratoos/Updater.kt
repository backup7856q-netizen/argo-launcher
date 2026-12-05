package io.github.ceratoos

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Procura a versão em dist/version.json do repositório no GitHub, baixa o APK e abre o instalador.
 * O APK novo precisa ser assinado com a mesma chave (keystore/ do projeto).
 */
class Updater(private val act: MainActivity) {

    @Volatile private var busy = false

    private fun say(msg: String, progress: Int? = null) {
        val o = JSONObject().put("msg", msg)
        if (progress != null) o.put("progress", progress)
        act.push("update", o)
    }

    fun check() {
        if (busy) return
        busy = true
        Thread {
            try { run() } catch (e: Exception) { say("Não foi possível atualizar: " + (e.message ?: "erro")) }
            busy = false
        }.start()
    }

    private fun run() {
        say("Consultando o GitHub…", 0)
        // dist/version.json no repositório: {"version":"0.3.1","apk":"dist/cerato-os.apk"}
        val base = "https://raw.githubusercontent.com/${BuildConfig.UPDATE_REPO}/${BuildConfig.UPDATE_BRANCH}/"
        val c = URL(base + "dist/version.json").openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "CeratoOS-Updater")
        c.setRequestProperty("Cache-Control", "no-cache")
        c.connectTimeout = 10000; c.readTimeout = 15000
        when (c.responseCode) {
            200 -> {}
            404 -> { say("Repositório privado: torne-o público para atualizar pela central, ou baixe o APK novo pelo link."); return }
            else -> { say("GitHub respondeu ${c.responseCode}. Tente de novo mais tarde."); return }
        }
        val j = JSONObject(c.inputStream.bufferedReader().readText())
        val tag = j.optString("version").trimStart('v', 'V')
        if (!newer(tag, BuildConfig.VERSION_NAME)) { say("Você já está na versão mais nova (v${BuildConfig.VERSION_NAME}).", 100); return }
        val apk = j.optString("apk", "dist/cerato-os.apk")
        val url = if (apk.startsWith("http")) apk else base + apk

        val dir = File(act.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "cerato-os-$tag.apk")
        var conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "CeratoOS-Updater")
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15000; conn.readTimeout = 30000
        // GitHub redireciona para outro domínio; segue manualmente se precisar.
        var hops = 0
        while (conn.responseCode in 301..308 && hops++ < 5) {
            val loc = conn.getHeaderField("Location")
            conn = URL(loc).openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", "CeratoOS-Updater")
        }
        val total = conn.contentLengthLong
        conn.inputStream.use { inp ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var done = 0L; var lastP = -1
                while (true) {
                    val n = inp.read(buf); if (n < 0) break
                    o.write(buf, 0, n); done += n
                    val p = if (total > 0) (done * 100 / total).toInt() else -1
                    if (p != lastP && p % 5 == 0) { lastP = p; say("Baixando v$tag… $p%", p) }
                }
            }
        }
        say("Pronto. Abrindo o instalador da v$tag…", 100)
        act.runOnUiThread { install(out) }
    }

    private fun install(f: File) {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            say("Permita \"Instalar apps desconhecidos\" para a Cerato OS e toque em Verificar de novo.")
            act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName)))
            return
        }
        val uri = FileProvider.getUriForFile(act, act.packageName + ".files", f)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        act.startActivity(i)
    }

    private fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }
            if (p != q) return p > q
        }
        return false
    }
}
