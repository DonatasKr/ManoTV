package lt.manotv.data

import java.io.BufferedReader
import java.net.URLDecoder

data class ParsedChannel(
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
)

class ParsedPlaylist(val channels: List<ParsedChannel>, val epgUrls: List<String>)

object M3uParser {
    private val attrRe = Regex("""([A-Za-z0-9_\-]+)\s*=\s*"([^"]*)"""")

    fun attrs(s: String): Map<String, String> {
        val m = HashMap<String, String>()
        for (r in attrRe.findAll(s)) m[r.groupValues[1].lowercase()] = r.groupValues[2].trim()
        return m
    }

    fun normMode(raw: String): String = when (raw.trim().lowercase()) {
        "" -> ""
        "default", "vod" -> "default"
        "append" -> "append"
        "shift", "timeshift" -> "shift"
        "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> "flussonic"
        "xc", "xtream", "xtreamcodes", "xtream-codes" -> "xc"
        "auto" -> "auto"
        else -> "shift"
    }

    private fun shiftToMin(v: String?): Int? =
        v?.replace(',', '.')?.trim()?.toDoubleOrNull()?.let { (it * 60).toInt() }

    private fun days(a: Map<String, String>): Int? =
        (a["catchup-days"] ?: a["tvg-rec"] ?: a["timeshift"])?.trim()?.toDoubleOrNull()?.toInt()

    fun parse(reader: BufferedReader, skipVod: Boolean): ParsedPlaylist {
        val out = ArrayList<ParsedChannel>(1024)
        val epg = LinkedHashSet<String>()
        var hMode = ""
        var hSource = ""
        var hDays = 0
        var hShift = 0
        var inf: Map<String, String>? = null
        var infName = ""
        var extGrp: String? = null
        var ua = ""
        var ref = ""
        var first = true

        while (true) {
            var line = reader.readLine() ?: break
            if (first) {
                line = line.removePrefix("﻿")
                first = false
            }
            line = line.trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    val a = attrs(line)
                    listOfNotNull(a["url-tvg"], a["x-tvg-url"], a["tvg-url"]).forEach { v ->
                        v.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { epg.add(it) }
                    }
                    hMode = normMode(a["catchup"] ?: a["catchup-type"] ?: "")
                    hSource = a["catchup-source"] ?: ""
                    hDays = days(a) ?: 0
                    hShift = shiftToMin(a["tvg-shift"]) ?: 0
                }

                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val body = line.substringAfter(':', "")
                    var q = false
                    var comma = -1
                    for (i in body.indices) {
                        val c = body[i]
                        if (c == '"') q = !q
                        else if (c == ',' && !q) {
                            comma = i
                            break
                        }
                    }
                    val attrPart = if (comma >= 0) body.substring(0, comma) else body
                    infName = if (comma >= 0) body.substring(comma + 1).trim() else ""
                    inf = attrs(attrPart)
                }

                line.startsWith("#EXTGRP:", ignoreCase = true) -> extGrp = line.substring(8).trim()

                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val opt = line.substring(11).trim()
                    val k = opt.substringBefore('=').trim().lowercase()
                    val v = opt.substringAfter('=', "").trim()
                    when (k) {
                        "http-user-agent" -> ua = v
                        "http-referrer", "http-referer" -> ref = v
                    }
                }

                line.startsWith("#") -> Unit

                else -> {
                    var url = line
                    var lua = ua
                    var lref = ref
                    val pipe = url.indexOf('|')
                    if (pipe > 0) {
                        val opts = url.substring(pipe + 1)
                        url = url.substring(0, pipe)
                        for (kv in opts.split('&')) {
                            val k = kv.substringBefore('=').trim().lowercase()
                            val raw = kv.substringAfter('=', "")
                            val v = try {
                                URLDecoder.decode(raw, "UTF-8")
                            } catch (e: Exception) {
                                raw
                            }
                            when (k) {
                                "user-agent" -> lua = v
                                "referer", "referrer" -> lref = v
                            }
                        }
                    }
                    val a = inf ?: emptyMap()
                    val vod = skipVod && (url.contains("/movie/") || url.contains("/series/"))
                    if (!vod && url.contains("://")) {
                        var mode = normMode(a["catchup"] ?: a["catchup-type"] ?: "")
                        var source = a["catchup-source"] ?: ""
                        if (mode.isEmpty()) {
                            mode = hMode
                            if (source.isEmpty()) source = hSource
                        }
                        val d = days(a) ?: hDays
                        if (mode.isEmpty() && d > 0) mode = "auto"
                        val name = infName.ifEmpty { a["tvg-name"] ?: "" }
                            .ifEmpty { url.substringAfterLast('/') }
                        // Kai kurie tiekėjai group-title rašo tik numerį, o tikrą pavadinimą – #EXTGRP
                        val gt = (a["group-title"] ?: "").substringBefore(';').trim()
                        val eg = extGrp?.trim().orEmpty()
                        val group = if (eg.isNotEmpty() && (gt.isEmpty() || gt.all { it.isDigit() })) eg else gt.ifEmpty { eg }
                        out.add(
                            ParsedChannel(
                                name = name,
                                url = url,
                                logo = a["tvg-logo"] ?: a["logo"] ?: "",
                                group = group.ifEmpty { "Kiti" },
                                tvgId = a["tvg-id"] ?: "",
                                tvgName = a["tvg-name"] ?: "",
                                shiftMin = shiftToMin(a["tvg-shift"]) ?: hShift,
                                catchupMode = mode,
                                catchupSource = source,
                                catchupDays = d,
                                userAgent = lua,
                                referrer = lref,
                            )
                        )
                    }
                    inf = null
                    infName = ""
                    extGrp = null
                    ua = ""
                    ref = ""
                }
            }
        }
        return ParsedPlaylist(out, epg.toList())
    }
}
