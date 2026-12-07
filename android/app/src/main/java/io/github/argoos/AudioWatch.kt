package io.github.argoos

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * O que está tocando na central agora, pelo tipo de som (Android 8+), sem precisar saber o app:
 * música, voz do GPS, ligação, Siri/assistente, avisos. O ZLink pede o som da central com esses
 * tipos mesmo quando não conta o nome da música, então dá para saber "CarPlay tocando música" ou
 * "o GPS do iPhone está falando".
 */
object AudioWatch {
    private val hist = ArrayDeque<JSONObject>()
    private var last = ""
    private var cb: Any? = null

    private fun kind(u: Int): String = when (u) {
        AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME -> "música"
        AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE -> "voz do GPS"
        AudioAttributes.USAGE_VOICE_COMMUNICATION, AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING -> "ligação"
        AudioAttributes.USAGE_NOTIFICATION_RINGTONE -> "toque de chamada"
        AudioAttributes.USAGE_ASSISTANT -> "Siri/assistente"
        AudioAttributes.USAGE_NOTIFICATION, AudioAttributes.USAGE_NOTIFICATION_EVENT -> "notificação"
        AudioAttributes.USAGE_ALARM -> "alarme"
        AudioAttributes.USAGE_ASSISTANCE_SONIFICATION -> "som do sistema"
        else -> "outro ($u)"
    }

    private fun mode(m: Int) = when (m) {
        AudioManager.MODE_IN_CALL -> "em ligação"; AudioManager.MODE_IN_COMMUNICATION -> "em chamada de voz"
        AudioManager.MODE_RINGTONE -> "tocando chamada"; else -> "normal"
    }

    /** Começa a acompanhar as mudanças (guarda as últimas 12 para o diagnóstico). */
    fun start(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26 || cb != null) return
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        val c = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) = note(configs)
        }
        try { am.registerAudioPlaybackCallback(c, Handler(Looper.getMainLooper())); cb = c; note(am.activePlaybackConfigurations) } catch (_: Exception) {}
    }

    private fun note(configs: List<AudioPlaybackConfiguration>) {
        val now = configs.map { kind(it.audioAttributes.usage) }.distinct().sorted().joinToString(", ").ifEmpty { "silêncio" }
        if (now == last) return
        last = now
        synchronized(hist) { hist.addFirst(JSONObject().put("t", System.currentTimeMillis()).put("what", now)); while (hist.size > 12) hist.removeLast() }
        Bus.emit("audioNow", JSONObject().put("what", now))
    }

    /** Agora + histórico, para o teste da central. */
    fun snapshot(ctx: Context): JSONObject {
        val am = ctx.getSystemService(AudioManager::class.java)
        val o = JSONObject()
        if (am != null) {
            o.put("musicActive", am.isMusicActive).put("mode", mode(am.mode))
            if (Build.VERSION.SDK_INT >= 26) o.put("now", am.activePlaybackConfigurations.map { kind(it.audioAttributes.usage) }.distinct().joinToString(", ").ifEmpty { "silêncio" })
            else o.put("now", "Android antigo: só dá para saber se há música (" + am.isMusicActive + ")")
        }
        o.put("hist", JSONArray().also { a -> synchronized(hist) { hist.forEach { a.put(it) } } })
        return o
    }
}
