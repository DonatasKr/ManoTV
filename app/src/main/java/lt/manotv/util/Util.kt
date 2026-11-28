package lt.manotv.util

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object TimeFmt {
    fun hm(t: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

    fun dayStart(t: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = t
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private val wd = arrayOf("", "Sk", "Pr", "An", "Tr", "Kt", "Pn", "Št")

    fun dayLabel(offset: Int): String = when (offset) {
        0 -> "Šiandien"
        -1 -> "Vakar"
        1 -> "Rytoj"
        else -> {
            val c = Calendar.getInstance()
            c.timeInMillis = dayStart(System.currentTimeMillis()) + offset * 86_400_000L + 3_600_000L
            wd[c.get(Calendar.DAY_OF_WEEK)] + " " + SimpleDateFormat("MM-dd", Locale.getDefault()).format(c.time)
        }
    }

    fun ago(t: Long): String {
        if (t <= 0) return "niekada"
        val m = (System.currentTimeMillis() - t) / 60_000
        return when {
            m < 1 -> "ką tik"
            m < 60 -> "prieš $m min."
            m < 60 * 24 -> "prieš ${m / 60} val."
            else -> "prieš ${m / 1440} d."
        }
    }

    fun minutes(ms: Long): String {
        val m = ms / 60_000
        return if (m < 60) "$m min." else "${m / 60} val. ${m % 60} min."
    }
}

object Fmt {
    fun size(b: Long): String = when {
        b < 0 -> "?"
        b < 1024 -> "$b B"
        b < 1024L * 1024 -> "${b / 1024} KB"
        b < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
        else -> String.format(Locale.US, "%.2f GB", b / 1073741824.0)
    }

    fun rate(bps: Int): String = if (bps < 1024 * 1024) "${bps / 1024} KB/s" else String.format(Locale.US, "%.1f MB/s", bps / 1048576.0)

    fun dur(ms: Long): String {
        val t = ms / 1000
        val h = t / 3600
        val m = (t % 3600) / 60
        val s = t % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }
}

object Net {
    fun localIp(): String? = try {
        val all = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress }
        (all.firstOrNull { it.isSiteLocalAddress } ?: all.firstOrNull())?.hostAddress
    } catch (e: Exception) {
        null
    }
}

object Qr {
    fun bitmap(text: String, size: Int = 480): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
        val w = m.width
        val h = m.height
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) px[y * w + x] = if (m.get(x, y)) -0x1000000 else -0x1
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        return bmp
    }
}
