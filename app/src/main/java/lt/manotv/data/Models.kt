package lt.manotv.data

data class Playlist(
    val id: Long = 0,
    val name: String = "",
    val url: String = "",
    val epgUrl: String = "",
    val userAgent: String = "",
    /** auto = iš grojaraščio, detect = visiems automatiškai, shift, flussonic, xc, none */
    val catchupMode: String = "auto",
    /** 0 = iš grojaraščio */
    val catchupDays: Int = 0,
    val skipVod: Boolean = true,
    val updated: Long = 0,
    val channelCount: Int = 0,
    val lastError: String = "",
)

data class Channel(
    val id: Long,
    val playlistId: Long,
    val key: String,
    val number: Int,
    val name: String,
    val url: String,
    val logo: String,
    val group: String,
    val tvgId: String,
    val tvgName: String,
    val shiftMin: Int,
    val catchupMode: String,
    val catchupSource: String,
    val catchupDays: Int,
    val userAgent: String,
    val referrer: String,
    val favorite: Boolean = false,
    val locked: Boolean = false,
    val hidden: Boolean = false,
    val groupLocked: Boolean = false,
    val groupHidden: Boolean = false,
) {
    val hasArchive: Boolean get() = catchupMode.isNotEmpty() && catchupDays > 0
    val isLocked: Boolean get() = locked || groupLocked
    val isHidden: Boolean get() = hidden || groupHidden
    val archiveMs: Long get() = catchupDays * 86_400_000L
}

data class Programme(
    val start: Long,
    val stop: Long,
    val title: String,
    val desc: String = "",
    val category: String = "",
    val icon: String = "",
) {
    fun isLive(now: Long) = now >= start && now < stop
    fun progress(t: Long): Float =
        if (stop <= start) 0f else ((t - start).toFloat() / (stop - start).toFloat()).coerceIn(0f, 1f)

    fun shifted(ms: Long): Programme = if (ms == 0L) this else copy(start = start + ms, stop = stop + ms)
}

data class GroupInfo(val name: String, val count: Int, val locked: Boolean, val hidden: Boolean)

object Names {
    private val prefix = Regex("^[a-z]{2,4}\\s*[:|]\\s*")
    private val brackets = Regex("[\\[(][^\\])]*[\\])]")
    private val quality = Regex("\\b(fhd|uhd|hd|sd|4k|hevc|h265|h264|50fps|60fps|backup|orig|lq|hq)\\b")

    /** Normalizuotas pavadinimas EPG susiejimui: "LT: LRT HD" -> "lrt" */
    fun norm(s: String): String {
        if (s.isBlank()) return ""
        var t = s.lowercase().trim()
        t = prefix.replace(t, "")
        t = brackets.replace(t, " ")
        t = quality.replace(t, " ")
        val sb = StringBuilder(t.length)
        for (c in t) if (c.isLetterOrDigit()) sb.append(c)
        return sb.toString()
    }
}
