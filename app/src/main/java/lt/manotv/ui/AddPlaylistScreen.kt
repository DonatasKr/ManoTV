package lt.manotv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import lt.manotv.data.Playlist
import lt.manotv.server.PhoneServer
import lt.manotv.util.Net
import lt.manotv.util.Qr

private val dayOptions = listOf(0, 1, 2, 3, 5, 7, 10, 14)

@Composable
fun AddPlaylistScreen(vm: AppViewModel, editId: Long?) {
    val playlists by vm.repo.playlists.collectAsState()
    val existing = remember(editId) { vm.repo.playlists.value.firstOrNull { it.id == editId } }
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var url by remember { mutableStateOf(existing?.url ?: "") }
    var epg by remember { mutableStateOf(existing?.epgUrl ?: "") }
    var ua by remember { mutableStateOf(existing?.userAgent ?: "") }
    var mode by remember { mutableStateOf(existing?.catchupMode ?: "auto") }
    var days by remember { mutableIntStateOf(existing?.catchupDays ?: 0) }
    var skipVod by remember { mutableStateOf(existing?.skipVod ?: true) }
    var status by remember { mutableStateOf("Laukiama duomenų iš telefono…") }

    BackHandler(enabled = playlists.isNotEmpty()) { vm.screen = Screen.Home }

    fun build(n: String, u: String, e: String, a: String) = Playlist(
        id = existing?.id ?: 0L,
        name = n.ifBlank { "Grojaraštis" },
        url = u.trim(),
        epgUrl = e.trim(),
        userAgent = a.trim(),
        catchupMode = mode,
        catchupDays = days,
        skipVod = skipVod,
        updated = 0L,
        channelCount = existing?.channelCount ?: 0,
    )

    val scope = rememberCoroutineScope()
    val ip = remember { Net.localIp() }
    var port by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val server = PhoneServer(PhoneServer.Mode.PLAYLIST) { f ->
            val n = f["name"].orEmpty().trim()
            val u = f["url"].orEmpty().trim()
            val e = f["epg"].orEmpty().trim()
            val a = f["ua"].orEmpty().trim()
            val content = f["content"]?.takeIf { it.contains("#EXT", ignoreCase = true) || it.contains("://") }
            when {
                u.isNotEmpty() || content != null -> {
                    withContext(Dispatchers.Main) {
                        status = "Gautas grojaraštis „${n.ifBlank { "Grojaraštis" }}“"
                        vm.savePlaylist(build(n.ifBlank { name }, if (content != null) "" else u, e, a), content)
                    }
                    "Išsiųsta į televizorių ✓ Kanalai kraunami."
                }
                e.isNotEmpty() -> {
                    withContext(Dispatchers.Main) {
                        status = "Pridėtas EPG šaltinis"
                        vm.addEpgSource(e)
                    }
                    "EPG šaltinis pridėtas ✓"
                }
                else -> "Įveskite M3U nuorodą arba pasirinkite failą."
            }
        }
        server.start(scope) { port = it ?: 0 }
        onDispose { server.stop() }
    }

    val link = if (ip != null && port > 0) "http://$ip:$port" else null
    val qr = remember(link) { link?.let { Qr.bitmap(it) } }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(120)
        fr.tryFocus()
    }

    Row(
        Modifier
            .fillMaxSize()
            .background(Col.Bg)
            .padding(horizontal = 48.dp, vertical = 36.dp)
    ) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            Txt(if (existing != null) "Redaguoti grojaraštį" else "Pridėti grojaraštį", size = 30.sp, weight = FontWeight.Bold)
            Txt("Lengviausia – telefonu: nuskenuokite QR kodą", Modifier.padding(top = 6.dp, bottom = 18.dp), size = 16.sp, color = Col.Dim)
            if (qr != null && link != null) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .padding(10.dp)
                ) {
                    Image(
                        bitmap = qr.asImageBitmap(),
                        contentDescription = null,
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.size(220.dp),
                    )
                }
                Txt("arba naršyklėje atidarykite", Modifier.padding(top = 16.dp), size = 14.sp, color = Col.Dim)
                Txt(link, size = 24.sp, weight = FontWeight.Bold, color = Col.Accent2)
                Txt("Telefonas turi būti tame pačiame tinkle.", Modifier.padding(top = 6.dp), size = 13.sp, color = Col.Dim)
            } else {
                Txt("Nepavyko nustatyti TV IP adreso – užpildykite laukus dešinėje.", size = 15.sp, color = Col.Live)
            }
            Spacer(Modifier.height(18.dp))
            Txt(status, size = 14.sp, color = Col.Dim)
        }
        Spacer(Modifier.width(32.dp))
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Txt("Arba įveskite pultu", Modifier.padding(bottom = 6.dp), size = 18.sp, weight = FontWeight.SemiBold)
            TextRow("Pavadinimas", name, "pvz. Mano IPTV", Modifier.focusRequester(fr)) { name = it }
            TextRow("M3U / M3U8 nuoroda", if (url.startsWith("file://")) "Įkeltas failas" else url, "http://…") {
                url = it
            }
            TextRow("EPG (XMLTV) nuoroda", epg, "Neprivaloma – paimama iš grojaraščio") { epg = it }
            TextRow("User-Agent", ua, "Numatytasis") { ua = it }
            SettingRow("Archyvo (catch-up) režimas", catchupLabel(mode)) {
                mode = catchupModes[(catchupModes.indexOf(mode) + 1) % catchupModes.size]
            }
            SettingRow("Archyvo dienos", if (days == 0) "Iš grojaraščio (numatyta 7)" else "$days d.") {
                days = dayOptions[(dayOptions.indexOf(days) + 1).mod(dayOptions.size)]
            }
            ToggleRow("Praleisti filmus ir serialus (VOD)", skipVod, "Xtream /movie/ ir /series/ įrašai") { skipVod = !skipVod }
            Spacer(Modifier.height(8.dp))
            FocusCard(
                onClick = {
                    if (url.isBlank()) vm.repo.toast("Įveskite M3U nuorodą")
                    else vm.savePlaylist(build(name, url, epg, ua))
                },
                modifier = Modifier.fillMaxWidth(),
                container = Col.Accent,
                focused = Col.Accent,
                scale = 1.02f,
            ) {
                Txt(
                    "Išsaugoti ir įkelti",
                    Modifier
                        .align(Alignment.Center)
                        .padding(vertical = 14.dp),
                    size = 17.sp, weight = FontWeight.Bold,
                )
            }
        }
    }
}
