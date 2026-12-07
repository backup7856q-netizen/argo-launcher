package io.github.argoos

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Teste da central (ESSGOO e parecidas): o que dá para aproveitar do ZLink sem mexer nele.
 *  - placa e sistema (Allwinner, MTK/AC8227L, Topway TS…);
 *  - redes: o CarPlay sem fio cria um Wi-Fi entre o iPhone e a central; se ele aparece aqui, o
 *    celular alcança o site "Mandar do celular" por ele;
 *  - registro do sistema (logcat): o ZLink e o MCU escrevem nele o que fazem. Ler o registro de
 *    outros apps precisa de uma permissão dada uma vez pelo computador:
 *      adb shell pm grant io.github.argoos android.permission.READ_LOGS
 *  - tela dividida: abre um app ao lado da Argo OS e confere se a central aceitou.
 */
object HeadUnitProbe {
    private fun prop(k: String): String = try {
        Runtime.getRuntime().exec(arrayOf("getprop", k)).inputStream.bufferedReader().use { it.readText().trim() }
    } catch (_: Exception) { "" }

    fun run(act: Activity): JSONObject {
        val o = JSONObject()
        o.put("board", JSONObject()
            .put("maker", Build.MANUFACTURER).put("model", Build.MODEL).put("android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")
            .put("platform", prop("ro.board.platform")).put("hardware", Build.HARDWARE).put("board", Build.BOARD)
            .put("build", Build.DISPLAY).put("abi", Build.SUPPORTED_ABIS.joinToString(",")))
        // redes da central
        val nets = JSONArray()
        try {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.forEach { n ->
                val ips = n.inetAddresses.toList().filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
                if (ips.isNotEmpty()) nets.put(JSONObject().put("name", n.name).put("ips", ips.joinToString(", ")))
            }
        } catch (_: Exception) {}
        o.put("nets", nets)
        // internet de verdade (a rede do CarPlay sem fio não tem saída)
        try {
            val cm = act.getSystemService(android.net.ConnectivityManager::class.java)
            val cap = cm.getNetworkCapabilities(cm.activeNetwork)
            o.put("internet", cap?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
        } catch (_: Exception) {}
        // apps de espelhamento instalados: versão e onde estão (sistema ou instalado)
        val apps = JSONArray()
        listOf("com.zjinnova.zlink", "com.zjinnova.zlink5", "com.zjinnova.zlink.main", "com.suding.speedplay", "com.carletter.car",
            "com.carlink.app", "com.carlink.app.x86", "com.shihab.diplay").forEach { p ->
            try {
                @Suppress("DEPRECATION") val pi = act.packageManager.getPackageInfo(p, 0)
                apps.put(JSONObject().put("pkg", p).put("ver", pi.versionName ?: "").put("path", pi.applicationInfo?.sourceDir ?: ""))
            } catch (_: Exception) {}
        }
        o.put("apps", apps)
        // tela dividida
        val pm = act.packageManager
        o.put("split", JSONObject()
            .put("api", Build.VERSION.SDK_INT >= 24)
            .put("freeform", pm.hasSystemFeature("android.software.freeform_window_management"))
            .put("pip", pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE))
            .put("now", Build.VERSION.SDK_INT >= 24 && act.isInMultiWindowMode))
        // registro do sistema
        val granted = act.checkSelfPermission(Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED
        o.put("logs", logs(granted))
        return o
    }

    private val rx = Regex("zlink|zjinnova|carplay|airplay|iap2|\\bmcu\\b|canbus|navi|music|metadata|mediasession|ts\\.|syu|microntek|essgoo|topway|autochips|ac8227|easyconn|carbit",
        RegexOption.IGNORE_CASE)

    private fun logs(granted: Boolean): JSONObject {
        val o = JSONObject().put("granted", granted)
        try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "brief", "-t", "6000"))
            val all = p.inputStream.bufferedReader().use { it.readLines() }
            p.destroy()
            val mine = android.os.Process.myPid().toString()
            val others = all.count { !it.contains("($mine)") && !it.contains("( $mine)") }
            val hits = all.filter { rx.containsMatchIn(it) && !it.contains("($mine)") }
            // quantas linhas por etiqueta (a parte antes do "(pid)"), para saber quem fala o quê
            val tags = HashMap<String, Int>()
            hits.forEach { l -> val t = l.substringAfter("/", "").substringBefore("(").trim(); if (t.isNotEmpty()) tags[t] = (tags[t] ?: 0) + 1 }
            o.put("total", all.size).put("others", others).put("hits", hits.size)
            o.put("tags", JSONArray(tags.entries.sortedByDescending { it.value }.take(15).map { it.key + " ×" + it.value }))
            o.put("last", JSONArray(hits.takeLast(40).map { it.take(220) }))
        } catch (e: Exception) { o.put("error", e.message ?: "logcat falhou") }
        return o
    }

    /** Abre o app ao lado (tela dividida). Responde depois se a central dividiu a tela. */
    fun side(act: Activity, pkg: String): Boolean {
        val i = act.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        act.runOnUiThread { try { act.startActivity(i) } catch (_: Exception) {} }
        return true
    }
}
