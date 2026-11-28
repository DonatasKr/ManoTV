package lt.manotv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lt.manotv.BuildConfig
import lt.manotv.util.Fmt
import lt.manotv.data.Channel
import lt.manotv.data.GroupInfo
import lt.manotv.data.Playlist
import lt.manotv.util.TimeFmt

private val unlockOptions = listOf(0, 15, 60, 240, -1)
private fun unlockLabel(m: Int) = when (m) {
    0 -> "Kiekvieną kartą"
    -1 -> "Iki programėlės uždarymo"
    else -> if (m < 60) "$m min." else "${m / 60} val."
}

private val uploadOptions = listOf(0, 500, 100, 20)
private fun uploadLabel(kb: Int) = when (kb) {
    0 -> "Neribotas"
    20 -> "Minimalus (20 KB/s)"
    else -> "Iki $kb KB/s"
}

private val offsets = listOf(-180, -120, -60, -30, 0, 30, 60, 120, 180)
private fun offsetLabel(m: Int) = if (m == 0) "Nėra" else (if (m > 0) "+" else "−") + TimeFmt.minutes(kotlin.math.abs(m) * 60_000L)

private fun <T> List<T>.nextAfter(v: T): T = this[(indexOf(v) + 1).mod(size)]

fun catchupLabel(m: String) = when (m) {
    "auto" -> "Iš grojaraščio (catchup žymos)"
    "detect" -> "Visiems kanalams – automatiškai"
    "shift" -> "Shift (?utc=…&lutc=…)"
    "flussonic" -> "Flussonic"
    "xc" -> "Xtream Codes (timeshift)"
    "none" -> "Išjungta"
    else -> m
}

val catchupModes = listOf("auto", "detect", "shift", "flussonic", "xc", "none")

private fun playlistSubtitle(p: Playlist): String {
    val parts = ArrayList<String>()
    parts.add("${p.channelCount} kanalų")
    parts.add("atnaujinta ${TimeFmt.ago(p.updated)}")
    if (p.catchupMode != "auto") parts.add("archyvas: ${catchupLabel(p.catchupMode)}")
    var s = parts.joinToString(" · ")
    if (p.lastError.isNotBlank()) s += "\n⚠ ${p.lastError}"
    return s
}

@Composable
fun SettingsTab(vm: AppViewModel) {
    val playlists by vm.repo.playlists.collectAsState()
    val epgInfo by vm.repo.epgInfo.collectAsState()
    val busy by vm.repo.busy.collectAsState()
    val showHidden by vm.showHidden.collectAsState()
    val p = vm.prefs
    var hasPin by remember { mutableStateOf(p.hasPin) }
    var lockSettings by remember { mutableStateOf(p.lockSettings) }
    var unlockMin by remember { mutableIntStateOf(p.unlockMinutes) }
    var invertZap by remember { mutableStateOf(p.invertZap) }
    var autostart by remember { mutableStateOf(p.autostartLast) }
    var resize by remember { mutableIntStateOf(p.resizeMode) }
    var epgOffset by remember { mutableIntStateOf(p.epgOffsetMin) }
    var defaultUa by remember { mutableStateOf(p.defaultUa) }
    var extraEpg by remember { mutableStateOf(p.epgExtra) }
    var plMenu by remember { mutableStateOf<Playlist?>(null) }
    var pinMenu by remember { mutableStateOf(false) }
    var tUpload by remember { mutableIntStateOf(p.torrentUploadKb) }
    var tSeed by remember { mutableStateOf(p.torrentSeedAfter) }
    var tLock by remember { mutableStateOf(p.lockTorrents) }
    var tUsed by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        tUsed = withContext(Dispatchers.IO) { "Užimta: " + Fmt.size(vm.torrents.usedBytes()) }
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 32.dp, end = 48.dp, top = 28.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item { Txt("Nustatymai", size = 28.sp, weight = FontWeight.Bold) }

        item { SectionTitle("Grojaraščiai") }
        items(playlists, key = { it.id }) { pl ->
            SettingRow(pl.name.ifBlank { "Grojaraštis" }, playlistSubtitle(pl)) { plMenu = pl }
        }
        item {
            SettingRow("+ Pridėti grojaraštį", "M3U / M3U8 nuoroda arba failas – patogiausia telefonu per QR kodą") {
                vm.screen = Screen.AddPlaylist(null)
            }
        }
        item { SettingRow("Atnaujinti viską", busy ?: "Grojaraščiai ir TV programa") { vm.refreshAll() } }

        item { SectionTitle("TV programa (EPG)") }
        item { SettingRow("Atnaujinti TV programą", epgInfo) { vm.refreshEpg() } }
        item {
            val auto = vm.repo.epgUrls().size
            TextRow(
                "Papildomi XMLTV šaltiniai (atskirkite kableliu) · iš viso šaltinių: $auto",
                extraEpg, "Neprivaloma – EPG nuoroda paimama iš grojaraščio (url-tvg)",
            ) {
                extraEpg = it
                p.epgExtra = it
            }
        }
        item {
            SettingRow("EPG laiko poslinkis", offsetLabel(epgOffset)) {
                epgOffset = offsets.nextAfter(epgOffset).also { p.epgOffsetMin = it }
                vm.epgSettingsChanged()
            }
        }

        item { SectionTitle("Tėvų kontrolė") }
        item {
            SettingRow("PIN kodas", if (hasPin) "Nustatytas · spauskite norėdami pakeisti arba pašalinti" else "Nenustatytas – spauskite, kad sukurtumėte") {
                if (hasPin) pinMenu = true else vm.ensurePin { hasPin = true }
            }
        }
        item {
            SettingRow("Kanalų ir grupių tvarkymas", "Užrakinti PIN kodu, paslėpti, pažymėti mėgstamus") {
                vm.ensurePin {
                    hasPin = true
                    vm.screen = Screen.Manage
                }
            }
        }
        item {
            ToggleRow("Rodyti paslėptus kanalus", showHidden, "Tik iki programėlės uždarymo") {
                if (showHidden) vm.showHidden.value = false
                else vm.requirePin("Įveskite PIN", settings = true, force = true) { vm.showHidden.value = true }
            }
        }
        item {
            ToggleRow("Nustatymus apsaugoti PIN kodu", lockSettings, "Kad vaikai negalėtų atrakinti kanalų") {
                vm.ensurePin {
                    hasPin = true
                    lockSettings = !lockSettings
                    p.lockSettings = lockSettings
                }
            }
        }
        item {
            SettingRow("Užrakintiems kanalams PIN prašyti", unlockLabel(unlockMin)) {
                vm.ensurePin {
                    hasPin = true
                    unlockMin = unlockOptions.nextAfter(unlockMin).also { p.unlockMinutes = it }
                }
            }
        }

        item { SectionTitle("Torrentai") }
        item {
            SettingRow("Dalinimasis (upload)", uploadLabel(tUpload)) {
                tUpload = uploadOptions.nextAfter(tUpload).also { p.torrentUploadKb = it }
                vm.torrents.applySettings()
            }
        }
        item {
            ToggleRow("Baigus žiūrėti toliau dalinti", tSeed, "Išjungus – torrentas sustabdomas išėjus iš grotuvo") {
                tSeed = !tSeed
                p.torrentSeedAfter = tSeed
            }
        }
        item {
            ToggleRow("Torrentų skiltis tik su PIN", tLock, "Kad vaikai negalėtų paleisti torrentų") {
                vm.ensurePin {
                    hasPin = true
                    tLock = !tLock
                    p.lockTorrents = tLock
                }
            }
        }
        item {
            SettingRow("Išvalyti atsisiųstus torrentų duomenis", tUsed) {
                scope.launch {
                    vm.torrents.clearAllData()
                    tUsed = "Išvalyta"
                }
            }
        }

        item { SectionTitle("Grotuvas") }
        item {
            SettingRow("Kanalų perjungimas rodyklėmis", if (invertZap) "▲ – kitas kanalas, ▼ – ankstesnis" else "▲ – ankstesnis kanalas, ▼ – kitas") {
                invertZap = !invertZap
                p.invertZap = invertZap
            }
        }
        item {
            ToggleRow("Įjungus iškart rodyti paskutinį kanalą", autostart) {
                autostart = !autostart
                p.autostartLast = autostart
            }
        }
        item {
            val labels = listOf("Talpinti (be apkarpymo)", "Ištempti per visą ekraną", "Priartinti (apkarpyti)")
            SettingRow("Vaizdo mastelis", labels[resize.coerceIn(0, 2)]) {
                resize = (resize + 1) % 3
                p.resizeMode = resize
            }
        }
        item {
            TextRow("Numatytasis User-Agent", defaultUa, "VLC/3.0.20 LibVLC/3.0.20") {
                defaultUa = it
                p.defaultUa = it
            }
        }

        item { SectionTitle("Apie") }
        item {
            SettingRow(
                "ManoTV ${BuildConfig.VERSION_NAME}",
                "M3U/M3U8 · XMLTV EPG · Catch-up (shift, flussonic, xtream) · Tėvų kontrolė. " +
                    "Grotuve: OK – kanalai, ilgai OK – programa, ◀ ▶ – atsukimas, ▶❚❚ – pauzė, skaičiai – kanalo nr.",
            ) {}
        }
    }

    plMenu?.let { pl ->
        MenuDialog(
            pl.name,
            listOf(
                "Atnaujinti dabar" to { vm.refreshPlaylist(pl.id) },
                "Redaguoti" to { vm.screen = Screen.AddPlaylist(pl.id) },
                "Ištrinti" to { vm.ensurePin { vm.deletePlaylist(pl.id) } },
            ),
        ) { plMenu = null }
    }
    if (pinMenu) {
        MenuDialog(
            "PIN kodas",
            listOf(
                "Pakeisti PIN" to { vm.changePin { hasPin = true } },
                "Pašalinti PIN" to { vm.removePin { hasPin = false } },
            ),
        ) { pinMenu = false }
    }
}

// ---------------- Kanalų tvarkymas ----------------

@Composable
fun ManageScreen(vm: AppViewModel) {
    BackHandler { vm.screen = Screen.Home }
    val all by vm.repo.channels.collectAsState()
    val groups by vm.repo.groups.collectAsState()
    var selGroup by remember { mutableStateOf(groups.firstOrNull()?.name) }
    val chs = remember(all, selGroup) { all.filter { it.group == selGroup } }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(100)
        fr.tryFocus()
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Col.Bg)
            .padding(start = 32.dp, end = 32.dp, top = 28.dp)
    ) {
        Txt("Kanalų ir grupių tvarkymas", size = 26.sp, weight = FontWeight.Bold)
        Txt(
            "★ – mėgstamas   🔒 – reikia PIN   ✕ – paslėptas (nerodomas sąrašuose)",
            Modifier.padding(top = 4.dp, bottom = 14.dp), size = 14.sp, color = Col.Dim,
        )
        Row(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier
                    .width(470.dp)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 40.dp, end = 8.dp),
            ) {
                item { SectionTitle("Grupės") }
                items(groups, key = { it.name }) { g ->
                    GroupManageRow(
                        g, g.name == selGroup,
                        if (g.name == groups.firstOrNull()?.name) Modifier.focusRequester(fr) else Modifier,
                        onSelect = { selGroup = g.name },
                        onLock = { vm.repo.setGroupFlags(g.name, !g.locked, g.hidden) },
                        onHide = { vm.repo.setGroupFlags(g.name, g.locked, !g.hidden) },
                    )
                }
            }
            Spacer(Modifier.width(20.dp))
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                item { SectionTitle("Kanalai: ${selGroup ?: ""}") }
                items(chs, key = { it.id }) { ch -> ChannelManageRow(vm, ch) }
            }
        }
    }
}

@Composable
private fun GroupManageRow(
    g: GroupInfo,
    selected: Boolean,
    modifier: Modifier,
    onSelect: () -> Unit,
    onLock: () -> Unit,
    onHide: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FocusCard(
            onClick = onSelect,
            modifier = modifier
                .weight(1f)
                .height(52.dp)
                .onFocusChanged { if (it.isFocused) onSelect() },
            container = if (selected) Col.Panel2 else Col.Panel,
            scale = 1.01f,
        ) {
            Row(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(g.name, Modifier.weight(1f), size = 15.sp, color = if (g.hidden) Col.Dim else Col.Text)
                Txt("${g.count}", size = 13.sp, color = Col.Dim)
            }
        }
        FlagButton(Icons.Filled.Lock, g.locked, onLock)
        FlagButton(Icons.Filled.Close, g.hidden, onHide)
    }
}

@Composable
private fun ChannelManageRow(vm: AppViewModel, ch: Channel) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier
                .weight(1f)
                .height(52.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(ch.number.toString(), Modifier.width(44.dp), size = 12.sp, color = Col.Dim)
            ChannelLogo(ch, Modifier.size(width = 58.dp, height = 34.dp))
            Spacer(Modifier.width(12.dp))
            Txt(ch.name, Modifier.weight(1f), size = 15.sp, color = if (ch.isHidden) Col.Dim else Col.Text)
        }
        FlagButton(Icons.Filled.Star, ch.favorite) { vm.toggleFavorite(ch) }
        FlagButton(Icons.Filled.Lock, ch.locked) { vm.setLocked(ch, !ch.locked) }
        FlagButton(Icons.Filled.Close, ch.hidden) { vm.setHidden(ch, !ch.hidden) }
    }
}

@Composable
private fun FlagButton(icon: ImageVector, on: Boolean, onClick: () -> Unit) {
    FocusCard(
        onClick = onClick,
        modifier = Modifier.size(52.dp),
        container = if (on) Col.Accent else Col.Panel,
        focused = if (on) Col.Accent else Col.Panel3,
        scale = 1.08f,
    ) {
        Ico(icon, if (on) androidx.compose.ui.graphics.Color.White else Col.Dim, 22.dp, Modifier.align(Alignment.Center))
    }
}
