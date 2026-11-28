package lt.manotv.data

import java.util.Calendar

/**
 * Archyvo (catch-up) nuorodų generavimas. Suderinama su Kodi pvr.iptvsimple formatais:
 * default / append / shift / flussonic / xc ir {utc} {lutc} {duration} {Y}-{m}-{d} ... žymomis.
 */
object Catchup {
    private val xcRe = Regex("""^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\d+)(\.[A-Za-z0-9]+)?$""")
    private val fsRe = Regex("""^(https?://[^/]+)/(.*)/([^/]*)(mpegts|\.m3u8)(\?.*)?$""")
    private val tokRe = Regex("\\$\\{([a-z_]+)\\}|\\{([a-zA-Z_]+)(?::([^}]*))?\\}")

    fun isXtream(url: String): Boolean = xcRe.matches(url.substringBefore('?'))

    /** Flussonic tipo nuorodos: .../kanalas/index.m3u8, video.m3u8, mono.m3u8, mpegts */
    fun isFlussonic(url: String): Boolean =
        Regex("""^https?://[^/]+/.+/(index|video|mono|playlist)?(\.m3u8|mpegts)(\?.*)?$""").matches(url)

    /** "auto" paverčia konkrečiu režimu pagal nuorodos formą. */
    fun resolveMode(mode: String, url: String, source: String): String = when (mode) {
        "auto" -> when {
            isXtream(url) -> "xc"
            isFlussonic(url) -> "flussonic"
            else -> "shift"
        }
        "default", "append" -> if (source.isBlank()) "shift" else mode
        else -> mode
    }

    fun buildUrl(ch: Channel, startMs: Long, endMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val url = ch.url
        val tpl = when (ch.catchupMode) {
            "default" -> if (ch.catchupSource.startsWith("http", ignoreCase = true)) ch.catchupSource else url + ch.catchupSource
            "append" -> url + ch.catchupSource
            "xc" -> xc(url) ?: shift(url)
            "flussonic" -> flussonic(url) ?: shift(url)
            else -> shift(url)
        }
        return format(tpl, startMs, endMs, nowMs)
    }

    private fun shift(url: String) = url + (if (url.contains('?')) "&" else "?") + "utc={utc}&lutc={lutc}"

    private fun xc(url: String): String? {
        val m = xcRe.matchEntire(url) ?: return null
        val host = m.groupValues[1]
        val user = m.groupValues[2]
        val pass = m.groupValues[3]
        val id = m.groupValues[4]
        val ext = if (m.groupValues[5].equals(".m3u8", ignoreCase = true)) ".m3u8" else ".ts"
        return "$host/timeshift/$user/$pass/{duration:60}/{Y}-{m}-{d}:{H}-{M}/$id$ext"
    }

    private fun flussonic(url: String): String? {
        val m = fsRe.matchEntire(url) ?: return null
        val host = m.groupValues[1]
        val chId = m.groupValues[2]
        val list = m.groupValues[3]
        val kind = m.groupValues[4]
        val q = m.groupValues[5]
        return if (kind == "mpegts") "$host/$chId/timeshift_abs-{utc}.ts$q"
        else "$host/$chId/${list.ifEmpty { "index" }}-{utc}-{duration}.m3u8$q"
    }

    fun format(tpl: String, startMs: Long, endMs: Long, nowMs: Long): String {
        val utc = startMs / 1000
        val end = endMs / 1000
        val lutc = nowMs / 1000
        val dur = (end - utc).coerceAtLeast(60)
        return tokRe.replace(tpl) { m ->
            val dollar = m.groupValues[1]
            if (dollar.isNotEmpty()) {
                when (dollar) {
                    "start", "utc" -> utc.toString()
                    "end", "utcend" -> end.toString()
                    "now", "timestamp", "lutc" -> lutc.toString()
                    "offset" -> (lutc - utc).toString()
                    "duration" -> dur.toString()
                    else -> m.value
                }
            } else {
                val name = m.groupValues[2]
                val arg = m.groupValues[3]
                val div = arg.toLongOrNull()?.takeIf { it > 0 } ?: 1L
                when (name) {
                    "utc", "start" -> if (arg.isNotEmpty()) fmt(arg, startMs) else utc.toString()
                    "utcend", "end" -> if (arg.isNotEmpty()) fmt(arg, endMs) else end.toString()
                    "lutc", "now", "timestamp" -> if (arg.isNotEmpty()) fmt(arg, nowMs) else lutc.toString()
                    "duration" -> (dur / div).toString()
                    "offset" -> ((lutc - utc) / div).toString()
                    "Y", "m", "d", "H", "M", "S" -> fmt(name, startMs)
                    else -> m.value
                }
            }
        }
    }

    private fun p2(i: Int) = if (i < 10) "0$i" else i.toString()

    private fun fmt(f: String, ms: Long): String {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        val sb = StringBuilder()
        for (ch in f) {
            sb.append(
                when (ch) {
                    'Y' -> c.get(Calendar.YEAR).toString()
                    'm' -> p2(c.get(Calendar.MONTH) + 1)
                    'd' -> p2(c.get(Calendar.DAY_OF_MONTH))
                    'H' -> p2(c.get(Calendar.HOUR_OF_DAY))
                    'M' -> p2(c.get(Calendar.MINUTE))
                    'S' -> p2(c.get(Calendar.SECOND))
                    else -> ch.toString()
                }
            )
        }
        return sb.toString()
    }
}
