package io.github.argoos

import android.app.Notification
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ligações do celular (Bluetooth da central): o app de telefone da central posta uma notificação
 * de chamada; daqui sai um card na tela do Argo com o nome e os botões da própria notificação
 * (atender, recusar, desligar).
 */
object Calls {
    private var key: String? = null
    private var acts: Array<Notification.Action> = emptyArray()
    private val pkgHint = Regex("(?i)bt|bluetooth|dialer|phone|telecom|incall|call|fyt|syu|mtc")
    private val actHint = Regex("(?i)atender|answer|accept|recusar|rejeitar|decline|reject|desligar|encerrar|hang|end")

    private fun isCall(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        if (n.category == Notification.CATEGORY_CALL) return true
        if (!pkgHint.containsMatchIn(sbn.packageName)) return false
        return n.actions?.any { actHint.containsMatchIn(it.title?.toString() ?: "") } == true
    }

    /** true se era uma notificação de ligação (já tratada). */
    fun posted(sbn: StatusBarNotification): Boolean {
        if (!isCall(sbn)) return false
        val n = sbn.notification
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        acts = n.actions ?: emptyArray()
        key = sbn.key
        val names = JSONArray()
        for (a in acts) names.put(a.title?.toString() ?: "")
        val ringing = acts.any { Regex("(?i)atender|answer|accept").containsMatchIn(it.title?.toString() ?: "") }
        Bus.emit("call", JSONObject().put("state", if (ringing) "ringing" else "active")
            .put("title", title).put("text", text).put("acts", names))
        return true
    }

    fun removed(sbn: StatusBarNotification) {
        if (sbn.key != key) return
        key = null; acts = emptyArray()
        Bus.emit("call", JSONObject().put("state", "end"))
    }

    fun act(i: Int) {
        try { acts.getOrNull(i)?.actionIntent?.send() } catch (_: Exception) {}
    }

    // ---- bateria do celular (as centrais que recebem o nível pelo Bluetooth/HFP) ----
    private var batReg = false
    private fun level(d: BluetoothDevice): Int = try {
        (d.javaClass.getMethod("getBatteryLevel").invoke(d) as Int)
    } catch (_: Throwable) { -1 }
    private fun connected(d: BluetoothDevice): Boolean = try {
        d.javaClass.getMethod("isConnected").invoke(d) as Boolean
    } catch (_: Throwable) { false }

    /** {"name":..,"lvl":0..100} do celular conectado, ou {} */
    fun battery(c: Context): JSONObject {
        val o = JSONObject()
        try {
            if (Build.VERSION.SDK_INT >= 31 && c.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != android.content.pm.PackageManager.PERMISSION_GRANTED) return o
            @Suppress("DEPRECATION")
            val ad = BluetoothAdapter.getDefaultAdapter() ?: return o
            for (d in ad.bondedDevices ?: emptySet()) {
                if (!connected(d)) continue
                val l = level(d)
                if (l >= 0) { o.put("name", d.name ?: "").put("lvl", l); break }
            }
        } catch (_: Throwable) {}
        return o
    }

    fun watchBattery(c: Context) {
        if (batReg) return
        batReg = true
        try {
            val f = IntentFilter("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED")
            val r = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, i: Intent) {
                    val l = i.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1)
                    if (l >= 0) Bus.emit("btbat", JSONObject().put("lvl", l))
                }
            }
            if (Build.VERSION.SDK_INT >= 33) c.applicationContext.registerReceiver(r, f, Context.RECEIVER_EXPORTED)
            else c.applicationContext.registerReceiver(r, f)
        } catch (_: Throwable) {}
    }
}
