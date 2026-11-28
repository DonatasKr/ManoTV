package lt.manotv.torrent

import android.util.Log
import lt.manotv.data.Http
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * libtorrent (OpenSSL) Android'e nesusikalba su kai kuriais HTTPS trackeriais (pvz. Torrent.LT).
 * Tokie trackeriai pakeičiami vietiniu http://127.0.0.1/announce adresu, o šis tarpininkas
 * užklausą persiunčia į tikrą HTTPS adresą per Android TLS (OkHttp) ir grąžina atsakymą.
 */
object TrackerProxy {
    private val map = ConcurrentHashMap<Int, String>()
    private val next = AtomicInteger(1)
    @Volatile private var server: ServerSocket? = null
    @Volatile private var port = 0
    private val client by lazy {
        Http.client.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    @Synchronized
    private fun start() {
        if (server?.isClosed == false) return
        val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        server = ss
        port = ss.localPort
        thread(isDaemon = true, name = "tracker-proxy") {
            while (!ss.isClosed) {
                val c = try {
                    ss.accept()
                } catch (e: IOException) {
                    break
                }
                thread(isDaemon = true, name = "tracker-proxy-c") { handle(c) }
            }
        }
    }

    /** Grąžina vietinį adresą, kuris tarpininkaus [url]. */
    fun wrap(url: String): String {
        start()
        val id = map.entries.firstOrNull { it.value == url }?.key ?: next.getAndIncrement().also { map[it] = url }
        return "http://127.0.0.1:$port/announce?mtvt=$id"
    }

    /** Tarpininkaujamo trackerio tikrasis host'as (rodymui ekrane). */
    fun realHost(url: String): String? {
        if (!url.startsWith("http://127.0.0.1:")) return null
        val id = url.substringAfter("mtvt=", "").substringBefore('&').toIntOrNull() ?: return null
        return map[id]?.let { java.net.URI(it).host }
    }

    private fun readLine(inp: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = inp.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 16384) return null
        }
    }

    private fun failure(msg: String): ByteArray {
        val m = msg.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        out.write("d14:failure reason${m.size}:".toByteArray())
        out.write(m)
        out.write("e".toByteArray())
        return out.toByteArray()
    }

    private fun respond(s: Socket, code: Int, body: ByteArray) {
        val head = "HTTP/1.1 $code OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        val os = s.getOutputStream()
        os.write(head.toByteArray())
        os.write(body)
        os.flush()
    }

    private fun handle(c: Socket) {
        try {
            c.use { s ->
                s.soTimeout = 30_000
                val inp = BufferedInputStream(s.getInputStream())
                val reqLine = readLine(inp) ?: return
                var ua: String? = null
                while (true) {
                    val l = readLine(inp) ?: break
                    if (l.isEmpty()) break
                    if (l.startsWith("User-Agent:", ignoreCase = true)) ua = l.substringAfter(':').trim()
                }
                val target = reqLine.split(' ').getOrNull(1) ?: return
                val parts = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
                val id = parts.firstOrNull { it.startsWith("mtvt=") }?.substringAfter('=')?.toIntOrNull()
                val real = id?.let { map[it] }
                if (real == null) {
                    respond(s, 200, failure("nezinomas trackeris"))
                    return
                }
                val realKeys = real.substringAfter('?', "").split('&').map { it.substringBefore('=') }.toSet()
                val rest = parts.filter { !it.startsWith("mtvt=") && it.substringBefore('=') !in realKeys }.joinToString("&")
                val url = if (rest.isEmpty()) real else real + (if ('?' in real) "&" else "?") + rest
                val host = try {
                    java.net.URI(real).host
                } catch (e: Exception) {
                    "?"
                }
                val t0 = System.currentTimeMillis()
                try {
                    val req = Request.Builder().url(url).header("User-Agent", ua ?: "libtorrent").build()
                    client.newCall(req).execute().use { r ->
                        val body = r.body?.bytes() ?: ByteArray(0)
                        Log.w(TorrentEngine.TAG, "tracker proxy $host: HTTP ${r.code}, ${body.size} B, ${System.currentTimeMillis() - t0} ms" +
                            (if (body.size < 300) " " + String(body, Charsets.ISO_8859_1).filter { it in ' '..'~' } else ""))
                        respond(s, r.code, body)
                    }
                } catch (e: Exception) {
                    Log.w(TorrentEngine.TAG, "tracker proxy $host: ${e.javaClass.simpleName}: ${e.message} (${System.currentTimeMillis() - t0} ms)")
                    respond(s, 200, failure("ManoTV: " + (e.message ?: e.javaClass.simpleName)))
                }
            }
        } catch (_: Throwable) {
        }
    }
}
