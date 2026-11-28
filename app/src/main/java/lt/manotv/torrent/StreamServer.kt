package lt.manotv.torrent

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Lokalus HTTP serveris (127.0.0.1), per kurį VLC skaito torrento failą.
 * Palaiko Range užklausas; skaitymas blokuojasi, kol reikalinga dalis atsisiunčiama.
 */
class StreamServer {
    interface Source {
        val length: Long
        val name: String
        val closed: Boolean

        /** Grąžina perskaitytų baitų skaičių arba -1, jei srautas uždarytas. Gali blokuotis. */
        fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int
    }

    @Volatile var source: Source? = null
    private var ss: ServerSocket? = null
    private var port = 0

    @Synchronized
    private fun ensure(): Int {
        ss?.let { if (!it.isClosed) return port }
        val s = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        ss = s
        port = s.localPort
        thread(isDaemon = true, name = "stream-accept") {
            while (!s.isClosed) {
                val c = try {
                    s.accept()
                } catch (e: IOException) {
                    break
                }
                thread(isDaemon = true, name = "stream-conn") { handle(c) }
            }
        }
        return port
    }

    fun url(name: String): String {
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "http://127.0.0.1:${ensure()}/${System.nanoTime()}/$safe"
    }

    private fun readLine(inp: InputStream): String? {
        val b = ByteArrayOutputStream()
        while (true) {
            val c = inp.read()
            if (c < 0) return if (b.size() == 0) null else b.toString("ISO-8859-1")
            if (c == '\n'.code) break
            if (c != '\r'.code) b.write(c)
            if (b.size() > 8192) break
        }
        return b.toString("ISO-8859-1")
    }

    private fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "avi" -> "video/x-msvideo"
        "ts", "m2ts" -> "video/mp2t"
        "mov" -> "video/quicktime"
        "mp3" -> "audio/mpeg"
        else -> "application/octet-stream"
    }

    private fun handle(sock: Socket) {
        try {
            sock.use { s ->
                s.tcpNoDelay = true
                val inp = BufferedInputStream(s.getInputStream())
                val req = readLine(inp) ?: return
                val headers = HashMap<String, String>()
                while (true) {
                    val l = readLine(inp) ?: break
                    if (l.isEmpty()) break
                    val i = l.indexOf(':')
                    if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
                }
                val method = req.substringBefore(' ')
                val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
                val src = source
                if (src == null || src.closed) {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                    return
                }
                val total = src.length
                var start = 0L
                var end = total - 1
                var partial = false
                headers["range"]?.let { r ->
                    val m = Regex("bytes=(\\d*)-(\\d*)").find(r)
                    if (m != null) {
                        val a = m.groupValues[1]
                        val b = m.groupValues[2]
                        if (a.isNotEmpty()) {
                            start = a.toLong()
                            if (b.isNotEmpty()) end = minOf(b.toLong(), total - 1)
                        } else if (b.isNotEmpty()) {
                            start = maxOf(0L, total - b.toLong())
                        }
                        partial = true
                    }
                }
                if (start >= total) {
                    out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                    return
                }
                val len = end - start + 1
                val head = StringBuilder()
                head.append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                head.append("Content-Type: ").append(mime(src.name)).append("\r\n")
                head.append("Accept-Ranges: bytes\r\n")
                head.append("Content-Length: ").append(len).append("\r\n")
                if (partial) head.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(total).append("\r\n")
                head.append("Connection: close\r\n\r\n")
                out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                if (method == "HEAD") {
                    out.flush()
                    return
                }
                val buf = ByteArray(64 * 1024)
                var pos = start
                val stop = end + 1
                while (pos < stop) {
                    if (source !== src) break
                    val want = minOf(buf.size.toLong(), stop - pos).toInt()
                    val n = src.read(pos, buf, 0, want)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    pos += n
                }
                out.flush()
            }
        } catch (_: Exception) {
        }
    }
}
