package lt.manotv.server

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * Mažas HTTP serveris, veikiantis tik kol atidarytas „Pridėti grojaraštį“ ekranas.
 * Telefonu atidarius http://<TV IP>:<port> galima įklijuoti nuorodą arba įkelti .m3u failą.
 */
class PhoneServer(
    private val mode: Mode = Mode.PLAYLIST,
    private val onSubmit: suspend (Map<String, String>) -> String,
) {
    enum class Mode { PLAYLIST, TORRENT }

    private var server: ServerSocket? = null

    /** Paleidžia serverį fone; [onPort] gauna prievadą (arba null, jei nepavyko). */
    fun start(scope: CoroutineScope, onPort: (Int?) -> Unit) {
        scope.launch(Dispatchers.IO) {
            for (p in listOf(8080, 8081, 8888, 9090, 18080)) {
                try {
                    server = ServerSocket(p)
                    break
                } catch (_: IOException) {
                }
            }
            val s = server
            withContext(Dispatchers.Main) { onPort(s?.localPort) }
            if (s == null) return@launch
            try {
                while (isActive) {
                    val sock = try {
                        s.accept()
                    } catch (e: IOException) {
                        break
                    }
                    launch { handle(sock) }
                }
            } finally {
                try {
                    s.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun stop() {
        try {
            server?.close()
        } catch (_: Exception) {
        }
        server = null
    }

    private fun readLine(inp: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = inp.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
            if (buf.size() > 16_384) break
        }
        return buf.toString("ISO-8859-1")
    }

    private suspend fun handle(sock: Socket) {
        try {
            sock.use { s ->
                s.soTimeout = 20_000
                val input = BufferedInputStream(s.getInputStream())
                val request = readLine(input) ?: return
                val headers = HashMap<String, String>()
                while (true) {
                    val l = readLine(input) ?: break
                    if (l.isEmpty()) break
                    val i = l.indexOf(':')
                    if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
                }
                val parts = request.split(' ')
                val method = parts.getOrNull(0) ?: ""
                val path = parts.getOrNull(1) ?: "/"
                val out = s.getOutputStream()
                if (method == "POST") {
                    val len = headers["content-length"]?.toIntOrNull() ?: 0
                    if (len > 40_000_000) {
                        respond(out, 413, page("Failas per didelis."))
                        return
                    }
                    val body = ByteArray(len)
                    var read = 0
                    while (read < len) {
                        val r = input.read(body, read, len - read)
                        if (r < 0) break
                        read += r
                    }
                    val form = parseForm(String(body, 0, read, Charsets.UTF_8))
                    val msg = try {
                        onSubmit(form)
                    } catch (e: Exception) {
                        "Klaida: ${e.message}"
                    }
                    respond(out, 200, page(msg))
                } else if (path == "/" || path.startsWith("/?")) {
                    respond(out, 200, page(null))
                } else {
                    respond(out, 404, "Not found")
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun parseForm(s: String): Map<String, String> {
        val m = HashMap<String, String>()
        for (kv in s.split('&')) {
            if (kv.isEmpty()) continue
            val k = kv.substringBefore('=')
            val v = kv.substringAfter('=', "")
            try {
                m[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
            } catch (_: Exception) {
            }
        }
        return m
    }

    private fun respond(out: OutputStream, code: Int, html: String) {
        val body = html.toByteArray(Charsets.UTF_8)
        val status = when (code) {
            200 -> "OK"
            404 -> "Not Found"
            else -> "Error"
        }
        val head = "HTTP/1.1 $code $status\r\nContent-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun page(msg: String?): String =
        (if (mode == Mode.TORRENT) HTML_TORRENT else HTML)
            .replace("%MSG%", if (msg == null) "" else "<div class=\"msg\">${esc(msg)}</div>")

    companion object {
        private const val HTML_TORRENT = """<!doctype html><html lang="lt"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>ManoTV torrentai</title>
<style>
body{font-family:system-ui,-apple-system,sans-serif;background:#07090f;color:#f2f4f8;margin:0;padding:20px;max-width:560px}
h1{font-size:22px;margin:4px 0 4px}p{color:#9aa3b2;font-size:14px;margin:0 0 10px}
label{display:block;margin:16px 0 6px;color:#9aa3b2;font-size:14px}
input,textarea{width:100%;box-sizing:border-box;padding:13px;border-radius:12px;border:1px solid #2a3245;background:#111622;color:#fff;font-size:16px}
textarea{height:90px}
button{margin-top:22px;width:100%;padding:15px;border:0;border-radius:12px;background:linear-gradient(90deg,#7c5cff,#22d3ee);color:#fff;font-size:17px;font-weight:600}
.msg{padding:14px;border-radius:12px;background:#15263a;margin:12px 0;border:1px solid #22d3ee55}
.or{text-align:center;color:#6b7385;margin:14px 0 0;font-size:13px}
</style></head><body>
<h1>ManoTV · Torrentas</h1><p>Įkelkite .torrent failą arba įklijuokite magnet nuorodą – failą pasirinksite televizoriuje.</p>
%MSG%
<form method="post" action="/" accept-charset="utf-8" onsubmit="return go(this)">
<label>.torrent failas</label><input id="f" type="file" accept=".torrent,application/x-bittorrent">
<input type="hidden" name="torrent_b64" id="b">
<div class="or">arba</div>
<label>Magnet nuoroda</label><textarea name="magnet" placeholder="magnet:?xt=urn:btih:..."></textarea>
<button type="submit">Siųsti į televizorių</button>
</form>
<script>
var ready=false;
function go(form){var f=document.getElementById('f').files[0];if(!f||ready)return true;
var r=new FileReader();r.onload=function(){var s=r.result;document.getElementById('b').value=s.substring(s.indexOf(',')+1);ready=true;form.submit();};r.readAsDataURL(f);return false;}
</script></body></html>"""

        private const val HTML = """<!doctype html><html lang="lt"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>ManoTV</title>
<style>
body{font-family:system-ui,-apple-system,sans-serif;background:#07090f;color:#f2f4f8;margin:0;padding:20px;max-width:560px}
h1{font-size:22px;margin:4px 0 4px}p{color:#9aa3b2;font-size:14px;margin:0 0 10px}
label{display:block;margin:16px 0 6px;color:#9aa3b2;font-size:14px}
input{width:100%;box-sizing:border-box;padding:13px;border-radius:12px;border:1px solid #2a3245;background:#111622;color:#fff;font-size:16px}
button{margin-top:22px;width:100%;padding:15px;border:0;border-radius:12px;background:linear-gradient(90deg,#7c5cff,#22d3ee);color:#fff;font-size:17px;font-weight:600}
.msg{padding:14px;border-radius:12px;background:#15263a;margin:12px 0;border:1px solid #22d3ee55}
.or{text-align:center;color:#6b7385;margin:14px 0 0;font-size:13px}
</style></head><body>
<h1>ManoTV</h1><p>Grojaraščio pridėjimas televizoriuje</p>
%MSG%
<form method="post" action="/" accept-charset="utf-8" onsubmit="return go(this)">
<label>Pavadinimas</label><input name="name" placeholder="Mano IPTV">
<label>M3U / M3U8 nuoroda</label><input name="url" inputmode="url" placeholder="http://...">
<div class="or">arba</div>
<label>M3U failas iš telefono</label><input id="f" type="file" accept=".m3u,.m3u8,.txt,audio/x-mpegurl,application/vnd.apple.mpegurl,application/x-mpegurl">
<input type="hidden" name="content" id="c">
<label>EPG (XMLTV) nuoroda – neprivaloma</label><input name="epg" inputmode="url" placeholder="http://.../epg.xml.gz">
<label>User-Agent – neprivaloma</label><input name="ua" placeholder="pvz. VLC/3.0.20">
<button type="submit">Siųsti į televizorių</button>
</form>
<p style="margin-top:18px">Jei užpildysite tik EPG laukelį – jis bus pridėtas kaip papildomas TV programos šaltinis.</p>
<script>
var ready=false;
function go(form){var f=document.getElementById('f').files[0];if(!f||ready)return true;
var r=new FileReader();r.onload=function(){document.getElementById('c').value=r.result;ready=true;form.submit();};r.readAsText(f);return false;}
</script></body></html>"""
    }
}
