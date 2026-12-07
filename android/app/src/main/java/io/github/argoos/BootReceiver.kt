package io.github.argoos

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/**
 * Abre a Argo OS sozinha quando a central liga (boot ou "ACC on" de algumas centrais) e, pelo
 * [PhoneListenerService], quando ela acorda do modo de espera. Espera uns segundos para o launcher
 * de fábrica terminar de abrir e não "roubar" a tela depois.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) return  // só acorda o app depois de atualizar
        if (!AutoOpen.enabled(c)) return
        val p = goAsync()
        val h = Handler(Looper.getMainLooper())
        // O ZLink abre primeiro, logo ao ligar, para já ir conectando o iPhone; a Argo OS fica atrás.
        h.postDelayed({ AutoOpen.wake(c) }, 1200)
        h.postDelayed({ AutoOpen.launch(c, boot = true) }, 4000)
        h.postDelayed({ AutoOpen.launch(c, boot = true); p.finish() }, 9000)
    }
}

object AutoOpen {
    private const val PREF = "autoOpen"

    fun enabled(c: Context) = c.getSharedPreferences("argo", Context.MODE_PRIVATE).getBoolean(PREF, true)
    fun set(c: Context, on: Boolean) = c.getSharedPreferences("argo", Context.MODE_PRIVATE).edit().putBoolean(PREF, on).apply()

    /** Android 10+ só deixa abrir uma tela "do nada" se o app puder sobrepor outros apps. */
    fun canOverlay(c: Context) = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c)

    @Volatile var foreground = false

    /** [boot]: veio de ligar/acordar a central (pode abrir o ZLink em seguida); [force]: o botão flutuante pediu. */
    fun launch(c: Context, boot: Boolean = false, force: Boolean = false) {
        if (foreground) return
        // a Argo OS já abriu o ZLink depois de ligar: não cobre ele com a segunda tentativa
        if (!force && Projection.armed) return
        try {
            c.startActivity(Intent(c, MainActivity::class.java).putExtra("boot", boot)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        } catch (_: Exception) {}
    }

    /** Ligou/acordou a central: abre o ZLink direto (se o Dirigir for o ZLink), senão a Argo OS. */
    fun wake(c: Context) {
        if (Projection.driveIsLink(c) && Projection.onBoot(c) && Projection.open(c, fromBoot = true)) return
        launch(c, boot = true)
    }

    // ---------- tela inicial ----------
    private fun alias(c: Context) = ComponentName(c, "${c.packageName}.HomeAlias")

    fun homeEnabled(c: Context) =
        c.packageManager.getComponentEnabledSetting(alias(c)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun setHome(c: Context, on: Boolean) {
        c.packageManager.setComponentEnabledSetting(alias(c),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP)
    }
}
