package lt.manotv.torrent

/** Minimalus bencode skaitytuvas – .torrent failo trackeriams (announce / announce-list). */
object Bencode {

    fun trackers(b: ByteArray): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        try {
            val root = Parser(b).value() as? Map<*, *> ?: return out
            (root["announce-list"] as? List<*>)?.forEachIndexed { tier, l ->
                (l as? List<*>)?.forEach { u -> (u as? ByteArray)?.let { out.add(String(it, Charsets.UTF_8).trim() to tier) } }
            }
            (root["announce"] as? ByteArray)?.let { a ->
                val s = String(a, Charsets.UTF_8).trim()
                if (out.none { it.first == s }) out.add(0, s to 0)
            }
        } catch (_: Throwable) {
        }
        return out.filter { it.first.contains("://") }.distinctBy { it.first }
    }

    private class Parser(val b: ByteArray) {
        var i = 0

        fun value(): Any? = when (b[i].toInt().toChar()) {
            'd' -> {
                i++
                val m = LinkedHashMap<String, Any?>()
                while (b[i] != 'e'.code.toByte()) {
                    val k = String(str(), Charsets.UTF_8)
                    m[k] = value()
                }
                i++
                m
            }
            'l' -> {
                i++
                val l = ArrayList<Any?>()
                while (b[i] != 'e'.code.toByte()) l.add(value())
                i++
                l
            }
            'i' -> {
                i++
                val s = i
                while (b[i] != 'e'.code.toByte()) i++
                val v = String(b, s, i - s).toLongOrNull() ?: 0L
                i++
                v
            }
            else -> str()
        }

        fun str(): ByteArray {
            val s = i
            while (b[i] != ':'.code.toByte()) i++
            val n = String(b, s, i - s).toInt()
            i++
            val r = b.copyOfRange(i, i + n)
            i += n
            return r
        }
    }
}
