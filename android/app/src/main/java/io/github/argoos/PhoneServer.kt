package io.github.argoos

import android.graphics.Bitmap
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * "Mandar destino do celular": um site pequeno, só na rede local do carro.
 *
 * O celular (no mesmo Wi-Fi da central, por exemplo o roteador do próprio iPhone) abre o endereço do
 * QR code, busca uma rua ou bairro no mapa offline da central, ou cola um link do Apple Maps / Google
 * Maps, e o destino abre na central. Cada abertura do app gera um código novo no endereço, então só
 * quem vê o QR code na tela consegue mandar destino.
 */
class PhoneServer(private val act: MainActivity) {
    companion object { const val PORT = 8642 }

    private val key: String = ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    @Volatile private var server: ServerSocket? = null

    fun start() {
        if (server != null) return
        Thread({
            try {
                val s = ServerSocket(PORT); server = s
                while (!s.isClosed) {
                    val c = try { s.accept() } catch (_: Exception) { break }
                    Thread({ serve(c) }, "argo-phone-c").apply { isDaemon = true }.start()
                }
            } catch (e: Exception) { act.logErr("servidor do celular: " + e.message) }
        }, "argo-phone").apply { isDaemon = true }.start()
    }

    fun stop() { try { server?.close() } catch (_: Exception) {}; server = null }

    /** Endereços IPv4 da central na rede local (Wi-Fi primeiro). */
    private fun ips(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else if (it.name.startsWith("ap") || it.name.contains("p2p")) 1 else 2 }
            .flatMap { n -> n.inetAddresses.toList().filterIsInstance<Inet4Address>().map { it.hostAddress ?: "" } }
            .filter { it.isNotEmpty() }
    } catch (_: Exception) { emptyList() }

    /** Estado para a tela: endereço, QR code e se está no ar. */
    fun info(): JSONObject {
        val list = ips()
        val url = list.firstOrNull()?.let { "http://$it:$PORT/?k=$key" } ?: ""
        val o = JSONObject().put("on", server != null).put("url", url).put("all", list.joinToString(", "))
        if (url.isNotEmpty()) qr(url)?.let { o.put("qr", it) }
        return o
    }

    private fun qr(text: String): String? = try {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
        val sc = 8; val w = m.width * sc; val h = m.height * sc
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) px[y * w + x] = if (m.get(x / sc, y / sc)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        val b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG, 100, out)
        "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } catch (_: Exception) { null }

    // ---------- HTTP mínimo ----------
    private fun serve(c: Socket) {
        c.use { sock ->
            try {
                sock.soTimeout = 8000
                val inp = sock.getInputStream()
                val head = readHead(inp) ?: return
                val lines = head.split("\r\n")
                val parts = lines[0].split(" ")
                if (parts.size < 2) return
                val method = parts[0]; val target = parts[1]
                val len = lines.firstOrNull { it.lowercase().startsWith("content-length:") }?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
                val body = if (len in 1..20000) String(readN(inp, len), Charsets.UTF_8) else ""
                val path = target.substringBefore("?")
                val q = query(target.substringAfter("?", ""))
                val out = sock.getOutputStream()
                when {
                    method == "GET" && (path == "/" || path == "/index.html") -> {
                        if (q["k"] != key) send(out, 403, "text/html; charset=utf-8", page403())
                        else send(out, 200, "text/html; charset=utf-8", act.assets.open("web/phone.html").use { it.readBytes() })
                    }
                    path.startsWith("/api/") && q["k"] != key && JSONObject(body.ifEmpty { "{}" }).optString("k") != key ->
                        json(out, 403, JSONObject().put("err", "Código vencido. Leia o QR code de novo na tela do carro."))
                    method == "GET" && path == "/api/search" -> json(out, 200, js("argoPhone.search(${JSONObject.quote(q["q"] ?: "")})"))
                    method == "POST" && path == "/api/go" -> {
                        val o = JSONObject(body.ifEmpty { "{}" })
                        val link = o.optString("link").trim()
                        if (link.isNotEmpty()) o.put("link", resolve(link))
                        o.remove("k")
                        json(out, 200, js("argoPhone.go($o)"))
                    }
                    method == "GET" && path == "/api/state" -> json(out, 200, js("argoPhone.state()"))
                    method == "GET" && path == "/api/relatorio" -> send(out, 200, "text/plain; charset=utf-8",
                        HeadUnitProbe.lastReport.ifEmpty { "Nenhum teste ainda. Na central: Ajustes → Som e celular → Testar a central." }.toByteArray())
                    else -> send(out, 404, "text/plain", "não encontrado".toByteArray())
                }
            } catch (_: Exception) {}
        }
    }

    private fun page403() = ("<!doctype html><meta name=viewport content='width=device-width'><body style='font:18px sans-serif;padding:24px'>" +
        "<h2>Argo OS</h2><p>Leia de novo o QR code na tela do carro (Destinos → Mandar do celular).</p>").toByteArray()

    /** Roda uma função da página da central e devolve o JSON que ela retornar (até 3 s). */
    private fun js(expr: String): JSONObject {
        val res = AtomicReference<String?>(null); val done = CountDownLatch(1)
        act.runOnUiThread {
            val w = act.webOrNull
            if (w == null) done.countDown()
            else w.evaluateJavascript("(()=>{try{return JSON.stringify($expr)}catch(e){return JSON.stringify({err:String(e.message||e)})}})()") { r -> res.set(r); done.countDown() }
        }
        done.await(3, TimeUnit.SECONDS)
        val raw = res.get() ?: return JSONObject().put("err", "A central não respondeu. Abra a Argo OS na tela.")
        return try {
            // evaluateJavascript devolve o texto JSON entre aspas
            JSONObject(org.json.JSONTokener(raw).nextValue() as String)
        } catch (_: Exception) { JSONObject().put("err", "resposta inválida") }
    }

    /** Links curtos (maps.app.goo.gl, maps.apple/p…) apontam para o link completo com as coordenadas. */
    private fun resolve(link: String): String {
        val u = Regex("https?://\\S+").find(link)?.value ?: return link
        val short = Regex("goo\\.gl|maps\\.app|maps\\.apple/|g\\.co/|apple\\.co/").containsMatchIn(u)
        if (!short) return link
        var cur = u
        repeat(5) {
            try {
                val con = URL(cur).openConnection() as HttpURLConnection
                con.instanceFollowRedirects = false; con.connectTimeout = 4000; con.readTimeout = 4000
                con.requestMethod = "GET"; con.setRequestProperty("User-Agent", "Mozilla/5.0")
                val code = con.responseCode
                val loc = con.getHeaderField("Location")
                if (code in 300..399 && loc != null) { cur = URL(URL(cur), loc).toString(); con.disconnect() }
                else {
                    // algumas páginas trazem as coordenadas só no HTML
                    val html = try { con.inputStream.bufferedReader().use { it.readText().take(200_000) } } catch (_: Exception) { "" }
                    con.disconnect()
                    val m = Regex("(-?\\d{1,2}\\.\\d{4,})(?:%2C|,)\\s?(-?\\d{1,3}\\.\\d{4,})").find(html)
                    return if (m != null) "$cur @${m.groupValues[1]},${m.groupValues[2]}" else cur
                }
            } catch (_: Exception) { return "$link $cur" }
        }
        return cur
    }

    private fun readHead(inp: InputStream): String? {
        val b = ByteArrayOutputStream(); var last = 0
        while (b.size() < 16000) {
            val x = inp.read(); if (x < 0) return null
            b.write(x); last = (last shl 8 or x) and 0x7fffffff
            if (last and 0xffffffff.toInt() == 0x0d0a0d0a) return b.toString("UTF-8")
        }
        return null
    }

    private fun readN(inp: InputStream, n: Int): ByteArray {
        val a = ByteArray(n); var o = 0
        while (o < n) { val r = inp.read(a, o, n - o); if (r < 0) break; o += r }
        return a.copyOf(o)
    }

    private fun query(s: String): Map<String, String> = s.split("&").filter { it.contains("=") }.associate {
        val (k, v) = it.split("=", limit = 2)
        URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
    }

    private fun send(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val st = when (code) { 200 -> "OK"; 403 -> "Forbidden"; else -> "Not Found" }
        out.write(("HTTP/1.1 $code $st\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
        out.write(body); out.flush()
    }

    private fun json(out: OutputStream, code: Int, o: JSONObject) = send(out, code, "application/json; charset=utf-8", o.toString().toByteArray())
}
