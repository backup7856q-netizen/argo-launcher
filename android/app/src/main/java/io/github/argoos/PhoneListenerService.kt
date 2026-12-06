package io.github.argoos

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Com o "Acesso a notificações" liberado, este serviço:
 *  - acompanha TODAS as sessões de mídia da central e escolhe a certa (a que está tocando,
 *    de preferência a do Bluetooth do celular, ou a fonte fixada pelo usuário);
 *  - aceita sessões que chegam pela notificação do app de música (algumas centrais só expõem assim);
 *  - repassa as notificações comuns para a tela.
 */
class PhoneListenerService : NotificationListenerService() {

    private var msm: MediaSessionManager? = null
    private val ctls = LinkedHashMap<MediaSession.Token, MediaController>()
    private val cbs = HashMap<MediaSession.Token, MediaController.Callback>()
    private var cur: MediaController? = null
    private var lastPlay = HashMap<MediaSession.Token, Long>()
    private var lastArtKey = ""
    private var lastArt: String? = null
    private val recent = HashMap<String, Long>()
    private var fallback: JSONObject? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> sync(list) }

    private fun component() = ComponentName(this, PhoneListenerService::class.java)

    override fun onListenerConnected() {
        instance = this
        msm = getSystemService(MediaSessionManager::class.java)
        try {
            msm?.addOnActiveSessionsChangedListener(sessionsListener, component())
            sync(msm?.getActiveSessions(component()))
        } catch (_: SecurityException) {
        }
        try { activeNotifications?.forEach { fromNotification(it) } } catch (_: Exception) {}
        Bus.emit("mediaAccess", JSONObject().put("ok", true))
    }

    override fun onListenerDisconnected() {
        try { msm?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Exception) {}
        ctls.keys.toList().forEach { drop(it) }
        cur = null
        if (instance === this) instance = null
    }

    // ---------- sessões ----------
    private fun add(c: MediaController) {
        val t = c.sessionToken
        if (ctls.containsKey(t)) return
        val cb = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(s: PlaybackState?) {
                if (s?.state == PlaybackState.STATE_PLAYING) lastPlay[t] = SystemClock.elapsedRealtime()
                choose()
            }
            override fun onMetadataChanged(m: MediaMetadata?) { if (cur?.sessionToken == t) publish() else choose() }
            override fun onSessionDestroyed() { drop(t); choose() }
        }
        try { c.registerCallback(cb) } catch (_: Exception) { return }
        ctls[t] = c; cbs[t] = cb
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) lastPlay[t] = SystemClock.elapsedRealtime()
    }

    private fun drop(t: MediaSession.Token) {
        cbs.remove(t)?.let { cb -> try { ctls[t]?.unregisterCallback(cb) } catch (_: Exception) {} }
        ctls.remove(t); lastPlay.remove(t)
        if (cur?.sessionToken == t) cur = null
    }

    private fun sync(list: List<MediaController>?) {
        val l = list ?: emptyList()
        val keep = l.map { it.sessionToken }.toSet()
        // sessões vindas de notificação ficam até serem destruídas
        l.forEach { add(it) }
        ctls.keys.filter { it !in keep && !fromNotif.contains(it) }.forEach { drop(it) }
        choose()
    }

    private val fromNotif = HashSet<MediaSession.Token>()

    private fun btLike(pkg: String) = pkg.contains("bluetooth", true) || pkg.contains(".bt", true) ||
        pkg.contains("a2dp", true) || pkg.contains("btmusic", true) || pkg.contains("avrcp", true)

    private fun choose() {
        val pinned = getSharedPreferences("argo", MODE_PRIVATE).getString("mediaSource", null)
        val all = ctls.values.toList()
        val best = all.firstOrNull { pinned != null && it.packageName == pinned }
            ?: all.filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                .sortedWith(compareByDescending<MediaController> { btLike(it.packageName) }
                    .thenByDescending { lastPlay[it.sessionToken] ?: 0L }).firstOrNull()
            ?: all.maxByOrNull { lastPlay[it.sessionToken] ?: 0L }?.takeIf { (lastPlay[it.sessionToken] ?: 0L) > 0 }
            ?: all.firstOrNull { btLike(it.packageName) }
            ?: all.firstOrNull()
        if (best?.sessionToken != cur?.sessionToken) { cur = best; lastArtKey = "" }
        publish()
    }

    fun sources(): JSONArray {
        val pinned = getSharedPreferences("argo", MODE_PRIVATE).getString("mediaSource", null)
        val a = JSONArray()
        for (c in ctls.values) {
            a.put(JSONObject().put("pkg", c.packageName).put("label", label(c.packageName))
                .put("playing", c.playbackState?.state == PlaybackState.STATE_PLAYING)
                .put("title", c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "")
                .put("current", c.sessionToken == cur?.sessionToken)
                .put("pinned", c.packageName == pinned))
        }
        return a
    }

    private fun label(pkg: String) = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    private fun publish() {
        val c = cur
        if (c == null) { Bus.emit("media", fallback ?: JSONObject().put("none", true)); return }
        val m = c.metadata
        val st = c.playbackState
        val o = JSONObject()
        o.put("title", m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: "")
        o.put("artist", m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: "")
        o.put("dur", (m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L) / 1000.0)
        var pos = st?.position ?: 0L
        if (st != null && st.state == PlaybackState.STATE_PLAYING && st.lastPositionUpdateTime > 0) {
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        o.put("pos", pos.coerceAtLeast(0L) / 1000.0)
        o.put("playing", st?.state == PlaybackState.STATE_PLAYING)
        o.put("app", c.packageName).put("src", label(c.packageName))
        val key = o.optString("title") + "|" + o.optString("artist")
        if (key != lastArtKey) {
            lastArtKey = key
            val bmp = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            lastArt = bmp?.let { toDataUri(it) }
        }
        lastArt?.let { o.put("art", it) }
        Bus.emit("media", o)
    }

    private fun toDataUri(b: Bitmap): String {
        val s = 240f / maxOf(b.width, b.height)
        val sc = if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true) else b
        val out = ByteArrayOutputStream()
        sc.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    // ---------- notificações ----------
    /** Notificação de player (estilo mídia): pega a sessão dela ou, sem sessão, título/artista. */
    private fun fromNotification(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        val ex = n.extras ?: return false
        val tok: MediaSession.Token? = if (Build.VERSION.SDK_INT >= 33)
            ex.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        else @Suppress("DEPRECATION") ex.getParcelable(Notification.EXTRA_MEDIA_SESSION)
        if (tok != null) {
            if (!ctls.containsKey(tok)) {
                try { add(MediaController(this, tok)); fromNotif.add(tok); choose() } catch (_: Exception) {}
            }
            return true
        }
        if (n.category == Notification.CATEGORY_TRANSPORT) {
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return true
            val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            fallback = JSONObject().put("title", title).put("artist", text).put("dur", 0).put("pos", 0)
                .put("playing", true).put("app", sbn.packageName).put("src", label(sbn.packageName))
            if (cur == null) publish()
            return true
        }
        return false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        if (fromNotification(sbn)) return
        if (sbn.isOngoing) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category == Notification.CATEGORY_PROGRESS || n.category == Notification.CATEGORY_SERVICE) return
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
        val key = sbn.packageName + title + text
        val now = SystemClock.elapsedRealtime()
        if ((recent[key] ?: 0L) > now - 3000) return
        recent[key] = now
        if (recent.size > 50) recent.clear()
        Bus.emit("notif", JSONObject().put("pkg", sbn.packageName).put("app", label(sbn.packageName)).put("title", title).put("text", text))
    }

    companion object {
        @Volatile var instance: PhoneListenerService? = null

        fun sources(): String = instance?.sources()?.toString() ?: "[]"

        fun pin(ctx: Context, pkg: String?) {
            ctx.getSharedPreferences("argo", Context.MODE_PRIVATE).edit().putString("mediaSource", pkg).apply()
            instance?.choose()
        }

        /** play/pausa/próxima/anterior na fonte escolhida. Sem sessão, manda tecla de mídia. */
        fun command(ctx: Context, cmd: String) {
            val c = instance?.cur
            if (c != null) {
                val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
                val actions = c.playbackState?.actions ?: 0L
                val need = when (cmd) {
                    "next" -> PlaybackState.ACTION_SKIP_TO_NEXT
                    "prev" -> PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    else -> if (playing) PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE
                            else PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE
                }
                if (actions and need != 0L) {
                    val t = c.transportControls
                    when (cmd) {
                        "playpause" -> if (playing) t.pause() else t.play()
                        "next" -> t.skipToNext()
                        "prev" -> t.skipToPrevious()
                    }
                } else {
                    // App de Bluetooth que não declara as ações: manda a tecla de mídia direto para a sessão.
                    val code = keyFor(cmd, playing)
                    c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                }
                return
            }
            val am = ctx.getSystemService(AudioManager::class.java)
            val code = keyFor(cmd, am.isMusicActive)
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }

        private fun keyFor(cmd: String, playing: Boolean) = when (cmd) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> if (playing) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY
        }
    }
}
