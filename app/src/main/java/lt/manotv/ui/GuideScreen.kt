package lt.manotv.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import lt.manotv.data.Channel
import lt.manotv.data.Programme
import lt.manotv.util.TimeFmt

@Composable
fun GuideTab(vm: AppViewModel) {
    val channels by vm.inGroup.collectAsState()
    val groups by vm.groupNames.collectAsState()
    val group by vm.group.collectAsState()
    val hasFav by vm.hasFavorites.collectAsState()
    if (channels.isEmpty()) {
        EmptyState(vm)
        return
    }
    val initial = channels.firstOrNull { it.key == vm.focusKey } ?: channels.first()
    var pending by remember { mutableStateOf(initial) }
    var selected by remember { mutableStateOf(initial) }
    LaunchedEffect(pending.id) {
        delay(250)
        selected = pending
    }
    val sel = channels.firstOrNull { it.id == selected.id } ?: selected

    Column(Modifier.fillMaxSize().padding(top = 20.dp)) {
        GroupChips(groups, hasFav, group) { vm.group.value = it }
        Row(Modifier.fillMaxSize().padding(top = 8.dp)) {
            val startIdx = channels.indexOfFirst { it.id == initial.id }.coerceAtLeast(0)
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, startIdx - 2))
            val fr = remember { FocusRequester() }
            LaunchedEffect(group) {
                delay(80)
                fr.tryFocus()
            }
            LazyColumn(
                Modifier
                    .width(330.dp)
                    .fillMaxHeight(),
                state = listState,
                contentPadding = PaddingValues(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(channels, key = { _, c -> c.id }) { i, ch ->
                    val isSel = ch.id == sel.id
                    FocusCard(
                        onClick = { vm.play(ch) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .then(if (i == startIdx) Modifier.focusRequester(fr) else Modifier)
                            .onFocusChanged { if (it.isFocused) pending = ch },
                        container = if (isSel) Col.Panel2 else Col.Panel,
                        scale = 1.02f,
                    ) {
                        Row(
                            Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Txt(ch.number.toString(), Modifier.width(38.dp), size = 12.sp, color = Col.Dim)
                            ChannelLogo(ch, Modifier.size(width = 58.dp, height = 34.dp))
                            Spacer(Modifier.width(10.dp))
                            Txt(ch.name, Modifier.weight(1f), size = 14.sp)
                            if (ch.isLocked) Ico(Icons.Filled.Lock, Col.Dim, 14.dp)
                            if (ch.hasArchive) Ico(Icons.Filled.Refresh, Col.Archive, 14.dp, Modifier.padding(start = 4.dp))
                        }
                    }
                }
            }
            ProgrammeList(
                vm, sel,
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(start = 8.dp, end = 28.dp),
            ) { p, fromStart -> vm.playProgramme(sel, p, fromStart) }
        }
    }
}

/** Vieno kanalo TV programa su dienų pasirinkimu. Naudojama ir grotuve. */
@Composable
fun ProgrammeList(
    vm: AppViewModel,
    ch: Channel,
    modifier: Modifier = Modifier,
    initialFocus: Boolean = false,
    onPick: (Programme, Boolean) -> Unit,
) {
    val ver by vm.repo.epgVersion.collectAsState()
    val tick by vm.tick.collectAsState()
    val now = maxOf(tick, System.currentTimeMillis())
    var day by remember(ch.id) { mutableIntStateOf(0) }
    val back = if (ch.hasArchive) minOf(ch.catchupDays, 14) else 1
    val days = (-back..1).toList()
    var progs by remember(ch.id) { mutableStateOf<List<Programme>?>(null) }
    LaunchedEffect(ch.id, day, ver) {
        val base = TimeFmt.dayStart(System.currentTimeMillis()) + day * 86_400_000L
        progs = vm.repo.programmes(ch, base, base + 86_400_000L)
    }
    val list = progs
    val focusIdx = if (list == null) -1 else if (day == 0) list.indexOfFirst { it.stop > now }.coerceAtLeast(0) else 0
    val listState = rememberLazyListState()
    val itemFr = remember { FocusRequester() }
    val dayFr = remember { FocusRequester() }
    var hasFocus by remember(ch.id) { mutableStateOf(false) }
    LaunchedEffect(list) {
        if (list != null) {
            if (list.isNotEmpty()) listState.scrollToItem(maxOf(0, focusIdx - 1))
            if (initialFocus) {
                repeat(12) {
                    delay(80)
                    if (hasFocus) return@LaunchedEffect
                    if (list.isEmpty()) dayFr.tryFocus()
                    else if (listState.layoutInfo.visibleItemsInfo.any { it.index == focusIdx }) itemFr.tryFocus()
                }
            }
        }
    }

    Column(modifier.onFocusChanged { hasFocus = it.hasFocus }) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)) {
            Txt(ch.name, size = 22.sp, weight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            if (ch.hasArchive) Pill("ARCHYVAS ${ch.catchupDays} D.", Col.Archive)
        }
        val dayState = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, days.indexOf(0) - 2))
        LazyRow(
            state = dayState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 4.dp, horizontal = 2.dp),
        ) {
            items(days, key = { it }) { d ->
                val s = d == day
                FocusCard(
                    onClick = { day = d },
                    modifier = if (d == 0) Modifier.focusRequester(dayFr) else Modifier,
                    shape = RoundedCornerShape(50),
                    container = if (s) Col.Accent else Col.Panel,
                    focused = if (s) Col.Accent else Col.Panel3,
                    scale = 1.05f,
                ) {
                    Txt(TimeFmt.dayLabel(d), Modifier.padding(horizontal = 14.dp, vertical = 7.dp), size = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        when {
            list == null -> Txt("Kraunama…", Modifier.padding(16.dp), color = Col.Dim)
            list.isEmpty() -> Txt(
                if (vm.repo.hasEpg(ch)) "Šiai dienai TV programos nėra" else "Šiam kanalui TV programa nerasta",
                Modifier.padding(16.dp), color = Col.Dim,
            )
            else -> LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 30.dp, start = 2.dp, end = 2.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(list) { i, p ->
                    ProgrammeRow(
                        ch, p, now,
                        if (i == focusIdx) Modifier.focusRequester(itemFr) else Modifier,
                    ) { fromStart -> onPick(p, fromStart) }
                }
            }
        }
    }
}

@Composable
private fun ProgrammeRow(ch: Channel, p: Programme, now: Long, modifier: Modifier, onPick: (Boolean) -> Unit) {
    val live = p.isLive(now)
    val canArchive = ch.hasArchive && p.start < now && p.start >= now - ch.archiveMs
    val dim = !live && !canArchive
    FocusCard(
        onClick = { onPick(false) },
        onLongClick = { onPick(true) },
        modifier = modifier.fillMaxWidth(),
        container = if (live) Col.Panel2 else Col.Panel,
        scale = 1.01f,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(TimeFmt.hm(p.start), Modifier.width(62.dp), size = 15.sp, color = if (dim) Col.Dim else Col.Text, weight = FontWeight.SemiBold)
            Column(Modifier.weight(1f)) {
                Txt(
                    p.title.ifBlank { "Be pavadinimo" }, size = 16.sp,
                    color = if (dim && p.stop <= now) Col.Dim else Col.Text,
                    weight = if (live) FontWeight.Bold else FontWeight.Normal,
                )
                val sub = listOf(p.category, p.desc).filter { it.isNotBlank() }.joinToString("  ·  ")
                if (sub.isNotEmpty()) Txt(sub, size = 12.sp, color = Col.Dim)
                if (live) {
                    Spacer(Modifier.height(5.dp))
                    ProgressLine(p.progress(now), Modifier.fillMaxWidth(0.6f), Col.Live)
                }
            }
            when {
                live -> Pill(if (ch.hasArchive) "DABAR · ilgai OK – nuo pradžios" else "DABAR", Col.Live)
                canArchive -> Ico(Icons.Filled.PlayArrow, Col.Archive, 22.dp)
            }
        }
    }
}
