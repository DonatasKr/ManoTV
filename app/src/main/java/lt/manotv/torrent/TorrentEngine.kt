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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lt.manotv.data.Prefs
import org.libtorrent4j.AddTorrentParams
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
import org.libtorrent4j.alerts.SaveResumeDataAlert
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Torrentų variklis: libtorrent4j sesija, failų sąrašas, srautinis atkūrimas per [StreamServer]. */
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
        val fileProgress: Float,
        val bufferAhead: Long,
    )

    companion object {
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
    private val dataDir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "torrents").apply { mkdirs() }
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

    init {
        scope.launch { loadItems() }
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
        deleteData(hash)
        File(metaDir, "$hash.torrent").delete()
        synchronized(infos) { infos.remove(hash) }
        _items.value = _items.value.filter { it.hash != hash }
    }

    private fun deleteData(hash: String) {
        try {
            val s = session
            val ti = info(hash)
            if (s != null) s.find(ti.infoHash())?.let { th -> s.remove(th, SessionHandle.DELETE_FILES) }
            val item = toItem(ti, 0)
            item.files.forEach { File(dataDir, it.path).delete() }
            if (item.files.size > 1 || item.files.firstOrNull()?.path?.contains('/') == true) {
                File(dataDir, item.name).deleteRecursively()
            }
            File(dataDir, ".$hash.parts").delete()
        } catch (_: Throwable) {
        }
        File(metaDir, "$hash.resume").delete()
    }

    suspend fun clearAllData() = withContext(Dispatchers.IO) {
        stopStream()
        _items.value.forEach { deleteData(it.hash) }
        dataDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    fun usedBytes(): Long = dataDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun freeBytes(): Long = try {
        StatFs(dataDir.absolutePath).availableBytes
    } catch (e: Exception) {
        -1L
    }

    // ---------- Sesija ----------

    private val resumeListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(AlertType.SAVE_RESUME_DATA.swig())

        override fun alert(alert: Alert<*>) {
            val a = alert as? SaveResumeDataAlert ?: return
            try {
                val hash = a.handle().infoHash().toHex()
                if (File(metaDir, "$hash.torrent").exists()) {
                    File(metaDir, "$hash.resume").writeBytes(AddTorrentParams.writeResumeDataBuf(a.params()))
                }
            } catch (_: Throwable) {
            }
        }
    }

    private val logListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.TRACKER_ERROR.swig(), AlertType.TRACKER_REPLY.swig(), AlertType.TRACKER_WARNING.swig(),
            AlertType.URL_SEED.swig(), AlertType.LISTEN_FAILED.swig(), AlertType.LISTEN_SUCCEEDED.swig(),
            AlertType.TORRENT_ERROR.swig(), AlertType.FILE_ERROR.swig(), AlertType.DHT_BOOTSTRAP.swig(),
            AlertType.STATE_CHANGED.swig(), AlertType.ADD_TORRENT.swig(), AlertType.SCRAPE_FAILED.swig(),
        )

        override fun alert(alert: Alert<*>) {
            try {
                Log.w("ManoTV-T", "${alert.type()}: ${alert.message()}")
            } catch (_: Throwable) {
            }
        }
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
            .uploadRateLimit(uploadLimitBytes())
        val s = SessionManager(false)
        s.addListener(resumeListener)
        s.addListener(logListener)
        s.start(SessionParams(sp))
        session = s
        return s
    }

    private fun uploadLimitBytes(): Int = prefs.torrentUploadKb.let { if (it <= 0) 0 else it * 1024 }

    fun applySettings() {
        try {
            session?.uploadRateLimit(uploadLimitBytes())
        } catch (_: Throwable) {
        }
    }

    // ---------- Srautas ----------

    suspend fun startStream(item: Item, file: TFile): Stream = withContext(Dispatchers.IO) {
        stopStream()
        val s = session()
        val ti = info(item.hash)
        val subs = subtitleFiles(item, file)
        val prios = Array(ti.numFiles()) { i ->
            if (i == file.index || subs.any { it.index == i }) Priority.TOP_PRIORITY else Priority.IGNORE
        }
        val resume = File(metaDir, "${item.hash}.resume").takeIf { it.exists() }
        s.download(ti, dataDir, resume, prios, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
        var th: TorrentHandle? = null
        for (i in 0 until 100) {
            th = s.find(ti.infoHash())
            if (th != null && th.isValid) break
            delay(100)
        }
        val h = th ?: throw IOException("nepavyko paleisti torrento")
        h.unsetFlags(TorrentFlags.AUTO_MANAGED)
        h.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        h.prioritizeFiles(prios)
        val have = try {
            h.trackers().map { it.url() }.toSet()
        } catch (e: Throwable) {
            emptySet()
        }
        EXTRA_TRACKERS.filter { it !in have }.forEach { url ->
            try {
                h.addTracker(AnnounceEntry(url))
            } catch (_: Throwable) {
            }
        }
        h.resume()
        try {
            h.forceReannounce()
            h.forceDHTAnnounce()
        } catch (_: Throwable) {
        }
        Log.w("ManoTV-T", "stream start ${item.name} / ${file.name} state=${h.status().state()} paused=${h.status().flags()}")
        File(metaDir, "${item.hash}.torrent").setLastModified(System.currentTimeMillis())
        val st = Stream(item, file, subs, h, ti)
        st.prime()
        active = st
        server.source = st
        cleanupOld(item.hash)
        st
    }

    fun stopStream() {
        val st = active ?: return
        active = null
        st.closed = true
        if (server.source === st) server.source = null
        st.closeFile()
        try {
            st.th.clearPieceDeadlines()
            st.th.saveResumeData()
            if (!prefs.torrentSeedAfter) st.th.pause()
        } catch (_: Throwable) {
        }
    }

    /** Ištrina senų (>3 d.) torrentų duomenis ir atlaisvina vietą, kai jos mažai. */
    private fun cleanupOld(keep: String) {
        try {
            val now = System.currentTimeMillis()
            val others = _items.value.filter { it.hash != keep }.sortedBy { it.added }
            others.filter { now - File(metaDir, "${it.hash}.torrent").lastModified() > 3 * 86_400_000L }
                .forEach { deleteData(it.hash) }
            for (o in others) {
                if (freeBytes() < 0 || freeBytes() > 2L * 1024 * 1024 * 1024) break
                deleteData(o.hash)
            }
        } catch (_: Throwable) {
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
    ) : StreamServer.Source {
        override val length: Long = file.size
        override val name: String = file.name
        @Volatile override var closed: Boolean = false

        private val pieceLen = ti.pieceLength().toLong()
        private val fileOffset = ti.files().fileOffset(file.index)
        private val firstPiece = (fileOffset / pieceLen).toInt()
        private val lastPiece = ((fileOffset + file.size - 1) / pieceLen).toInt()
        private val ahead = maxOf(4, (24L * 1024 * 1024 / pieceLen).toInt())
        private val onDisk = File(dataDir, file.path)
        private var raf: RandomAccessFile? = null
        @Volatile private var readPos = 0L
        private var window = -1

        private fun pieceOf(pos: Long) = ((fileOffset + pos) / pieceLen).toInt().coerceIn(firstPiece, lastPiece)

        fun prime() {
            setWindow(firstPiece)
            // Failo pradžia (~16 MB) ir galas (~8 MB – MP4 moov / MKV cues) – kad atkūrimas prasidėtų greitai
            val head = maxOf(ahead, (16L * 1024 * 1024 / pieceLen).toInt())
            for (i in 0 until head) {
                val p = firstPiece + i
                if (p > lastPiece) break
                if (!th.havePiece(p)) th.setPieceDeadline(p, 100 + i * 60)
            }
            val tail = maxOf(2, (8L * 1024 * 1024 / pieceLen).toInt())
            for (p in maxOf(firstPiece, lastPiece - tail + 1)..lastPiece) if (!th.havePiece(p)) th.setPieceDeadline(p, 300)
            // Subtitrai
            val fs = ti.files()
            for (sf in subs) {
                val a = (fs.fileOffset(sf.index) / pieceLen).toInt()
                val b = ((fs.fileOffset(sf.index) + maxOf(1L, sf.size) - 1) / pieceLen).toInt()
                for (p in a..b) if (!th.havePiece(p)) th.setPieceDeadline(p, 2000)
            }
        }

        @Synchronized
        private fun setWindow(piece: Int) {
            if (piece == window) return
            window = piece
            for (i in 0 until ahead) {
                val p = piece + i
                if (p > lastPiece) break
                if (!th.havePiece(p)) th.setPieceDeadline(p, 200 + i * 120)
            }
        }

        override fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
            if (pos >= length) return -1
            readPos = pos
            val piece = pieceOf(pos)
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

        fun status(): Status {
            val st = th.status()
            var p = pieceOf(readPos)
            var bufBytes = 0L
            var guard = 0
            while (p <= lastPiece && guard < 400 && th.havePiece(p)) {
                bufBytes += pieceLen
                p++
                guard++
            }
            val done = try {
                th.fileProgress().getOrNull(file.index) ?: 0L
            } catch (e: Throwable) {
                0L
            }
            return Status(
                state = st.state().name,
                downRate = st.downloadRate(),
                upRate = st.uploadRate(),
                peers = st.numPeers(),
                seeds = st.numSeeds(),
                fileProgress = if (file.size > 0) (done.toFloat() / file.size).coerceIn(0f, 1f) else 0f,
                bufferAhead = bufBytes - ((readPos + fileOffset) % pieceLen).coerceAtMost(bufBytes),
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
