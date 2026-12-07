package io.github.argoos

import android.Manifest
import android.app.Activity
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
        o.put("audio", AudioWatch.snapshot(act))
        // o que o ZLink declara e usa: lido direto do APK dele, sem copiar nada
        for (i in 0 until apps.length()) {
            val a = apps.getJSONObject(i)
            if (a.getString("pkg").contains("zlink") || a.getString("pkg").contains("zjinnova")) { o.put("zlinkScan", scan(a.getString("path"))); break }
        }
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

    // ---------- leitura do APK do ZLink ----------
    /** Nomes de fornecedor (ações de aviso, propriedades, pacotes): o que interessa para conversar com o ZLink. */
    private val vendor = Regex("zlink|zjinnova|\\.syu|com\\.ts\\.|microntek|\\.fyt|\\.mcu|carplay|autochips|topway|essgoo|canbus", RegexOption.IGNORE_CASE)
    private val dotted = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+){2,}")
    private val lead = Regex("^[A-Za-z](?=(com|android|androidx|org|net|io|cn|persist|ro|sys|rw)\\.)")
    /** Tira a letra de tamanho que vem grudada no começo e descarta nomes de classe (Último.Segmento em CamelCase). */
    private fun clean(v: String): String? {
        val s = v.replace(lead, "")
        val last = s.substringAfterLast('.')
        if (!s.contains(".action.") && last.length > 1 && last[0].isUpperCase() && last.any { it.isLowerCase() }) return null
        return s
    }

    /**
     * Abre o APK do ZLink no lugar (os apps do sistema podem ser lidos) e separa:
     *  - "listens": textos do manifesto (o que ele RECEBE: ações dos receivers, permissões);
     *  - "sends": textos do código com nome de fornecedor (o que ele ENVIA ou usa: ações, extras, propriedades).
     */
    fun scan(path: String): JSONObject {
        val o = JSONObject().put("path", path)
        try {
            java.util.zip.ZipFile(path).use { z ->
                z.getEntry("AndroidManifest.xml")?.let { e ->
                    val b = z.getInputStream(e).use { it.readBytes() }
                    // manifesto binário: os textos ficam em UTF-16
                    val txt = String(b, Charsets.UTF_16LE)
                    val m = dotted.findAll(txt).mapNotNull { clean(it.value) }.filter { it.contains(".action.") || it.contains("intent") || vendor.containsMatchIn(it) || it.matches(Regex(".*\\.[A-Z_]{4,}$")) }
                        .toSortedSet()
                    o.put("listens", JSONArray(m.take(120)))
                }
                val found = sortedSetOf<String>()
                z.entries().toList().filter { it.name.matches(Regex("classes\\d*\\.dex")) && it.size in 1..40_000_000 }.forEach { e ->
                    val b = z.getInputStream(e).use { it.readBytes() }
                    val txt = String(b, Charsets.ISO_8859_1)
                    dotted.findAll(txt).forEach { r -> val v = clean(r.value) ?: return@forEach; if (v.length < 90 && vendor.containsMatchIn(v)) found.add(v) }
                }
                o.put("sends", JSONArray(found.take(200)))
            }
        } catch (e: Exception) { o.put("error", (e.javaClass.simpleName + ": " + (e.message ?: "")).take(160)) }
        return o
    }

    /** Último relatório (texto), para abrir no celular em /relatorio. */
    @Volatile var lastReport: String = ""
}
