package io.github.ceratoos

import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Pacote de mapa do Rio Grande do Sul (mapa-rs.zip, gerado por tools/mkstate.py).
 * Fica descompactado em files/mapa/ e a página o lê em https://appassets.androidplatform.net/mapa/.
 * Sem ele, a página usa o mapa pequeno embutido (web/mapa-base/).
 */
class MapPack(private val act: MainActivity) {

    val dir: File get() = File(act.filesDir, "mapa")
    @Volatile private var busy = false

    fun info(): String {
        val meta = File(dir, "meta.json")
        if (!meta.exists()) return JSONObject().put("installed", false).toString()
        return try {
            val m = JSONObject(meta.readText())
            JSONObject().put("installed", true).put("v", m.optString("v")).toString()
        } catch (e: Exception) { JSONObject().put("installed", false).toString() }
    }

    private fun say(msg: String, p: Int? = null, done: Boolean = false) {
        val o = JSONObject().put("msg", msg).put("done", done)
        if (p != null) o.put("progress", p)
        Bus.emit("mapa", o)
    }

    /** Arquivo escolhido pelo usuário (Bluetooth, pendrive, Downloads). */
    fun importFrom(uri: Uri) = work {
        val size = try {
            act.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) { -1L }
        val inp = act.contentResolver.openInputStream(uri) ?: throw Exception("não consegui abrir o arquivo")
        inp.use { install(it, size) }
    }

    fun download(url: String) = work {
        say("Conectando…", 0)
        var conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "CeratoOS-Mapa")
        conn.connectTimeout = 15000; conn.readTimeout = 30000
        var hops = 0
        while (conn.responseCode in 301..308 && hops++ < 5) {
            conn = URL(conn.getHeaderField("Location")).openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", "CeratoOS-Mapa")
        }
        when (conn.responseCode) {
            200 -> {}
            404 -> throw Exception("arquivo não encontrado (repositório privado?). Use Importar arquivo.")
            else -> throw Exception("o servidor respondeu ${conn.responseCode}")
        }
        conn.inputStream.use { install(it, conn.contentLengthLong) }
    }

    private fun work(f: () -> Unit) {
        if (busy) return
        busy = true
        Thread {
            try { f() } catch (e: Exception) { say("Não foi possível instalar o mapa: " + (e.message ?: "erro")) }
            busy = false
        }.start()
    }

    /** Descompacta numa pasta temporária, confere e só então troca pela atual. */
    private fun install(raw: InputStream, total: Long) {
        val tmp = File(act.filesDir, "mapa.novo")
        tmp.deleteRecursively(); tmp.mkdirs()
        val root = tmp.canonicalPath + File.separator
        var read = 0L; var lastP = -1
        val counting = object : InputStream() {
            override fun read(): Int = raw.read().also { if (it >= 0) read++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = raw.read(b, off, len).also { if (it > 0) read += it }
        }
        var files = 0
        ZipInputStream(counting.buffered(256 * 1024)).use { zip ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val e = zip.nextEntry ?: break
                // aceita o zip com ou sem uma pasta na frente (ex.: rs/meta.json)
                val name = e.name.replace('\\', '/')
                val out = File(tmp, name)
                if (!out.canonicalPath.startsWith(root)) continue   // nada fora da pasta
                if (e.isDirectory) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                out.outputStream().use { o ->
                    while (true) { val n = zip.read(buf); if (n < 0) break; o.write(buf, 0, n) }
                }
                files++
                val p = if (total > 0) (read * 100 / total).toInt().coerceIn(0, 99) else -1
                if (p != lastP && (p % 2 == 0 || p < 0)) { lastP = p; say(if (p >= 0) "Instalando o mapa… $p%" else "Instalando o mapa… $files arquivos", if (p >= 0) p else null) }
            }
        }
        // o conteúdo pode ter vindo dentro de uma subpasta
        var base = tmp
        if (!File(base, "meta.json").exists()) {
            base = tmp.listFiles()?.firstOrNull { File(it, "meta.json").exists() }
                ?: run { tmp.deleteRecursively(); throw Exception("o arquivo não é um mapa da Cerato OS (falta meta.json)") }
        }
        for (need in listOf("graph.bin", "names.json", "places.json", "t0.json")) {
            if (!File(base, need).exists()) { tmp.deleteRecursively(); throw Exception("mapa incompleto (falta $need)") }
        }
        val old = File(act.filesDir, "mapa.velho")
        old.deleteRecursively()
        if (dir.exists() && !dir.renameTo(old)) dir.deleteRecursively()
        if (!base.renameTo(dir)) throw Exception("não consegui gravar o mapa")
        tmp.deleteRecursively(); old.deleteRecursively()
        say("Mapa do RS instalado ($files arquivos).", 100, done = true)
    }
}
