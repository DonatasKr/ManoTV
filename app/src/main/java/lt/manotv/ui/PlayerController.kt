package lt.manotv.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import lt.manotv.data.Catchup
import lt.manotv.data.Channel
import lt.manotv.data.Http

/** Grotuvo logika: tiesioginis srautas, archyvas, atsukimas, pauzė, automatinis persijungimas. */
class PlayerController(ctx: Context, private val vm: AppViewModel, private val scope: CoroutineScope) {

    data class Archive(val reqStart: Long, val reqEnd: Long)

    val player: ExoPlayer = ExoPlayer.Builder(ctx)
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 60_000, 2_000, 4_000)
                .build()
        )
        .build()

    var channel by mutableStateOf<Channel?>(null)
        private set
    var archive by mutableStateOf<Archive?>(null)
        private set
    var buffering by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var paused by mutableStateOf(false)
        private set

    private var previous: Channel? = null
    private var pausedAt = 0L
    private var url = ""
    private var forcedHls = false
    private var retries = 0
    private var generation = 0
    private var retryJob: Job? = null
    private var stoppedByLifecycle = false

    init {
        // Subtitrai pagal nutylėjimą išjungti
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    error = null
                    retries = 0
                }
                if (state == Player.STATE_ENDED) onEnded()
            }

            override fun onPlayerError(error: PlaybackException) {
                onError(error)
            }
        })
    }

    private fun now() = System.currentTimeMillis()

    /** Absoliutus šiuo metu žiūrimas laikas (ms). */
    fun position(): Long {
        val a = archive ?: return if (paused) pausedAt else now()
        return a.reqStart + player.currentPosition.coerceAtLeast(0L)
    }

    fun requestChannel(ch: Channel, at: Long? = null) {
        val go = { if (at == null) playLive(ch) else playArchive(ch, at) }
        if (ch.isLocked && ch.key != channel?.key) vm.requirePin("„${ch.name}“ užrakintas") { go() } else go()
    }

    fun playLive(ch: Channel) {
        generation++
        if (channel?.key != ch.key) previous = channel
        channel = ch
        archive = null
        paused = false
        retries = 0
        start(ch, ch.url, false)
        vm.onChannelPlayed(ch)
    }

    fun playArchive(ch: Channel, at: Long) {
        val gen = ++generation
        if (channel?.key != ch.key) previous = channel
        channel = ch
        paused = false
        buffering = true
        scope.launch {
            val n = now()
            val prog = vm.repo.programmeAt(ch, at)
            var end = prog?.stop ?: (at + 2 * 3_600_000L)
            if (end > n) end = n
            if (end - at < 60_000L) end = at + 60_000L
            if (gen != generation) return@launch
            archive = Archive(at, end)
            start(ch, Catchup.buildUrl(ch, at, end, n), false)
            vm.onChannelPlayed(ch)
        }
    }

    fun previousChannel() {
        previous?.let { requestChannel(it) }
    }

    private fun start(ch: Channel, u: String, forceHls: Boolean) {
        retryJob?.cancel()
        url = u
        forcedHls = forceHls
        error = null
        buffering = true
        val ua = ch.userAgent.ifBlank { vm.repo.playlistUa(ch.playlistId) }
            .ifBlank { vm.prefs.defaultUa }
            .ifBlank { Http.DEFAULT_UA }
        val headers = HashMap<String, String>()
        if (ch.referrer.isNotBlank()) headers["Referer"] = ch.referrer
        val dsf = OkHttpDataSource.Factory(Http.playerClient)
            .setUserAgent(ua)
            .setDefaultRequestProperties(headers)
        val lower = u.lowercase()
        val mime = when {
            forceHls -> MimeTypes.APPLICATION_M3U8
            lower.contains(".m3u8") || lower.contains("output=m3u8") || lower.contains("output=hls") -> MimeTypes.APPLICATION_M3U8
            lower.contains(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        val item = MediaItem.Builder().setUri(u).setMimeType(mime).build()
        val source = DefaultMediaSourceFactory(dsf).createMediaSource(item)
        player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true
    }

    private fun onError(e: PlaybackException) {
        val ch = channel ?: return
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            player.seekToDefaultPosition()
            player.prepare()
            return
        }
        val formatErr = e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
        if (formatErr && !forcedHls && !url.lowercase().contains(".m3u8")) {
            start(ch, url, true)
            return
        }
        error = describe(e)
        buffering = false
        if (retries < 6) {
            retries++
            val gen = generation
            retryJob = scope.launch {
                delay(2_000L * retries)
                if (gen == generation) restart()
            }
        }
    }

    private fun describe(e: PlaybackException): String {
        var c: Throwable? = e
        while (c != null) {
            if (c is HttpDataSource.InvalidResponseCodeException) return "Serveris atsakė HTTP ${c.responseCode}"
            c = c.cause
        }
        return when (e.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Nepavyko prisijungti prie srauto"
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "Nepalaikomas srauto formatas"
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "Įrenginys nepalaiko šio vaizdo formato"
            else -> "Klaida: ${e.errorCodeName}"
        }
    }

    fun restart() {
        val ch = channel ?: return
        if (archive == null) start(ch, ch.url, forcedHls) else playArchive(ch, position())
    }

    private fun onEnded() {
        val ch = channel ?: return
        val a = archive
        if (a == null) {
            restart()
            return
        }
        if (a.reqEnd >= now() - 30_000L) playLive(ch) else playArchive(ch, a.reqEnd)
    }

    /** Peršokti į absoliutų laiką: archyvas arba tiesioginis eteris. */
    fun seekTo(t: Long) {
        val ch = channel ?: return
        val n = now()
        if (t >= n - 15_000L) {
            if (archive != null || paused) playLive(ch)
            return
        }
        if (!ch.hasArchive) return
        val target = maxOf(t, n - ch.archiveMs + 60_000L)
        val a = archive
        if (a != null && player.isCurrentMediaItemSeekable) {
            val dur = player.duration
            val off = target - a.reqStart
            if (dur != C.TIME_UNSET && off >= 0 && off < dur - 3_000L) {
                player.seekTo(off)
                paused = false
                player.play()
                return
            }
        }
        playArchive(ch, target)
    }

    fun togglePause() {
        val ch = channel ?: return
        if (!paused) {
            pausedAt = position()
            paused = true
            player.pause()
        } else {
            paused = false
            when {
                archive == null && ch.hasArchive && now() - pausedAt > 8_000L -> playArchive(ch, pausedAt)
                archive == null -> {
                    player.seekToDefaultPosition()
                    player.play()
                }
                else -> player.play()
            }
        }
    }

    /** Kanalų perjungimas; užrakinti kanalai praleidžiami (jei neatrakinta). */
    fun zap(dir: Int) {
        val list = vm.zapList()
        if (list.isEmpty()) return
        val cur = list.indexOfFirst { it.key == channel?.key }
        var i = if (cur < 0) (if (dir > 0) -1 else 0) else cur
        repeat(list.size) {
            i = (i + dir + list.size) % list.size
            val c = list[i]
            if (!c.isLocked || vm.isUnlocked()) {
                playLive(c)
                return
            }
        }
    }

    fun onStop() {
        stoppedByLifecycle = true
        retryJob?.cancel()
        player.pause()
        if (archive == null) player.stop()
    }

    fun onStart() {
        if (!stoppedByLifecycle) return
        stoppedByLifecycle = false
        if (paused) return
        if (archive == null) restart() else player.play()
    }

    fun release() {
        generation++
        retryJob?.cancel()
        player.release()
    }
}
