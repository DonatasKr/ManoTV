package lt.manotv.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import lt.manotv.App
import lt.manotv.data.Channel
import lt.manotv.data.Playlist
import lt.manotv.data.Programme
import lt.manotv.data.Repository
import lt.manotv.torrent.TorrentEngine
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

const val ALL = "\u0000all"
const val FAV = "\u0000fav"

sealed class Screen {
    data object Home : Screen()
    data class Player(val channel: Channel, val archiveStart: Long? = null, val token: Long = System.nanoTime()) : Screen()
    data class AddPlaylist(val editId: Long? = null) : Screen()
    data object Manage : Screen()
    data class TorrentPlayer(val hash: String, val fileIndex: Int, val token: Long = System.nanoTime()) : Screen()
}

enum class Tab { TV, GUIDE, SEARCH, TORRENTS, SETTINGS }

class PinRequest(val title: String, val setNew: Boolean, val settings: Boolean, val onOk: () -> Unit)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val repo: Repository = (app as App).repo
    val torrents: TorrentEngine by lazy { (app as App).torrents }
    val prefs get() = repo.prefs

    var screen by mutableStateOf<Screen>(Screen.Home)
    var tab by mutableStateOf(Tab.TV)
    var pinRequest by mutableStateOf<PinRequest?>(null)
    /** Kanalas, kurį fokusuoti grįžus į sąrašą */
    var focusKey by mutableStateOf<String?>(null)

    val showHidden = MutableStateFlow(false)
    val group = MutableStateFlow(ALL)
    val tick = MutableStateFlow(System.currentTimeMillis())

    private var unlockedUntil = 0L
    private var settingsUntil = 0L

    val visible: StateFlow<List<Channel>> = combine(repo.channels, showHidden) { list, sh ->
        if (sh) list else list.filter { !it.isHidden }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val groupNames: StateFlow<List<String>> = visible.map { l -> l.map { it.group }.distinct() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val hasFavorites: StateFlow<Boolean> = visible.map { l -> l.any { it.favorite } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val inGroup: StateFlow<List<Channel>> = combine(visible, group) { l, g -> filterGroup(l, g) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val nnCache = ConcurrentHashMap<Long, Pair<Long, List<Programme>>>()

    init {
        repo.start()
        viewModelScope.launch {
            while (true) {
                delay(30_000)
                tick.value = System.currentTimeMillis()
            }
        }
        viewModelScope.launch {
            repo.epgVersion.collect { nnCache.clear() }
        }
        viewModelScope.launch {
            repo.loaded.first { it }
            if (repo.playlists.value.isEmpty()) {
                screen = Screen.AddPlaylist(null)
            } else if (prefs.autostartLast) {
                repo.channels.value.firstOrNull { it.key == prefs.lastChannelKey && !it.isLocked && !it.isHidden }
                    ?.let { screen = Screen.Player(it) }
            }
        }
    }

    fun filterGroup(l: List<Channel>, g: String): List<Channel> = when (g) {
        ALL -> l
        FAV -> l.filter { it.favorite }
        else -> l.filter { it.group == g }
    }

    fun zapList(): List<Channel> = inGroup.value.ifEmpty { visible.value }

    // ---------- TV programa (kešas) ----------

    fun cachedNowNext(ch: Channel): List<Programme>? {
        val c = nnCache[ch.id] ?: return null
        return if (System.currentTimeMillis() < c.first) c.second else null
    }

    suspend fun nowNext(ch: Channel): List<Programme> {
        cachedNowNext(ch)?.let { return it }
        val now = System.currentTimeMillis()
        val l = repo.nowNext(ch, now)
        val first = l.firstOrNull()
        val valid = when {
            first == null -> now + 5 * 60_000L
            first.start <= now -> first.stop
            else -> first.start
        }
        nnCache[ch.id] = Pair(valid, l)
        return l
    }

    fun epgSettingsChanged() {
        nnCache.clear()
        repo.bumpEpg()
    }

    // ---------- Tėvų kontrolė ----------

    fun isUnlocked() = System.currentTimeMillis() < unlockedUntil

    /** Paprašo PIN (jei nustatytas). settings=true – nustatymų veiksmams taikomas 5 min. langas. */
    fun requirePin(title: String, settings: Boolean = false, force: Boolean = false, onOk: () -> Unit) {
        val now = System.currentTimeMillis()
        when {
            !prefs.hasPin -> onOk()
            force -> pinRequest = PinRequest(title, false, settings, onOk)
            isUnlocked() -> onOk()
            settings && now < settingsUntil -> onOk()
            else -> pinRequest = PinRequest(title, false, settings, onOk)
        }
    }

    /** Apsaugos keitimui: jei PIN dar nėra – pirmiausia jį sukuria. */
    fun ensurePin(title: String = "Įveskite PIN kodą", onOk: () -> Unit) {
        if (!prefs.hasPin) pinRequest = PinRequest("Sukurkite PIN kodą", true, true, onOk)
        else requirePin(title, settings = true, onOk = onOk)
    }

    fun pinVerified(settings: Boolean) {
        val now = System.currentTimeMillis()
        settingsUntil = now + 5 * 60_000L
        unlockedUntil = when (val m = prefs.unlockMinutes) {
            0 -> 0L
            -1 -> Long.MAX_VALUE
            else -> now + m * 60_000L
        }
    }

    fun changePin(onDone: () -> Unit) {
        requirePin("Įveskite dabartinį PIN", settings = true, force = true) {
            pinRequest = PinRequest("Naujas PIN", true, true) { onDone() }
        }
    }

    fun removePin(onDone: () -> Unit) {
        requirePin("Įveskite PIN, kad jį pašalintumėte", settings = true, force = true) {
            prefs.setPin(null)
            unlockedUntil = 0
            onDone()
        }
    }

    fun onAppStopped() {
        if (prefs.unlockMinutes != -1) unlockedUntil = 0
        settingsUntil = 0
        showHidden.value = false
    }

    fun openSettings() {
        if (prefs.hasPin && prefs.lockSettings) requirePin("Nustatymai apsaugoti PIN kodu", settings = true) { tab = Tab.SETTINGS }
        else tab = Tab.SETTINGS
    }

    fun openTorrents() {
        if (prefs.hasPin && prefs.lockTorrents) requirePin("Torrentai apsaugoti PIN kodu", settings = true) { tab = Tab.TORRENTS }
        else tab = Tab.TORRENTS
    }

    /** Torrentų skilties pasirinktas torrentas (atidaryti failų sąrašą). */
    var openTorrentHash by mutableStateOf<String?>(null)

    fun playTorrent(hash: String, fileIndex: Int) {
        screen = Screen.TorrentPlayer(hash, fileIndex)
    }

    /** Telefono formos torrento dalis. Grąžina pranešimą telefonui arba null, jei torrento laukų nėra. */
    suspend fun phoneTorrent(f: Map<String, String>): String? {
        val magnet = f["magnet"].orEmpty().trim()
        val b64 = f["torrent_b64"].orEmpty().trim()
        if (magnet.isEmpty() && b64.isEmpty()) return null
        return try {
            if (b64.isNotEmpty()) {
                val item = torrents.addTorrentFile(Base64.decode(b64.substringAfter("base64,"), Base64.DEFAULT))
                withContext(Dispatchers.Main) { openTorrentHash = item.hash }
                "Torrentas „${item.name}“ pridėtas ✓ Pasirinkite failą televizoriuje."
            } else if (magnet.startsWith("magnet:", ignoreCase = true)) {
                viewModelScope.launch {
                    try {
                        val item = torrents.addMagnet(magnet)
                        openTorrentHash = item.hash
                    } catch (e: Exception) {
                        repo.toast("Magnet: ${e.message}")
                    }
                }
                "Magnet nuoroda gauta ✓ Televizorius ieško torrento informacijos (iki 2 min.)."
            } else {
                "Tai nepanašu į magnet nuorodą."
            }
        } catch (e: Throwable) {
            "Klaida: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun toggleFavorite(ch: Channel) = repo.setChannelFlags(ch.key, !ch.favorite, ch.locked, ch.hidden)

    fun setLocked(ch: Channel, v: Boolean) = repo.setChannelFlags(ch.key, ch.favorite, v, ch.hidden)

    fun setHidden(ch: Channel, v: Boolean) = repo.setChannelFlags(ch.key, ch.favorite, ch.locked, v)

    // ---------- Navigacija / grojimas ----------

    fun play(ch: Channel, archiveStart: Long? = null) {
        val go = {
            focusKey = ch.key
            screen = Screen.Player(ch, archiveStart)
        }
        if (ch.isLocked) requirePin("„${ch.name}“ užrakintas") { go() } else go()
    }

    fun playProgramme(ch: Channel, p: Programme, fromStart: Boolean) {
        val now = System.currentTimeMillis()
        when {
            p.isLive(now) && !fromStart -> play(ch)
            p.start < now && ch.hasArchive && p.start >= now - ch.archiveMs -> play(ch, p.start)
            p.isLive(now) -> play(ch)
            p.start >= now -> repo.toast("Laida dar neprasidėjo")
            else -> repo.toast(if (ch.hasArchive) "Laida jau nebėra archyve" else "Šis kanalas neturi archyvo")
        }
    }

    fun onChannelPlayed(ch: Channel) {
        prefs.lastChannelKey = ch.key
        focusKey = ch.key
    }

    fun exitPlayer() {
        screen = Screen.Home
    }

    fun openGuideFor(ch: Channel) {
        focusKey = ch.key
        tab = Tab.GUIDE
    }

    // ---------- Grojaraščiai ----------

    fun savePlaylist(p: Playlist, content: String? = null) {
        val first = repo.playlists.value.isEmpty()
        viewModelScope.launch {
            val id = repo.savePlaylist(p, content)
            screen = Screen.Home
            tab = if (first) Tab.TV else Tab.SETTINGS
            repo.toast("Grojaraštis išsaugotas, kraunami kanalai…")
            if (repo.refreshPlaylist(id)) repo.refreshEpg()
        }
    }

    fun addEpgSource(url: String) {
        val cur = prefs.epgExtra.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (url !in cur) prefs.epgExtra = (cur + url).joinToString(",")
        viewModelScope.launch {
            repo.toast("EPG šaltinis pridėtas, atnaujinama…")
            repo.refreshEpg()
        }
    }

    fun refreshPlaylist(id: Long) {
        viewModelScope.launch { if (repo.refreshPlaylist(id)) repo.refreshEpg() }
    }

    fun refreshEpg() {
        viewModelScope.launch {
            if (!repo.refreshEpg()) repo.toast("TV programos šaltinių nėra arba nepavyko atnaujinti")
        }
    }

    fun refreshAll() {
        viewModelScope.launch { repo.refreshAll() }
    }

    fun deletePlaylist(id: Long) {
        viewModelScope.launch { repo.deletePlaylist(id) }
    }
}
