package lt.manotv.ui

import android.view.KeyEvent as AKey
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lt.manotv.server.PhoneServer
import lt.manotv.torrent.TorrentEngine
import lt.manotv.util.Fmt
import lt.manotv.util.Net
import lt.manotv.util.Qr
import lt.manotv.util.TimeFmt
import org.videolan.libvlc.util.VLCVideoLayout

// ---------------- Torrentų skiltis ----------------

@Composable
fun TorrentsTab(vm: AppViewModel) {
    val engine = vm.torrents
    val items by engine.items.collectAsState()
    val busy by engine.busy.collectAsState()
    val err by engine.error.collectAsState()
    val scope = rememberCoroutineScope()
    val ip = remember { Net.localIp() }
    var port by remember { mutableIntStateOf(0) }
    var menuFor by remember { mutableStateOf<TorrentEngine.Item?>(null) }
    var space by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        val server = PhoneServer(PhoneServer.Mode.TORRENT) { f ->
            vm.phoneTorrent(f) ?: "Pasirinkite .torrent failą arba įklijuokite magnet nuorodą."
        }
        server.start(scope) { port = it ?: 0 }
        onDispose { server.stop() }
    }
    LaunchedEffect(items.size) {
        space = withContext(Dispatchers.IO) {
            val free = engine.freeBytes()
            "Užimta ${Fmt.size(engine.usedBytes())}" + (if (free >= 0) " · laisva ${Fmt.size(free)}" else "")
        }
    }

    val link = if (ip != null && port > 0) "http://$ip:$port" else null
    val qr = remember(link) { link?.let { Qr.bitmap(it) } }
    val open = vm.openTorrentHash?.let { h -> items.firstOrNull { it.hash == h } }
    val listFr = remember { FocusRequester() }
    LaunchedEffect(items.isNotEmpty()) {
        if (items.isNotEmpty()) {
            delay(120)
            listFr.tryFocus()
        }
    }

    Row(
        Modifier
            .fillMaxSize()
            .padding(start = 32.dp, end = 32.dp, top = 28.dp)
    ) {
        Column(Modifier.width(340.dp)) {
            Txt("Torrentai", size = 28.sp, weight = FontWeight.Bold)
            Txt(
                "Telefonu nuskenuokite QR kodą ir įkelkite .torrent failą arba magnet nuorodą.",
                Modifier.padding(top = 6.dp, bottom = 16.dp), size = 14.sp, color = Col.Dim, maxLines = 3,
            )
            if (qr != null && link != null) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White)
                        .padding(8.dp)
                ) {
                    Image(
                        bitmap = qr.asImageBitmap(), contentDescription = null,
                        filterQuality = FilterQuality.None, modifier = Modifier.size(190.dp),
                    )
                }
                Txt(link, Modifier.padding(top = 10.dp), size = 20.sp, weight = FontWeight.Bold, color = Col.Accent2)
            }
            busy?.let {
                Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner(Modifier.size(20.dp))
                    Txt(it, Modifier.padding(start = 10.dp), size = 14.sp, color = Col.Dim, maxLines = 2)
                }
            }
            err?.let { Txt(it, Modifier.padding(top = 16.dp), size = 14.sp, color = Col.Live, maxLines = 4) }
            Txt(space, Modifier.padding(top = 16.dp), size = 13.sp, color = Col.Dim)
            Txt(
                "Ilgai spauskite torrentą, kad ištrintumėte.",
                Modifier.padding(top = 6.dp), size = 13.sp, color = Col.Dim, maxLines = 2,
            )
        }
        Spacer(Modifier.width(32.dp))
        Column(Modifier.weight(1f)) {
            if (items.isEmpty()) {
                FocusCard(onClick = {}, modifier = Modifier.fillMaxWidth().padding(top = 40.dp), scale = 1.01f) {
                    Column(Modifier.padding(24.dp)) {
                        Txt("Dar nėra torrentų", size = 22.sp, weight = FontWeight.SemiBold)
                        Txt(
                            "Telefonu nuskenuokite QR kodą kairėje ir įkelkite .torrent failą arba magnet nuorodą – jis atsiras čia.",
                            Modifier.padding(top = 6.dp), size = 15.sp, color = Col.Dim, maxLines = 3,
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 40.dp, top = 4.dp, end = 4.dp),
                ) {
                    itemsIndexed(items, key = { _, it -> it.hash }) { i, item ->
                        TorrentRow(
                            vm, item,
                            if (i == 0) Modifier.focusRequester(listFr) else Modifier,
                            onClick = {
                                val v = item.videos
                                if (v.size == 1) vm.playTorrent(item.hash, v[0].index) else vm.openTorrentHash = item.hash
                            },
                            onLong = { menuFor = item },
                        )
                    }
                }
            }
        }
    }

    open?.let { FilesDialog(vm, it) { vm.openTorrentHash = null } }
    menuFor?.let { m ->
        MenuDialog(
            m.name,
            listOf(
                "Rodyti failus" to { vm.openTorrentHash = m.hash },
                "Ištrinti (kartu su atsisiųstais duomenimis)" to { scope.launch { engine.remove(m.hash) } },
            ),
        ) { menuFor = null }
    }
}

@Composable
private fun TorrentRow(
    vm: AppViewModel,
    item: TorrentEngine.Item,
    modifier: Modifier,
    onClick: () -> Unit,
    onLong: () -> Unit,
) {
    val v = item.videos
    FocusCard(onClick = onClick, onLongClick = onLong, modifier = modifier.fillMaxWidth(), scale = 1.01f) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Col.Accent.copy(alpha = 0.25f)),
                contentAlignment = Alignment.Center,
            ) { Ico(Icons.Filled.Share, Col.Accent2, 26.dp) }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Txt(item.name, size = 17.sp, weight = FontWeight.SemiBold, maxLines = 2)
                val parts = ArrayList<String>()
                parts.add(if (v.isEmpty()) "nėra vaizdo failų" else if (v.size == 1) "1 vaizdo failas" else "${v.size} vaizdo failai")
                parts.add(Fmt.size(item.size))
                parts.add("pridėta ${TimeFmt.ago(item.added)}")
                if (v.size == 1) {
                    val pos = vm.torrents.savedPosition(item.hash, v[0].index)
                    if (pos > 0) parts.add("tęsti nuo ${Fmt.dur(pos)}")
                }
                Txt(parts.joinToString(" · "), size = 13.sp, color = Col.Dim)
            }
            Ico(Icons.Filled.PlayArrow, Col.Accent2, 26.dp)
        }
    }
}

@Composable
private fun FilesDialog(vm: AppViewModel, item: TorrentEngine.Item, onDismiss: () -> Unit) {
    val videos = item.videos
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val fr = remember { FocusRequester() }
        var focused by remember { mutableStateOf(false) }
        val state = rememberLazyListState()
        LaunchedEffect(Unit) {
            repeat(12) {
                delay(80)
                if (focused) return@LaunchedEffect
                fr.tryFocus()
            }
        }
        Column(
            Modifier
                .width(900.dp)
                .heightIn(max = 620.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Col.Panel)
                .padding(22.dp)
                .onFocusChanged { focused = it.hasFocus }
        ) {
            Txt(item.name, size = 20.sp, weight = FontWeight.Bold, maxLines = 2)
            Txt(
                if (videos.isEmpty()) "Šiame torrente nėra vaizdo failų" else "Pasirinkite, ką žiūrėti",
                Modifier.padding(top = 4.dp, bottom = 12.dp), size = 14.sp, color = Col.Dim,
            )
            LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (videos.isEmpty()) {
                    items(item.files.take(50)) { f ->
                        Txt("${f.path}  ·  ${Fmt.size(f.size)}", Modifier.padding(6.dp), size = 14.sp, color = Col.Dim)
                    }
                } else {
                    itemsIndexed(videos) { i, f ->
                        val pos = vm.torrents.savedPosition(item.hash, f.index)
                        FocusCard(
                            onClick = {
                                onDismiss()
                                vm.playTorrent(item.hash, f.index)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (i == 0) Modifier.focusRequester(fr) else Modifier),
                            container = Col.Panel2,
                            focused = Col.Accent,
                            scale = 1.01f,
                        ) {
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Txt(f.name, size = 16.sp, weight = FontWeight.SemiBold, maxLines = 2)
                                    val dir = f.path.substringBeforeLast('/', "").substringAfter('/', "")
                                    val extra = listOfNotNull(
                                        Fmt.size(f.size),
                                        dir.ifEmpty { null },
                                        if (pos > 0) "tęsti nuo ${Fmt.dur(pos)}" else null,
                                    ).joinToString(" · ")
                                    Txt(extra, size = 13.sp, color = Col.Dim)
                                }
                                Ico(Icons.Filled.PlayArrow, Col.Text, 24.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------- Torrento grotuvas (LibVLC) ----------------

@Composable
fun TorrentPlayerScreen(vm: AppViewModel, hash: String, fileIndex: Int) {
    val ctx = LocalContext.current
    val engine = vm.torrents
    val item = remember { engine.items.value.firstOrNull { it.hash == hash } }
    val file = item?.files?.firstOrNull { it.index == fileIndex }
    if (item == null || file == null) {
        LaunchedEffect(Unit) { vm.exitPlayer() }
        return
    }
    val vlc = remember { VlcPlayer(ctx) }
    var stream by remember { mutableStateOf<TorrentEngine.Stream?>(null) }
    var status by remember { mutableStateOf<TorrentEngine.Status?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var stalled by remember { mutableStateOf(false) }
    var barUntil by remember { mutableLongStateOf(System.currentTimeMillis() + 6_000L) }
    var seek by remember { mutableStateOf<Long?>(null) }
    var seekKey by remember { mutableIntStateOf(0) }
    var tracksOpen by remember { mutableStateOf(false) }
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val rootFr = remember { FocusRequester() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    fun showBar(ms: Long = 6_000L) {
        barUntil = System.currentTimeMillis() + ms
    }

    DisposableEffect(Unit) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) vlc.pause() }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            val t = vlc.time
            val len = vlc.length
            engine.savePosition(hash, fileIndex, if (t > 30_000L && (len <= 0L || t < len - 90_000L)) t else 0L)
            vlc.release()
            engine.stopStream()
        }
    }
    LaunchedEffect(Unit) {
        try {
            val st = engine.startStream(item, file)
            stream = st
            vlc.play(engine.server.url(file.name), engine.savedPosition(hash, fileIndex))
        } catch (e: Throwable) {
            err = "Nepavyko paleisti: ${e.message ?: e.javaClass.simpleName}"
        }
    }
    LaunchedEffect(stream) {
        val st = stream ?: return@LaunchedEffect
        val added = HashSet<String>()
        var lastTime = -1L
        var same = 0
        var n = 0
        while (true) {
            clock = System.currentTimeMillis()
            val s = withContext(Dispatchers.IO) { st.status() }
            status = s
            val subs = withContext(Dispatchers.IO) { st.readySubtitles() }
            subs.forEach { f -> if (added.add(f.path)) vlc.addSubtitle(f) }
            val t = vlc.time
            same = if (vlc.playing && t == lastTime) same + 1 else 0
            lastTime = t
            stalled = t <= 0L || same >= 2
            if (++n % 15 == 0 && t > 30_000L) engine.savePosition(hash, fileIndex, t)
            delay(1_000)
        }
    }
    LaunchedEffect(vlc.ended) {
        if (vlc.ended) {
            engine.savePosition(hash, fileIndex, 0L)
            val vids = item.videos
            val next = vids.getOrNull(vids.indexOfFirst { it.index == fileIndex } + 1)
            if (next != null) vm.playTorrent(hash, next.index) else vm.exitPlayer()
        }
    }
    LaunchedEffect(seekKey) {
        val s = seek ?: return@LaunchedEffect
        delay(900)
        vlc.seekTo(s)
        seek = null
        showBar(4_000)
    }
    LaunchedEffect(tracksOpen) {
        if (!tracksOpen) {
            delay(60)
            rootFr.tryFocus()
        }
    }

    val onKey: (KeyEvent) -> Boolean = h@{ ev ->
        if (tracksOpen || vm.pinRequest != null) return@h false
        val ne = ev.nativeKeyEvent
        val code = ne.keyCode
        val down = ev.type == KeyEventType.KeyDown
        val rep = ne.repeatCount
        when (code) {
            AKey.KEYCODE_DPAD_CENTER, AKey.KEYCODE_ENTER, AKey.KEYCODE_NUMPAD_ENTER,
            AKey.KEYCODE_MEDIA_PLAY_PAUSE, AKey.KEYCODE_SPACE -> {
                if (down && rep == 0) {
                    val s = seek
                    if (s != null) {
                        seek = null
                        vlc.seekTo(s)
                    } else {
                        vlc.toggle()
                    }
                    showBar()
                }
                true
            }
            AKey.KEYCODE_MEDIA_PLAY, AKey.KEYCODE_MEDIA_PAUSE -> {
                if (down && rep == 0) {
                    vlc.toggle()
                    showBar()
                }
                true
            }
            AKey.KEYCODE_DPAD_LEFT, AKey.KEYCODE_DPAD_RIGHT, AKey.KEYCODE_MEDIA_REWIND, AKey.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (down) {
                    val step = when {
                        rep < 4 -> 10_000L
                        rep < 12 -> 30_000L
                        rep < 30 -> 60_000L
                        else -> 300_000L
                    }
                    val dir = if (code == AKey.KEYCODE_DPAD_LEFT || code == AKey.KEYCODE_MEDIA_REWIND) -1 else 1
                    val base = seek ?: vlc.time
                    val len = vlc.length
                    seek = (base + dir * step).coerceIn(0L, if (len > 0) len - 3_000L else Long.MAX_VALUE)
                    seekKey++
                    showBar(10_000)
                }
                true
            }
            AKey.KEYCODE_DPAD_UP, AKey.KEYCODE_MENU, AKey.KEYCODE_CAPTIONS -> {
                if (down && rep == 0) tracksOpen = true
                true
            }
            AKey.KEYCODE_DPAD_DOWN, AKey.KEYCODE_INFO -> {
                if (down && rep == 0) {
                    if (System.currentTimeMillis() < barUntil) barUntil = 0L else showBar(10_000)
                }
                true
            }
            else -> false
        }
    }

    BackHandler {
        if (seek != null) seek = null else vm.exitPlayer()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent(onKey)
            .focusRequester(rootFr)
            .focusable()
    ) {
        AndroidView(
            factory = { c ->
                VLCVideoLayout(c).also {
                    it.isFocusable = false
                    it.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    vlc.attach(it)
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .focusProperties { canFocus = false },
        )

        val e = err ?: vlc.error
        val s = status
        if (e != null) {
            InfoCard(Modifier.align(Alignment.Center)) {
                Txt(e, size = 18.sp, weight = FontWeight.SemiBold, maxLines = 3)
                Txt("Spauskite BACK", Modifier.padding(top = 6.dp), size = 13.sp, color = Col.Dim)
            }
        } else if (stalled && seek == null) {
            InfoCard(Modifier.align(Alignment.Center)) {
                Spinner()
                Txt(
                    if (stream == null) "Ruošiamas torrentas…" else stateLabel(s?.state),
                    Modifier.padding(top = 14.dp), size = 18.sp, weight = FontWeight.SemiBold,
                )
                if (s != null) {
                    Txt(
                        "${s.peers} peer'ai (seed ${s.seeds}) · ⬇ ${Fmt.rate(s.downRate)} · buferis ${Fmt.size(maxOf(0L, s.bufferAhead))}",
                        Modifier.padding(top = 6.dp), size = 14.sp, color = Col.Dim,
                    )
                    s.tracker?.let { Txt(it, Modifier.padding(top = 4.dp), size = 13.sp, color = Col.Dim, maxLines = 2) }
                    s.warning?.let { Txt(it, Modifier.padding(top = 4.dp), size = 13.sp, color = Col.Gold, maxLines = 2) }
                }
            }
        }

        val barVisible = clock < barUntil || seek != null || !vlc.playing
        if (barVisible && e == null) {
            TorrentBar(
                Modifier.align(Alignment.BottomCenter),
                item, file, vlc, s, seek, stalled,
            )
        }
        if (tracksOpen) {
            val items = ArrayList<Pair<String, () -> Unit>>()
            val curA = vlc.audioTrack()
            vlc.audioTracks().forEach { (id, name) ->
                items.add(("Garsas: $name" + if (id == curA) "  ✓" else "") to { vlc.setAudio(id) })
            }
            val curS = vlc.spuTrack()
            vlc.spuTracks().forEach { (id, name) ->
                items.add(("Subtitrai: $name" + if (id == curS) "  ✓" else "") to { vlc.setSpu(id) })
            }
            if (items.isEmpty()) items.add("Takelių informacija dar neįkelta" to {})
            MenuDialog("Garsas ir subtitrai", items) { tracksOpen = false }
        }
    }
    LaunchedEffect(Unit) {
        delay(80)
        rootFr.tryFocus()
    }
}

private fun stateLabel(state: String?): String = when (state) {
    "CHECKING_FILES", "CHECKING_RESUME_DATA" -> "Tikrinami atsisiųsti duomenys…"
    "DOWNLOADING_METADATA" -> "Gaunama torrento informacija…"
    "FINISHED", "SEEDING" -> "Atsisiųsta, ruošiamas atkūrimas…"
    else -> "Ieškoma peer'ų ir siunčiama…"
}

@Composable
private fun InfoCard(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xCC0A0D14))
            .padding(horizontal = 32.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun TorrentBar(
    modifier: Modifier,
    item: TorrentEngine.Item,
    file: TorrentEngine.TFile,
    vlc: VlcPlayer,
    s: TorrentEngine.Status?,
    seek: Long?,
    loading: Boolean,
) {
    val len = vlc.length
    val pos = seek ?: vlc.time
    val played = if (len > 0) (pos.toFloat() / len).coerceIn(0f, 1f) else 0f
    val buffered = if (len > 0 && s != null && file.size > 0) {
        ((vlc.time.toFloat() / len) + s.bufferAhead.toFloat() / file.size).coerceIn(0f, 1f)
    } else 0f
    Box(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000), Color(0xF5000000))))
            .padding(start = 48.dp, end = 48.dp, top = 70.dp, bottom = 30.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt(file.name.substringBeforeLast('.'), size = 26.sp, weight = FontWeight.Bold)
                    if (item.name != file.name) Txt(item.name, size = 14.sp, color = Col.Dim)
                }
                when {
                    loading -> Pill("KRAUNAMA", Col.Accent2)
                    vlc.playing -> Pill("TORRENTAS", Col.Accent2)
                    else -> Pill("PRISTABDYTA", Col.Gold)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
                Txt(Fmt.dur(pos), Modifier.width(90.dp), size = 15.sp, color = if (seek != null) Col.Accent2 else Col.Text)
                Box(
                    Modifier
                        .weight(1f)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0x33FFFFFF))
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(buffered)
                            .background(Color(0x66FFFFFF))
                    )
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(played)
                            .background(if (seek != null) Col.Accent2 else Col.Accent)
                    )
                }
                Txt(if (len > 0) Fmt.dur(len) else "--:--", Modifier.padding(start = 14.dp), size = 15.sp, color = Col.Dim)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val st = if (s == null) "Jungiamasi…"
                else "⬇ ${Fmt.rate(s.downRate)} · ⬆ ${Fmt.rate(s.upRate)} · ${s.peers} peer'ai · buferis ${Fmt.size(maxOf(0L, s.bufferAhead))} · diske ${Fmt.size(s.diskBytes)}" +
                    (s.warning?.let { " · $it" } ?: "")
                Txt(st, Modifier.weight(1f), size = 13.sp, color = Col.Dim)
                Txt("OK – pauzė · ◀ ▶ – prasukti · ▲ – garsas/subtitrai", size = 13.sp, color = Col.Dim)
            }
        }
    }
}
