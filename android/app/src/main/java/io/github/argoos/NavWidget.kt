package io.github.argoos

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Navegação do iPhone pelo widget "CarPlay navigation" do CarLink/DiPlay.
 *
 * O CarLink recebe do iPhone a próxima manobra do Apple Maps (seta, distância, rua, chegada) e a
 * publica num widget comum do Android, feito para launchers. O Argo OS hospeda esse widget fora da
 * tela, lê os textos e a seta a cada atualização e manda para a página como "phoneNav", o mesmo
 * evento da navegação vinda por notificação. Nenhum código do CarLink é usado: só a API de widgets.
 *
 * Para hospedar widgets o Android pede uma vez a permissão do dono ("Permitir que o Argo OS crie
 * widgets"). Em centrais sem essa tela: adb shell appwidget grantbind --package io.github.argoos --user 0
 */
object NavWidget {
    private const val HOST_ID = 0x41524730
    const val REQ_BIND = 4730
    private const val KEY = "navWidgetId"
    private const val PENDING = "navWidgetPending"

    private val main = Handler(Looper.getMainLooper())
    private var host: AppWidgetHost? = null
    private var view: AppWidgetHostView? = null
    private var res: Resources? = null
    private var pkg = ""
    private var arrows: List<Pair<String, Bitmap>>? = null

    /** Último estado lido (JSON da rota, ou null sem rota) e os textos crus, para o diagnóstico. */
    @Volatile var lastNav: String? = null
    @Volatile var raw: JSONObject? = null
    @Volatile var error: String? = null

    /** O widget de navegação do CarLink/DiPlay instalado, se houver. */
    fun provider(ctx: Context): AppWidgetProviderInfo? = try {
        AppWidgetManager.getInstance(ctx).installedProviders.firstOrNull {
            it.provider.className.endsWith(".NavigationWidget") &&
                (it.provider.className.contains("xcertplay") || it.provider.packageName.contains("carlink") || it.provider.packageName.contains("diplay"))
        }
    } catch (_: Exception) { null }

    /** "none" (sem CarLink com widget), "off", "on" ou "wait" (ligado, ainda sem dados). */
    fun state(ctx: Context): String {
        if (provider(ctx) == null) return "none"
        if (view == null) return "off"
        return if (raw == null) "wait" else "on"
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("argo", Context.MODE_PRIVATE)

    private fun host(ctx: Context): AppWidgetHost = host ?: object : AppWidgetHost(ctx.applicationContext, HOST_ID) {
        override fun onCreateView(c: Context, id: Int, info: AppWidgetProviderInfo?): AppWidgetHostView = Reader(c)
    }.also { host = it }

    /** Na abertura do app: volta a ler o widget se ele já foi ligado antes. */
    fun start(act: Activity) {
        val id = prefs(act).getInt(KEY, -1)
        if (id < 0) return
        val info = AppWidgetManager.getInstance(act).getAppWidgetInfo(id)
        if (info == null) { prefs(act).edit().remove(KEY).apply(); return }
        attach(act, id, info)
    }

    /** Liga: reserva um widget e pede a permissão de hospedar (uma vez). */
    fun connect(act: Activity): String {
        val p = provider(act) ?: return "none"
        if (view != null) return "on"
        val h = host(act)
        val id = h.allocateAppWidgetId()
        val ok = try { AppWidgetManager.getInstance(act).bindAppWidgetIdIfAllowed(id, p.provider) } catch (_: Exception) { false }
        if (ok) { done(act, id, p); return "on" }
        prefs(act).edit().putInt(PENDING, id).apply()
        return try {
            act.startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, p.provider), REQ_BIND)
            "ask"
        } catch (e: Exception) {
            h.deleteAppWidgetId(id); prefs(act).edit().remove(PENDING).apply()
            error = "a central não tem a tela de permissão de widgets"; "noask"
        }
    }

    /** Resposta da tela de permissão. */
    fun onResult(act: Activity, ok: Boolean) {
        val id = prefs(act).getInt(PENDING, -1)
        prefs(act).edit().remove(PENDING).apply()
        if (id < 0) return
        val info = if (ok) AppWidgetManager.getInstance(act).getAppWidgetInfo(id) else null
        if (info == null) { host(act).deleteAppWidgetId(id); error = "permissão de widget negada"; emit(); return }
        done(act, id, info)
    }

    private fun done(act: Activity, id: Int, info: AppWidgetProviderInfo) {
        prefs(act).edit().putInt(KEY, id).apply()
        error = null
        attach(act, id, info)
    }

    private fun attach(act: Activity, id: Int, info: AppWidgetProviderInfo) {
        try {
            val h = host(act)
            pkg = info.provider.packageName
            res = act.packageManager.getResourcesForApplication(pkg)
            arrows = null
            view = h.createView(act.applicationContext, id, info)
            // tamanho do widget (4×2) só para o texto não ser cortado; ele nunca é mostrado
            view?.let { v -> v.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(260, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 600, 260) }
            h.startListening()
            main.postDelayed({ read() }, 400)
        } catch (e: Exception) { error = "widget: " + e.message; view = null }
    }

    /** Desliga e devolve o widget. */
    fun stop(ctx: Context) {
        val id = prefs(ctx).getInt(KEY, -1)
        try { host?.stopListening() } catch (_: Exception) {}
        if (id >= 0) try { host(ctx).deleteAppWidgetId(id) } catch (_: Exception) {}
        prefs(ctx).edit().remove(KEY).apply()
        view = null; raw = null
        if (lastNav != null) { lastNav = null; Bus.emit("phoneNav", JSONObject().put("none", true).put("widget", true)) }
    }

    fun destroy() { try { host?.stopListening() } catch (_: Exception) {} }

    private class Reader(c: Context) : AppWidgetHostView(c) {
        override fun updateAppWidget(remoteViews: RemoteViews?) {
            super.updateAppWidget(remoteViews)
            main.removeCallbacks(readR); main.postDelayed(readR, 60)
        }
    }
    private val readR = Runnable { read() }

    private fun name(v: View): String = try { if (v.id != View.NO_ID) res?.getResourceEntryName(v.id) ?: "" else "" } catch (_: Exception) { "" }

    private fun read() {
        val v = view ?: return
        val t = HashMap<String, String>()
        var arrow: Drawable? = null
        fun walk(x: View) {
            val n = name(x)
            if (x is TextView && n.isNotEmpty()) t[n] = if (x.visibility == View.VISIBLE) x.text?.toString()?.trim() ?: "" else ""
            if (x is ImageView && n == "widget_arrow") arrow = x.drawable
            if (x is ViewGroup) for (i in 0 until x.childCount) walk(x.getChildAt(i))
        }
        try { walk(v) } catch (_: Exception) { return }
        val dist = t["widget_distance"] ?: ""
        val road = t["widget_road"] ?: ""
        val eta = t["widget_eta"] ?: ""
        raw = JSONObject().put("pkg", pkg).put("distance", dist).put("road", road).put("eta", eta).put("song", t["widget_song"] ?: "")
        // sem rota o widget escreve "CarPlay"/"DiPlay" no lugar da distância
        val route = dist.any { it.isDigit() }
        if (!route) { if (lastNav != null) { lastNav = null; Bus.emit("phoneNav", JSONObject().put("none", true).put("widget", true)) }; return }
        val o = JSONObject().put("app", pkg).put("src", "CarLink").put("link", true).put("widget", true)
            .put("title", dist).put("text", road).put("sub", eta)
        // outros textos do widget (o destino final costuma vir num deles)
        val more = t.filterKeys { it !in setOf("widget_distance", "widget_road", "widget_eta", "widget_song") }.values.filter { it.isNotEmpty() }
        if (more.isNotEmpty()) o.put("more", more.joinToString("\n"))
        arrow?.let { d -> bmp(d, 96)?.let { b -> o.put("icon", "data:image/png;base64," + png(b)); turn(b)?.let { o.put("turn", it) } } }
        val js = o.toString()
        if (js != lastNav) { lastNav = js; Bus.emit("phoneNav", o) }
    }

    private fun emit() = Bus.emit("navWidget", JSONObject().put("error", error ?: ""))

    private fun bmp(d: Drawable, s: Int): Bitmap? = try {
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val old = d.copyBounds(); d.setBounds(0, 0, s, s); d.draw(c); d.bounds = old; b
    } catch (_: Exception) { null }

    private fun png(b: Bitmap): String {
        val out = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG, 100, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** Qual seta é: compara com as setas do próprio CarLink (ic_maneuver_*), desenhadas no mesmo tamanho. */
    private fun turn(b: Bitmap): String? {
        val r = res ?: return null
        val list = arrows ?: listOf("left", "right", "sharp_left", "sharp_right", "slight_left", "slight_right",
            "u_turn_left", "u_turn_right", "roundabout", "destination", "straight").mapNotNull { k ->
            val id = r.getIdentifier("ic_maneuver_$k", "drawable", pkg)
            if (id == 0) null else try { @Suppress("DEPRECATION") r.getDrawable(id, null)?.let { d -> bmp(d, 96)?.let { k to it.extractAlpha() } } } catch (_: Exception) { null }
        }.also { arrows = it }
        val a = b.extractAlpha()
        return list.firstOrNull { it.second.sameAs(a) }?.first
    }
}
