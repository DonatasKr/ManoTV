package lt.manotv.torrent

import android.content.Context
import android.os.StatFs
import android.system.Os
import android.util.Log
import org.libtorrent4j.AnnounceEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lt.manotv.data.Prefs
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.TrackerAlert
import org.libtorrent4j.alerts.TrackerErrorAlert
import org.libtorrent4j.alerts.TrackerReplyAlert
import org.libtorrent4j.alerts.TrackerWarningAlert
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Torrentų variklis: libtorrent4j sesija, failų sąrašas, srautinis atkūrimas per [StreamServer].
 * Režimas – tik transliacija: siunčiamas tik langas aplink žiūrimą vietą, peržiūrėta dalis
 * atlaisvinama diske, niekam nieko neįkeliama (upload išjungtas), išėjus duomenys ištrinami.
 */
class TorrentEngine(private val ctx: Context, private val prefs: Prefs) {

    data class TFile(val index: Int, val path: String, val name: String, val size: Long) {
        val ext: String get() = name.substringAfterLast('.', "").lowercase()
        val isVideo: Boolean get() = ext in VIDEO
        val isSub: Boolean get() = ext in SUBS
    }

    data class Item(val hash: String, val name: String, val size: Long, val files: List<TFile>, val added: Long) {
        val videos: List<TFile> get() = files.filter { it.isVideo }.sortedBy { it.path.lowercase() }
    }

    data class Status(
        val state: String,
        val downRate: Int,
        val upRate: Int,
        val peers: Int,
        val seeds: Int,
        val bufferAhead: Long,
        val diskBytes: Long,
        val tracker: String?,
        val warning: String?,
    )

    companion object {
        const val TAG = "ManoTV-T"
        private val LOG_KEYS = listOf("announce", "tracker", "listen", "route", "endpoint", "socket", "error", "fail", "http")
        private val PASSKEY = Regex("(passkey=|/)([0-9a-f]{24,})", RegexOption.IGNORE_CASE)
        fun hidePasskey(s: String): String = PASSKEY.replace(s) { it.groupValues[1] + "***" }
        private const val MB = 1024L * 1024
        val VIDEO = setOf("mkv", "mp4", "m4v", "avi", "mov", "webm", "ts", "m2ts", "mpg", "mpeg", "wmv", "flv", "3gp")
        val SUBS = setOf("srt", "ass", "ssa", "sub", "vtt")
        val EXTRA_TRACKERS = listOf(
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.torrent.eu.org:451/announce",
            "udp://exodus.desync.com:6969/announce",
            "udp://open.demonii.com:1337/announce",
            "udp://tracker.openbittorrent.com:6969/announce",
            "https://tracker.gbitt.info:443/announce",
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Vidinė atmintis (ext4) – ten veikia vietos atlaisvinimas (punch hole)
    private val dataDir = File(ctx.noBackupFilesDir, "tstream").apply { mkdirs() }
    private val metaDir = File(ctx.filesDir, "torrent_meta").apply { mkdirs() }
    private val tmpDir = File(ctx.cacheDir, "magnet").apply { mkdirs() }

    val server = StreamServer()

    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val infos = HashMap<String, TorrentInfo>()
    private var session: SessionManager? = null

    @Volatile private var active: Stream? = null
    private val trackerMsgs = ConcurrentHashMap<String, String>()

    private val ready = scope.launch {
        wipeData()
        loadItems()
    }

    /** Ištrina visus laikinus duomenis (ir senos versijos atsisiuntimus). */
    private fun wipeData() {
        try {
            dataDir.listFiles()?.forEach { it.deleteRecursively() }
        } catch (_: Throwable) {
        }
        try {
            ctx.getExternalFilesDir(null)?.let { File(it, "torrents").deleteRecursively() }
        } catch (_: Throwable) {
        }
        metaDir.listFiles()?.filter { it.name.endsWith(".resume") }?.forEach { it.delete() }
    }

    // ---------- Sąrašas ----------

    private fun loadItems() {
        try {
            val list = metaDir.listFiles()?.filter { it.name.endsWith(".torrent") }?.mapNotNull { f ->
                try {
                    val ti = TorrentInfo(f)
                    val item = toItem(ti, f.lastModified())
                    synchronized(infos) { infos[item.hash] = ti }
                    item
                } catch (e: Exception) {
                    null
                }
            }.orEmpty()
            _items.value = list.sortedByDescending { it.added }
        } catch (e: Throwable) {
            _error.value = "Torrentai šiame įrenginyje nepalaikomi (reikia Android 9 ar naujesnės): ${e.message}"
        }
    }

    private fun toItem(ti: TorrentInfo, added: Long): Item {
        val fs = ti.files()
        val files = (0 until fs.numFiles())
            .filter { !fs.padFileAt(it) }
            .map { i -> TFile(i, fs.filePath(i), fs.fileName(i), fs.fileSize(i)) }
        return Item(ti.infoHash().toHex(), ti.name(), ti.totalSize(), files, added)
    }

    private fun info(hash: String): TorrentInfo {
        synchronized(infos) { infos[hash]?.let { return it } }
        val ti = TorrentInfo(File(metaDir, "$hash.torrent"))
        synchronized(infos) { infos[hash] = ti }
        return ti
    }

    suspend fun addTorrentFile(bytes: ByteArray): Item = withContext(Dispatchers.IO) {
        val ti = TorrentInfo(bytes)
        val hash = ti.infoHash().toHex()
        File(metaDir, "$hash.torrent").writeBytes(bytes)
        synchronized(infos) { infos[hash] = ti }
        val item = toItem(ti, System.currentTimeMillis())
        _items.value = listOf(item) + _items.value.filter { it.hash != hash }
        item
    }

    suspend fun addMagnet(uri: String): Item = withContext(Dispatchers.IO) {
        _busy.value = "Gaunama torrento informacija…"
        try {
            val bytes = session().fetchMagnet(uri, 120, tmpDir)
                ?: throw IOException("nepavyko gauti torrento informacijos (nėra peer'ų?)")
            addTorrentFile(bytes)
        } finally {
            _busy.value = null
        }
    }

    suspend fun remove(hash: String) = withContext(Dispatchers.IO) {
        if (active?.item?.hash == hash) stopStream()
        File(metaDir, "$hash.torrent").delete()
        File(metaDir, "$hash.resume").delete()
        synchronized(infos) { infos.remove(hash) }
        _items.value = _items.value.filter { it.hash != hash }
    }

    suspend fun clearAllData() = withContext(Dispatchers.IO) {
        stopStream()
        delay(500)
        wipeData()
    }

    /** Realiai diske užimta vieta (failai „skylėti“, todėl skaičiuojami blokai, ne ilgis). */
    fun usedBytes(): Long = dataDir.walkTopDown().filter { it.isFile }.sumOf { allocated(it) }

    private fun allocated(f: File): Long = try {
        Os.stat(f.absolutePath).st_blocks * 512L
    } catch (e: Throwable) {
        0L
    }

    fun freeBytes(): Long = try {
        StatFs(dataDir.absolutePath).availableBytes
    } catch (e: Exception) {
        -1L
    }

    // ---------- Sesija ----------

    private val alertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.TRACKER_ERROR.swig(), AlertType.TRACKER_REPLY.swig(), AlertType.TRACKER_WARNING.swig(),
            AlertType.URL_SEED.swig(), AlertType.LISTEN_FAILED.swig(), AlertType.LISTEN_SUCCEEDED.swig(),
            AlertType.TORRENT_ERROR.swig(), AlertType.FILE_ERROR.swig(), AlertType.DHT_BOOTSTRAP.swig(),
            AlertType.STATE_CHANGED.swig(), AlertType.ADD_TORRENT.swig(), AlertType.SCRAPE_FAILED.swig(),
            AlertType.TRACKER_ANNOUNCE.swig(), AlertType.LOG.swig(), AlertType.TORRENT_LOG.swig(),
        )

        override fun alert(alert: Alert<*>) {
            try {
                val t = alert.type()
                val msg = alert.message()
                if (t == AlertType.LOG || t == AlertType.TORRENT_LOG) {
                    val l = msg.lowercase()
                    if (LOG_KEYS.any { it in l }) Log.w(TAG, "$t: ${hidePasskey(msg)}")
                } else {
                    Log.w(TAG, "$t: ${hidePasskey(msg)}")
                }
            } catch (_: Throwable) {
            }
            try {
                if (alert is TrackerAlert<*>) onTracker(alert)
            } catch (_: Throwable) {
            }
        }
    }

    private fun onTracker(a: TrackerAlert<*>) {
        val hash = a.handle().infoHash().toHex()
        if (active?.item?.hash != hash) return
        val host = try {
            TrackerProxy.realHost(a.trackerUrl()) ?: java.net.URI(a.trackerUrl()).host ?: "trackeris"
        } catch (e: Exception) {
            "trackeris"
        }
        val msg = when (a) {
            is org.libtorrent4j.alerts.TrackerAnnounceAlert -> if (trackerMsgs.containsKey(host)) return else "siunčiama užklausa…"
            is TrackerReplyAlert -> "atsakė, ${a.numPeers()} peer'ų"
            is TrackerErrorAlert -> "klaida – " + a.errorMessage().ifBlank { a.error().message ?: "?" }
            is TrackerWarningAlert -> "įspėjimas – " + a.warningMessage()
            else -> return
        }
        trackerMsgs[host] = msg.take(120)
    }

    /** libtorrent (OpenSSL) Android'e neranda sistemos sertifikatų – sudedam juos į vieną PEM failą. */
    private fun setupCaBundle() {
        try {
            val out = File(ctx.filesDir, "cacert.pem")
            if (!out.exists() || out.length() < 1000) {
                val sb = StringBuilder()
                for (d in listOf(File("/apex/com.android.conscrypt/cacerts"), File("/system/etc/security/cacerts"))) {
                    d.listFiles()?.forEach { f ->
                        try {
                            val t = f.readText()
                            val i = t.indexOf("-----BEGIN CERTIFICATE-----")
                            if (i >= 0) sb.append(t.substring(i)).append('\n')
                        } catch (_: Exception) {
                        }
                    }
                    if (sb.isNotEmpty()) break
                }
                if (sb.isNotEmpty()) out.writeText(sb.toString())
            }
            if (out.exists()) Os.setenv("SSL_CERT_FILE", out.absolutePath, true)
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    private fun session(): SessionManager {
        session?.let { return it }
        setupCaBundle()
        val sp = SettingsPack()
            .connectionsLimit(200)
            .activeDownloads(4)
            .activeSeeds(4)
        // Jokio upload: niekam neatidaromi „unchoke“ slotai (ir optimistiniai)
        sp.setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), 0)
        // Skelbtis visiems trackeriams (ne tik pirmam veikiančiam)
        sp.setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
        sp.setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
        // TV neturi IPv6 – be jo mažiau nereikalingų užklausų trackeriams
        sp.setString(settings_pack.string_types.listen_interfaces.swigValue(), "0.0.0.0:6881")
        val s = SessionManager(false)
        s.addListener(alertListener)
        s.start(SessionParams(sp))
        session = s
        return s
    }

    // ---------- Srautas ----------

    suspend fun startStream(item: Item, file: TFile): Stream = withContext(Dispatchers.IO) {
        ready.join()
        stopStream()
        val s = session()
        val ti = info(item.hash)
        // Palaukiam, kol ankstesnis to paties torrento egzempliorius bus pašalintas ir ištrintas
        for (i in 0 until 50) {
            if (s.find(ti.infoHash()) == null) break
            delay(100)
        }
        val onDisk = File(dataDir, file.path)
        for (i in 0 until 30) {
            if (!onDisk.exists()) break
            delay(100)
        }
        trackerMsgs.clear()
        val subs = subtitleFiles(item, file)
        // Failo prioritetas ne 0 – kad duomenys būtų rašomi į tikrą failą (ne .parts); toliau valdoma dalimis
        val prios = Array(ti.numFiles()) { i ->
            if (i == file.index || subs.any { it.index == i }) Priority.DEFAULT else Priority.IGNORE
        }
        s.download(ti, dataDir, null, prios, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
        var th: TorrentHandle? = null
        for (i in 0 until 100) {
            th = s.find(ti.infoHash())
            if (th != null && th.isValid) break
            delay(100)
        }
        val h = th ?: throw IOException("nepavyko paleisti torrento")
        h.unsetFlags(TorrentFlags.AUTO_MANAGED)
        h.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)

        // Lango dydis pagal laisvą vietą
        val free = freeBytes().let { if (it < 0) 2048 * MB else it }
        val budget = (free - 300 * MB).coerceAtLeast(96 * MB)
        val aheadB = (budget * 0.55).toLong().coerceIn(48 * MB, 300 * MB)
        val behindB = (budget * 0.25).toLong().coerceIn(24 * MB, 160 * MB)

        val st = Stream(item, file, subs, h, ti, aheadB, behindB)
        st.prime()

        // libtorrent 2.1 TorrentInfo nebeturi trackerių – imam juos iš .torrent failo patys.
        // HTTPS trackeriai aptarnaujami per vietinį tarpininką (Android TLS), nes libtorrent OpenSSL jų nepasiekia.
        try {
            val list = ArrayList<Pair<String, Int>>()
            try {
                h.trackers().forEach { list.add(it.url() to it.tier()) }
            } catch (_: Throwable) {
            }
            Bencode.trackers(File(metaDir, "${item.hash}.torrent").readBytes()).forEach { t ->
                if (list.none { it.first == t.first }) list.add(t)
            }
            if (!ti.isPrivate) {
                val maxTier = (list.maxOfOrNull { it.second } ?: -1) + 1
                EXTRA_TRACKERS.filter { u -> list.none { it.first == u } }.forEach { list.add(it to maxTier) }
            }
            val entries = list.map { (url, tier) ->
                val u = if (url.startsWith("https://", ignoreCase = true)) TrackerProxy.wrap(url) else url
                AnnounceEntry(u).also { it.tier(tier.coerceIn(0, 200).toShort()) }
            }
            h.replaceTrackers(entries)
        } catch (e: Throwable) {
            Log.w(TAG, "trackers: $e")
        }
        h.resume()
        if (!ti.isPrivate) {
            try {
                h.forceReannounce()
                h.forceDHTAnnounce()
            } catch (_: Throwable) {
            }
        }
        try {
            Log.w(TAG, "trackers: " + h.trackers().joinToString(" | ") { hidePasskey(it.url()) + " tier=" + it.tier() })
        } catch (e: Throwable) {
            Log.w(TAG, "trackers: $e")
        }
        Log.w(TAG, "stream start ${item.name} / ${file.name} private=${ti.isPrivate} free=${free / MB}MB ahead=${aheadB / MB}MB behind=${behindB / MB}MB")
        File(metaDir, "${item.hash}.torrent").setLastModified(System.currentTimeMillis())
        active = st
        server.source = st
        scope.launch {
            while (!st.closed) {
                delay(3000)
                try {
                    st.maintain()
                } catch (e: Throwable) {
                    Log.w(TAG, "maintain: $e")
                }
            }
        }
        st
    }

    /** Sustabdo ir ištrina viską iš disko (nieko nedalinam ir nepaliekam). */
    fun stopStream() {
        val st = active ?: return
        active = null
        st.closed = true
        if (server.source === st) server.source = null
        st.closeFile()
        trackerMsgs.clear()
        try {
            st.th.clearPieceDeadlines()
            session?.remove(st.th, SessionHandle.DELETE_FILES)
        } catch (_: Throwable) {
        }
        scope.launch {
            delay(3000)
            if (active == null) wipeData()
        }
    }

    private fun subtitleFiles(item: Item, video: TFile): List<TFile> {
        val subs = item.files.filter { it.isSub && it.size < 5_000_000 }
        val base = video.name.substringBeforeLast('.').lowercase()
        val same = subs.filter { it.name.lowercase().startsWith(base) }
        return (same.ifEmpty { if (item.videos.size <= 1) subs else emptyList() }).take(20)
    }

    fun savedPosition(hash: String, idx: Int): Long = prefs.getLong("tpos_${hash}_$idx")

    fun savePosition(hash: String, idx: Int, ms: Long) = prefs.putLong("tpos_${hash}_$idx", ms)

    inner class Stream(
        val item: Item,
        val file: TFile,
        val subs: List<TFile>,
        val th: TorrentHandle,
        private val ti: TorrentInfo,
        aheadBytes: Long,
        behindBytes: Long,
    ) : StreamServer.Source {
        override val length: Long = file.size
        override val name: String = file.name
        @Volatile override var closed: Boolean = false

        private val pieceLen = ti.pieceLength().toLong()
        private val fileOffset = ti.files().fileOffset(file.index)
        private val firstPiece = (fileOffset / pieceLen).toInt()
        private val lastPiece = ((fileOffset + file.size - 1) / pieceLen).toInt()
        private val urgent = maxOf(4, (24L * MB / pieceLen).toInt())
        private val ahead = maxOf(urgent * 2, (aheadBytes / pieceLen).toInt())
        private val behind = maxOf(4, (behindBytes / pieceLen).toInt())
        private val headEnd = firstPiece + maxOf(urgent, (16L * MB / pieceLen).toInt()) - 1
        private val tailStart = lastPiece - maxOf(2, (8L * MB / pieceLen).toInt()) + 1
        private val subPieces = BitSet()
        private val wanted = BitSet()
        private val freed = BitSet()
        private val lock = Any()
        private val onDisk = File(dataDir, file.path)
        private var raf: RandomAccessFile? = null
        @Volatile private var readPos = 0L
        private var window = -1
        @Volatile private var punchOk = true
        @Volatile private var rechecking = false
        @Volatile private var warning: String? = null

        private fun pieceOf(pos: Long) = ((fileOffset + pos) / pieceLen).toInt().coerceIn(firstPiece, lastPiece)

        /** Visada laikomos dalys: pradžia, galas (MKV cues / MP4 moov) ir subtitrai. */
        private fun keep(p: Int) = p <= headEnd || p >= tailStart || subPieces.get(p)

        fun prime() {
            val fs = ti.files()
            for (sf in subs) {
                val a = (fs.fileOffset(sf.index) / pieceLen).toInt()
                val b = ((fs.fileOffset(sf.index) + maxOf(1L, sf.size) - 1) / pieceLen).toInt()
                subPieces.set(a, b + 1)
            }
            val pr = Array(ti.numPieces()) { Priority.IGNORE }
            synchronized(lock) {
                for (p in firstPiece..lastPiece) if (keep(p)) {
                    pr[p] = Priority.TOP_PRIORITY
                    wanted.set(p)
                }
                var p = subPieces.nextSetBit(0)
                while (p >= 0) {
                    if (p < pr.size) {
                        pr[p] = Priority.TOP_PRIORITY
                        wanted.set(p)
                    }
                    p = subPieces.nextSetBit(p + 1)
                }
            }
            th.prioritizePieces(pr)
            for (p in firstPiece..minOf(headEnd, lastPiece)) th.setPieceDeadline(p, 100 + (p - firstPiece) * 60)
            for (p in maxOf(firstPiece, tailStart)..lastPiece) th.setPieceDeadline(p, 300)
            var sp = subPieces.nextSetBit(0)
            while (sp >= 0) {
                th.setPieceDeadline(sp, 2000)
                sp = subPieces.nextSetBit(sp + 1)
            }
            setWindow(firstPiece)
        }

        /** Siunčiamas tik langas [piece, piece+ahead]; kas už jo ribų – nebesiunčiama. */
        private fun setWindow(piece: Int) {
            synchronized(lock) {
                if (piece == window) return
                window = piece
                val end = minOf(lastPiece, piece + ahead - 1)
                var i = wanted.nextSetBit(0)
                while (i >= 0) {
                    if ((i < piece || i > end) && !keep(i)) {
                        th.piecePriority(i, Priority.IGNORE)
                        wanted.clear(i)
                    }
                    i = wanted.nextSetBit(i + 1)
                }
                for (p in piece..end) if (!wanted.get(p)) {
                    th.piecePriority(p, Priority.TOP_PRIORITY)
                    wanted.set(p)
                }
                for (k in 0 until urgent) {
                    val p = piece + k
                    if (p > lastPiece) break
                    if (!th.havePiece(p)) th.setPieceDeadline(p, 200 + k * 120)
                }
            }
        }

        /** Grįžus į jau atlaisvintą vietą – libtorrent turi „pamiršti“ tas dalis (patikrinimas iš naujo). */
        private fun refetch() {
            synchronized(lock) {
                if (freed.isEmpty) return
                freed.clear()
                window = -1
            }
            Log.w(TAG, "seek atgal į atlaisvintą dalį – tikrinama iš naujo")
            rechecking = true
            th.forceRecheck()
        }

        override fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
            if (pos >= length) return -1
            readPos = pos
            val piece = pieceOf(pos)
            if (synchronized(lock) { freed.get(piece) }) refetch()
            setWindow(piece)
            while (!th.havePiece(piece)) {
                if (closed) return -1
                Thread.sleep(40)
            }
            val pieceEnd = (piece + 1L) * pieceLen - fileOffset
            val n = minOf(len.toLong(), pieceEnd - pos, length - pos).toInt()
            while (true) {
                if (closed) return -1
                val r = synchronized(this) {
                    try {
                        val f = raf ?: (if (onDisk.exists()) RandomAccessFile(onDisk, "r").also { raf = it } else null)
                        if (f == null) 0 else {
                            f.seek(pos)
                            f.read(buf, off, n)
                        }
                    } catch (e: IOException) {
                        0
                    }
                }
                if (r > 0) return r
                Thread.sleep(50)
            }
        }

        /** Kas kelias sekundes: atlaisvina diske peržiūrėtą dalį (paliekant [behind] atgal). */
        fun maintain() {
            if (closed) return
            val state = th.status().state().name
            if (rechecking) {
                if (state.startsWith("CHECKING")) return
                rechecking = false
                th.resume()
            }
            if (!punchOk) return
            val limit = pieceOf(readPos) - behind
            if (limit <= firstPiece) return
            val bits = th.status(TorrentHandle.QUERY_PIECES).pieces()
            val n = bits.size()
            val runs = ArrayList<IntRange>()
            synchronized(lock) {
                var a = -1
                for (p in firstPiece until limit) {
                    val can = p < n && !keep(p) && !freed.get(p) && bits.getBit(p)
                    if (can && a < 0) a = p
                    if (!can && a >= 0) {
                        runs.add(a until p)
                        a = -1
                    }
                }
                if (a >= 0) runs.add(a until limit)
            }
            for (r in runs) {
                if (closed) return
                val from = maxOf(0L, r.first * pieceLen - fileOffset)
                val to = minOf(file.size, (r.last + 1L) * pieceLen - fileOffset)
                val rc = Hole.punch(onDisk, from, to - from)
                if (rc != 0) {
                    punchOk = false
                    warning = "Šiame TV nepavyksta atlaisvinti vietos ($rc) – failas užims vietą"
                    Log.w(TAG, "punch hole nepavyko: $rc")
                    return
                }
                synchronized(lock) { freed.set(r.first, r.last + 1) }
            }
        }

        fun status(): Status {
            val st = th.status(TorrentHandle.QUERY_PIECES)
            val bits = st.pieces()
            val n = bits.size()
            var p = pieceOf(readPos)
            var bufBytes = 0L
            while (p <= lastPiece && p < n && bits.getBit(p) && !synchronized(lock) { freed.get(p) }) {
                bufBytes += pieceLen
                p++
            }
            val tr = trackerMsgs.entries.sortedBy { it.key }.joinToString(" · ") { "${it.key}: ${it.value}" }
            val free = freeBytes()
            val warn = warning ?: if (free in 0..(150 * MB)) "Baigiasi vieta TV atmintyje (${free / MB} MB)" else null
            return Status(
                state = st.state().name,
                downRate = st.downloadRate(),
                upRate = st.uploadRate(),
                peers = st.numPeers(),
                seeds = st.numSeeds(),
                bufferAhead = bufBytes - ((readPos + fileOffset) % pieceLen).coerceAtMost(bufBytes),
                diskBytes = allocated(onDisk),
                tracker = tr.ifEmpty { null },
                warning = warn,
            )
        }

        /** Pilnai atsisiųsti subtitrų failai. */
        fun readySubtitles(): List<File> = try {
            val prog = th.fileProgress()
            subs.filter { (prog.getOrNull(it.index) ?: 0L) >= it.size }.map { File(dataDir, it.path) }.filter { it.exists() }
        } catch (e: Throwable) {
            emptyList()
        }

        fun closeFile() {
            synchronized(this) {
                try {
                    raf?.close()
                } catch (_: Exception) {
                }
                raf = null
            }
        }
    }
}
