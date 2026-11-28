package lt.manotv.ui

import android.view.KeyEvent as AKey
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import lt.manotv.data.Channel
import lt.manotv.data.Programme
import lt.manotv.util.TimeFmt

private enum class Ov { NONE, CHANNELS, PROGRAMMES }

@Composable
fun PlayerScreen(vm: AppViewModel, startCh: Channel, startAt: Long?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ctl = remember { PlayerController(ctx, vm, scope) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    DisposableEffect(Unit) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> ctl.onStop()
                Lifecycle.Event.ON_START -> ctl.onStart()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            ctl.release()
        }
    }
    LaunchedEffect(Unit) {
        if (startAt == null) ctl.playLive(startCh) else ctl.playArchive(startCh, startAt)
    }

    var overlay by remember { mutableStateOf(Ov.NONE) }
    var progFor by remember { mutableStateOf<Channel?>(null) }
    var infoUntil by remember { mutableLongStateOf(System.currentTimeMillis() + 5_000L) }
    var scrub by remember { mutableStateOf<Long?>(null) }
    var scrubKey by remember { mutableIntStateOf(0) }
    var digits by remember { mutableStateOf("") }
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var centerDown by remember { mutableStateOf(false) }
    var longFired by remember { mutableStateOf(false) }
    val rootFr = remember { FocusRequester() }

    fun showInfo(ms: Long = 5_000L) {
        infoUntil = System.currentTimeMillis() + ms
    }

    LaunchedEffect(Unit) {
        while (true) {
            clock = System.currentTimeMillis()
            delay(500)
        }
    }
    LaunchedEffect(ctl.channel?.key, ctl.archive) { showInfo() }
    LaunchedEffect(scrubKey) {
        val s = scrub ?: return@LaunchedEffect
        delay(1_400)
        ctl.seekTo(s)
        scrub = null
        showInfo(4_000)
    }
    LaunchedEffect(digits) {
        if (digits.isEmpty()) return@LaunchedEffect
        delay(1_800)
        val n = digits.toIntOrNull()
        digits = ""
        vm.visible.value.firstOrNull { it.number == n }?.let { ctl.requestChannel(it) }
            ?: vm.repo.toast("Kanalo Nr. $n nėra")
    }
    LaunchedEffect(overlay) {
        if (overlay == Ov.NONE) {
            delay(50)
            rootFr.tryFocus()
        }
    }

    fun pick(c: Channel, p: Programme, fromStart: Boolean) {
        val n = System.currentTimeMillis()
        when {
            p.isLive(n) && !fromStart -> ctl.requestChannel(c)
            p.start < n && c.hasArchive && p.start >= n - c.archiveMs -> ctl.requestChannel(c, p.start)
            p.isLive(n) -> ctl.requestChannel(c)
            p.start >= n -> vm.repo.toast("Laida dar neprasidėjo")
            else -> vm.repo.toast("Archyvas šiai laidai nepasiekiamas")
        }
    }

    val onKey: (KeyEvent) -> Boolean = handler@{ ev ->
        if (overlay != Ov.NONE || vm.pinRequest != null) return@handler false
        val ne = ev.nativeKeyEvent
        val code = ne.keyCode
        val down = ev.type == KeyEventType.KeyDown
        val repeat = ne.repeatCount
        val ch = ctl.channel
        when (code) {
            AKey.KEYCODE_DPAD_CENTER, AKey.KEYCODE_ENTER, AKey.KEYCODE_NUMPAD_ENTER -> {
                if (down) {
                    if (repeat == 0) {
                        centerDown = true
                        longFired = false
                    } else if (centerDown && !longFired) {
                        longFired = true
                        progFor = ch
                        if (ch != null) overlay = Ov.PROGRAMMES
                    }
                } else {
                    if (centerDown && !longFired) {
                        val s = scrub
                        if (s != null) {
                            scrub = null
                            ctl.seekTo(s)
                        } else {
                            overlay = Ov.CHANNELS
                        }
                    }
                    centerDown = false
                }
                true
            }

            AKey.KEYCODE_DPAD_UP, AKey.KEYCODE_DPAD_DOWN, AKey.KEYCODE_CHANNEL_UP, AKey.KEYCODE_CHANNEL_DOWN,
            AKey.KEYCODE_PAGE_UP, AKey.KEYCODE_PAGE_DOWN -> {
                if (down && repeat % 3 == 0) {
                    val inv = vm.prefs.invertZap
                    val dir = when (code) {
                        AKey.KEYCODE_DPAD_UP -> if (inv) 1 else -1
                        AKey.KEYCODE_DPAD_DOWN -> if (inv) -1 else 1
                        AKey.KEYCODE_CHANNEL_UP, AKey.KEYCODE_PAGE_UP -> 1
                        else -> -1
                    }
                    scrub = null
                    ctl.zap(dir)
                }
                true
            }

            AKey.KEYCODE_DPAD_LEFT, AKey.KEYCODE_DPAD_RIGHT, AKey.KEYCODE_MEDIA_REWIND, AKey.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (down) {
                    if (ch == null || !ch.hasArchive) {
                        if (code == AKey.KEYCODE_DPAD_LEFT) overlay = Ov.CHANNELS else showInfo()
                    } else {
                        val step = when {
                            repeat < 4 -> 30_000L
                            repeat < 12 -> 60_000L
                            repeat < 30 -> 300_000L
                            else -> 900_000L
                        }
                        val dir = if (code == AKey.KEYCODE_DPAD_LEFT || code == AKey.KEYCODE_MEDIA_REWIND) -1 else 1
                        val n = System.currentTimeMillis()
                        val base = scrub ?: ctl.position()
                        scrub = (base + dir * step).coerceIn(n - ch.archiveMs + 60_000L, n)
                        scrubKey++
                    }
                }
                true
            }

            AKey.KEYCODE_MEDIA_PLAY_PAUSE, AKey.KEYCODE_SPACE -> {
                if (down && repeat == 0) {
                    ctl.togglePause()
                    showInfo()
                }
                true
            }

            AKey.KEYCODE_MEDIA_PLAY -> {
                if (down && repeat == 0 && ctl.paused) ctl.togglePause()
                true
            }

            AKey.KEYCODE_MEDIA_PAUSE -> {
                if (down && repeat == 0 && !ctl.paused) {
                    ctl.togglePause()
                    showInfo()
                }
                true
            }

            AKey.KEYCODE_MENU, AKey.KEYCODE_GUIDE, AKey.KEYCODE_TV_INPUT, AKey.KEYCODE_PROG_BLUE -> {
                if (down && repeat == 0 && ch != null) {
                    progFor = ch
                    overlay = Ov.PROGRAMMES
                }
                true
            }

            AKey.KEYCODE_INFO, AKey.KEYCODE_PROG_GREEN -> {
                if (down && repeat == 0) {
                    if (System.currentTimeMillis() < infoUntil) infoUntil = 0L else showInfo(10_000)
                }
                true
            }

            AKey.KEYCODE_LAST_CHANNEL, AKey.KEYCODE_PROG_RED -> {
                if (down && repeat == 0) ctl.previousChannel()
                true
            }

            in AKey.KEYCODE_0..AKey.KEYCODE_9, in AKey.KEYCODE_NUMPAD_0..AKey.KEYCODE_NUMPAD_9 -> {
                if (down && repeat == 0) {
                    val d = if (code >= AKey.KEYCODE_NUMPAD_0) code - AKey.KEYCODE_NUMPAD_0 else code - AKey.KEYCODE_0
                    digits = (digits + d).take(4)
                }
                true
            }

            else -> false
        }
    }

    BackHandler {
        when {
            scrub != null -> scrub = null
            overlay != Ov.NONE -> overlay = Ov.NONE
            digits.isNotEmpty() -> digits = ""
            System.currentTimeMillis() < infoUntil -> infoUntil = 0L
            else -> vm.exitPlayer()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent(onKey)
            .focusRequester(rootFr)
            .focusable()
    ) {
        val resize = when (vm.prefs.resizeMode) {
            1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    player = ctl.player
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    keepScreenOn = true
                    isFocusable = false
                    isFocusableInTouchMode = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    resizeMode = resize
                }
            },
            update = { it.resizeMode = resize },
            modifier = Modifier
                .fillMaxSize()
                .focusProperties { canFocus = false },
        )

        if (ctl.buffering && ctl.error == null && !ctl.paused) Spinner(Modifier.align(Alignment.Center))

        ctl.error?.let { msg ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 28.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Txt(msg, size = 18.sp, weight = FontWeight.SemiBold)
                Txt("Bandoma prisijungti iš naujo…", Modifier.padding(top = 6.dp), size = 13.sp, color = Col.Dim)
            }
        }

        if (digits.isNotEmpty()) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(32.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 22.dp, vertical = 10.dp)
            ) {
                Txt(digits, size = 44.sp, weight = FontWeight.Bold, color = Col.Accent2)
            }
        }

        val infoVisible = clock < infoUntil || scrub != null || ctl.paused
        AnimatedVisibility(
            visible = infoVisible && overlay == Ov.NONE,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            InfoBar(vm, ctl, scrub, clock)
        }

        if (overlay == Ov.CHANNELS) {
            ChannelsOverlay(
                vm, ctl,
                onPick = { c ->
                    overlay = Ov.NONE
                    if (c.key != ctl.channel?.key || ctl.archive != null) ctl.requestChannel(c)
                },
                onProgrammes = { c ->
                    progFor = c
                    overlay = Ov.PROGRAMMES
                },
            )
        }
        if (overlay == Ov.PROGRAMMES) {
            progFor?.let { c ->
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .fillMaxWidth(0.55f)
                        .background(Brush.horizontalGradient(0f to Color.Transparent, 0.12f to Color(0xF20A0D14)))
                        .padding(start = 60.dp, top = 28.dp, end = 32.dp)
                ) {
                    ProgrammeList(vm, c, Modifier.fillMaxSize(), initialFocus = true) { p, fromStart ->
                        overlay = Ov.NONE
                        pick(c, p, fromStart)
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoBar(vm: AppViewModel, ctl: PlayerController, scrub: Long?, clock: Long) {
    val ch = ctl.channel ?: return
    val pos = scrub ?: ctl.position()
    val ver by vm.repo.epgVersion.collectAsState()
    var prog by remember(ch.id) { mutableStateOf<Programme?>(null) }
    var next by remember(ch.id) { mutableStateOf<Programme?>(null) }
    val bucket = pos / 30_000L
    LaunchedEffect(ch.id, bucket, ver) {
        val p = vm.repo.programmeAt(ch, pos)
        prog = p
        next = vm.repo.nextAfter(ch, p?.stop ?: pos)
    }
    val p = prog
    val behind = clock - pos
    val live = ctl.archive == null && !ctl.paused && scrub == null

    Box(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000), Color(0xF5000000))))
            .padding(start = 48.dp, end = 48.dp, top = 70.dp, bottom = 30.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(120.dp)) {
                ChannelLogo(ch, Modifier.size(width = 120.dp, height = 68.dp))
                Txt(ch.number.toString(), Modifier.padding(top = 6.dp), size = 26.sp, weight = FontWeight.Bold)
            }
            Spacer(Modifier.width(26.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(ch.name, size = 16.sp, color = Col.Dim)
                    Spacer(Modifier.width(12.dp))
                    when {
                        ctl.paused -> Pill("PRISTABDYTA", Col.Gold)
                        live -> Pill("TIESIOGIAI", Col.Live)
                        else -> Pill("ARCHYVAS  −${TimeFmt.minutes(behind.coerceAtLeast(0L))}", Col.Archive)
                    }
                    Spacer(Modifier.weight(1f))
                    Txt(TimeFmt.hm(clock), size = 20.sp, weight = FontWeight.SemiBold)
                }
                Txt(
                    p?.title ?: if (vm.repo.hasEpg(ch)) "Laidos informacijos nėra" else "TV programa nerasta",
                    Modifier.padding(top = 6.dp), size = 28.sp, weight = FontWeight.Bold,
                )
                if (p != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 10.dp)) {
                        Txt(TimeFmt.hm(p.start), size = 14.sp, color = Col.Dim)
                        Box(
                            Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0x33FFFFFF))
                        ) {
                            Box(
                                Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(p.progress(clock))
                                    .background(Color(0x55FFFFFF))
                            )
                            Box(
                                Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(p.progress(pos))
                                    .background(if (scrub != null) Col.Accent2 else if (live) Col.Live else Col.Accent)
                            )
                        }
                        Txt(TimeFmt.hm(p.stop), size = 14.sp, color = Col.Dim)
                    }
                    if (p.desc.isNotBlank()) Txt(p.desc, size = 13.sp, color = Col.Dim, maxLines = 2)
                }
                if (scrub != null) {
                    Txt(
                        "Peršokti į ${TimeFmt.hm(scrub)}" + (if (behind > 15_000L) "  (−${TimeFmt.minutes(behind)})" else "  (tiesiogiai)") + " · OK – dabar",
                        Modifier.padding(top = 4.dp), size = 15.sp, color = Col.Accent2, weight = FontWeight.SemiBold,
                    )
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    next?.let { Txt("Toliau  ${TimeFmt.hm(it.start)}  ${it.title}", Modifier.weight(1f), size = 14.sp, color = Col.Dim) }
                        ?: Spacer(Modifier.weight(1f))
                    Txt(
                        if (ch.hasArchive) "OK – kanalai · ilgai OK – programa · ◀ ▶ – atsukti · ▶❚❚ – pauzė"
                        else "OK – kanalai · ilgai OK – programa · ▲ ▼ – perjungti",
                        size = 12.sp, color = Col.Dim,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelsOverlay(
    vm: AppViewModel,
    ctl: PlayerController,
    onPick: (Channel) -> Unit,
    onProgrammes: (Channel) -> Unit,
) {
    val visible by vm.visible.collectAsState()
    val groupNames by vm.groupNames.collectAsState()
    val hasFav by vm.hasFavorites.collectAsState()
    val group by vm.group.collectAsState()
    val groups = buildList {
        add(ALL to "Visi")
        if (hasFav) add(FAV to "★ Mėgstami")
        groupNames.forEach { add(it to it) }
    }
    val list = remember(visible, group) { vm.filterGroup(visible, group) }
    val curIdx = list.indexOfFirst { it.key == ctl.channel?.key }.coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, curIdx - 3))
    val fr = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // Laukiam, kol dabartinis kanalas bus išdėstytas, ir fokusuojam (su pakartojimais lėtiems įrenginiams)
        repeat(12) {
            delay(80)
            if (hasFocus) return@LaunchedEffect
            if (listState.layoutInfo.visibleItemsInfo.any { it.index == curIdx }) fr.tryFocus()
        }
    }

    Row(
        Modifier
            .fillMaxHeight()
            .fillMaxWidth(0.68f)
            .background(Brush.horizontalGradient(0.75f to Color(0xF20A0D14), 1f to Color.Transparent))
            .onFocusChanged { hasFocus = it.hasFocus }
    ) {
        LazyColumn(
            Modifier
                .width(230.dp)
                .fillMaxHeight(),
            contentPadding = PaddingValues(start = 20.dp, top = 28.dp, bottom = 28.dp, end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(groups, key = { it.first }) { (id, label) ->
                FocusCard(
                    onClick = { vm.group.value = id },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { if (it.isFocused) vm.group.value = id },
                    container = if (id == group) Col.Panel2 else Color.Transparent,
                    scale = 1.02f,
                ) {
                    Txt(label, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), size = 14.sp,
                        weight = if (id == group) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
        LazyColumn(
            Modifier
                .width(480.dp)
                .fillMaxHeight(),
            state = listState,
            contentPadding = PaddingValues(start = 8.dp, top = 28.dp, bottom = 28.dp, end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(list, key = { _, c -> c.id }) { i, c ->
                OverlayChannelRow(
                    vm, c, c.key == ctl.channel?.key,
                    Modifier
                        .then(if (i == curIdx) Modifier.focusRequester(fr) else Modifier)
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.keyCode == AKey.KEYCODE_DPAD_RIGHT) {
                                onProgrammes(c)
                                true
                            } else false
                        },
                ) { onPick(c) }
            }
        }
    }
}

@Composable
private fun OverlayChannelRow(vm: AppViewModel, c: Channel, current: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val nn = rememberNowNext(vm, c)
    val now = System.currentTimeMillis()
    val cur = nn.firstOrNull()?.takeIf { it.isLive(now) }
    val locked = c.isLocked && !vm.isUnlocked()
    FocusCard(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(62.dp),
        container = if (current) Col.Panel2 else Color.Transparent,
        scale = 1.02f,
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(c.number.toString(), Modifier.width(40.dp), size = 13.sp, color = if (current) Col.Accent2 else Col.Dim)
            ChannelLogo(c, Modifier.size(width = 60.dp, height = 36.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Txt(c.name, size = 15.sp, weight = if (current) FontWeight.Bold else FontWeight.Normal)
                Txt(if (locked) "Užrakinta" else cur?.title ?: "", size = 12.sp, color = Col.Dim)
                if (cur != null && !locked) {
                    Spacer(Modifier.height(3.dp))
                    ProgressLine(cur.progress(now), Modifier.fillMaxWidth(0.8f))
                }
            }
            if (c.hasArchive) Txt("▶", size = 12.sp, color = Col.Archive)
        }
    }
}
