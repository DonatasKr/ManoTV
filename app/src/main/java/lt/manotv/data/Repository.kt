package lt.manotv.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private val ADULT = Regex("(?i)(xxx|adult|18\\+|porn|erotic|эрот|взросл|для взрослых)")

class Repository(private val ctx: Context) {
    val db = Db(ctx)
    val prefs = Prefs(ctx)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val started = AtomicBoolean(false)

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists

    private val _channels = MutableStateFlow<List<Channel>>(emptyList())
    val channels: StateFlow<List<Channel>> = _channels

    private val _groups = MutableStateFlow<List<GroupInfo>>(emptyList())
    val groups: StateFlow<List<GroupInfo>> = _groups

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy

    private val _epgVersion = MutableStateFlow(0)
    val epgVersion: StateFlow<Int> = _epgVersion

    private val _epgInfo = MutableStateFlow("")
    val epgInfo: StateFlow<String> = _epgInfo

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages

    @Volatile private var epgMap: Map<Long, String> = emptyMap()
    @Volatile private var groupPrefs: Map<String, Pair<Boolean, Boolean>> = emptyMap()

    fun toast(msg: String) {
        _messages.tryEmit(msg)
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            try {
                reload()
            } catch (e: Exception) {
                toast("Klaida įkeliant duomenis: ${e.message}")
            }
            _loaded.value = true
            autoRefresh()
            while (true) {
                delay(3_600_000L)
                autoRefresh()
            }
        }
    }

    // ---------- Įkėlimas iš DB ----------

    private fun reload() {
        _playlists.value = db.playlists()
        groupPrefs = db.groupPrefs()
        val idx = db.epgIndex()
        val raw = db.loadChannels()
        val map = HashMap<Long, String>(raw.size * 2)
        val list = raw.map { ch ->
            val gp = groupPrefs[ch.group]
            val epg = resolveEpg(ch, idx)
            if (epg != null) map[ch.id] = epg
            val logo = if (ch.logo.isBlank() && epg != null) idx.icons[epg] ?: "" else ch.logo
            ch.copy(groupLocked = gp?.first ?: false, groupHidden = gp?.second ?: false, logo = logo)
        }
        epgMap = map
        _channels.value = list
        rebuildGroups(list)
        updateEpgInfo()
    }

    private fun updateEpgInfo() {
        val n = db.programmeCount()
        val t = prefs.epgUpdated
        _epgInfo.value = if (t == 0L) "Dar neatnaujinta"
        else "$n laidų · atnaujinta " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(t))
    }

    private fun resolveEpg(ch: Channel, idx: Db.EpgIndex): String? {
        val id = ch.tvgId.trim().lowercase()
        if (id.isNotEmpty() && id in idx.ids) return id
        val n1 = Names.norm(ch.tvgName)
        if (n1.isNotEmpty()) idx.byName[n1]?.let { return it }
        val n2 = Names.norm(ch.name)
        if (n2.isNotEmpty()) idx.byName[n2]?.let { return it }
        return null
    }

    private fun rebuildGroups(list: List<Channel>) {
        val counts = LinkedHashMap<String, Int>()
        for (c in list) counts[c.group] = (counts[c.group] ?: 0) + 1
        _groups.value = counts.entries.map { (name, n) ->
            val gp = groupPrefs[name]
            GroupInfo(name, n, gp?.first ?: false, gp?.second ?: false)
        }
    }

    // ---------- Grojaraščiai ----------

    suspend fun savePlaylist(p: Playlist, content: String?): Long = withContext(Dispatchers.IO) {
        var id = db.savePlaylist(p)
        if (content != null) {
            val f = File(ctx.filesDir, "playlist_$id.m3u")
            f.writeText(content)
            id = db.savePlaylist(p.copy(id = id, url = "file://" + f.absolutePath))
        }
        _playlists.value = db.playlists()
        id
    }

    suspend fun deletePlaylist(id: Long) = withContext(Dispatchers.IO) {
        db.deletePlaylist(id)
        File(ctx.filesDir, "playlist_$id.m3u").delete()
        reload()
    }

    suspend fun refreshPlaylist(id: Long): Boolean = lock.withLock { doRefreshPlaylist(id) }

    suspend fun refreshEpg(): Boolean = lock.withLock { doRefreshEpg() }

    suspend fun refreshAll() = lock.withLock {
        for (p in db.playlists()) doRefreshPlaylist(p.id)
        doRefreshEpg()
    }

    private suspend fun autoRefresh() {
        lock.withLock {
            val now = System.currentTimeMillis()
            var changed = false
            for (p in db.playlists()) {
                if (now - p.updated > 24 * 3_600_000L) {
                    doRefreshPlaylist(p.id)
                    changed = true
                }
            }
            if (changed || now - prefs.epgUpdated > 12 * 3_600_000L || db.programmeCount() == 0) doRefreshEpg()
        }
    }

    private fun resolve(pc: ParsedChannel, p: Playlist): ParsedChannel {
        var mode = pc.catchupMode
        var days = pc.catchupDays
        when (p.catchupMode) {
            "auto", "" -> Unit
            "none" -> mode = ""
            "detect" -> mode = "auto"
            else -> mode = p.catchupMode
        }
        if (p.catchupDays > 0 && mode.isNotEmpty()) days = p.catchupDays
        if (mode.isNotEmpty() && days <= 0) days = 7
        if (mode.isNotEmpty()) mode = Catchup.resolveMode(mode, pc.url, pc.catchupSource)
        return pc.copy(catchupMode = mode, catchupDays = if (mode.isEmpty()) 0 else days)
    }

    private suspend fun doRefreshPlaylist(id: Long): Boolean = withContext(Dispatchers.IO) {
        val p = db.playlists().firstOrNull { it.id == id } ?: return@withContext false
        _busy.value = "Atnaujinamas „${p.name}“…"
        try {
            val f = File(ctx.cacheDir, "pl_${p.id}.m3u")
            Http.download(p.url, f, p.userAgent.ifBlank { prefs.defaultUa })
            val parsed = Http.openMaybeGzip(f).bufferedReader(Charsets.UTF_8).use { M3uParser.parse(it, p.skipVod) }
            f.delete()
            if (parsed.channels.isEmpty()) throw IOException("grojaraštyje nerasta kanalų")
            val rows = parsed.channels.map { resolve(it, p) }
            db.replaceChannels(p.id, rows)
            // Suaugusiųjų grupės pirmą kartą automatiškai paslepiamos ir užrakinamos
            val gp = db.groupPrefs()
            rows.map { it.group }.distinct()
                .filter { ADULT.containsMatchIn(it) && gp[it] == null }
                .forEach { db.setGroupPref(it, true, true) }
            val epgUrl = if (p.epgUrl.isBlank()) parsed.epgUrls.joinToString(",") else p.epgUrl
            db.savePlaylist(
                p.copy(updated = System.currentTimeMillis(), channelCount = rows.size, lastError = "", epgUrl = epgUrl)
            )
            reload()
            true
        } catch (e: Exception) {
            db.savePlaylist(p.copy(lastError = e.message ?: e.javaClass.simpleName))
            toast("Nepavyko atnaujinti „${p.name}“: ${e.message ?: e.javaClass.simpleName}")
            reload()
            false
        } finally {
            _busy.value = null
        }
    }

    fun epgUrls(): List<String> {
        val out = LinkedHashSet<String>()
        _playlists.value.forEach { p -> p.epgUrl.split(',', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add(it) } }
        prefs.epgExtra.split(',', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add(it) }
        return out.toList()
    }

    private suspend fun doRefreshEpg(): Boolean = withContext(Dispatchers.IO) {
        val urls = epgUrls()
        if (urls.isEmpty() || _channels.value.isEmpty()) return@withContext false
        val files = ArrayList<File>()
        val errors = ArrayList<String>()
        try {
            urls.forEachIndexed { i, u ->
                _busy.value = "Siunčiama TV programa (${i + 1}/${urls.size})…"
                try {
                    val f = File(ctx.cacheDir, "epg_$i.xml")
                    Http.download(u, f, prefs.defaultUa)
                    files.add(f)
                } catch (e: Exception) {
                    errors.add("${u.take(60)}: ${e.message}")
                }
            }
            if (files.isEmpty()) {
                toast("Nepavyko parsisiųsti TV programos. ${errors.firstOrNull() ?: ""}")
                return@withContext false
            }
            _busy.value = "Apdorojama TV programa…"
            val chs = _channels.value
            val ids = HashSet<String>()
            val names = HashSet<String>()
            for (c in chs) {
                val id = c.tvgId.trim().lowercase()
                if (id.isNotEmpty()) ids.add(id)
                Names.norm(c.tvgName).let { if (it.isNotEmpty()) names.add(it) }
                Names.norm(c.name).let { if (it.isNotEmpty()) names.add(it) }
            }
            val now = System.currentTimeMillis()
            val minT = now - 15 * Db.DAY
            val maxT = now + 10 * Db.DAY
            var count = 0
            db.replaceEpg { w ->
                val owner = HashMap<String, Int>()
                files.forEachIndexed { fi, f ->
                    try {
                        Http.openMaybeGzip(f).use { inp -> count += Xmltv.import(inp, fi, owner, ids, names, minT, maxT, w) }
                    } catch (e: Exception) {
                        errors.add("EPG ${fi + 1}: ${e.message}")
                    }
                }
            }
            prefs.epgUpdated = now
            reload()
            _epgVersion.value = _epgVersion.value + 1
            if (count == 0) toast("TV programa įkelta, bet nerasta atitinkančių kanalų (patikrinkite tvg-id).")
            else if (errors.isNotEmpty()) toast("TV programa: $count laidų. Klaidos: ${errors.first()}")
            true
        } finally {
            files.forEach { it.delete() }
            _busy.value = null
        }
    }

    // ---------- Žymos ----------

    fun setChannelFlags(key: String, favorite: Boolean, locked: Boolean, hidden: Boolean) {
        _channels.value = _channels.value.map {
            if (it.key == key) it.copy(favorite = favorite, locked = locked, hidden = hidden) else it
        }
        scope.launch { db.setChannelPref(key, favorite, locked, hidden) }
    }

    fun setGroupFlags(name: String, locked: Boolean, hidden: Boolean) {
        groupPrefs = groupPrefs + (name to Pair(locked, hidden))
        val list = _channels.value.map { if (it.group == name) it.copy(groupLocked = locked, groupHidden = hidden) else it }
        _channels.value = list
        rebuildGroups(list)
        scope.launch { db.setGroupPref(name, locked, hidden) }
    }

    fun playlistUa(id: Long): String = _playlists.value.firstOrNull { it.id == id }?.userAgent ?: ""

    fun bumpEpg() {
        _epgVersion.value = _epgVersion.value + 1
    }

    // ---------- TV programa ----------

    private fun shiftMs(ch: Channel) = (ch.shiftMin + prefs.epgOffsetMin) * 60_000L

    fun hasEpg(ch: Channel) = epgMap.containsKey(ch.id)

    suspend fun nowNext(ch: Channel, now: Long): List<Programme> = withContext(Dispatchers.IO) {
        val id = epgMap[ch.id] ?: return@withContext emptyList()
        val s = shiftMs(ch)
        db.nowNext(id, now - s).map { it.shifted(s) }
    }

    suspend fun programmes(ch: Channel, from: Long, to: Long): List<Programme> = withContext(Dispatchers.IO) {
        val id = epgMap[ch.id] ?: return@withContext emptyList()
        val s = shiftMs(ch)
        db.programmes(id, from - s, to - s).map { it.shifted(s) }
    }

    suspend fun programmeAt(ch: Channel, t: Long): Programme? = withContext(Dispatchers.IO) {
        val id = epgMap[ch.id] ?: return@withContext null
        val s = shiftMs(ch)
        db.programmeAt(id, t - s)?.shifted(s)
    }

    suspend fun nextAfter(ch: Channel, t: Long): Programme? = withContext(Dispatchers.IO) {
        val id = epgMap[ch.id] ?: return@withContext null
        val s = shiftMs(ch)
        db.nextAfter(id, t - s)?.shifted(s)
    }
}
