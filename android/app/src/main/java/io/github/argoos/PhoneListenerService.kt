package io.github.argoos

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Com o "Acesso a notificações" liberado, este serviço:
 *  - acompanha TODAS as sessões de mídia da central e escolhe a certa (fonte fixada pelo usuário;
 *    senão a que está tocando, com preferência para o Spotify e para o Bluetooth do celular);
 *  - pega sessões também pela notificação do app de música (algumas centrais só expõem assim) e usa
 *    o título, o texto e a imagem dessa notificação quando a sessão vem sem dados;
 *  - acha a capa: imagem da sessão, URI da sessão, imagem da notificação ou busca na internet;
 *  - repassa as notificações comuns para a tela.
 *
 * Tudo aqui roda na thread principal (callbacks do Android e comandos da tela via runOnUiThread).
 * A lista de fontes fica pronta em [srcJson] para a tela ler de qualquer thread.
 */
class PhoneListenerService : NotificationListenerService() {

    private var msm: MediaSessionManager? = null
    private val ctls = LinkedHashMap<MediaSession.Token, MediaController>()
    private val cbs = HashMap<MediaSession.Token, MediaController.Callback>()
    private val fromNotif = HashSet<MediaSession.Token>()
    private var cur: MediaController? = null
    private val lastPlay = HashMap<MediaSession.Token, Long>()
    private var lastArtKey = ""
    private var lastArt: String? = null
    private val recent = HashMap<String, Long>()
    private var fallback: JSONObject? = null
    val handler = Handler(Looper.getMainLooper())

    /** Última notificação de player de cada app: título, texto e imagem grande. */
    private class NInfo(val title: String, val text: String, val sub: String, val art: Bitmap?)
    private val nInfo = HashMap<String, NInfo>()

    /** Música avisada por broadcast (padrão "metachanged" que players e apps de central mandam para o painel/MCU). */
    private var bc: JSONObject? = null
    private var bcT = 0L
    /** CarPlay/CarLink conectado (app de CarLink com notificação fixa ou sessão de mídia). */
    private var linkOn: String? = null
    /** Última publicação veio do broadcast ou do CarPlay sem sessão: os botões vão como teclas de mídia. */
    private var altMode = false

    private val bcReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val ex = i.extras ?: return
            CarLink.recordBroadcast(i.action ?: "", ex)
            if (i.action in STATUS_ACTIONS) { zlinkStatus(i.action ?: "", ex.get("status")?.toString()); return }
            fun str(vararg k: String) = k.firstNotNullOfOrNull { key -> ex.get(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() && it != "null" } } ?: ""
            val title = str("track", "title", "TRACK", "TITLE", "name", "songName", "song")
            val old = bc
            if (title.isEmpty() && old == null) return
            val o = old?.let { JSONObject(it.toString()) } ?: JSONObject()
            if (title.isNotEmpty()) {
                if (o.optString("title") != title) { o.remove("dur"); o.remove("pos") }
                o.put("title", title).put("artist", str("artist", "ARTIST", "singer", "artistName")).put("album", str("album", "ALBUM", "albumName"))
            }
            val pl = ex.get("playing") ?: ex.get("isPlaying") ?: ex.get("playstate") ?: ex.get("state")
            if (pl is Boolean) o.put("playing", pl) else if (pl is Number) o.put("playing", pl.toInt() == 1 || pl.toInt() == 3)
            (ex.get("duration") as? Number)?.toLong()?.let { if (it > 0) o.put("dur", if (it > 36000) it / 1000.0 else it.toDouble()) }
            (ex.get("position") as? Number)?.toLong()?.let { o.put("pos", if (it > 36000 || o.optDouble("dur", 0.0) > 0 && it > o.optDouble("dur") * 2) it / 1000.0 else it.toDouble()) }
            val act = i.action ?: ""
            o.put("app", act.substringBeforeLast('.')).put("src", srcName(act))
            bc = o; bcT = SystemClock.elapsedRealtime()
            publish()
        }
    }

    /** Tela apagada por mais de 20 s (carro desligado, central em espera) e acesa de novo: volta para a Argo OS. */
    private var offAt = 0L
    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> offAt = SystemClock.elapsedRealtime()
                else -> if (offAt > 0 && SystemClock.elapsedRealtime() - offAt > 20_000 && AutoOpen.enabled(c)) {
                    offAt = 0
                    handler.postDelayed({ AutoOpen.wake(applicationContext) }, 1200)
                }
            }
        }
    }

    private fun srcName(action: String): String {
        val p = action.substringBeforeLast('.')
        val pkg = listOf(p, p.substringBeforeLast('.')).firstOrNull { try { packageManager.getApplicationInfo(it, 0); true } catch (_: Exception) { false } }
        return when {
            pkg != null && linkLike(pkg) -> "CarPlay"
            pkg != null -> label(pkg)
            linkOn != null -> "CarPlay"
            else -> "Player da central"
        }
    }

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
        try { activeNotifications?.forEach { fromNotification(it) || navFrom(it) } } catch (_: Exception) {}
        try {
            val f = IntentFilter(); BC_ACTIONS.forEach { f.addAction(it) }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(bcReceiver, f, Context.RECEIVER_EXPORTED) else registerReceiver(bcReceiver, f)
        } catch (_: Exception) {}
        try {
            val f = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT) }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(wakeReceiver, f, Context.RECEIVER_EXPORTED) else registerReceiver(wakeReceiver, f)
        } catch (_: Exception) {}
        checkLink()
        Bus.emit("mediaAccess", JSONObject().put("ok", true).put("connected", true))
        choose()
    }

    override fun onListenerDisconnected() {
        try { msm?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Exception) {}
        try { unregisterReceiver(bcReceiver) } catch (_: Exception) {}
        try { unregisterReceiver(wakeReceiver) } catch (_: Exception) {}
        handler.removeCallbacks(linkTick)
        ctls.keys.toList().forEach { drop(it) }
        cur = null
        srcJson = "[]"
        if (instance === this) instance = null
        Bus.emit("mediaAccess", JSONObject().put("ok", true).put("connected", false))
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
        try { c.registerCallback(cb, handler) } catch (_: Exception) { return }
        ctls[t] = c; cbs[t] = cb
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) lastPlay[t] = SystemClock.elapsedRealtime()
    }

    private fun drop(t: MediaSession.Token) {
        cbs.remove(t)?.let { cb -> try { ctls[t]?.unregisterCallback(cb) } catch (_: Exception) {} }
        ctls.remove(t); lastPlay.remove(t); fromNotif.remove(t)
        if (cur?.sessionToken == t) cur = null
    }

    private fun sync(list: List<MediaController>?) {
        val l = list ?: emptyList()
        val keep = l.map { it.sessionToken }.toSet()
        l.forEach { add(it) }
        // sessões vindas de notificação ficam até serem destruídas
        ctls.keys.filter { it !in keep && it !in fromNotif }.forEach { drop(it) }
        choose()
        checkLink()
    }

    private fun btLike(pkg: String) = pkg.contains("bluetooth", true) || pkg.contains(".bt", true) ||
        pkg.contains("a2dp", true) || pkg.contains("btmusic", true) || pkg.contains("avrcp", true)

    /** App de CarLink (CarPlay/Android Auto sem fio): quando está ativo, é a música do celular. */
    private fun linkLike(pkg: String) = CarLink.isLink(this, pkg)

    private fun active(c: MediaController) = c.playbackState?.state.let {
        it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING || it == PlaybackState.STATE_CONNECTING
    }

    private fun hasTitle(c: MediaController) = !c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() ||
        !nInfo[c.packageName]?.title.isNullOrBlank()

    private fun choose() {
        val pinned = getSharedPreferences("argo", MODE_PRIVATE).getString("mediaSource", null)
        val all = ctls.values.toList()
        val best = all.firstOrNull { pinned != null && it.packageName == pinned }
            ?: all.filter { active(it) }
                .sortedWith(compareByDescending<MediaController> { hasTitle(it) }
                    .thenByDescending { it.packageName == SPOTIFY }
                    .thenByDescending { btLike(it.packageName) }
                    .thenByDescending { linkLike(it.packageName) }
                    .thenByDescending { lastPlay[it.sessionToken] ?: 0L }).firstOrNull()
            ?: all.maxByOrNull { lastPlay[it.sessionToken] ?: 0L }?.takeIf { (lastPlay[it.sessionToken] ?: 0L) > 0 }
            ?: all.firstOrNull { it.packageName == SPOTIFY && hasTitle(it) }
            ?: all.firstOrNull { btLike(it.packageName) && hasTitle(it) }
            ?: all.firstOrNull { linkLike(it.packageName) && hasTitle(it) }
            ?: all.firstOrNull { hasTitle(it) }
            ?: all.firstOrNull()
        if (best?.sessionToken != cur?.sessionToken) { cur = best; lastArtKey = "" }
        publish()
    }

    private fun cacheSources() {
        val pinned = getSharedPreferences("argo", MODE_PRIVATE).getString("mediaSource", null)
        val a = JSONArray()
        for (c in ctls.values) {
            a.put(JSONObject().put("pkg", c.packageName).put("label", label(c.packageName))
                .put("playing", active(c))
                .put("title", c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: nInfo[c.packageName]?.title ?: "")
                .put("current", c.sessionToken == cur?.sessionToken)
                .put("pinned", c.packageName == pinned).put("link", linkLike(c.packageName))
                .put("actions", c.playbackState?.actions ?: 0L).put("state", c.playbackState?.state ?: 0)
                .put("meta", metaKeys(c.metadata)))
        }
        srcJson = a.toString()
    }

    /** Quais campos a sessão manda (para o diagnóstico do CarLink). */
    private fun metaKeys(m: MediaMetadata?): JSONObject {
        val o = JSONObject()
        m?.keySet()?.forEach { k ->
            val v = try { m.getText(k)?.toString() } catch (_: Exception) { null }
            if (!v.isNullOrBlank()) o.put(k.removePrefix("android.media.metadata."), v.take(80))
            else if (k.contains("DURATION")) o.put("DURATION", m.getLong(k))
            else if (k.contains("ART") || k.contains("ICON")) o.put(k.removePrefix("android.media.metadata."), if (m.getBitmap(k) != null) "(imagem)" else "")
        }
        return o
    }

    private val labels = HashMap<String, String>()
    private fun label(pkg: String) = labels.getOrPut(pkg) {
        if (pkg == SPOTIFY) "Spotify"
        else try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
    }

    private fun str(m: MediaMetadata?, vararg keys: String): String {
        if (m == null) return ""
        for (k in keys) { val v = m.getString(k); if (!v.isNullOrBlank()) return v.trim() }
        return ""
    }

    // ---------- CarPlay pelo CarLink ----------
    /** Vê se algum app de CarLink está com notificação fixa (conectado) ou com sessão; avisa a tela quando muda. */
    /** zLink avisou que o CarPlay conectou/desconectou (vale também sem sessão de música). */
    @Volatile private var zlinkUp = false
    private fun zlinkStatus(action: String, status: String?) {
        val up = when {
            action.endsWith(".CONNECTED") || action.endsWith(".START") -> true
            action.endsWith(".DISCONNECTED") || action.endsWith(".STOP") -> false
            status == null -> return
            status.equals("CONNECTED", true) || status.equals("MAIN_PAGE_SHOW", true) -> true
            status.startsWith("DISCONNECT", true) -> false
            else -> return
        }
        if (up != zlinkUp) { zlinkUp = up; handler.post { checkLink() } }
    }

    private fun checkLink() {
        var on: String? = ctls.values.firstOrNull { linkLike(it.packageName) }?.packageName
        if (on == null && zlinkUp) on = "com.zjinnova.zlink"
        if (on == null) try { on = activeNotifications?.firstOrNull { it.isOngoing && linkLike(it.packageName) }?.packageName } catch (_: Exception) {}
        if (on != linkOn) {
            linkOn = on
            Bus.emit("link", JSONObject().put("on", on != null).put("app", on ?: "").put("label", on?.let { label(it) } ?: ""))
            handler.removeCallbacks(linkTick)
            if (on != null) handler.postDelayed(linkTick, 3000)
            publish()
        }
    }

    private var lastMusic: Boolean? = null
    /** Com o CarPlay ligado, confere a cada 3 s se está saindo som (para o play/pausa quando não há sessão). */
    private val linkTick = object : Runnable {
        override fun run() {
            val m = try { getSystemService(AudioManager::class.java).isMusicActive } catch (_: Exception) { false }
            if (m != lastMusic) { lastMusic = m; if (altMode) publish() }
            if (linkOn != null) handler.postDelayed(this, 3000)
        }
    }

    /** Fonte "sem sessão": broadcast recente ou, com o CarPlay conectado, o próprio CarPlay. */
    private fun altMedia(): JSONObject? {
        val music = try { getSystemService(AudioManager::class.java).isMusicActive } catch (_: Exception) { false }
        val b = bc
        if (b != null && SystemClock.elapsedRealtime() - bcT < 30 * 60_000L) {
            val o = JSONObject(b.toString())
            if (!o.has("playing")) o.put("playing", music)
            if (o.optBoolean("playing") && o.has("pos")) o.put("pos", o.optDouble("pos") + (SystemClock.elapsedRealtime() - bcT) / 1000.0)
            o.put("dur", o.optDouble("dur", 0.0)).put("pos", o.optDouble("pos", 0.0)).put("seek", false).put("canNext", true).put("canPrev", true)
                .put("bt", false).put("link", linkOn != null).put("alt", true)
            return o
        }
        val l = linkOn ?: return null
        val ni = nInfo[l]
        return JSONObject().put("title", ni?.title ?: "").put("artist", ni?.text ?: "").put("album", "")
            .put("dur", 0).put("pos", 0).put("playing", music).put("seek", false).put("canNext", true).put("canPrev", true)
            .put("app", l).put("src", "CarPlay").put("bt", false).put("link", true).put("alt", true).put("carplay", true)
    }

    private fun publishAlt(o: JSONObject) {
        altMode = true
        val title = o.optString("title"); val artist = o.optString("artist")
        if (title.isNotBlank() && !o.optBoolean("carplay")) {
            val key = "$title|$artist"
            val got = Covers.cached(key)
            if (got != null) o.put("art", toDataUri(got))
            else if (!Covers.tried(key)) Covers.fetch(title, artist, o.optString("album")) { b -> if (b != null) handler.post { publish() } }
        }
        cacheSources()
        Bus.emit("media", o)
    }

    private fun publish() {
        val c = cur
        // o Spotify (e o Bluetooth) mandam na música; CarPlay/broadcast só entram quando não existe sessão nenhuma
        val alt = if (c == null) altMedia() else null
        if (alt != null) { publishAlt(alt); return }
        altMode = false
        if (c == null) { cacheSources(); Bus.emit("media", fallback ?: JSONObject().put("none", true)); return }
        val m = c.metadata
        val st = c.playbackState
        val ni = nInfo[c.packageName]
        val o = JSONObject()
        val title = str(m, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE).ifEmpty { ni?.title ?: "" }
        val artist = str(m, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
            MediaMetadata.METADATA_KEY_AUTHOR, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).ifEmpty { ni?.text ?: "" }
        val album = str(m, MediaMetadata.METADATA_KEY_ALBUM).ifEmpty { ni?.sub ?: "" }
        o.put("title", title).put("artist", artist).put("album", album)
        val dur = (m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L).coerceAtLeast(0L)
        o.put("dur", dur / 1000.0)
        var pos = st?.position ?: 0L
        if (st != null && st.state == PlaybackState.STATE_PLAYING && st.lastPositionUpdateTime > 0) {
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        if (dur > 0) pos = pos.coerceAtMost(dur)
        o.put("pos", pos.coerceAtLeast(0L) / 1000.0)
        val state = st?.state ?: PlaybackState.STATE_NONE
        o.put("playing", state == PlaybackState.STATE_PLAYING)
        o.put("buf", state == PlaybackState.STATE_BUFFERING || state == PlaybackState.STATE_CONNECTING)
        val act = st?.actions ?: 0L
        o.put("seek", act and PlaybackState.ACTION_SEEK_TO != 0L && dur > 0)
        o.put("canNext", act == 0L || act and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
        o.put("canPrev", act == 0L || act and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L)
        if (state == PlaybackState.STATE_ERROR) st?.errorMessage?.let { o.put("err", it.toString()) }
        o.put("app", c.packageName).put("src", label(c.packageName)).put("bt", btLike(c.packageName)).put("link", linkLike(c.packageName))

        val key = "$title|$artist"
        if (key != lastArtKey) { lastArtKey = key; lastArt = null }
        if (lastArt == null && title.isNotBlank()) {
            val again = { got: Bitmap? -> if (got != null) handler.post { if (lastArtKey == key) publish() }; Unit }
            // 1) imagem que o app põe na sessão de mídia
            val bmp = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            // 2) URI da sessão (o Spotify manda content:// em alta)
            val uri = listOf(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
                .mapNotNull { m?.getString(it) }.firstOrNull { it.isNotBlank() }
            val got = bmp ?: uri?.let { Covers.cached("u:$it") }
                // 3) imagem grande da notificação do player, se é da mesma música
                ?: ni?.art?.takeIf { ni.title.isEmpty() || ni.title == title }
                // 4) busca pelo nome da música
                ?: Covers.cached(key)
            if (got != null) lastArt = toDataUri(got)
            else if (uri != null && !Covers.tried("u:$uri")) Covers.fromUri(this, uri, "u:$uri", again)
            else if (!Covers.tried(key)) Covers.fetch(title, artist, album, again)
        }
        lastArt?.let { o.put("art", it) }
        cacheSources()
        Bus.emit("media", o)
    }

    private fun toDataUri(b: Bitmap): String {
        val s = 320f / maxOf(b.width, b.height)
        val sc = if (s < 1f) Bitmap.createScaledBitmap(b, maxOf(1, (b.width * s).toInt()), maxOf(1, (b.height * s).toInt()), true) else b
        val out = ByteArrayOutputStream()
        sc.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun drawableBmp(d: Drawable?): Bitmap? {
        if (d == null) return null
        if (d is BitmapDrawable) return d.bitmap
        val w = d.intrinsicWidth.takeIf { it > 0 } ?: return null
        val h = d.intrinsicHeight.takeIf { it > 0 } ?: return null
        val b = Bitmap.createBitmap(minOf(w, 320), minOf(h, 320), Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, b.width, b.height); d.draw(Canvas(b))
        return b
    }

    /** Relê as sessões e as notificações agora (caso algum aviso do Android tenha se perdido). */
    fun refresh() {
        try { sync(msm?.getActiveSessions(component())) } catch (_: Exception) {}
        try { activeNotifications?.forEach { fromNotification(it) || navFrom(it) } } catch (_: Exception) {}
        if (lastArt == null) { Covers.forgetMisses(); lastArtKey = "" }
        choose()
    }

    // ---------- notificações ----------
    /** Notificação de player: pega a sessão dela, o texto e a imagem. Sem sessão, vira fonte "só texto". */
    private fun fromNotification(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        val ex = n.extras ?: return false
        @Suppress("DEPRECATION")
        val tok: MediaSession.Token? = if (Build.VERSION.SDK_INT >= 33)
            ex.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        else ex.getParcelable(Notification.EXTRA_MEDIA_SESSION)
        if (tok == null && n.category != Notification.CATEGORY_TRANSPORT) return false
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
        val sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim() ?: ""
        val art = try { drawableBmp(n.getLargeIcon()?.loadDrawable(this)) } catch (_: Exception) { null }
        val old = nInfo[sbn.packageName]
        nInfo[sbn.packageName] = NInfo(title, text, sub, art)
        val changed = old == null || old.title != title || old.text != text || (old.art == null && art != null)
        if (tok != null) {
            if (!ctls.containsKey(tok)) {
                try { add(MediaController(this, tok)); fromNotif.add(tok); choose() } catch (_: Exception) {}
            } else if (changed && cur?.packageName == sbn.packageName) {
                if (lastArt == null || old?.title != title) lastArtKey = ""
                publish()
            }
            return true
        }
        // player sem sessão (só a notificação)
        if (title.isNotEmpty()) {
            val o = JSONObject().put("title", title).put("artist", text).put("album", sub).put("dur", 0).put("pos", 0)
                .put("playing", true).put("seek", false).put("canNext", true).put("canPrev", true)
                .put("app", sbn.packageName).put("src", label(sbn.packageName)).put("bt", btLike(sbn.packageName))
                .put("link", linkLike(sbn.packageName))
            art?.let { o.put("art", toDataUri(it)) }
            fallback = o
            if (cur == null) publish()
        }
        return true
    }

    // ---------- navegação vinda do celular (CarLink, Google Maps, Waze) ----------
    private var navKey: String? = null
    private val distRx = Regex("\\b\\d+([.,]\\d+)?\\s?(m|km|mi|ft)\\b", RegexOption.IGNORE_CASE)
    private val turnRx = Regex("vire|siga|mantenha|rotat|retorno|saída|saida|pegue|continue|chegada|destino|turn|exit|roundabout|head", RegexOption.IGNORE_CASE)

    /** Notificação de rota: distância até a manobra, instrução, previsão e a seta (imagem grande). */
    private fun navFrom(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        val pkg = sbn.packageName
        val ex = n.extras ?: return false
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = (ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString()?.trim() ?: ""
        val sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim() ?: ""
        val navApp = pkg in NAV_PKGS
        val isNav = n.category == "navigation" || (navApp && sbn.isOngoing) ||
            (linkLike(pkg) && (distRx.containsMatchIn(title) || distRx.containsMatchIn(text)) && turnRx.containsMatchIn("$title $text"))
        if (!isNav || (title.isEmpty() && text.isEmpty())) return false
        val icon = try { drawableBmp(n.getLargeIcon()?.loadDrawable(this)) } catch (_: Exception) { null }
        val o = JSONObject().put("app", pkg).put("src", label(pkg)).put("link", linkLike(pkg))
            .put("title", title).put("text", text).put("sub", sub)
        // textos extras da notificação de rota (o destino final costuma vir num deles)
        val more = listOfNotNull(ex.getCharSequence(Notification.EXTRA_BIG_TEXT), ex.getCharSequence(Notification.EXTRA_INFO_TEXT),
            ex.getCharSequence(Notification.EXTRA_SUMMARY_TEXT), ex.getCharSequence(Notification.EXTRA_TITLE_BIG))
            .plus(ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.toList() ?: emptyList())
            .map { it.toString().trim() }.filter { it.isNotEmpty() && it != title && it != text && it != sub }.distinct()
        if (more.isNotEmpty()) o.put("more", more.joinToString("\n"))
        icon?.let { o.put("icon", toDataUri(it)) }
        navKey = sbn.key
        val js = o.toString()
        if (js != lastNav) { lastNav = js; Bus.emit("phoneNav", o) }
        return true
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        Calls.removed(sbn)
        if (linkLike(sbn.packageName)) handler.post { checkLink() }
        if (sbn.key == navKey) {
            navKey = null; lastNav = null
            Bus.emit("phoneNav", JSONObject().put("none", true))
        }
        if (fallback?.optString("app") == sbn.packageName && sbn.notification.category == Notification.CATEGORY_TRANSPORT) {
            fallback = null
            if (cur == null) publish()
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        if (Calls.posted(sbn)) return
        if (linkLike(sbn.packageName)) { CarLink.record(sbn.packageName, sbn.isOngoing, sbn.notification.category, sbn.notification.extras); checkLink() }
        if (fromNotification(sbn)) return
        if (navFrom(sbn)) return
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
        @Volatile private var srcJson = "[]"
        const val SPOTIFY = "com.spotify.music"
        val NAV_PKGS = setOf("com.google.android.apps.maps", "com.waze", "com.google.android.apps.mapslite", "ru.yandex.yandexnavi")
        /** Última rota vinda do celular (JSON) ou null. */
        @Volatile var lastNav: String? = null
        /** Avisos de música por broadcast que players e apps de central costumam mandar. */
        /** Avisos de estado do zLink e do MCU (sem música): só registrados para o diagnóstico e para saber se o CarPlay está no ar.
         *  "com.zjinnova.zlink" com o extra "status" é o que o zLink usa de fato (visto no CarLink para centrais FYT);
         *  os demais são nomes citados para outras centrais e ficam aqui para o teste mostrar qual delas existe. */
        val STATUS_ACTIONS = listOf("com.zjinnova.zlink", "com.zjinnova.zlink.action.CONNECTED", "com.zjinnova.zlink.action.DISCONNECTED",
            "com.zjinnova.zlink.action.START", "com.zjinnova.zlink.action.STOP", "com.ts.main.broadcast", "com.microntek.irkeyDown")
        val BC_ACTIONS = listOf("com.android.music.metachanged", "com.android.music.playstatechanged", "com.android.music.playbackcomplete",
            "com.android.music.queuechanged", "com.spotify.music.metadatachanged", "com.spotify.music.playbackstatechanged",
            "com.zjinnova.zlink.metachanged", "com.zjinnova.zlink.playstatechanged", "com.zjinnova.zlink.action.MEDIA_INFO",
            "com.android.carplay.metachanged", "com.carlink.metachanged", "com.ts.music.metachanged", "com.syu.music.metachanged",
            "com.fyt.music.metachanged", "android.intent.action.MEDIA_INFO", "com.microntek.music.metachanged",
            "com.htc.music.metachanged", "com.sec.android.app.music.metachanged", "com.miui.player.metachanged",
            "com.amazon.mp3.metachanged", "com.andrew.apollo.metachanged", "com.maxmpz.audioplayer.TRACK_CHANGED") + STATUS_ACTIONS
        /** CarPlay/CarLink conectado agora? (pacote ou null) */
        fun linkState(): String? = instance?.linkOn

        /** Lista de fontes pronta (pode ser lida pela thread da tela). */
        fun sources(): String = if (instance == null) "[]" else srcJson

        fun pin(ctx: Context, pkg: String?) {
            ctx.getSharedPreferences("argo", Context.MODE_PRIVATE).edit().putString("mediaSource", pkg).apply()
            instance?.choose()
        }

        /** Acesso liberado? Serviço ligado? Se liberado mas desligado, pede ao Android para religar. */
        fun status(ctx: Context): JSONObject {
            val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: ""
            val cn = ComponentName(ctx, PhoneListenerService::class.java)
            val granted = flat.split(":").any { it == cn.flattenToString() }
            val i = instance
            if (granted && i == null) {
                try { NotificationListenerService.requestRebind(cn) } catch (_: Exception) {}
            }
            return JSONObject().put("granted", granted).put("connected", i != null)
        }

        /** Chamar na thread principal. */
        fun refresh() { instance?.refresh() }

        /** Pula para o segundo [sec] da música, se o app aceitar. Chamar na thread principal. */
        fun seek(sec: Double): Boolean {
            val s = instance ?: return false
            val c = s.cur ?: return false
            if ((c.playbackState?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO == 0L) return false
            c.transportControls.seekTo((sec * 1000).toLong().coerceAtLeast(0L))
            s.handler.postDelayed({ s.publish() }, 400)
            return true
        }

        /** play/pausa/próxima/anterior na fonte escolhida. Sem sessão, manda tecla de mídia. Chamar na thread principal. */
        fun command(ctx: Context, cmd: String) {
            val s = instance
            val c = if (s?.altMode == true) null else s?.cur
            if (c != null) {
                val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
                val actions = c.playbackState?.actions ?: 0L
                val need = when (cmd) {
                    "next" -> PlaybackState.ACTION_SKIP_TO_NEXT
                    "prev" -> PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    "pause" -> PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE
                    "play" -> PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE
                    else -> if (playing) PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE
                            else PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE
                }
                if (actions and need != 0L) {
                    val t = c.transportControls
                    when (cmd) {
                        "next" -> t.skipToNext()
                        "prev" -> t.skipToPrevious()
                        "play" -> t.play()
                        "pause" -> t.pause()
                        else -> if (playing) t.pause() else t.play()
                    }
                } else {
                    // App de Bluetooth que não declara as ações: manda a tecla de mídia direto para a sessão.
                    val code = keyFor(cmd, playing)
                    c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    c.dispatchMediaButtonEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                }
            } else {
                val am = ctx.getSystemService(AudioManager::class.java)
                val code = keyFor(cmd, am.isMusicActive)
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            }
            // confere o resultado: alguns apps (e o AVRCP) não avisam a mudança
            s?.let { sv -> sv.handler.postDelayed({ sv.publish() }, 800); sv.handler.postDelayed({ sv.refresh() }, 2500) }
        }

        private fun keyFor(cmd: String, playing: Boolean) = when (cmd) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            else -> if (playing) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY
        }
    }
}
