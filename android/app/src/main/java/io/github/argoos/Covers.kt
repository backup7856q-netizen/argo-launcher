package io.github.argoos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer

/**
 * Capa do álbum quando o Bluetooth não manda a imagem (o AVRCP da maioria das centrais não recebe
 * a capa do Spotify). Ordem: URI que o próprio app põe na sessão de mídia; depois busca pelo nome da
 * música e do artista no iTunes Search e no Deezer (nenhum pede chave; usa a internet do hotspot).
 * Guarda as últimas 40 na memória, inclusive as que não acharam nada, para não repetir a busca.
 */
object Covers {
    private val cache = object : LinkedHashMap<String, Bitmap?>(40, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap?>) = size > 40
    }
    private val pending = HashSet<String>()

    fun cached(key: String): Bitmap? = synchronized(cache) { cache[key] }
    fun tried(key: String): Boolean = synchronized(cache) { cache.containsKey(key) || pending.contains(key) }

    /** Esquece as buscas que falharam (ex.: estava sem internet). */
    fun forgetMisses() = synchronized(cache) { cache.entries.removeAll { it.value == null } }

    fun fetch(title: String, artist: String, album: String, done: (Bitmap?) -> Unit) {
        if (title.isBlank()) return
        val key = "$title|$artist"
        synchronized(cache) { if (cache.containsKey(key) || !pending.add(key)) return }
        Thread {
            val bmp = try { itunes(title, artist) ?: deezer(title, artist, album) } catch (_: Throwable) { null }
            synchronized(cache) { cache[key] = bmp; pending.remove(key) }
            done(bmp)
        }.start()
    }

    /** content://, android.resource:// ou https:// vindo da sessão de mídia. */
    fun fromUri(ctx: Context, uri: String, key: String, done: (Bitmap?) -> Unit) {
        synchronized(cache) { if (cache.containsKey(key) || !pending.add(key)) return }
        Thread {
            val bmp = try {
                val u = Uri.parse(uri)
                when (u.scheme) {
                    "http", "https" -> image(uri)
                    else -> ctx.contentResolver.openInputStream(u)?.use { decode(it.readBytes()) }
                }
            } catch (_: Throwable) { null }
            synchronized(cache) { cache[key] = bmp; pending.remove(key) }
            done(bmp)
        }.start()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "ArgoOS")
        return try { if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null } finally { c.disconnect() }
    }

    /** Decodifica já reduzido (a central tem 1 GB: uma capa 600x600 inteira não precisa ficar na memória). */
    private fun decode(b: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 320) s *= 2
        return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s })
    }

    private fun image(url: String): Bitmap? = get(url)?.let { decode(it) }

    /** "Música (feat. X) - Remastered 2011" -> "musica": compara nomes sem acento, parênteses e sufixos. */
    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace(Regex("\\(.*?\\)|\\[.*?]| - .*$"), "")
        .replace(Regex("[^a-z0-9]"), "")

    private fun same(a: String, b: String): Boolean {
        val x = norm(a); val y = norm(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x.contains(y) || y.contains(x))
    }

    private fun clean(t: String) = t.replace(Regex("\\s*[(\\[].*?[)\\]]"), "").replace(Regex(" - .*$"), "").trim()

    private fun itunes(title: String, artist: String): Bitmap? {
        val b = get("https://itunes.apple.com/search?media=music&entity=song&limit=5&country=BR&term=" +
            enc("$artist ${clean(title)}".trim())) ?: return null
        val res = JSONObject(String(b)).optJSONArray("results") ?: return null
        var pick: JSONObject? = null
        for (i in 0 until res.length()) {
            val r = res.getJSONObject(i)
            if (same(r.optString("trackName"), title) && (artist.isBlank() || same(r.optString("artistName"), artist))) { pick = r; break }
        }
        if (pick == null && res.length() > 0 && artist.isNotBlank() && same(res.getJSONObject(0).optString("artistName"), artist)) pick = res.getJSONObject(0)
        val art = pick?.optString("artworkUrl100").orEmpty()
        return if (art.isBlank()) null else image(art.replace("100x100bb", "600x600bb"))
    }

    private fun deezer(title: String, artist: String, album: String): Bitmap? {
        val q = if (artist.isNotBlank()) "artist:\"$artist\" track:\"${clean(title)}\"" else clean(title)
        val b = get("https://api.deezer.com/search?limit=3&q=" + enc(q)) ?: return null
        val data = JSONObject(String(b)).optJSONArray("data") ?: return null
        if (data.length() == 0) return null
        var pick = data.getJSONObject(0)
        if (album.isNotBlank()) for (i in 0 until data.length()) {
            val r = data.getJSONObject(i)
            if (same(r.optJSONObject("album")?.optString("title").orEmpty(), album)) { pick = r; break }
        }
        val cover = pick.optJSONObject("album")?.optString("cover_big").orEmpty()
        return if (cover.isBlank()) null else image(cover)
    }
}
