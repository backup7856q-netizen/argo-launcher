package io.github.ceratoos

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Capa do álbum quando o Bluetooth não manda a imagem (muitas centrais não recebem a capa do
 * Spotify pelo AVRCP). Procura pelo nome da música e do artista na internet (hotspot do celular):
 * primeiro no iTunes Search, depois no Deezer. Nenhum dos dois pede chave. Guarda as últimas na memória.
 */
object Covers {
    private val cache = object : LinkedHashMap<String, Bitmap?>(40, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap?>) = size > 40
    }
    private val pending = HashSet<String>()

    fun cached(key: String): Bitmap? = synchronized(cache) { cache[key] }
    fun tried(key: String): Boolean = synchronized(cache) { cache.containsKey(key) }

    fun fetch(title: String, artist: String, album: String, done: (Bitmap?) -> Unit) {
        val key = "$title|$artist"
        if (title.isBlank()) return
        synchronized(cache) { if (cache.containsKey(key) || !pending.add(key)) return }
        Thread {
            val bmp = try { itunes(title, artist) ?: deezer(title, artist, album) } catch (_: Exception) { null }
            synchronized(cache) { cache[key] = bmp; pending.remove(key) }
            done(bmp)
        }.start()
    }

    /** Capa pela URI que o próprio app (Spotify) coloca na sessão de mídia: content://, android.resource:// ou https://. */
    fun fromUri(ctx: android.content.Context, uri: String, key: String, done: (Bitmap?) -> Unit) {
        synchronized(cache) { if (cache.containsKey(key) || !pending.add(key)) return }
        Thread {
            val bmp = try {
                val u = android.net.Uri.parse(uri)
                when (u.scheme) {
                    "http", "https" -> image(uri)
                    else -> ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it) }
                }
            } catch (_: Exception) { null }
            synchronized(cache) { pending.remove(key); cache[key] = bmp }
            done(bmp)
        }.start()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "CeratoOS")
        return try { if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null } finally { c.disconnect() }
    }

    private fun image(url: String): Bitmap? = get(url)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    private fun itunes(title: String, artist: String): Bitmap? {
        val b = get("https://itunes.apple.com/search?media=music&entity=song&limit=3&country=BR&term=" + enc("$artist $title")) ?: return null
        val res = JSONObject(String(b)).optJSONArray("results") ?: return null
        if (res.length() == 0) return null
        val art = res.getJSONObject(0).optString("artworkUrl100")
        if (art.isBlank()) return null
        return image(art.replace("100x100bb", "600x600bb"))
    }

    private fun deezer(title: String, artist: String, album: String): Bitmap? {
        val q = if (artist.isNotBlank()) "artist:\"$artist\" track:\"$title\"" else title
        val b = get("https://api.deezer.com/search?limit=1&q=" + enc(q)) ?: return null
        val data = JSONObject(String(b)).optJSONArray("data") ?: return null
        if (data.length() == 0) return null
        val cover = data.getJSONObject(0).optJSONObject("album")?.optString("cover_big") ?: return null
        return if (cover.isBlank()) null else image(cover)
    }
}
