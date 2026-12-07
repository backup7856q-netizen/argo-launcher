package io.github.argoos

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * Dirigir = ZLink (CarPlay) em tela cheia, com um botão flutuante da Argo OS por cima para voltar.
 *
 * O Android não deixa um app comum mostrar outro app dentro dele, então o ZLink abre em tela cheia
 * (ele é o único vídeo rodando, sem pesar a central) e a Argo OS desenha só um botão pequeno por cima,
 * que volta para o Início. Ao ligar a central a Argo OS abre e, logo depois, abre o ZLink sozinha.
 */
object Projection {
    private val main = Handler(Looper.getMainLooper())
    private var bubble: View? = null
    /** A Argo OS abriu o app de projeção e o botão deve aparecer quando ela sair da frente. */
    @Volatile var armed = false

    private fun prefs(c: Context) = c.getSharedPreferences("argo", Context.MODE_PRIVATE)

    /** App que o Dirigir abre: o escolhido, ou o primeiro ZLink/CarLink instalado. */
    fun pkg(c: Context): String? {
        val pm = c.packageManager
        prefs(c).getString("drivePkg", null)?.let { if (pm.getLaunchIntentForPackage(it) != null) return it }
        val list = try { CarLink.installed(c) } catch (_: Exception) { null } ?: return null
        val all = (0 until list.length()).map { list.getJSONObject(it).getString("pkg") }
        return all.firstOrNull { it.contains("zjinnova") || it.contains("zlink") } ?: all.firstOrNull()
    }

    /** O Dirigir abre o ZLink (padrão quando há um instalado) ou o mapa da própria Argo OS. */
    fun driveIsLink(c: Context) = prefs(c).getBoolean("driveLink", true) && pkg(c) != null
    fun setDriveLink(c: Context, on: Boolean) = prefs(c).edit().putBoolean("driveLink", on).apply()

    fun setPkg(c: Context, p: String?) = prefs(c).edit().putString("drivePkg", p).apply()
    fun onBoot(c: Context) = prefs(c).getBoolean("driveOnBoot", true)
    fun setOnBoot(c: Context, on: Boolean) = prefs(c).edit().putBoolean("driveOnBoot", on).apply()

    /** Abre o ZLink em tela cheia; o botão de voltar aparece quando a Argo OS sai da frente. */
    private var bootOpenAt = 0L

    /** [fromBoot]: ao ligar/acordar a central; só uma vez por minuto, mesmo com vários avisos de "ligou". */
    fun open(c: Context, fromBoot: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        if (fromBoot && now - bootOpenAt < 60_000) return armed
        val p = pkg(c) ?: return false
        val i = c.packageManager.getLaunchIntentForPackage(p) ?: return false
        armed = true
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { armed = false; return false }
        if (fromBoot) bootOpenAt = now
        // a Argo OS pode nem estar na frente (abriu direto ao ligar): mostra o botão de voltar mesmo assim
        if (!AutoOpen.foreground) main.postDelayed({ if (armed && !AutoOpen.foreground) show(c.applicationContext) }, 1500)
        return true
    }

    /** Chamado quando a Argo OS sai da frente. */
    fun onArgoHidden(c: Context) { if (armed) main.postDelayed({ if (armed) show(c.applicationContext) }, 600) }

    /** Chamado quando a Argo OS volta para a frente. */
    fun onArgoShown() { armed = false; hide() }

    @SuppressLint("ClickableViewAccessibility")
    private fun show(c: Context) {
        if (bubble != null || !AutoOpen.canOverlay(c)) return
        val wm = c.getSystemService(WindowManager::class.java) ?: return
        val d = c.resources.displayMetrics.density
        val size = (58 * d).toInt()
        val sp = prefs(c)
        val lp = WindowManager.LayoutParams(size, size,
            if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = sp.getInt("bubX", (12 * d).toInt()); y = sp.getInt("bubY", (c.resources.displayMetrics.heightPixels - size) / 2)
        }
        val v = TextView(c).apply {
            text = "A"; textSize = 24f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xE6E3262F.toInt()); setStroke((2 * d).toInt(), 0x66FFFFFF) }
            elevation = 6 * d
            contentDescription = "Voltar para a Argo OS"
        }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false; v.alpha = 0.8f }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (moved || dx * dx + dy * dy > 100 * d) { moved = true; lp.x = ox + dx.toInt(); lp.y = oy + dy.toInt(); try { wm.updateViewLayout(v, lp) } catch (_: Exception) {} }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 1f
                    if (moved) sp.edit().putInt("bubX", lp.x).putInt("bubY", lp.y).apply()
                    else if (e.action == MotionEvent.ACTION_UP) { hide(); armed = false; AutoOpen.launch(c, force = true) }
                }
            }
            true
        }
        try { wm.addView(v, lp); bubble = v } catch (_: Exception) {}
    }

    private fun hide() {
        val v = bubble ?: return
        bubble = null
        try { v.context.getSystemService(WindowManager::class.java)?.removeView(v) } catch (_: Exception) {}
    }
}
