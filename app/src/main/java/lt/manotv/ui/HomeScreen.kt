package lt.manotv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import lt.manotv.R
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import lt.manotv.data.Channel
import lt.manotv.util.TimeFmt

private val RAIL = 76.dp

@Composable
fun HomeScreen(vm: AppViewModel) {
    BackHandler(enabled = vm.tab != Tab.TV) { vm.tab = Tab.TV }
    var railFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    // Pasirinkus skiltį – fokusas į turinį, kad meniu susiskleistų
    LaunchedEffect(vm.tab) {
        delay(250)
        if (railFocused) focusManager.moveFocus(FocusDirection.Right)
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Col.Bg)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(start = RAIL)
        ) {
            when (vm.tab) {
                Tab.TV -> ChannelsTab(vm)
                Tab.GUIDE -> GuideTab(vm)
                Tab.SEARCH -> SearchTab(vm)
                Tab.TORRENTS -> TorrentsTab(vm)
                Tab.SETTINGS -> SettingsTab(vm)
            }
        }
        NavRail(vm) { railFocused = it }
    }
}

@Composable
private fun NavRail(vm: AppViewModel, onFocus: (Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val w by animateDpAsState(if (expanded) 230.dp else RAIL, label = "rail")
    Column(
        Modifier
            .fillMaxHeight()
            .width(w)
            .background(
                if (expanded) Brush.horizontalGradient(0.75f to Color(0xF20B0F1A), 1f to Color(0x000B0F1A))
                else Brush.horizontalGradient(listOf(Color(0xFF0B0F1A), Color(0xFF0B0F1A)))
            )
            .onFocusChanged {
                expanded = it.hasFocus
                onFocus(it.hasFocus)
            }
            .padding(vertical = 28.dp, horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier
                .padding(start = 4.dp, bottom = 24.dp)
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.logo),
                contentDescription = null,
                modifier = Modifier.size(44.dp),
            )
            if (expanded) {
                Spacer(Modifier.width(12.dp))
                Txt("Mano", size = 22.sp, weight = FontWeight.Bold)
                Txt("TV", size = 22.sp, weight = FontWeight.Bold, color = Col.Accent2)
            }
        }
        RailItem(Icons.Filled.Home, "TV kanalai", vm.tab == Tab.TV, expanded) { vm.tab = Tab.TV }
        RailItem(Icons.Filled.DateRange, "TV programa", vm.tab == Tab.GUIDE, expanded) { vm.tab = Tab.GUIDE }
        RailItem(Icons.Filled.Search, "Paieška", vm.tab == Tab.SEARCH, expanded) { vm.tab = Tab.SEARCH }
        RailItem(Icons.Filled.Share, "Torrentai", vm.tab == Tab.TORRENTS, expanded) { vm.openTorrents() }
        RailItem(Icons.Filled.Settings, "Nustatymai", vm.tab == Tab.SETTINGS, expanded) { vm.openSettings() }
    }
}

@Composable
private fun RailItem(icon: ImageVector, label: String, selected: Boolean, expanded: Boolean, onClick: () -> Unit) {
    FocusCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        container = if (selected) Col.Panel2 else Color.Transparent,
        focused = Col.Accent,
        scale = 1f,
        borderColor = Color.Transparent,
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Ico(icon, if (selected) Col.Accent2 else Col.Text, 22.dp)
            if (expanded) {
                Spacer(Modifier.width(14.dp))
                Txt(label, size = 16.sp, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

// ---------------- TV kanalai ----------------

@Composable
fun ChannelsTab(vm: AppViewModel) {
    val channels by vm.inGroup.collectAsState()
    val all by vm.visible.collectAsState()
    val groups by vm.groupNames.collectAsState()
    val group by vm.group.collectAsState()
    val hasFav by vm.hasFavorites.collectAsState()
    var focused by remember { mutableStateOf<Channel?>(null) }
    var menuFor by remember { mutableStateOf<Channel?>(null) }

    if (all.isEmpty()) {
        EmptyState(vm)
        return
    }
    LaunchedEffect(channels.isEmpty(), group) {
        if (channels.isEmpty() && group != ALL) vm.group.value = ALL
    }

    Column(Modifier.fillMaxSize()) {
        val heroCh = focused?.let { f -> channels.firstOrNull { it.id == f.id } } ?: channels.firstOrNull()
        Hero(
            vm, heroCh,
            Modifier
                .fillMaxWidth()
                .height(230.dp)
        )
        GroupChips(groups, hasFav, group) { vm.group.value = it }
        val gridState = rememberLazyGridState()
        val focusIdx = channels.indexOfFirst { it.key == vm.focusKey }.coerceAtLeast(0)
        val fr = remember { FocusRequester() }
        LaunchedEffect(group, channels.isNotEmpty()) {
            if (channels.isNotEmpty()) {
                gridState.scrollToItem(focusIdx)
                delay(80)
                fr.tryFocus()
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(190.dp),
            state = gridState,
            contentPadding = PaddingValues(start = 24.dp, end = 32.dp, top = 10.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(channels, key = { _, c -> c.id }) { i, ch ->
                ChannelCard(
                    vm, ch,
                    modifier = if (i == focusIdx) Modifier.focusRequester(fr) else Modifier,
                    onFocus = { focused = ch },
                    onClick = { vm.play(ch) },
                    onLong = { menuFor = ch },
                )
            }
        }
    }
    menuFor?.let { m -> ChannelMenu(vm, channels.firstOrNull { it.id == m.id } ?: m) { menuFor = null } }
}

@Composable
private fun Hero(vm: AppViewModel, ch: Channel?, modifier: Modifier) {
    val tick by vm.tick.collectAsState()
    Box(modifier) {
        if (ch == null) return@Box
        val nn = rememberNowNext(vm, ch)
        val now = maxOf(tick, System.currentTimeMillis())
        val cur = nn.firstOrNull()?.takeIf { it.isLive(now) }
        val next = if (cur != null) nn.getOrNull(1) else nn.firstOrNull()
        val hideInfo = ch.isLocked && !vm.isUnlocked()
        if (cur != null && cur.icon.isNotBlank() && !hideInfo) {
            AsyncImage(
                model = cur.icon,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.6f)
                    .align(Alignment.CenterEnd),
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.horizontalGradient(0.4f to Col.Bg, 1f to Color.Transparent))
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Col.Bg))
        )
        Column(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = 32.dp, end = 32.dp, top = 16.dp)
                .fillMaxWidth(0.65f)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChannelLogo(ch, Modifier.size(width = 76.dp, height = 42.dp))
                Spacer(Modifier.width(14.dp))
                Txt("${ch.number}  ${ch.name}", size = 16.sp, color = Col.Dim)
                if (ch.hasArchive) {
                    Spacer(Modifier.width(10.dp))
                    Pill("ARCHYVAS ${ch.catchupDays} D.", Col.Archive)
                }
            }
            Spacer(Modifier.height(14.dp))
            when {
                hideInfo -> Txt("Kanalas užrakintas PIN kodu", size = 30.sp, weight = FontWeight.Bold)
                cur != null -> {
                    Txt(cur.title, size = 32.sp, weight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    val meta = "${TimeFmt.hm(cur.start)} – ${TimeFmt.hm(cur.stop)}" +
                        (if (cur.category.isNotBlank()) "  ·  ${cur.category}" else "")
                    Txt(meta, size = 14.sp, color = Col.Dim)
                    Spacer(Modifier.height(8.dp))
                    ProgressLine(cur.progress(now), Modifier.width(340.dp), Col.Live)
                    if (cur.desc.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Txt(cur.desc, size = 14.sp, color = Col.Dim, maxLines = 2)
                    }
                }
                else -> {
                    Txt(ch.name, size = 32.sp, weight = FontWeight.Bold)
                    Txt(if (vm.repo.hasEpg(ch)) "Šiuo metu laidų nėra" else "TV programa nerasta", size = 14.sp, color = Col.Dim)
                }
            }
            if (next != null && !hideInfo) {
                Spacer(Modifier.height(10.dp))
                Txt("Vėliau  ${TimeFmt.hm(next.start)}  ${next.title}", size = 14.sp, color = Col.Dim)
            }
        }
    }
}

@Composable
fun GroupChips(groups: List<String>, hasFav: Boolean, selected: String, onSelect: (String) -> Unit) {
    val items = buildList {
        add(ALL to "Visi")
        if (hasFav) add(FAV to "★ Mėgstami")
        groups.forEach { add(it to it) }
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items, key = { it.first }) { (id, label) ->
            val sel = id == selected
            FocusCard(
                onClick = { onSelect(id) },
                shape = RoundedCornerShape(50),
                container = if (sel) Col.Accent else Col.Panel,
                focused = if (sel) Col.Accent else Col.Panel3,
                scale = 1.06f,
            ) {
                Txt(
                    label,
                    Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    size = 14.sp,
                    weight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
fun ChannelCard(
    vm: AppViewModel,
    ch: Channel,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onLong: () -> Unit,
) {
    val nn = rememberNowNext(vm, ch)
    val tick by vm.tick.collectAsState()
    val now = maxOf(tick, System.currentTimeMillis())
    val cur = nn.firstOrNull()?.takeIf { it.isLive(now) }
    val locked = ch.isLocked && !vm.isUnlocked()
    FocusCard(
        onClick = onClick,
        onLongClick = onLong,
        modifier = modifier
            .height(136.dp)
            .onFocusChanged { if (it.isFocused) onFocus() },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(ch.number.toString(), size = 12.sp, color = Col.Dim)
                Spacer(Modifier.weight(1f))
                if (ch.isHidden) Txt("paslėptas ", size = 10.sp, color = Col.Live)
                if (ch.favorite) Ico(Icons.Filled.Star, Col.Gold, 14.dp)
                if (ch.isLocked) Ico(Icons.Filled.Lock, Col.Dim, 14.dp, Modifier.padding(start = 4.dp))
                if (ch.hasArchive) Ico(Icons.Filled.Refresh, Col.Archive, 14.dp, Modifier.padding(start = 4.dp))
            }
            ChannelLogo(
                ch,
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(vertical = 2.dp)
            )
            Spacer(Modifier.height(4.dp))
            Txt(ch.name, size = 14.sp, weight = FontWeight.SemiBold)
            Txt(if (locked) "Užrakinta" else cur?.title ?: "", size = 12.sp, color = Col.Dim)
            Spacer(Modifier.weight(1f))
            if (cur != null && !locked) ProgressLine(cur.progress(now), Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun ChannelMenu(vm: AppViewModel, ch: Channel, onDismiss: () -> Unit) {
    val items = listOf(
        (if (ch.favorite) "Pašalinti iš mėgstamų" else "★ Pridėti į mėgstamus") to { vm.toggleFavorite(ch) },
        "TV programa ir archyvas" to { vm.openGuideFor(ch) },
        (if (ch.locked) "Atrakinti kanalą" else "Užrakinti kanalą PIN kodu") to {
            vm.ensurePin { vm.setLocked(ch, !ch.locked) }
        },
        (if (ch.hidden) "Rodyti kanalą" else "Paslėpti kanalą") to {
            vm.ensurePin { vm.setHidden(ch, !ch.hidden) }
        },
        (if (ch.groupLocked) "Atrakinti grupę „${ch.group}“" else "Užrakinti grupę „${ch.group}“") to {
            vm.ensurePin { vm.repo.setGroupFlags(ch.group, !ch.groupLocked, ch.groupHidden) }
        },
        (if (ch.groupHidden) "Rodyti grupę „${ch.group}“" else "Paslėpti grupę „${ch.group}“") to {
            vm.ensurePin { vm.repo.setGroupFlags(ch.group, ch.groupLocked, !ch.groupHidden) }
        },
    )
    MenuDialog(ch.name, items, onDismiss)
}

@Composable
fun EmptyState(vm: AppViewModel) {
    val playlists by vm.repo.playlists.collectAsState()
    val busy by vm.repo.busy.collectAsState()
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(100)
        fr.tryFocus()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(
                when {
                    busy != null -> "Kraunami kanalai…"
                    playlists.isEmpty() -> "Dar nėra kanalų"
                    else -> "Kanalų nerasta"
                },
                size = 28.sp, weight = FontWeight.Bold,
            )
            Txt(
                if (playlists.isEmpty()) "Pridėkite M3U / M3U8 grojaraštį" else "Patikrinkite grojaraštį nustatymuose arba įjunkite paslėptus kanalus",
                Modifier.padding(top = 8.dp, bottom = 24.dp), size = 15.sp, color = Col.Dim,
            )
            FocusCard(
                onClick = { if (playlists.isEmpty()) vm.screen = Screen.AddPlaylist(null) else vm.openSettings() },
                modifier = Modifier.focusRequester(fr),
                container = Col.Accent,
                focused = Col.Accent,
                scale = 1.06f,
            ) {
                Txt(
                    if (playlists.isEmpty()) "Pridėti grojaraštį" else "Atidaryti nustatymus",
                    Modifier.padding(horizontal = 28.dp, vertical = 14.dp),
                    size = 17.sp, weight = FontWeight.SemiBold,
                )
            }
        }
    }
}

// ---------------- Paieška ----------------

@Composable
fun SearchTab(vm: AppViewModel) {
    var q by remember { mutableStateOf("") }
    val all by vm.visible.collectAsState()
    var menuFor by remember { mutableStateOf<Channel?>(null) }
    val res = remember(q, all) {
        if (q.isBlank()) emptyList() else all.filter { it.name.contains(q.trim(), ignoreCase = true) }.take(300)
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 24.dp, end = 32.dp, top = 28.dp)
    ) {
        Txt("Paieška", size = 28.sp, weight = FontWeight.Bold, modifier = Modifier.padding(bottom = 14.dp))
        TextRow("Kanalo pavadinimas", q, "Spauskite OK ir įveskite paieškos frazę") { q = it }
        if (q.isNotBlank()) {
            Txt("Rasta: ${res.size}", Modifier.padding(top = 12.dp, bottom = 4.dp), size = 13.sp, color = Col.Dim)
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(190.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(res, key = { it.id }) { ch ->
                ChannelCard(vm, ch, onFocus = {}, onClick = { vm.play(ch) }, onLong = { menuFor = ch })
            }
        }
    }
    menuFor?.let { m -> ChannelMenu(vm, all.firstOrNull { it.id == m.id } ?: m) { menuFor = null } }
}
