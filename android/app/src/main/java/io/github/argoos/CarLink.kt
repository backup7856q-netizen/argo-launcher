package io.github.argoos

import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

/**
 * CarLink (e parecidos: ZLink, Autokit, Carlinkit, CarPlay/Android Auto sem fio da central).
 *
 * O CarLink espelha o celular por Wi-Fi: o vídeo do CarPlay/Android Auto não traz texto, então o único
 * jeito de ler a música e a navegação fora dele é o que o próprio app de CarLink publica no Android
 * da central: sessão de mídia e notificações. Aqui fica:
 *  - quem é app de CarLink (pelo pacote ou pelo nome que aparece na central);
 *  - as últimas notificações que esses apps publicaram, com todos os textos, para o diagnóstico
 *    (assim dá para ver, no carro, o que o CarLink da central entrega e ajustar a leitura).
 */
object CarLink {
    private val words = listOf("carlink", "zlink", "autokit", "carlinkit", "carplay", "androidauto", "android auto",
        "phonelink", "easyconn", "carbit", "manstep", "tlink", "mirror", "cplay", "aalink", "smartlink", "boxlink")

    private val cache = HashMap<String, Boolean>()

    fun isLink(ctx: Context, pkg: String): Boolean = synchronized(cache) {
        cache.getOrPut(pkg) {
            val p = pkg.lowercase()
            if (p == ctx.packageName || p.startsWith("com.google.android.projection")) return@getOrPut false
            val label = try { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString().lowercase() }
                catch (_: Exception) { "" }
            words.any { p.contains(it.replace(" ", "")) || label.contains(it) }
        }
    }

    /** Apps de CarLink instalados que abrem pela tela (pacote e nome). */
    fun installed(ctx: Context): JSONArray {
        val pm = ctx.packageManager
        val a = JSONArray()
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .filter { isLink(ctx, it.first) }
            .forEach { a.put(JSONObject().put("pkg", it.first).put("label", it.second)) }
        return a
    }

    // ---------- diagnóstico ----------
    private val seen = ArrayDeque<JSONObject>()

    /** Guarda a notificação de um app de CarLink (só textos, cortados) para o diagnóstico. */
    fun record(pkg: String, ongoing: Boolean, category: String?, ex: Bundle?) {
        val o = JSONObject().put("pkg", pkg).put("t", System.currentTimeMillis()).put("ongoing", ongoing).put("cat", category ?: "")
        val f = JSONObject()
        ex?.keySet()?.forEach { k ->
            val v = try { @Suppress("DEPRECATION") ex.get(k) } catch (_: Exception) { null }
            when (v) {
                is CharSequence -> if (v.isNotBlank()) f.put(k, v.toString().take(160))
                is Array<*> -> if (v.isNotEmpty() && v[0] is CharSequence) f.put(k, v.joinToString(" | ").take(160))
                is Number, is Boolean -> f.put(k, v.toString())
                null -> {}
                else -> f.put(k, "(" + v.javaClass.simpleName + ")")
            }
        }
        o.put("extras", f)
        synchronized(seen) {
            seen.removeAll { it.optString("pkg") == pkg && it.optJSONObject("extras")?.toString() == f.toString() }
            seen.addFirst(o)
            while (seen.size > 8) seen.removeLast()
        }
    }

    private val bcs = ArrayDeque<JSONObject>()
    /** Guarda os broadcasts de música recebidos (ação e extras) para o diagnóstico. */
    fun recordBroadcast(action: String, ex: Bundle) {
        val f = JSONObject()
        ex.keySet().forEach { k -> val v = try { @Suppress("DEPRECATION") ex.get(k) } catch (_: Exception) { null }; if (v != null) f.put(k, v.toString().take(120)) }
        synchronized(bcs) { bcs.removeAll { it.optString("action") == action }; bcs.addFirst(JSONObject().put("action", action).put("t", System.currentTimeMillis()).put("extras", f)); while (bcs.size > 6) bcs.removeLast() }
    }
    fun broadcasts(): JSONArray = synchronized(bcs) { JSONArray().also { a -> bcs.forEach { a.put(it) } } }

    fun recorded(): JSONArray = synchronized(seen) { JSONArray().also { a -> seen.forEach { a.put(it) } } }
}
