package io.github.ceratoos

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import android.view.KeyEvent
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Com o "Acesso a notificações" liberado, este serviço:
 *  - lê a música que toca (Spotify do celular via Bluetooth/AVRCP aparece como sessão de mídia);
 *  - repassa as notificações que chegam na central para a tela.
 */
class PhoneListenerService : NotificationListenerService() {

    private var msm: MediaSessionManager? = null
    private var ctl: MediaController? = null
    private var lastArtKey = ""
    private var lastArt: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val recent = HashMap<String, Long>()

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list) }

    private val cb = object : MediaController.Callback() {
        override fun onMetadataChanged(m: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(s: PlaybackState?) = publish()
        override fun onSessionDestroyed() {
            ctl = null
            msm?.let { pick(it.getActiveSessions(component())) }
        }
    }

    private fun component() = ComponentName(this, PhoneListenerService::class.java)

    override fun onListenerConnected() {
        instance = this
        msm = getSystemService(MediaSessionManager::class.java)
        try {
            msm?.addOnActiveSessionsChangedListener(sessionsListener, component())
            pick(msm?.getActiveSessions(component()))
        } catch (_: SecurityException) {
        }
    }

    override fun onListenerDisconnected() {
        try { msm?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Exception) {}
        ctl?.unregisterCallback(cb)
        ctl = null
        if (instance === this) instance = null
    }

    private fun pick(list: List<MediaController>?) {
        val best = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list?.firstOrNull()
        if (best?.sessionToken == ctl?.sessionToken) return
        ctl?.unregisterCallback(cb)
        ctl = best
        best?.registerCallback(cb)
        publish()
    }

    private fun publish() {
        val c = ctl ?: return
        val m = c.metadata
        val st = c.playbackState
        val o = JSONObject()
        o.put("title", m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "")
        o.put("artist", m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: "")
        o.put("album", m?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: "")
        o.put("dur", (m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) / 1000.0)
        var pos = st?.position ?: 0L
        if (st != null && st.state == PlaybackState.STATE_PLAYING && st.lastPositionUpdateTime > 0) {
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        o.put("pos", pos / 1000.0)
        o.put("playing", st?.state == PlaybackState.STATE_PLAYING)
        o.put("app", c.packageName)
        val key = o.optString("title") + "|" + o.optString("artist")
        if (key != lastArtKey) { lastArtKey = key; lastArt = null }
        if (lastArt == null) {
            // 1) capa que veio pelo Bluetooth (pode chegar depois do nome da música)
            val bmp = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            // 2) capa buscada na internet pelo nome da música
                ?: Covers.cached(key)
            if (bmp != null) lastArt = toDataUri(bmp)
            else if (!Covers.tried(key)) Covers.fetch(o.optString("title"), o.optString("artist"), o.optString("album")) { got ->
                if (got != null) handler.post { if (lastArtKey == key) publish() }
            }
        }
        lastArt?.let { o.put("art", it) }
        Bus.emit("media", o)
    }

    private fun toDataUri(b: Bitmap): String {
        val s = 320f / maxOf(b.width, b.height)
        val sc = if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true) else b
        val out = ByteArrayOutputStream()
        sc.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category == Notification.CATEGORY_TRANSPORT || n.category == Notification.CATEGORY_PROGRESS) return
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
        val key = sbn.packageName + title + text
        val now = SystemClock.elapsedRealtime()
        if ((recent[key] ?: 0L) > now - 3000) return
        recent[key] = now
        if (recent.size > 50) recent.clear()
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) { sbn.packageName }
        Bus.emit("notif", JSONObject().put("pkg", sbn.packageName).put("app", label).put("title", title).put("text", text))
    }

    companion object {
        @Volatile var instance: PhoneListenerService? = null

        /** play/pausa/próxima/anterior. Sem sessão ativa, manda tecla de mídia (o Bluetooth repassa ao celular). */
        fun command(ctx: Context, cmd: String) {
            val c = instance?.ctl
            if (c != null) {
                val t = c.transportControls
                when (cmd) {
                    "playpause" -> if (c.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
                    "next" -> t.skipToNext()
                    "prev" -> t.skipToPrevious()
                }
                return
            }
            val code = when (cmd) {
                "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
            val am = ctx.getSystemService(AudioManager::class.java)
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
    }
}
