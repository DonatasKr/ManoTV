package lt.manotv.ui

import android.view.KeyEvent as AKey
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

@Composable
fun AppRoot(vm: AppViewModel) {
    val loaded by vm.repo.loaded.collectAsState()
    val busy by vm.repo.busy.collectAsState()
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    Box(
        Modifier
            .fillMaxSize()
            .background(Col.Bg)
            // Compose for TV BACK mygtuką naudoja fokuso „išėjimui“, todėl perimame jį patys
            .onKeyEvent { e ->
                if (e.nativeKeyEvent.keyCode == AKey.KEYCODE_BACK) {
                    if (e.type == KeyEventType.KeyUp && !e.nativeKeyEvent.isCanceled) backDispatcher?.onBackPressed()
                    true
                } else {
                    false
                }
            }
    ) {
        if (!loaded) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(lt.manotv.R.drawable.logo),
                    contentDescription = null,
                    modifier = Modifier.size(120.dp),
                )
                Txt("ManoTV", Modifier.padding(top = 16.dp), size = 34.sp, weight = FontWeight.Bold)
                Spinner(Modifier.padding(top = 24.dp))
            }
        } else {
            when (val s = vm.screen) {
                is Screen.Home -> HomeScreen(vm)
                is Screen.Player -> key(s.token) { PlayerScreen(vm, s.channel, s.archiveStart) }
                is Screen.AddPlaylist -> AddPlaylistScreen(vm, s.editId)
                is Screen.Manage -> ManageScreen(vm)
                is Screen.TorrentPlayer -> key(s.token) { TorrentPlayerScreen(vm, s.hash, s.fileIndex) }
            }
        }
        val b = busy
        if (b != null && vm.screen !is Screen.Player && vm.screen !is Screen.TorrentPlayer) {
            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xE6111622))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spinner(Modifier.size(18.dp))
                Txt(b, Modifier.padding(start = 10.dp), size = 13.sp, color = Col.Dim)
            }
        }
        vm.pinRequest?.let { PinDialog(it, vm) }
    }
}

@Composable
fun PinDialog(req: PinRequest, vm: AppViewModel) {
    var entered by remember(req) { mutableStateOf("") }
    var first by remember(req) { mutableStateOf<String?>(null) }
    var err by remember(req) { mutableStateOf<String?>(null) }
    val title = when {
        req.setNew && first == null -> if (req.title.isNotBlank()) req.title else "Sukurkite 4 skaitmenų PIN"
        req.setNew -> "Pakartokite PIN"
        else -> req.title.ifBlank { "Įveskite PIN kodą" }
    }

    fun finish() {
        vm.pinRequest = null
        req.onOk()
    }

    fun submit(pin: String) {
        if (req.setNew) {
            val f = first
            if (f == null) {
                first = pin
                entered = ""
            } else if (f == pin) {
                vm.prefs.setPin(pin)
                vm.pinVerified(req.settings)
                finish()
            } else {
                first = null
                entered = ""
                err = "PIN nesutapo, bandykite dar kartą"
            }
        } else {
            if (vm.prefs.checkPin(pin)) {
                vm.pinVerified(req.settings)
                finish()
            } else {
                entered = ""
                err = "Neteisingas PIN"
            }
        }
    }

    fun press(d: Char) {
        if (entered.length < 4) {
            entered += d
            err = null
            if (entered.length == 4) submit(entered)
        }
    }

    Dialog(onDismissRequest = { vm.pinRequest = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val fr = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            delay(120)
            fr.tryFocus()
        }
        Column(
            Modifier
                .width(400.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Col.Panel)
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val c = e.nativeKeyEvent.keyCode
                    when (c) {
                        in AKey.KEYCODE_0..AKey.KEYCODE_9 -> {
                            press('0' + (c - AKey.KEYCODE_0)); true
                        }
                        in AKey.KEYCODE_NUMPAD_0..AKey.KEYCODE_NUMPAD_9 -> {
                            press('0' + (c - AKey.KEYCODE_NUMPAD_0)); true
                        }
                        AKey.KEYCODE_DEL -> {
                            entered = entered.dropLast(1); true
                        }
                        else -> false
                    }
                }
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Ico(Icons.Filled.Lock, Col.Accent2, 34.dp)
            Txt(title, Modifier.padding(top = 12.dp), size = 20.sp, weight = FontWeight.Bold, maxLines = 2, align = TextAlign.Center)
            Row(Modifier.padding(top = 18.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(4) { i ->
                    Box(
                        Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(if (i < entered.length) Col.Accent2 else Color(0x33FFFFFF))
                    )
                }
            }
            Txt(err ?: " ", size = 14.sp, color = Col.Live)
            val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "✕")
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                keys.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { k ->
                            FocusCard(
                                onClick = {
                                    when (k) {
                                        "⌫" -> entered = entered.dropLast(1)
                                        "✕" -> vm.pinRequest = null
                                        else -> press(k[0])
                                    }
                                },
                                modifier = Modifier
                                    .size(width = 88.dp, height = 56.dp)
                                    .then(if (k == "5") Modifier.focusRequester(fr) else Modifier),
                                container = Col.Panel2,
                                focused = Col.Accent,
                                scale = 1.06f,
                            ) {
                                Txt(k, Modifier.align(Alignment.Center), size = 22.sp, weight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}
