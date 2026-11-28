package lt.manotv.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.darkColorScheme
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import lt.manotv.data.Channel
import lt.manotv.data.Programme

object Col {
    val Bg = Color(0xFF07090F)
    val Panel = Color(0xFF111622)
    val Panel2 = Color(0xFF1A2130)
    val Panel3 = Color(0xFF262F44)
    val Accent = Color(0xFF7C5CFF)
    val Accent2 = Color(0xFF22D3EE)
    val Text = Color(0xFFF2F4F8)
    val Dim = Color(0xFF9AA3B2)
    val Live = Color(0xFFFF3B5C)
    val Archive = Color(0xFF22D3EE)
    val Gold = Color(0xFFFFC94D)
}

@Composable
fun ManoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Col.Accent,
            onPrimary = Color.White,
            secondary = Col.Accent2,
            background = Col.Bg,
            onBackground = Col.Text,
            surface = Col.Panel,
            onSurface = Col.Text,
            surfaceVariant = Col.Panel2,
            onSurfaceVariant = Col.Dim,
        ),
        content = content,
    )
}

fun FocusRequester.tryFocus() {
    try {
        requestFocus()
    } catch (_: Throwable) {
    }
}

@Composable
fun Txt(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 15.sp,
    color: Color = Col.Text,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
    align: TextAlign = TextAlign.Start,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(color = color, fontSize = size, fontWeight = weight, textAlign = align),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Ico(v: ImageVector, color: Color = Col.Text, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Image(imageVector = v, contentDescription = null, modifier = modifier.size(size), colorFilter = ColorFilter.tint(color))
}

/** Pagrindinis fokusuojamas TV elementas. */
@Composable
fun FocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(10.dp),
    container: Color = Col.Panel,
    focused: Color = Col.Panel3,
    scale: Float = 1.03f,
    borderColor: Color = Color.White,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = Col.Text,
            focusedContainerColor = focused,
            focusedContentColor = Color.White,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = scale),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(border = BorderStroke(2.dp, borderColor), shape = shape),
        ),
        content = content,
    )
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.18f))
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Txt(text, size = 11.sp, color = color, weight = FontWeight.Bold)
    }
}

@Composable
fun ProgressLine(f: Float, modifier: Modifier = Modifier, color: Color = Col.Accent) {
    Box(
        modifier
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Color(0x33FFFFFF))
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(f.coerceIn(0f, 1f))
                .background(color)
        )
    }
}

private fun initials(name: String): String {
    val parts = name.split(' ', '-', '_').filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "TV"
        parts.size == 1 -> parts[0].take(3).uppercase()
        else -> (parts[0].take(1) + parts[1].take(2)).uppercase()
    }
}

@Composable
fun ChannelLogo(ch: Channel, modifier: Modifier = Modifier) {
    var ok by remember(ch.logo) { mutableStateOf(false) }
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0x14FFFFFF)),
        contentAlignment = Alignment.Center,
    ) {
        if (!ok) Txt(initials(ch.name), size = 14.sp, color = Col.Dim, weight = FontWeight.Bold)
        if (ch.logo.isNotBlank()) {
            AsyncImage(
                model = ch.logo,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { ok = true },
                onError = { ok = false },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            )
        }
    }
}

@Composable
fun Spinner(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "spin")
    val a by t.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "a",
    )
    Canvas(modifier.size(56.dp)) {
        drawArc(
            color = Col.Accent2,
            startAngle = a,
            sweepAngle = 270f,
            useCenter = false,
            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

@Composable
fun rememberNowNext(vm: AppViewModel, ch: Channel): List<Programme> {
    val tick by vm.tick.collectAsState()
    val ver by vm.repo.epgVersion.collectAsState()
    var nn by remember(ch.id) { mutableStateOf(vm.cachedNowNext(ch) ?: emptyList()) }
    LaunchedEffect(ch.id, tick, ver) { nn = vm.nowNext(ch) }
    return nn
}

@Composable
fun SectionTitle(text: String) {
    Txt(
        text.uppercase(),
        Modifier.padding(top = 18.dp, bottom = 4.dp, start = 4.dp),
        size = 13.sp,
        color = Col.Accent2,
        weight = FontWeight.Bold,
    )
}

@Composable
fun SettingRow(title: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusCard(onClick = onClick, modifier = modifier.fillMaxWidth(), scale = 1.01f) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Txt(title, size = 16.sp, weight = FontWeight.SemiBold)
            if (value.isNotEmpty()) Txt(value, size = 13.sp, color = Col.Dim, maxLines = 2)
        }
    }
}

@Composable
fun ToggleRow(title: String, on: Boolean, subtitle: String = "", modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusCard(onClick = onClick, modifier = modifier.fillMaxWidth(), scale = 1.01f) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt(title, size = 16.sp, weight = FontWeight.SemiBold)
                if (subtitle.isNotEmpty()) Txt(subtitle, size = 13.sp, color = Col.Dim, maxLines = 2)
            }
            Box(
                Modifier
                    .size(width = 46.dp, height = 26.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(if (on) Col.Accent else Color(0x44FFFFFF)),
                contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Box(
                    Modifier
                        .padding(3.dp)
                        .size(20.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                )
            }
        }
    }
}

/** Teksto laukas TV: paspaudus atsidaro dialogas su klaviatūra. */
@Composable
fun TextRow(title: String, value: String, placeholder: String = "", modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    FocusCard(onClick = { editing = true }, modifier = modifier.fillMaxWidth(), scale = 1.01f) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Txt(title, size = 13.sp, color = Col.Dim)
            Txt(value.ifEmpty { placeholder }, size = 16.sp, color = if (value.isEmpty()) Col.Dim else Col.Text)
        }
    }
    if (editing) {
        TextInputDialog(title, value, onDismiss = { editing = false }) {
            editing = false
            onChange(it.trim())
        }
    }
}

@Composable
fun TextInputDialog(title: String, initial: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val fr = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            delay(150)
            fr.tryFocus()
        }
        Column(
            Modifier
                .width(680.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Col.Panel)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Txt(title, size = 20.sp, weight = FontWeight.Bold)
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = TextStyle(color = Col.Text, fontSize = 18.sp),
                cursorBrush = SolidColor(Col.Accent2),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onDone(text.text) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(fr)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Col.Panel2)
                    .border(1.dp, Col.Accent, RoundedCornerShape(10.dp))
                    .padding(14.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FocusCard(onClick = { onDone(text.text) }, container = Col.Accent, focused = Col.Accent) {
                    Txt("Išsaugoti", Modifier.padding(horizontal = 22.dp, vertical = 10.dp), size = 16.sp, weight = FontWeight.SemiBold)
                }
                FocusCard(onClick = { onDone("") }, container = Col.Panel2) {
                    Txt("Išvalyti", Modifier.padding(horizontal = 22.dp, vertical = 10.dp), size = 16.sp)
                }
                FocusCard(onClick = onDismiss, container = Col.Panel2) {
                    Txt("Atšaukti", Modifier.padding(horizontal = 22.dp, vertical = 10.dp), size = 16.sp)
                }
            }
            Txt("Spauskite OK ant laukelio, kad atsidarytų klaviatūra.", size = 12.sp, color = Col.Dim)
        }
    }
}

@Composable
fun MenuDialog(title: String, items: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val fr = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            delay(120)
            fr.tryFocus()
        }
        Column(
            Modifier
                .width(480.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Col.Panel)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Txt(title, Modifier.padding(start = 4.dp, bottom = 8.dp), size = 20.sp, weight = FontWeight.Bold)
            items.forEachIndexed { i, (label, action) ->
                FocusCard(
                    onClick = {
                        onDismiss()
                        action()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (i == 0) Modifier.focusRequester(fr) else Modifier),
                    container = Col.Panel2,
                    focused = Col.Accent,
                    scale = 1.02f,
                ) {
                    Txt(label, Modifier.padding(horizontal = 18.dp, vertical = 13.dp), size = 16.sp)
                }
            }
        }
    }
}

@Composable
fun Gap(h: Dp = 0.dp, w: Dp = 0.dp) {
    Spacer(Modifier.size(width = w, height = h))
}
