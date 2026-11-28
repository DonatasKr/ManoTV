package lt.manotv.data

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

object Http {
    const val DEFAULT_UA = "VLC/3.0.20 LibVLC/3.0.20"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    val playerClient: OkHttpClient by lazy {
        client.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()
    }

    /** Parsisiunčia nuorodą (arba nukopijuoja vietinį failą) į [dest]. */
    fun download(url: String, dest: File, ua: String) {
        val u = url.trim()
        if (u.startsWith("file://") || u.startsWith("/")) {
            File(u.removePrefix("file://")).copyTo(dest, overwrite = true)
            return
        }
        val req = Request.Builder().url(u).header("User-Agent", ua.ifBlank { DEFAULT_UA }).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Tuščias atsakymas")
            dest.outputStream().use { out -> body.byteStream().copyTo(out, 64 * 1024) }
        }
        if (dest.length() == 0L) throw IOException("Tuščias failas")
    }

    /** Atidaro failą, automatiškai atpažindamas gzip. */
    fun openMaybeGzip(f: File): InputStream {
        val bis = BufferedInputStream(FileInputStream(f), 64 * 1024)
        bis.mark(4)
        val b1 = bis.read()
        val b2 = bis.read()
        bis.reset()
        return if (b1 == 0x1f && b2 == 0x8b) BufferedInputStream(GZIPInputStream(bis, 64 * 1024), 64 * 1024) else bis
    }
}
