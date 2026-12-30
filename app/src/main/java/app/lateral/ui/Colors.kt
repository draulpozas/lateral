package app.lateral.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import app.lateral.R

/** Luminosidades que se pueden elegir. Sobre las piezas el texto cambia de color; sobre el fondo siempre es claro. */
val PieceLight = .06f..(.92f)
val GroundLight = 0f..(.28f)

@Composable
fun Check(on: Boolean, color: Color) {
    Box(
        Modifier.size(28.dp).background(if (on) color else Color.Transparent, CircleShape).border(2.dp, if (on) color else Soft, CircleShape),
        Alignment.Center,
    ) { if (on) Glyph(Glyphs.CHECK, 16.dp, on(color), stroke = 3f) }
}

/** Una opción entre varias. */
@Composable
fun Segment(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(44.dp).clip(CircleShape).background(if (on) Cream else Slab).clickable(onClick = onClick).semantics { selected = on }.padding(horizontal = 18.dp),
        Alignment.Center,
    ) { T(text, 15, weight = 700, color = if (on) Ink else Cream) }
}

@Composable
private fun Swatch(name: String, color: Color, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(color).border(1.5.dp, Soft.copy(alpha = .4f), CircleShape)
            .clickable(onClick = onClick).semantics { contentDescription = name; selected = on },
        Alignment.Center,
    ) { if (on) Glyph(Glyphs.CHECK, 22.dp, on(color), stroke = 3f) }
}

/** Los colores en una fila que se desliza, y al final los propios. */
@Composable
fun ColorRow(now: Color, presets: List<Pair<Int, Color>>, light: ClosedFloatingPointRange<Float>, onPick: (Color) -> Unit) {
    var mixing by remember { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircleButton(Glyphs.TUNE, str(R.string.custom_color), if (mixing) Cream else Slab, if (mixing) Ink else Cream) { mixing = !mixing }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                for ((name, c) in presets) Swatch(str(name), c, c == now) { onPick(c) }
            }
        }
        if (mixing) Mixer(now, light, onPick)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPicker(now: Color, presets: List<Pair<Int, Color>>, light: ClosedFloatingPointRange<Float>, onPick: (Color) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((name, c) in presets) Swatch(str(name), c, c == now) { onPick(c) }
        }
        Column {
            T(str(R.string.custom), 16, Modifier.padding(bottom = 6.dp), weight = 700)
            Mixer(now, light, onPick)
        }
    }
}

@Composable
private fun Mixer(now: Color, light: ClosedFloatingPointRange<Float>, onPick: (Color) -> Unit) {
    // Se recuerda lo elegido: un gris no dice de qué tono venía.
    var mine by remember { mutableStateOf<Color?>(null) }
    var hsl by remember { mutableStateOf(now.hsl()) }
    if (now != mine) { mine = now; hsl = now.hsl() }
    val (h, s, l) = hsl
    val span = light.endInclusive - light.start
    fun set(h1: Float = h, s1: Float = s, l1: Float = l) {
        hsl = floatArrayOf(h1.coerceIn(0f, 360f), s1, l1.coerceIn(light))
        mine = Color.hsl(hsl[0], hsl[1], hsl[2])
        onPick(mine!!)
    }
    val mid = l.coerceIn(light)
    Column {
        Slide(str(R.string.hue), h / 360f, (0..6).map { Color.hsl(it * 60f, .75f, light.start + span * .6f) }) { set(h1 = it * 360f, s1 = if (s < .05f) .5f else s) }
        Slide(str(R.string.intensity), s, listOf(Color.hsl(h, 0f, mid), Color.hsl(h, 1f, mid))) { set(s1 = it) }
        Slide(str(R.string.lightness), ((l - light.start) / span).coerceIn(0f, 1f), listOf(Color.hsl(h, s, light.start), Color.hsl(h, s, light.endInclusive))) { set(l1 = light.start + it * span) }
    }
}

@Composable
private fun Slide(name: String, value: Float, colors: List<Color>, onChange: (Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    Box(
        Modifier.fillMaxWidth().height(44.dp)
            .semantics {
                contentDescription = name
                progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
                setProgress { change(it.coerceIn(0f, 1f)); true }
            }
            .pointerInput(Unit) {
                val r = 14.dp.toPx()
                fun at(x: Float) = change(((x - r) / (size.width - 2 * r)).coerceIn(0f, 1f))
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    at(down.position.x)
                    drag(down.id) { it.consume(); at(it.position.x) }
                }
            }
            .drawBehind {
                val r = 14.dp.toPx()
                val h = 18.dp.toPx()
                val y = size.height / 2
                drawRoundRect(Brush.horizontalGradient(colors, r, size.width - r), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
                val x = r + value.coerceIn(0f, 1f) * (size.width - 2 * r)
                drawCircle(Ink, r + 1.dp.toPx(), Offset(x, y))
                drawCircle(Cream, r - 1.dp.toPx(), Offset(x, y))
            },
    )
}
