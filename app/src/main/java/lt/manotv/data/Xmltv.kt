package lt.manotv.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream

/** Srautinis XMLTV skaitytuvas – į DB rašo tik tų kanalų programą, kurie yra grojaraščiuose. */
object Xmltv {

    /**
     * @param fileIdx šaltinio numeris; [owner] užtikrina, kad tas pats kanalas iš kelių šaltinių nesidubliuotų.
     * @return įrašytų laidų skaičius
     */
    fun import(
        input: InputStream,
        fileIdx: Int,
        owner: HashMap<String, Int>,
        wantedIds: Set<String>,
        wantedNames: Set<String>,
        minT: Long,
        maxT: Long,
        w: Db.EpgWriter,
    ): Int {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)
        try {
            p.defineEntityReplacementText("nbsp", " ")
        } catch (_: Exception) {
        }
        var count = 0
        try {
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    when (p.name) {
                        "channel" -> readChannel(p, fileIdx, owner, wantedIds, wantedNames, w)
                        "programme" -> if (readProgramme(p, fileIdx, owner, wantedIds, minT, maxT, w)) count++
                    }
                }
                ev = p.next()
            }
        } catch (e: Exception) {
            // Sugadintas failo galas – paliekame tai, ką spėjome perskaityti
            if (count == 0) throw e
        }
        return count
    }

    private fun safeText(p: XmlPullParser): String = try {
        p.nextText().trim()
    } catch (e: Exception) {
        ""
    }

    private fun readChannel(
        p: XmlPullParser, fileIdx: Int, owner: HashMap<String, Int>,
        ids: Set<String>, names: Set<String>, w: Db.EpgWriter,
    ) {
        val id = (p.getAttributeValue(null, "id") ?: "").trim().lowercase()
        val display = ArrayList<String>()
        var icon = ""
        val depth = p.depth
        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) break
            if (ev == XmlPullParser.END_TAG && p.depth == depth) break
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "display-name" -> display.add(safeText(p))
                    "icon" -> icon = p.getAttributeValue(null, "src") ?: icon
                }
            }
        }
        if (id.isEmpty()) return
        val norms = display.map { Names.norm(it) }.filter { it.isNotEmpty() }
        val wanted = id in ids || norms.any { it in names }
        if (wanted && owner[id] == null) {
            owner[id] = fileIdx
            w.channel(id, norms.distinct().joinToString("\n"), icon)
        }
    }

    private fun readProgramme(
        p: XmlPullParser, fileIdx: Int, owner: HashMap<String, Int>,
        ids: Set<String>, minT: Long, maxT: Long, w: Db.EpgWriter,
    ): Boolean {
        val ch = (p.getAttributeValue(null, "channel") ?: "").trim().lowercase()
        val start = parseTime(p.getAttributeValue(null, "start"))
        val stop0 = parseTime(p.getAttributeValue(null, "stop"))
        val stop = if (stop0 > start) stop0 else start + 30 * 60_000L
        val depth = p.depth

        var own = owner[ch]
        if (own == null && ch in ids) {
            owner[ch] = fileIdx
            own = fileIdx
        }
        val want = own == fileIdx && start > 0 && stop > minT && start < maxT
        if (!want) {
            skip(p, depth)
            return false
        }
        var title = ""
        var desc = ""
        var cat = ""
        var icon = ""
        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) break
            if (ev == XmlPullParser.END_TAG && p.depth == depth) break
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "title" -> {
                        val lt = p.getAttributeValue(null, "lang") == "lt"
                        val t = safeText(p)
                        if (title.isEmpty() || (lt && t.isNotEmpty())) title = t
                    }
                    "desc" -> {
                        val lt = p.getAttributeValue(null, "lang") == "lt"
                        val t = safeText(p)
                        if (desc.isEmpty() || (lt && t.isNotEmpty())) desc = t
                    }
                    "category" -> {
                        val t = safeText(p)
                        if (cat.isEmpty()) cat = t
                    }
                    "icon" -> icon = p.getAttributeValue(null, "src") ?: icon
                }
            }
        }
        w.programme(ch, start, stop, title, desc, cat, icon)
        return true
    }

    private fun skip(p: XmlPullParser, depth: Int) {
        while (true) {
            val ev = p.next()
            if (ev == XmlPullParser.END_DOCUMENT) return
            if (ev == XmlPullParser.END_TAG && p.depth == depth) return
        }
    }

    /** "20261128150000 +0200" -> epoch ms */
    fun parseTime(s0: String?): Long {
        val s = s0?.trim() ?: return 0
        if (s.length < 12) return 0
        fun num(a: Int, b: Int): Int {
            if (b > s.length) return -1
            var r = 0
            for (i in a until b) {
                val c = s[i]
                if (c < '0' || c > '9') return -1
                r = r * 10 + (c - '0')
            }
            return r
        }
        val y = num(0, 4)
        val mo = num(4, 6)
        val d = num(6, 8)
        val h = num(8, 10)
        val mi = num(10, 12)
        val sec = num(12, 14).let { if (it < 0) 0 else it }
        if (y < 0 || mo < 1 || mo > 12 || d < 1 || h < 0 || mi < 0) return 0
        var ms = (daysFromCivil(y, mo, d) * 86400L + h * 3600L + mi * 60L + sec) * 1000L
        val plus = s.indexOf('+', 12)
        val idx = if (plus >= 0) plus else s.indexOf('-', 12)
        if (idx >= 0) {
            val oh = num(idx + 1, idx + 3)
            val om = num(idx + 3, idx + 5).let { if (it < 0) 0 else it }
            if (oh >= 0) {
                val off = (oh * 60L + om) * 60_000L
                ms -= if (s[idx] == '+') off else -off
            }
        }
        return ms
    }

    private fun daysFromCivil(y0: Int, m: Int, d: Int): Long {
        val y = if (m <= 2) y0 - 1 else y0
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = (m + 9) % 12
        val doy = (153 * mp + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097L + doe - 719468L
    }
}
