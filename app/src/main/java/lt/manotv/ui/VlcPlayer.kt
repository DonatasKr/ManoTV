package lt.manotv.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File

/** LibVLC grotuvas torrentams (groja MKV, AC3/DTS, HEVC, subtitrus). */
class VlcPlayer(ctx: Context) {
    private val lib = LibVLC(
        ctx,
        arrayListOf(
            "--network-caching=3000",
            "--http-reconnect",
            "--subsdec-encoding=Windows-1257",
            "--audio-time-stretch",
        )
    )
    val mp = MediaPlayer(lib)

    var time by mutableLongStateOf(0L)
        private set
    var length by mutableLongStateOf(0L)
        private set
    var playing by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private var pendingSeek = 0L
    private var released = false

    init {
        mp.setEventListener { e ->
            when (e.type) {
                MediaPlayer.Event.Playing -> {
                    playing = true
                    applyPendingSeek()
                }
                MediaPlayer.Event.Paused, MediaPlayer.Event.Stopped -> playing = false
                MediaPlayer.Event.TimeChanged -> time = e.timeChanged
                MediaPlayer.Event.LengthChanged -> {
                    length = e.lengthChanged
                    applyPendingSeek()
                }
                MediaPlayer.Event.EndReached -> ended = true
                MediaPlayer.Event.EncounteredError -> error = "Nepavyko atkurti failo"
                else -> Unit
            }
        }
    }

    private fun applyPendingSeek() {
        val s = pendingSeek
        if (s > 0 && length > s) {
            pendingSeek = 0
            mp.setTime(s, false)
        }
    }

    fun attach(layout: VLCVideoLayout) {
        mp.attachViews(layout, null, true, false)
    }

    fun play(url: String, startAt: Long) {
        val m = Media(lib, Uri.parse(url))
        m.setHWDecoderEnabled(true, false)
        m.addOption(":network-caching=3000")
        mp.media = m
        m.release()
        pendingSeek = startAt
        mp.play()
    }

    fun toggle() {
        if (mp.isPlaying) mp.pause() else mp.play()
    }

    fun pause() {
        if (mp.isPlaying) mp.pause()
    }

    fun seekTo(ms: Long) {
        mp.setTime(ms, false)
        time = ms
    }

    fun addSubtitle(f: File): Boolean = try {
        mp.addSlave(IMedia.Slave.Type.Subtitle, Uri.fromFile(f), false)
    } catch (e: Throwable) {
        false
    }

    fun audioTracks(): List<Pair<Int, String>> =
        mp.audioTracks?.map { Pair(it.id, it.name ?: "Takelis ${it.id}") } ?: emptyList()

    fun audioTrack(): Int = mp.audioTrack

    fun setAudio(id: Int) {
        mp.setAudioTrack(id)
    }

    fun spuTracks(): List<Pair<Int, String>> =
        mp.spuTracks?.map { Pair(it.id, it.name ?: "Subtitrai ${it.id}") } ?: emptyList()

    fun spuTrack(): Int = mp.spuTrack

    fun setSpu(id: Int) {
        mp.setSpuTrack(id)
    }

    fun release() {
        if (released) return
        released = true
        try {
            mp.setEventListener(null)
            mp.stop()
            mp.detachViews()
            mp.release()
            lib.release()
        } catch (_: Throwable) {
        }
    }
}
