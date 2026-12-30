package app.lateral.ui

import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.drawWithContent
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import app.lateral.R
import app.lateral.core.DockItem
import app.lateral.core.DockKind
import app.lateral.data.AppEntry

val OriginalGround = Color(0xFF0F2A33)

/** El fondo elegido y el tono de las tarjetas que le corresponde. */
object Look {
    var ground by mutableStateOf(OriginalGround); private set
    var slab by mutableStateOf(slabOf(OriginalGround)); private set
    var dark by mutableStateOf(false)

    fun paint(argb: Int) {
        val next = if (argb == 0) OriginalGround else Color(argb)
        if (next == ground) return
        ground = next
        slab = slabOf(next)
    }
}

private fun slabOf(ground: Color): Color {
    if (ground == OriginalGround) return Color(0xFF1B3F4A)
    val (h, s, l) = ground.hsl()
    return Color.hsl(h, s * .9f, (l + .09f).coerceAtMost(1f))
}

fun Color.hsl(): FloatArray = FloatArray(3).also { ColorUtils.colorToHSL(toArgb(), it) }

val Ground get() = Look.ground
val Slab get() = Look.slab
val Ink = Color(0xFF10222A)
val Cream = Color(0xFFF3EAD9)
val Yellow = Color(0xFFF4C95D)
val Orange = Color(0xFFF26B3A)
val Mint = Color(0xFF9AD1C8)
val Pink = Color(0xFFEBA6B4)
val Lilac = Color(0xFFB9B4EA)
val Soft = Color(0xFFCFDCDB)

/** Tarjetas claras de los widgets propios y su texto; en modo oscuro, al revés. */
val Paper get() = if (Look.dark) Slab else Cream
val PaperInk get() = if (Look.dark) Cream else Ink

private fun contrast(a: Color, b: Color) = ColorUtils.calculateContrast(a.toArgb(), b.toArgb())

/** El color de texto que mejor se lee sobre [back]. */
fun on(back: Color) = if (contrast(Ink, back) >= contrast(Cream, back)) Ink else Cream

/** [color], aclarado lo justo para distinguirse sobre [back], que es oscuro. */
fun legible(color: Color, back: Color): Color {
    val (h, s, l) = color.hsl()
    var light = l
    var c = color
    while (contrast(c, back) < 4.5 && light < 1f) {
        light = (light + .04f).coerceAtMost(1f)
        c = Color.hsl(h, s, light)
    }
    return c
}

/** Colores para las piezas del dock. Los cuatro primeros son los del boceto y las carpetas antiguas los guardan por posición. */
val PieceColors = listOf(
    R.string.yellow to Yellow, R.string.orange to Orange, R.string.mint to Mint, R.string.pink to Pink, R.string.lilac to Lilac, R.string.cream to Cream,
    R.string.sky to Color(0xFF8EC5F0), R.string.green to Color(0xFFA8D08D), R.string.lime to Color(0xFFD5E07A), R.string.peach to Color(0xFFF7B58B),
    R.string.coral to Color(0xFFF08A7E), R.string.magenta to Color(0xFFDC92CB), R.string.violet to Color(0xFFAFA0F5), R.string.turquoise to Color(0xFF6FC7C7),
    R.string.sand to Color(0xFFD9C3A0), R.string.gray to Color(0xFFC4CDD0),
    R.string.black to Color(0xFF101214), R.string.graphite to Color(0xFF3A4048), R.string.navy to Color(0xFF1E3A6E), R.string.petrol to Color(0xFF0F5257),
    R.string.forest to Color(0xFF23583A), R.string.wine to Color(0xFF7A1F3A), R.string.plum to Color(0xFF53307A), R.string.brown to Color(0xFF5C3A24), R.string.red to Color(0xFFA8322A),
)
val GroundColors = listOf(
    R.string.original to OriginalGround, R.string.black to Color(0xFF000000), R.string.graphite to Color(0xFF1C1F24), R.string.slate to Color(0xFF26323D),
    R.string.navy to Color(0xFF101B3D), R.string.blue to Color(0xFF0E2F56), R.string.petrol to Color(0xFF073B3A), R.string.forest to Color(0xFF12301F),
    R.string.olive to Color(0xFF2B2E14), R.string.brown to Color(0xFF2E1D12), R.string.wine to Color(0xFF3A1020), R.string.plum to Color(0xFF2A1538),
)

fun DockItem.color() = when {
    color < 0 -> Color(color)
    kind == DockKind.APP -> Paper
    kind == DockKind.ALL -> Lilac
    else -> PieceColors[Math.floorMod(color, 4)].second
}

/** Los iconos del inicio van tomando estos colores en orden, como en el boceto. */
val HomeColors = listOf(Yellow, Mint, Cream, Orange, Pink, Cream, Mint, Yellow)

@OptIn(ExperimentalTextApi::class)
private fun figtree(weight: Int) =
    Font(R.font.figtree, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

val Figtree = FontFamily(figtree(400), figtree(500), figtree(600), figtree(700))

/** Un texto en el idioma del móvil o, si no está traducido, en inglés. */
@Composable
fun str(@StringRes id: Int, vararg args: Any): String = if (args.isEmpty()) stringResource(id) else stringResource(id, *args)

@Composable
fun T(
    text: String,
    size: Int,
    modifier: Modifier = Modifier,
    weight: Int = 500,
    color: Color = Cream,
    lines: Int = 1,
    align: TextAlign = TextAlign.Start,
    line: Float = 1.25f,
) = BasicText(
    text, modifier,
    style = TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight(weight), fontFamily = Figtree, textAlign = align, lineHeight = (size * line).sp),
    maxLines = lines, overflow = TextOverflow.Ellipsis,
)

/** Trazados del prototipo, en una caja de 24. */
object Glyphs {
    const val GRID = "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z"
    const val SEARCH = "M18 11a7 7 0 1 1-14 0 7 7 0 0 1 14 0zM21 21l-5-5"
    const val QR = "M3 8V4a1 1 0 0 1 1-1h4M16 3h4a1 1 0 0 1 1 1v4M21 16v4a1 1 0 0 1-1 1h-4M8 21H4a1 1 0 0 1-1-1v-4M8 8h3v3H8zM13 13h3v3h-3zM15.500 8.500h.01M8.500 15.500h.01"
    const val LOCK = "M6 11h12a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1v-8a1 1 0 0 1 1-1zM8 11V7a4 4 0 0 1 8 0v4"
    const val MINUS = "M5 12h14"
    const val PLUS = "M5 12h14M12 5v14"
    const val CHECK = "M20 6L9 17l-5-5"
    const val CLOSE = "M6 6l12 12M18 6L6 18"
    const val RIGHT = "M9 5l7 7-7 7"
    const val LEFT = "M15 5l-7 7 7 7"
    const val ROWS = "M9 6h12M9 12h12M9 18h12M4 6h.01M4 12h.01M4 18h.01"
    const val EYE = "M2 12s3.5-7 10-7 10 7 10 7-3.500 7-10 7S2 12 2 12zM15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0z"
    const val DROP = "M12 3s6 6.500 6 11a6 6 0 0 1-12 0c0-4.500 6-11 6-11z"
    const val TUNE = "M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6"
    const val WIDEN = "M3 12h18M7 8l-4 4 4 4M17 8l4 4-4 4"
    const val NARROW = "M2 12h7M22 12h-7M6 8l4 4-4 4M18 8l-4 4 4 4"
    const val CLOUD = "M17.5 9h-1A7 7 0 1 0 9 17h8.5a4 4 0 0 0 0-8z"
    const val DROPS = "M8 19l-1 2.5M12.5 19l-1 2.5M17 19l-1 2.5"
    const val FLAKES = "M7.5 20.5h.01M12 21.5h.01M16.5 20.5h.01"
    const val BOLT = "M12.5 15l-2.5 4h3.500l-2 4"
    const val FOG = "M4 19.500h16M7 22.500h10"
    const val PLAY = "M8 5l11 7-11 7z"
    const val PAUSE = "M8 5v14M16 5v14"
    const val NEXT = "M6 6l8 6-8 6zM18 6v12"
    const val BACK = "M18 6l-8 6 8 6zM6 6v12"
    const val RAYS = "M12 1.500v2.500M12 20v2.500M4.600 4.600l1.800 1.800M17.600 17.600l1.800 1.800M1.500 12h2.500M20 12h2.500M4.600 19.400l1.800-1.800M17.600 6.400l1.800-1.800"
}

@Composable
fun rememberGlyph(d: String): Path = remember(d) { PathParser().parsePathString(d).toPath() }

@Composable
fun Glyph(d: String, size: Dp, color: Color, modifier: Modifier = Modifier, stroke: Float = 2f, filled: Boolean = false) {
    val path = rememberGlyph(d)
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            drawPath(path, color, style = if (filled) Fill else Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private val Reds = listOf(Color(0xFFFF5A4D), Color(0xFFC62828))

/** El color de un punto de aviso sobre [back]. En rojo, salvo donde no se vería. */
fun alert(back: Color) = Reds.maxBy { contrast(it, back) }.takeIf { contrast(it, back) > 2.2 } ?: on(back)

/** El punto, con un borde del color de detrás que lo separa del icono. */
private fun Modifier.dotted(behind: Color, says: String): Modifier {
    val color = alert(behind)
    return drawWithContent {
        drawContent()
        val r = size.width * .07f + 2.5.dp.toPx()
        val at = Offset(size.width * .854f, size.width * .146f)
        drawCircle(behind, r + size.width * .015f + 1.dp.toPx(), at)
        drawCircle(color, r, at)
    }.semantics { stateDescription = says }
}

/** Icono de app en un círculo: la silueta teñida o, si no la tiene, el icono normal. [behind]: color de detrás, donde se quiera el punto de aviso. */
@Composable
fun AppCircle(app: AppEntry?, size: Dp, glyph: Dp, back: Color, tint: Color, modifier: Modifier = Modifier, behind: Color? = null) {
    val icon = app?.icon
    Box(modifier.size(size).then(if (behind != null && app?.notice == true) Modifier.dotted(behind, str(R.string.has_notices)) else Modifier).background(if (icon?.full == null) back else Color.Transparent, CircleShape), Alignment.Center) {
        icon?.glyph?.let { Image(it, null, Modifier.size(glyph), colorFilter = ColorFilter.tint(tint)) }
        icon?.full?.let { Image(it, null, Modifier.size(size)) }
    }
}

@Composable
fun CircleButton(glyph: String, label: String, back: Color, tint: Color, modifier: Modifier = Modifier, size: Dp = 44.dp, onClick: () -> Unit) {
    Box(
        modifier.size(size).clip(CircleShape).background(back)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) { Glyph(glyph, size / 2, tint, stroke = 2.5f) }
}

/** El botón pequeño de quitar: 30 a la vista, 44 para el dedo. */
@Composable
fun MinusBadge(label: String, modifier: Modifier = Modifier, back: Color = Cream, tint: Color = Ink, onClick: () -> Unit) {
    Box(
        modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Box(Modifier.size(30.dp).background(back, CircleShape), Alignment.Center) { Glyph(Glyphs.MINUS, 16.dp, tint, stroke = 3f) }
    }
}

@Composable
fun Pill(text: String, modifier: Modifier = Modifier, back: Color = Cream, color: Color = Ink, height: Dp = 52.dp, size: Int = 17, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = height).clip(RoundedCornerShape(height / 2)).background(back)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 8.dp),
        Alignment.Center,
    ) { T(text, size, weight = 700, color = color, lines = 2, align = TextAlign.Center) }
}

@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    back: Color = Slab,
    accent: Color = Cream,
    glyph: String? = Glyphs.SEARCH,
    onDone: () -> Unit = {},
) {
    BasicTextField(
        value, onChange, modifier.fillMaxWidth().semantics { contentDescription = hint },
        singleLine = true,
        textStyle = TextStyle(color = on(back), fontSize = 16.sp, fontWeight = FontWeight.Medium, fontFamily = Figtree),
        cursorBrush = SolidColor(accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onAny = { onDone() }),
        decorationBox = { inner ->
            Row(
                Modifier.height(52.dp).background(back, RoundedCornerShape(26.dp)).padding(horizontal = 18.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                glyph?.let { Glyph(it, 20.dp, accent, stroke = 2.2f) }
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) T(hint, 16, color = accent.copy(alpha = .85f))
                    inner()
                }
            }
        },
    )
}
