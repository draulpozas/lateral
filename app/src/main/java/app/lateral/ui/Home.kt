package app.lateral.ui

import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.appwidget.AppWidgetHostView
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.lateral.R
import app.lateral.core.*
import app.lateral.data.Event
import app.lateral.data.Store
import app.lateral.data.Weather
import app.lateral.data.speech
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

val HomeGap = 22.dp
private val Margin = 18.dp
private val HomeTop = 20.dp
private val SearchHeight = 52.dp
/** Lo que baja el inicio para dejar sitio al buscador. */
val SearchRoom = SearchHeight + HomeTop
private val Card = RoundedCornerShape(26.dp)
internal val Clock: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private const val MAX_EVENTS = 4
private const val MAX_DAY_EVENTS = 3
/** Carriles de líneas y puntos bajo cada día. */
private const val LANES = 3

internal fun String.capital() = replaceFirstChar { it.titlecase(Locale.ROOT) }

@Composable
fun Home(layout: Layout, store: Store, ui: Control, host: Host) {
    val editing = ui.mode == Mode.HOME
    val now by minute { store.tick() }
    Box(Modifier.fillMaxSize().nestedScroll(ui.pulling)) {
        Column(
            Modifier.fillMaxSize().graphicsLayer { translationY = ui.pull * ui.searchRoom }.verticalScroll(ui.homeScroll).navigationBarsPadding()
                .padding(top = HomeTop, bottom = if (editing) 100.dp else 28.dp),
            Arrangement.spacedBy(HomeGap),
        ) {
            if (!store.isDefaultHome && !store.hintDismissed && !editing) Box(Modifier.padding(horizontal = Margin)) { HomeHint(store, host) }
            var icons = 0
            for (item in layout.home) {
                val first = icons
                if (item is AppRow) icons += item.apps.size
                key(item.id) {
                    DisposableEffect(Unit) { onDispose { ui.home.remove(item.id) } }
                    val up = ui.lifted == item.id
                    val wide = (item as? BuiltInWidget)?.wide ?: (item as? SystemWidget)?.wide ?: false
                    val shape = if (wide) RectangleShape else Card
                    Box(
                        Modifier.fillMaxWidth().padding(horizontal = if (wide) 0.dp else Margin).zIndex(if (up) 1f else 0f)
                            .graphicsLayer { if (up) { translationY = ui.liftY; alpha = .92f; scaleX = 1.03f; scaleY = 1.03f } }
                            .onPlaced { ui.home[item.id] = it },
                    ) {
                        when (item) {
                            is AppRow -> Apps(item, first, editing, store, ui, host)
                            is BuiltInWidget -> when (item.type) {
                                BuiltIn.AGENDA -> Agenda(store.today, store.events, now, shape, host)
                                BuiltIn.WEATHER -> WeatherCard(store.weather, now, shape) {
                                    val app = layout.weatherApp?.let(store.byKey::get)
                                    when {
                                        store.weather is Weather.Failed -> store.retryWeather()
                                        store.weather is Weather.NoCity || app == null -> ui.page = Page.WeatherSetup
                                        else -> host.open(app)
                                    }
                                }
                                BuiltIn.MONTH -> Calendar(item, shape, store, ui, host)
                                BuiltIn.AUDIO -> AudioCard(store, shape, ui, host)
                            }
                            is SystemWidget -> Foreign(item, shape, host)
                        }
                        if (editing && item !is AppRow) EditCover(item, wide, shape, store, ui, host)
                    }
                }
            }
            if (layout.home.isEmpty() && !editing) T(str(R.string.home_empty), 16, Modifier.padding(horizontal = Margin), color = Soft, lines = 4)
        }
        val pulled by remember { derivedStateOf { ui.pull > 0f } }
        if (pulled) WebSearch(ui, host)
        if (editing) Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Ground).navigationBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp),
            Arrangement.spacedBy(10.dp),
        ) {
            Pill(str(R.string.add), Modifier.weight(1f), back = Slab, color = Cream, size = 16) { ui.page = Page.AddHome }
            CircleButton(Glyphs.DROP, str(R.string.look), Slab, Cream, size = 52.dp) { ui.page = Page.Aspect }
            Pill(str(R.string.done), Modifier.weight(1f), size = 16) { ui.mode = Mode.NORMAL }
        }
    }
}

/** El buscador de internet, encima del inicio. Con él abierto, tocar fuera lo cierra. */
@Composable
private fun BoxScope.WebSearch(ui: Control, host: Host) {
    val focus = remember { FocusRequester() }
    if (ui.searching) {
        val shut = str(R.string.close_search)
        Box(
            Modifier.matchParentSize()
                .pointerInput(ui) { awaitEachGesture { awaitFirstDown().consume(); ui.closeSearch() } }
                .semantics { contentDescription = shut; onClick { ui.closeSearch(); true } },
        )
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
    Row(
        Modifier.fillMaxWidth().graphicsLayer { alpha = ui.pull; translationY = (ui.pull - 1f) * ui.searchRoom }.padding(start = Margin, end = Margin, top = HomeTop),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Field(ui.webQuery, { ui.webQuery = it }, str(R.string.search_web), Modifier.weight(1f).focusRequester(focus)) {
            if (ui.webQuery.isNotBlank() && host.search(ui.webQuery)) ui.closeSearch()
        }
        CircleButton(Glyphs.QR, str(R.string.scan_qr), Slab, Cream, size = SearchHeight) { host.scan() }
    }
}

/** La hora, al minuto, solo mientras el inicio está a la vista. */
@Composable
private fun minute(tick: () -> Unit): State<Instant> {
    val now = remember { mutableStateOf(Instant.now()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now.value = Instant.now()
                tick()
                delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
    }
    return now
}

@Composable
private fun HomeHint(store: Store, host: Host) {
    Column(Modifier.fillMaxWidth().background(Slab, Card).padding(20.dp), Arrangement.spacedBy(14.dp)) {
        T(str(R.string.home_hint), 18, weight = 700, lines = 3)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallPill(str(R.string.use), Yellow, Ink) { host.askHome() }
            SmallPill(str(R.string.not_now), Ground) { store.dismissHint() }
        }
    }
}

@Composable
private fun Apps(row: AppRow, first: Int, editing: Boolean, store: Store, ui: Control, host: Host) {
    val apps = row.apps.mapIndexedNotNull { i, k -> store.byKey[k]?.let { it to HomeColors[(first + i) % HomeColors.size] } }
    val slots = apps.size + if (editing && apps.size < ROW_SIZE) 1 else 0
    Row(Modifier.fillMaxWidth().heightIn(min = 85.dp).padding(horizontal = if (slots == 2) 28.dp else 0.dp), Arrangement.spacedBy(12.dp)) {
        for ((a, color) in apps) Box(Modifier.weight(1f)) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(enabled = !editing) { host.open(a) },
                Arrangement.spacedBy(7.dp), Alignment.CenterHorizontally,
            ) {
                AppCircle(a, 62.dp, 28.dp, if (Look.dark) Slab else color, if (Look.dark) color else Ink, behind = Ground)
                T(a.label, 13, align = TextAlign.Center)
            }
            if (editing) MinusBadge(str(R.string.remove_named, a.label), Modifier.align(Alignment.TopCenter).offset(x = 26.dp, y = (-14).dp)) {
                store.update { it.removeFromRow(row.id, a.key) }
            }
        }
        if (slots > apps.size) Box(Modifier.weight(1f), Alignment.TopCenter) {
            CircleButton(Glyphs.PLUS, str(R.string.add_to_row), Slab, Cream, size = 62.dp) { ui.page = Page.Pick(row.id) }
        }
    }
}

/** Tapa el widget mientras se edita, con los botones encima. */
@Composable
private fun BoxScope.EditCover(item: HomeItem, wide: Boolean, shape: Shape, store: Store, ui: Control, host: Host) {
    Box(
        Modifier.matchParentSize().clip(shape).border(1.5.dp, Soft.copy(alpha = .45f), shape)
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        // Sobre las tarjetas claras, el botón va en oscuro.
        val light = item is BuiltInWidget && (item.type == BuiltIn.WEATHER || item.type == BuiltIn.MONTH) && !Look.dark
        MinusBadge(str(R.string.remove_from_home), Modifier.align(Alignment.TopEnd), if (light) Ink else Cream, if (light) Cream else Ink) {
            if (item is SystemWidget) host.removeWidget(item) else store.update { it.removeHome(item.id) }
        }
        val widen = @Composable { back: Color, tint: Color ->
            CircleButton(if (wide) Glyphs.NARROW else Glyphs.WIDEN, if (wide) str(R.string.with_margins) else str(R.string.full_width), back, tint) { store.update { it.setWide(item.id, !wide) } }
        }
        if (item is BuiltInWidget) Row(Modifier.align(Alignment.BottomEnd).padding(end = 7.dp, bottom = 7.dp), Arrangement.spacedBy(8.dp)) {
            val back = if (light) Ink else Ground
            if (item.type == BuiltIn.WEATHER) CircleButton(Glyphs.TUNE, str(R.string.weather_settings), back, Cream) { ui.page = Page.WeatherSetup }
            if (item.type == BuiltIn.AGENDA || item.type == BuiltIn.MONTH) CircleButton(Glyphs.TUNE, str(R.string.choose_calendars), back, Cream) { ui.page = Page.CalendarSetup }
            if (item.type == BuiltIn.AUDIO) CircleButton(Glyphs.TUNE, str(R.string.audio_settings), back, Cream) { ui.page = Page.AudioSetup }
            widen(back, Cream)
        }
        if (item is SystemWidget) Row(
            Modifier.align(Alignment.BottomCenter).padding(8.dp).background(Ground, CircleShape).padding(4.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            CircleButton(Glyphs.MINUS, str(R.string.shorter), Slab, Cream) { store.update { it.resizeWidget(item.id, -24) } }
            T(str(R.string.height), 14, weight = 600)
            CircleButton(Glyphs.PLUS, str(R.string.taller), Slab, Cream) { store.update { it.resizeWidget(item.id, 24) } }
            widen(Slab, Cream)
        }
    }
}

// --- Widgets propios

@Composable
private fun Agenda(today: LocalDate, events: List<Event>?, now: Instant, shape: Shape, host: Host) {
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Slab).clickable { if (events == null) host.askCalendar() else host.openCalendar() }
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 22.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        T("${today.dayOfWeek.getDisplayName(TextStyle.FULL, LocalContext.current.speech).capital()} ${today.dayOfMonth}", 22, weight = 700, line = 1.15f)
        val left = events?.filter { it.end > now }
        when {
            left == null -> T(str(R.string.tap_for_events), 16, color = Yellow, lines = 2)
            left.isEmpty() -> T(if (events.isEmpty()) str(R.string.no_events) else str(R.string.nothing_left), 16, color = Soft)
            else -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for (e in left.take(MAX_EVENTS)) Row {
                    T(e.start?.format(Clock) ?: str(R.string.today), 16, Modifier.widthIn(min = 50.dp).padding(end = 8.dp), weight = 600, color = Yellow)
                    T(e.title, 16, Modifier.weight(1f), weight = 400, lines = 2)
                }
                if (left.size > MAX_EVENTS) T(str(R.string.and_more, left.size - MAX_EVENTS), 14, color = Soft)
            }
        }
    }
}

@Composable
private fun WeatherCard(weather: Weather, now: Instant, shape: Shape, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 98.dp).clip(shape).background(if (Look.dark) Slab else Mint).clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 16.dp),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        if (weather is Weather.Ready) {
            val f = weather.forecast
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                T("${f.temp}°", 44, weight = 700, color = if (Look.dark) Mint else Ink, line = 1f)
                T(outlookText(remember(f, now) { outlook(f, weather.now()) }), 14, color = PaperInk, lines = 2)
            }
            SkyIcon(f.sky, f.night, remember(now) { moonPhase(now) })
        } else {
            T(
                when (weather) { Weather.NoCity -> str(R.string.tap_for_weather); Weather.Failed -> str(R.string.weather_failed); else -> str(R.string.weather_loading) },
                16, Modifier.weight(1f).padding(end = 12.dp), weight = 600, color = PaperInk, lines = 3,
            )
            SkyIcon(Sky.PARTLY, false, 0f)
        }
    }
}

@Composable
private fun outlookText(o: Outlook): String {
    val what = str(when (o.sky) { Sky.SNOW -> R.string.snow; Sky.STORM -> R.string.storm; else -> R.string.rain })
    return when (o.turn) {
        Turn.NONE -> str(when (o.sky) { Sky.CLEAR -> R.string.sky_clear; Sky.PARTLY -> R.string.sky_partly; Sky.FOG -> R.string.sky_fog; else -> R.string.sky_cloudy })
        Turn.STARTS -> str(if (o.hour == 1) R.string.from_one else R.string.from_hour, what, o.hour)
        Turn.STOPS -> str(if (o.hour == 1) R.string.until_one else R.string.until_hour, what, o.hour)
        Turn.AFTERNOON -> str(R.string.all_afternoon, what)
        Turn.HOURS -> str(R.string.for_hours, what)
    }
}

@Composable
private fun SkyIcon(sky: Sky, night: Boolean, phase: Float) {
    val cloud = rememberGlyph(Glyphs.CLOUD)
    val moon = remember(phase) { moonPath(phase) }
    val rays = rememberGlyph(Glyphs.RAYS)
    val under = when (sky) { Sky.RAIN -> Glyphs.DROPS; Sky.SNOW -> Glyphs.FLAKES; Sky.STORM -> Glyphs.BOLT; Sky.FOG -> Glyphs.FOG; else -> null }?.let { rememberGlyph(it) }
    val line = Stroke(1.6f, cap = StrokeCap.Round)
    val beam = if (Look.dark) Yellow else Ink
    val fall = if (Look.dark) Mint else Ink
    Canvas(Modifier.size(60.dp)) {
        // La parte en sombra se intuye, para que la luna nueva no deje un hueco.
        fun moon(x: Float, y: Float, k: Float) = translate(x, y) {
            scale(k, pivot = Offset.Zero) {
                drawCircle((if (Look.dark) Cream else Ink).copy(alpha = .16f), MOON_R, Offset(12f, 12f))
                drawPath(moon, Cream)
            }
        }
        scale(size.width / 24f, pivot = Offset.Zero) {
            if (sky == Sky.CLEAR) {
                if (night) moon(0f, 0f, 1f) else {
                    drawCircle(Yellow, 5.5f, Offset(12f, 12f))
                    drawPath(rays, beam, style = line)
                }
            } else {
                if (sky == Sky.PARTLY) if (night) {
                    moon(10f, -1.5f, .62f)
                    // Las dos son claras: un borde del color de la tarjeta separa la nube.
                    drawPath(cloud, if (Look.dark) Slab else Mint, style = Stroke(2.4f))
                } else drawCircle(Yellow, 4.5f, Offset(17f, 6.5f))
                drawPath(cloud, Cream)
                under?.let { drawPath(it, fall, style = if (sky == Sky.SNOW) Stroke(2.4f, cap = StrokeCap.Round) else line) }
            }
        }
    }
}

private const val MOON_R = 9f

/** La parte iluminada de la luna en una caja de 24, vista desde el hemisferio norte: crece por la derecha. */
internal fun moonPath(phase: Float) = Path().apply {
    val waxing = phase < .5f
    val side = if (waxing) 1f else -1f
    // Lo que se separa del centro la línea entre luz y sombra: hacia el lado iluminado antes del cuarto, y hacia el otro después.
    val bulge = MOON_R * kotlin.math.cos(2 * Math.PI * phase).toFloat()
    val w = kotlin.math.abs(bulge)
    moveTo(12f, 12f - MOON_R)
    arcTo(Rect(Offset(12f, 12f), MOON_R), -90f, 180f * side, false)
    arcTo(Rect(12f - w, 12f - MOON_R, 12f + w, 12f + MOON_R), 90f, if (bulge > 0) -180f * side else 180f * side, false)
    close()
}

/** Lo que suena, con sus botones. Al tocar la tarjeta se abre su app; si no suena nada, las que se hayan elegido. */
@Composable
private fun AudioCard(store: Store, shape: Shape, ui: Control, host: Host) {
    val audio = store.audio
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, store.canNotice) {
        if (store.canNotice) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { audio.listen() }
    }
    val p = audio.now.takeIf { store.canNotice }
    val app = remember(p?.app, store.apps) { p?.let { store.apps.firstOrNull { a -> a.main && a.component.packageName == it.app } } }
    // Lo que está en pausa también se ofrece, lo primero.
    val offered = (listOfNotNull(app) + store.layout?.audioApps.orEmpty().mapNotNull(store.byKey::get)).distinct()
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Slab).clickable {
            when {
                !store.canNotice -> host.askNotices()
                p?.on == true -> app?.let(host::open)
                offered.isEmpty() -> ui.page = Page.AudioSetup
                offered.size == 1 -> host.open(offered[0])
                else -> ui.page = Page.AudioPick(offered.map { it.key })
            }
        }.padding(18.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            val cover = p?.cover
            if (cover != null) Image(cover, null, Modifier.size(66.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop)
            else Canvas(Modifier.size(66.dp).background(Orange, RoundedCornerShape(14.dp))) {
                drawCircle(Ink, size.width * 21 / 66)
                drawCircle(Yellow, size.width * 7 / 66)
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                val title = if (!store.canNotice) str(R.string.tap_for_audio) else p?.title?.ifEmpty { app?.label } ?: str(R.string.nothing_playing)
                T(title, 16, weight = 600, lines = 2)
                val by = if (!store.canNotice) str(R.string.asks_notices) else p?.by ?: when (offered.size) { 0 -> str(R.string.tap_to_choose_apps); 1 -> str(R.string.open_named, offered[0].label); else -> str(R.string.tap_to_open_app) }
                if (by.isNotEmpty()) T(by, 14, color = Soft, lines = if (store.canNotice) 1 else 2)
            }
        }
        if (p == null) return@Column
        if (p.length > 0) {
            val time by produceState(SystemClock.elapsedRealtime(), p, owner) {
                value = SystemClock.elapsedRealtime()
                if (p.on) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (true) {
                        value = SystemClock.elapsedRealtime()
                        delay(1000)
                    }
                }
            }
            Canvas(Modifier.fillMaxWidth().height(5.dp).semantics { progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(p.progress(time), 0f..1f) }) {
                val curve = CornerRadius(size.height / 2)
                drawRoundRect(Soft.copy(alpha = .25f), cornerRadius = curve)
                drawRoundRect(Orange, size = size.copy(width = size.width * p.progress(time)), cornerRadius = curve)
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            // Los que la app no ofrece dejan su hueco, para que el del centro no se mueva.
            if (p.canBack) CircleButton(Glyphs.BACK, str(R.string.previous), Color.Transparent, Cream) { audio.back() } else Spacer(Modifier.size(44.dp))
            CircleButton(if (p.on) Glyphs.PAUSE else Glyphs.PLAY, if (p.on) str(R.string.pause) else str(R.string.play), Cream, Ink, size = 48.dp) { audio.toggle() }
            if (p.canNext) CircleButton(Glyphs.NEXT, str(R.string.next), Color.Transparent, Cream) { audio.next() } else Spacer(Modifier.size(44.dp))
        }
    }
}

/** El mes o la semana alrededor de [Control.calendarDay]. Se pasa con las flechas o deslizando. */
@Composable
private fun Calendar(item: BuiltInWidget, shape: Shape, store: Store, ui: Control, host: Host) {
    val first = remember { WeekFields.of(Locale.getDefault()).firstDayOfWeek }
    val locale = LocalContext.current.speech
    val today = store.today
    val day = ui.calendarDay ?: today
    val month = YearMonth.from(day)
    val monday = day.with(TemporalAdjusters.previousOrSame(first))
    LaunchedEffect(month, today) { store.lookAt(month.takeIf { it != YearMonth.from(today) }) }

    fun go(step: Long) {
        val next = if (item.week) monday.plusWeeks(step) else month.plusMonths(step).atDay(1)
        // De vuelta al mes o a la semana de hoy, otra vez se sigue a hoy.
        val here = if (item.week) today in next..next.plusDays(6) else YearMonth.from(next) == YearMonth.from(today)
        ui.calendarDay = next.takeUnless { here }
    }
    val asks = item.week && store.events == null
    val onDay = { d: LocalDate -> ui.page = Page.Day(d) }

    Column(
        Modifier.fillMaxWidth().clip(shape).background(Paper)
            .clickable { if (asks) host.askCalendar() else host.openCalendar(ui.calendarDay) }
            .pointerInput(day, item.week, today) {
                var x = 0f
                detectHorizontalDragGestures(
                    onDragStart = { x = 0f },
                    onDragEnd = { if (kotlin.math.abs(x) > 40.dp.toPx()) go(if (x < 0) 1 else -1) },
                ) { change, dx -> change.consume(); x += dx }
            }
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = ui.calendarDay != null, onClickLabel = str(R.string.back_to_today)) { ui.calendarDay = null }.padding(horizontal = 6.dp, vertical = 4.dp),
            ) {
                val end = monday.plusDays(6)
                T(if (item.week) weekTitle(monday, end, locale) else month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).capital(), if (item.week) 18 else 20, weight = 700, color = PaperInk, lines = 2)
                val year = if (item.week) end.year else month.year
                if (year != today.year && !(item.week && monday.year == today.year)) T("$year", 13, weight = 600, color = PaperInk.copy(alpha = .7f))
            }
            val none = Color.Transparent
            CircleButton(if (item.week) Glyphs.GRID else Glyphs.ROWS, if (item.week) str(R.string.see_month) else str(R.string.see_week), none, PaperInk, size = 40.dp) { store.update { it.setWeek(item.id, !item.week) } }
            CircleButton(Glyphs.LEFT, if (item.week) str(R.string.previous_week) else str(R.string.previous_month), none, PaperInk, size = 40.dp) { go(-1) }
            CircleButton(Glyphs.RIGHT, if (item.week) str(R.string.next_week) else str(R.string.next_month), none, PaperInk, size = 40.dp) { go(1) }
        }
        when {
            asks -> T(str(R.string.tap_for_events), 16, Modifier.padding(start = 6.dp, bottom = 6.dp), color = PaperInk, lines = 2)
            item.week -> WeekList(monday, today, store.calendar, onDay)
            else -> MonthGrid(month, first, today, store.calendar, onDay)
        }
    }
}

private fun weekTitle(a: LocalDate, b: LocalDate, locale: Locale): String {
    fun name(d: LocalDate) = d.month.getDisplayName(TextStyle.SHORT, locale).trimEnd('.')
    return if (a.month == b.month) "${a.dayOfMonth}–${b.dayOfMonth} ${name(b)}" else "${a.dayOfMonth}\u00A0${name(a)}\u00A0– ${b.dayOfMonth}\u00A0${name(b)}"
}

@Composable
private fun MonthGrid(month: YearMonth, first: java.time.DayOfWeek, today: LocalDate, events: List<DayEvent>, onDay: (LocalDate) -> Unit) {
    val weeks = remember(month, first) { monthCells(month, first).chunked(7) }
    val locale = LocalContext.current.speech
    val full = str(R.string.has_events)
    Row { for (d in weekOrder(first)) Box(Modifier.weight(1f).height(28.dp), Alignment.Center) { T(d.getDisplayName(TextStyle.NARROW, locale), 14, weight = 700, color = PaperInk) } }
    for (week in weeks) key(month, week.firstNotNullOf { it }) {
        val a = month.atDay(week.firstNotNullOf { it })
        val b = month.atDay(week.last()!!)
        val bars = remember(events, a) { weekBars(events, a, b).filter { it.lane < LANES } }
        // Los de un solo día: un punto por color, hasta tres, en el primer carril libre.
        val dots = remember(events, a) {
            week.map { n ->
                val d = n?.let(month::atDay) ?: return@map null
                val lane = (0 until LANES).firstOrNull { l -> bars.none { it.lane == l && d in it } } ?: return@map null
                lane to events.filter { !it.long && d in it }.map { it.color }.distinct().take(3)
            }
        }
        val blanks = week.count { it == null }
        Row(
            Modifier.fillMaxWidth().drawBehind {
                val w = size.width / 7
                val h = 4.dp.toPx()
                fun y(lane: Int) = 27.dp.toPx() + lane * 5.5.dp.toPx()
                for (bar in bars) {
                    val x0 = (blanks + bar.from.dayOfMonth - a.dayOfMonth) * w + if (bar.starts) 5.dp.toPx() else 0f
                    val x1 = (blanks + bar.to.dayOfMonth - a.dayOfMonth + 1) * w - if (bar.ends) 5.dp.toPx() else 0f
                    // Redonda donde el evento empieza o acaba; recta donde sigue en otra semana.
                    val l = if (bar.starts) CornerRadius(h / 2) else CornerRadius.Zero
                    val r = if (bar.ends) CornerRadius(h / 2) else CornerRadius.Zero
                    drawPath(Path().apply { addRoundRect(RoundRect(x0, y(bar.lane), x1, y(bar.lane) + h, l, r, r, l)) }, Color(bar.color))
                }
                dots.forEachIndexed { i, dot ->
                    val (lane, colors) = dot ?: return@forEachIndexed
                    val gap = 7.dp.toPx()
                    colors.forEachIndexed { k, c ->
                        drawCircle(Color(c), 2.5.dp.toPx(), Offset((i + .5f) * w + (k - (colors.size - 1) / 2f) * gap, y(lane) + h / 2))
                    }
                }
            },
        ) {
            for (n in week) {
                val d = n?.let(month::atDay)
                val busy = d != null && events.any { d in it }
                Box(
                    Modifier.weight(1f).height(44.dp)
                        .then(if (d != null) Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = str(R.string.see_day)) { onDay(d) } else Modifier)
                        .then(if (busy) Modifier.semantics(mergeDescendants = true) { stateDescription = full } else Modifier),
                    Alignment.TopCenter,
                ) {
                    Box(Modifier.size(34.dp, 24.dp).background(if (d == today) Orange else Color.Transparent, CircleShape), Alignment.Center) {
                        T(n?.toString().orEmpty(), 14, weight = if (d == today) 700 else 500, color = if (d == today) Ink else PaperInk)
                    }
                }
            }
            repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun WeekList(monday: LocalDate, today: LocalDate, events: List<DayEvent>, onDay: (LocalDate) -> Unit) {
    val locale = LocalContext.current.speech
    for (i in 0L..6L) {
        val d = monday.plusDays(i)
        val list = remember(events, d) { eventsOn(events, d) }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = str(R.string.see_day)) { onDay(d) }.padding(vertical = 5.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(50.dp, 26.dp).background(if (d == today) Orange else Color.Transparent, CircleShape), Alignment.Center) {
                T("${d.dayOfWeek.getDisplayName(TextStyle.NARROW, locale)} ${d.dayOfMonth}", 15, weight = 700, color = if (d == today) Ink else PaperInk)
            }
            Column(Modifier.weight(1f).padding(top = 3.dp), Arrangement.spacedBy(6.dp)) {
                for (e in list.take(MAX_DAY_EVENTS)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(4.dp, 18.dp).background(Color(e.color), CircleShape))
                    val time = e.start?.takeIf { e.first == d }
                    if (time != null) T(time.format(Clock), 15, weight = 700, color = PaperInk)
                    T(e.title, 15, Modifier.weight(1f), color = PaperInk)
                }
                if (list.size > MAX_DAY_EVENTS) T(str(R.string.and_more, list.size - MAX_DAY_EVENTS), 13, color = PaperInk.copy(alpha = .7f))
            }
        }
    }
}

// --- Widgets de otras apps

@Composable
private fun Foreign(item: SystemWidget, shape: Shape, host: Host) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(item.heightDp.dp).clip(shape)) {
        val width = maxWidth.value.toInt()
        // La vista del widget se reutiliza: se saca de su sitio anterior si aún lo tiene.
        val view = remember(item.widgetId) { host.widgetView(item.widgetId) }
        if (view == null) {
            Box(Modifier.fillMaxSize().background(Slab), Alignment.Center) { T(str(R.string.widget_gone), 15, color = Soft, lines = 2, align = TextAlign.Center) }
        } else {
            AndroidView(
                { context -> FrameLayout(context).apply { (view.parent as? ViewGroup)?.removeView(view); addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) } },
                Modifier.fillMaxSize(),
            )
            LaunchedEffect(view, width, item.heightDp) { resize(view, width, item.heightDp) }
        }
    }
}

@Suppress("DEPRECATION")
private fun resize(view: View, w: Int, h: Int) {
    (view as? AppWidgetHostView)?.updateAppWidgetSize(Bundle(), w, h, w, h)
}
