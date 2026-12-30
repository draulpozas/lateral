package app.lateral.ui

import androidx.compose.ui.semantics.stateDescription
import app.lateral.R
import app.lateral.data.Shortcut
import android.appwidget.AppWidgetProviderInfo
import android.content.pm.LauncherActivityInfo
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.lateral.core.*
import app.lateral.data.AppEntry
import app.lateral.data.Store
import java.time.LocalDate

val DockWidth = 88.dp
private val BadgeRoom = 48.dp
private val DockGap = 4.dp
private const val MAX_MINIS = 4
/** Hueco sobre los iconos de una carpeta del dock. */
private val FolderTop = 18.dp
/** Alto de la cabecera de un panel. */
private val PanelHead = 88.dp

/** Lo que la pantalla le pide a la actividad. */
interface Host {
    fun open(app: AppEntry)
    fun open(shortcut: Shortcut)
    fun uninstall(app: AppEntry)
    /** [day]: null es ahora mismo. */
    fun openCalendar(day: LocalDate? = null)
    fun openEvent(event: DayEvent)
    /** Abre el calendario con un evento nuevo ese día, sin guardar. */
    fun newEvent(day: LocalDate)
    fun askCalendar()
    fun askHome()
    fun addWidget(info: AppWidgetProviderInfo)
    /** Abre la pantalla de otra app que crea un acceso directo, y lo pone en el inicio. */
    fun addShortcut(maker: LauncherActivityInfo)
    fun removeWidget(item: SystemWidget)
    fun widgetView(id: Int): View?
    fun askLocation()
    /** Lleva a donde se deja a Lateral ver las notificaciones. */
    fun askNotices()
    /** Busca en internet, o abre la dirección si [text] ya lo es. */
    fun search(text: String): Boolean
    /** Abre el lector de QR. */
    fun scan()
    fun saveCopy()
    fun loadCopy()
    /** Pinta la ventana, que asoma al arrancar y al cambiar de app. */
    fun paintWindow(color: Int)
}

@Composable
fun LauncherScreen(store: Store, ui: Control, host: Host) {
    ui.scope = rememberCoroutineScope()
    val ground = store.layout?.ground ?: 0
    remember(ground) { Look.paint(ground) }
    LaunchedEffect(ground) { host.paintWindow(Ground.toArgb()) }
    val dark = when (store.layout?.dark) { Dark.ON -> true; Dark.AUTO -> isSystemInDarkTheme(); else -> false }
    remember(dark) { Look.dark = dark }
    val haptics = LocalHapticFeedback.current
    ui.buzz = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }

    BackHandler(store.isDefaultHome || ui.mode != Mode.NORMAL || ui.searching || remember { derivedStateOf { ui.progress > 0f } }.value) {
        if (ui.mode != Mode.NORMAL) ui.mode = Mode.NORMAL else if (ui.searching) ui.closeSearch() else ui.close()
    }

    Box(Modifier.fillMaxSize().background(Ground)) {
        val layout = store.layout
        if (layout != null) BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
            val span = maxWidth - DockWidth
            with(LocalDensity.current) {
                ui.span = span.toPx()
                ui.dockWidth = DockWidth.toPx()
                ui.dockGap = DockGap.toPx()
                ui.homeGap = HomeGap.toPx()
                ui.edge = 72.dp.toPx()
                ui.searchRoom = SearchRoom.toPx()
            }
            val left = layout.dockLeft
            val center = if (left) Alignment.TopEnd else Alignment.TopStart
            val side = if (left) Alignment.TopStart else Alignment.TopEnd
            val out = if (left) 1f else -1f
            val open by remember { derivedStateOf { ui.progress > 0f } }

            Box(
                Modifier.fillMaxSize()
                    .onPlaced { ui.dock.root = it; ui.home.root = it; ui.folder.root = it }
                    .pointerInput(ui) { with(ui) { gestures() } },
            ) {
                if (ui.mode != Mode.DOCK) Box(
                    Modifier.align(center).width(span).fillMaxHeight().graphicsLayer { translationX = out * ui.span * ui.progress },
                ) { Home(layout, store, ui, host) }

                if (open) Box(
                    Modifier.align(center).width(span).fillMaxHeight().graphicsLayer { translationX = -out * ui.span * (1f - ui.progress) },
                ) { layout.dock.find { it.id == ui.openId }?.let { Panel(it, left, store, ui, host) } }

                if (ui.mode == Mode.DOCK) Box(Modifier.align(center).width(span).fillMaxHeight()) { OrderPanel(layout, store, ui) }

                Dock(layout, store, ui, host, Modifier.align(side))
            }
        }
        Pages(store, ui, host)
    }
}

// --- Dock

@Composable
private fun Dock(layout: Layout, store: Store, ui: Control, host: Host, modifier: Modifier) {
    val editing = ui.mode == Mode.DOCK
    val left = layout.dockLeft
    Column(
        modifier.width(if (editing) DockWidth + BadgeRoom else DockWidth).fillMaxHeight()
            .then(if (editing) Modifier else Modifier.background(Ground))
            // En el borde de la pantalla, deslizar es abrir una carpeta y no «atrás».
            .systemGestureExclusion(),
    ) {
        val ready = store.byKey.isNotEmpty()
        val (all, rest) = layout.dock.filter { !ready || it.kind != DockKind.APP || it.app in store.byKey }.partition { it.kind == DockKind.ALL }
        // Las piezas se juntan abajo, cerca del pulgar. Si no caben, se empieza viendo las últimas.
        LaunchedEffect(Unit) {
            var end = 0
            snapshotFlow { ui.dockScroll.maxValue }.collect { max ->
                if (max == Int.MAX_VALUE) return@collect
                if (ui.dockScroll.value >= end) ui.dockScroll.scrollTo(max)
                end = max
            }
        }
        Column(Modifier.weight(1f).verticalScroll(ui.dockScroll), Arrangement.spacedBy(DockGap, Alignment.Bottom)) {
            for (item in rest) key(item.id) { Slot(item, 0.dp, left, editing, store, ui, host) }
        }
        Spacer(Modifier.height(DockGap))
        // «Apps» llega hasta el borde de abajo. Con barra de botones, se queda encima de ella.
        val bar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val slim = bar <= 32.dp
        for (item in all) Slot(item, if (slim) bar else 0.dp, left, editing, store, ui, host)
        if (!slim) Spacer(Modifier.height(bar))
    }
}

@Composable
private fun Slot(item: DockItem, foot: Dp, left: Boolean, editing: Boolean, store: Store, ui: Control, host: Host) {
    val app = item.app?.let(store.byKey::get)
    val name = when (item.kind) { DockKind.APP -> app?.label.orEmpty(); DockKind.ALL -> str(R.string.apps); DockKind.FOLDER -> item.name }
    DisposableEffect(Unit) { onDispose { ui.dock.remove(item.id) } }
    Box(
        Modifier.fillMaxWidth().zIndex(if (ui.lifted == item.id) 1f else 0f)
            .graphicsLayer { if (ui.lifted == item.id) translationY = ui.liftY },
    ) {
        Piece(
            item, name, app, foot, left, store, ui,
            Modifier.align(if (left) Alignment.CenterStart else Alignment.CenterEnd).onPlaced { ui.dock[item.id] = it },
        ) {
            when {
                ui.mode == Mode.DOCK -> ui.page = if (item.kind == DockKind.FOLDER) Page.Folder(item) else Page.PieceColor(item)
                ui.mode == Mode.HOME -> Unit
                item.opens -> ui.toggle(item.id)
                app != null -> host.open(app)
            }
        }
        if (editing) {
            val at = Modifier.align(if (left) Alignment.CenterEnd else Alignment.CenterStart)
            if (item.kind == DockKind.ALL) {
                val pinned = str(R.string.always_last)
                Box(at.size(44.dp).semantics { contentDescription = pinned }, Alignment.Center) { Glyph(Glyphs.LOCK, 20.dp, Lilac, stroke = 2.2f) }
            } else {
                MinusBadge(str(R.string.remove_from_dock, name), at) { store.update { it.removeDock(item.id) } }
            }
        }
    }
}

@Composable
private fun Piece(item: DockItem, name: String, app: AppEntry?, foot: Dp, left: Boolean, store: Store, ui: Control, modifier: Modifier, onClick: () -> Unit) {
    val color = item.color()
    val quiet by remember(item.id) { derivedStateOf { ui.progress > .6f && ui.openId != item.id } }
    val face by animateColorAsState(if (quiet) Slab else color, tween(200), label = "fondo")
    val ink by animateColorAsState(if (!quiet) on(color) else if (color == Slab) Cream else legible(color, Slab), tween(200), label = "tinta")
    val up = ui.lifted == item.id
    val path = remember { Path() }
    val arrange = str(R.string.arrange_dock)
    val noticed = str(R.string.has_notices)
    val label = if (item.kind == DockKind.FOLDER) str(R.string.folder_named, name) else if (item.kind == DockKind.ALL) str(R.string.all_apps) else name

    Column(
        modifier.width(DockWidth)
            .graphicsLayer { if (up) { shadowElevation = 12.dp.toPx(); shape = RoundedCornerShape(24.dp) } }
            .drawBehind {
                val p = ui.progress
                val on = p > 0f && ui.openId == item.id
                val rail = 12.dp.toPx() * p
                // La pieza abierta pierde el radio enseguida para fundirse con el panel.
                val r = 24.dp.toPx() * if (on) (1f - p * 8).coerceAtLeast(0f) else 1f
                val inset = if (on) 0f else rail
                val curve = CornerRadius(r)
                val inner = if (left || up) curve else CornerRadius.Zero
                val outer = if (!left || up) curve else CornerRadius.Zero
                path.rewind()
                path.addRoundRect(
                    RoundRect(if (left) 0f else inset, 0f, if (left) size.width - inset else size.width, size.height, outer, inner, inner, outer),
                )
                drawPath(path, face)
                if (on && rail > .5f) {
                    // Dos curvas cóncavas que unen el panel con la pieza.
                    val x = if (left) size.width else 0f
                    val dx = if (left) -rail else rail
                    fillet(path, x, 0f, dx, -rail)
                    drawPath(path, face)
                    fillet(path, x, size.height, dx, rail)
                    drawPath(path, face)
                }
            }
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClickLabel = if (item.opens) str(R.string.open) else null, onClick = onClick)
            .semantics {
                contentDescription = label
                customActions = listOf(CustomAccessibilityAction(arrange) { ui.close(); ui.mode = Mode.DOCK; true })
            }
            .graphicsLayer { if (ui.openId != item.id) translationX = 6.dp.toPx() * ui.progress * if (left) -1 else 1 }
            .padding(top = if (item.kind == DockKind.FOLDER) FolderTop else 17.dp, bottom = foot + if (item.kind == DockKind.FOLDER) 14.dp else 13.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally,
    ) {
        when (item.kind) {
            DockKind.APP -> AppCircle(app, 32.dp, 32.dp, Color.Transparent, ink, behind = face)
            DockKind.ALL -> Glyph(Glyphs.GRID, 32.dp, ink)
            DockKind.FOLDER -> {
                val apps = item.apps.mapNotNull(store.byKey::get).take(MAX_MINIS)
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (apps.isEmpty()) Spacer(Modifier.height(28.dp))
                    // Si queda uno suelto, va del lado del dock.
                    for (pair in apps.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        if (pair.size == 1 && !left) Spacer(Modifier.size(28.dp))
                        for (a in pair) AppCircle(a, 28.dp, 15.dp, on(color), color, behind = face)
                        if (pair.size == 1 && left) Spacer(Modifier.size(28.dp))
                    }
                }
            }
        }
        // Los avisos de las apps que no salen en la vista previa, junto al nombre.
        val more = item.kind == DockKind.FOLDER && item.apps.mapNotNull(store.byKey::get).drop(MAX_MINIS).any { it.notice }
        Row(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            if (more) Box(Modifier.size(8.dp).background(alert(face), CircleShape).semantics { stateDescription = noticed })
            T(name, 13, Modifier.weight(1f, fill = false), weight = 600, color = ink, align = TextAlign.Center, line = 1.23f)
        }
    }
}

/** Triángulo cóncavo con la esquina recta en ([x], [y]), hacia ([dx], [dy]). */
private fun fillet(path: Path, x: Float, y: Float, dx: Float, dy: Float) {
    path.rewind()
    path.moveTo(x, y)
    path.lineTo(x, y + dy)
    val c = Rect(x + dx - kotlin.math.abs(dx), y + dy - kotlin.math.abs(dy), x + dx + kotlin.math.abs(dx), y + dy + kotlin.math.abs(dy))
    val from = if (dx > 0) 180f else 0f
    val sweep = if ((dx > 0) == (dy < 0)) -90f else 90f
    path.arcTo(c, from, sweep, false)
    path.close()
}

// --- Panel

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Panel(item: DockItem, left: Boolean, store: Store, ui: Control, host: Host) {
    val color = item.color()
    val ink = on(color)
    var choosing by remember(item.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(color).padding(horizontal = 22.dp)) {
        val head = @Composable { modifier: Modifier ->
            Row(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (choosing) {
                    PerRow(item.kind == DockKind.ALL, color, store)
                    Spacer(Modifier.weight(1f))
                    CircleButton(Glyphs.CHECK, str(R.string.finished), ink, color) { choosing = false }
                } else {
                    val all = item.kind == DockKind.ALL
                    T(if (all) str(R.string.apps) else item.name, if (all) 32 else 28, Modifier.weight(1f), weight = 700, color = ink, line = 1.1f)
                    CircleButton(Glyphs.GRID, str(R.string.apps_per_row), ink, color) { choosing = true }
                    if (all) CircleButton(Glyphs.EYE, str(R.string.hidden_apps), ink, color) { ui.page = Page.Hidden }
                    CircleButton(if (left) Glyphs.LEFT else Glyphs.RIGHT, str(R.string.close), ink, color) { ui.close() }
                }
            }
        }
        val onTop = Modifier.height(PanelHead).padding(top = 20.dp, bottom = 24.dp)
        if (item.kind == DockKind.ALL) {
            head(onTop)
            AllApps(color, store, ui, host)
        } else {
            // Los iconos salen a la altura de los de la carpeta en el dock, junto al dedo.
            val at = with(LocalDensity.current) { remember(item.id) { ui.dock.top(item.id) }?.toDp() }?.plus(FolderTop) ?: PanelHead
            // Si la carpeta está tan arriba que chocan con el título, es el título el que baja.
            val below = at < PanelHead
            if (!below) head(onTop)
            Inside(item, color, if (below) at else at - PanelHead, Modifier.weight(1f).then(if (below) Modifier else Modifier.navigationBarsPadding()), store, ui, host)
            if (below) head(Modifier.navigationBarsPadding().padding(vertical = 16.dp))
        }
    }
}

/** En lista (solo la general) o en 2, 3 o 4 columnas. Las carpetas comparten la suya. */
@Composable
private fun PerRow(all: Boolean, color: Color, store: Store) {
    val l = store.layout ?: return
    val ink = on(color)
    @Composable
    fun Option(label: String, now: Boolean, onClick: () -> Unit, content: @Composable (Color) -> Unit) = Box(
        Modifier.size(40.dp).clip(CircleShape).background(if (now) ink else Color.Transparent).border(1.5.dp, ink, CircleShape)
            .clickable(onClick = onClick).semantics { contentDescription = label; selected = now },
        Alignment.Center,
    ) { content(if (now) color else ink) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (all) Option(str(R.string.as_list), !l.appsGrid, { store.update { it.copy(appsGrid = false) } }) { Glyph(Glyphs.ROWS, 20.dp, it, stroke = 2.5f) }
        for (n in PER_ROW) Option(
            str(R.string.per_row, n), if (all) l.appsGrid && l.appsPerRow == n else l.folderPerRow == n,
            { store.update { if (all) it.copy(appsGrid = true, appsPerRow = n) else it.copy(folderPerRow = n) } },
        ) { T("$n", 17, weight = 700, color = it) }
    }
}

/** Medidas de una app según cuántas van por fila. */
private class CellSize(val circle: Dp, val glyph: Dp, val text: Int, val gap: Dp, val corner: Dp)
private fun cellOf(perRow: Int) = when (perRow) {
    2 -> CellSize(78.dp, 35.dp, 14, 12.dp, 20.dp)
    3 -> CellSize(62.dp, 28.dp, 13, 8.dp, 14.dp)
    else -> CellSize(52.dp, 24.dp, 11, 4.dp, 4.dp)
}

/** Lo que hay dentro de una carpeta. [at]: altura a la que empieza, si cabe todo por debajo. */
@Composable
private fun Inside(item: DockItem, color: Color, at: Dp, modifier: Modifier, store: Store, ui: Control, host: Host) {
    val ink = on(color)
    val perRow = store.layout?.folderPerRow ?: 2
    val cell = cellOf(perRow)
    val apps = item.apps.mapNotNull(store.byKey::get)
    if (apps.isEmpty()) {
        Column(modifier.padding(top = at.coerceAtLeast(0.dp)), Arrangement.spacedBy(16.dp)) {
            T(str(R.string.folder_empty), 16, color = ink, lines = 2)
            Pill(str(R.string.add_apps), back = ink, color = color) { ui.page = Page.Folder(item) }
        }
        return
    }
    val scroll = remember(item.id) { ScrollState(0) }
    val more = str(R.string.more_options)
    SideEffect { ui.folderScroll = scroll }
    AppGrid(perRow, store.layout?.dockLeft == true, cell.gap, at, modifier.verticalScroll(scroll).padding(top = 8.dp, bottom = 16.dp)) {
        for (a in apps) key(a.key) {
            DisposableEffect(Unit) { onDispose { ui.folder.remove(a.key) } }
            val up = ui.lifted == a.key
            // La pulsación larga (menú o recolocar) la lleva Control.
            Column(
                Modifier.zIndex(if (up) 1f else 0f).onPlaced { ui.folder[a.key] = it }
                    .graphicsLayer { if (up) { translationX = ui.liftX; translationY = ui.liftY; scaleX = 1.08f; scaleY = 1.08f } }
                    .clip(RoundedCornerShape(cell.corner)).clickable { host.open(a) }
                    .semantics { customActions = listOf(CustomAccessibilityAction(more) { ui.page = Page.AppMenu(a.key, item.id); true }) },
                Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
            ) {
                AppCircle(a, cell.circle, cell.glyph, ink, color, behind = color)
                T(a.label, cell.text, weight = 600, color = ink, align = TextAlign.Center)
            }
        }
    }
}

/** Columnas con todas las celdas iguales, desde la altura [at]. Si no caben por debajo, suben lo justo. La última fila, si no se llena, va del lado del dock. */
@Composable
private fun AppGrid(perRow: Int, left: Boolean, between: Dp, at: Dp, modifier: Modifier, content: @Composable () -> Unit) = androidx.compose.ui.layout.Layout(content, modifier) { cells, limits ->
    val gap = between.roundToPx()
    val w = (limits.maxWidth - gap * (perRow - 1)) / perRow
    val placed = cells.map { it.measure(Constraints(minWidth = w, maxWidth = w)) }
    val row = (placed.maxOfOrNull { it.height } ?: 0) + 24.dp.roundToPx()
    val all = (placed.size + perRow - 1) / perRow * row - 24.dp.roundToPx()
    // 8 es el margen de arriba.
    val top = (at - 8.dp).roundToPx().coerceAtMost(limits.minHeight - all).coerceAtLeast(0)
    layout(limits.maxWidth, maxOf(all, limits.minHeight)) {
        val whole = placed.size - placed.size % perRow
        placed.forEachIndexed { i, p ->
            val skip = if (left || i < whole) 0 else perRow - placed.size % perRow
            p.place((i % perRow + skip) * (w + gap), top + i / perRow * row)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ColumnScope.AllApps(color: Color, store: Store, ui: Control, host: Host) {
    val ink = on(color)
    val perRow = store.layout?.appsPerRow ?: 3
    val cell = cellOf(perRow)
    val hidden = store.layout?.hidden.orEmpty()
    val all = remember(store.apps, hidden) { store.apps.filter { it.key !in hidden } }
    val found = remember(all, ui.query) { searchApps(all, ui.query) { it.label } }
    val sorted = ui.query.isBlank()
    val nothing = found.isEmpty() && all.isNotEmpty()
    val one = @Composable { a: AppEntry ->
        Column(
            Modifier.clip(RoundedCornerShape(cell.corner)).combinedClickable(
                onLongClickLabel = str(R.string.more_options), onLongClick = { ui.buzz(); ui.page = Page.AppMenu(a.key) },
            ) { host.open(a) },
            Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
        ) {
            AppCircle(a, cell.circle, cell.glyph, ink, color, behind = color)
            T(a.label, cell.text, weight = 600, color = ink, align = TextAlign.Center)
        }
    }
    if (nothing) T(str(R.string.no_app_found), 16, Modifier.weight(1f).padding(vertical = 8.dp), color = ink, lines = 3)
    else if (store.layout?.appsGrid == true) LazyVerticalGrid(
        GridCells.Fixed(perRow), Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(cell.gap),
    ) {
        // La última fila, si no se llena, va del lado del dock.
        val last = found.size % perRow
        val whole = found.size - last
        items(found.take(whole), { it.key }) { one(it) }
        if (last > 0 && store.layout?.dockLeft != true) item("hueco", { GridItemSpan(perRow - last) }) { Spacer(Modifier) }
        items(found.drop(whole), { it.key }) { one(it) }
    }
    else LazyColumn(Modifier.weight(1f)) {
        itemsIndexed(found, { _, a -> a.key }) { i, a ->
            val letter = letterOf(a.label)
            Row(
                Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(20.dp)).combinedClickable(
                    onLongClickLabel = str(R.string.more_options), onLongClick = { ui.buzz(); ui.page = Page.AppMenu(a.key) },
                ) { host.open(a) },
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                T(if (sorted && (i == 0 || letterOf(found[i - 1].label) != letter)) letter else "", 15, Modifier.width(24.dp), weight = 700, color = ink)
                AppCircle(a, 44.dp, 21.dp, ink, color, behind = color)
                T(a.label, 17, Modifier.weight(1f), weight = 600, color = ink)
            }
        }
    }
    Field(
        ui.query, { ui.query = it }, str(R.string.search_app),
        Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)).padding(top = 12.dp, bottom = 12.dp),
        back = ink, accent = color, onDone = { found.firstOrNull()?.takeIf { ui.query.isNotBlank() }?.let(host::open) },
    )
}

// --- Ordenar el dock

@Composable
private fun OrderPanel(layout: Layout, store: Store, ui: Control) {
    val left = layout.dockLeft
    Column(
        Modifier.fillMaxSize().padding(start = if (left) 64.dp else 20.dp, end = if (left) 20.dp else 64.dp, top = 20.dp).navigationBarsPadding().padding(bottom = 16.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f).verticalScroll(androidx.compose.foundation.rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            T(str(R.string.arrange_dock), 32, weight = 700, lines = 3, line = 1.1f)
            T(str(R.string.arrange_dock_help), 16, weight = 400, color = Soft, lines = 12, line = 1.45f)
            Spacer(Modifier.height(4.dp))
            SmallPill(str(R.string.add_app)) { ui.page = Page.Pick(null) }
            SmallPill(str(R.string.new_folder)) { ui.page = Page.Folder(DockItem(store.newId(), DockKind.FOLDER, color = layout.dock.count { it.kind == DockKind.FOLDER })) }
            SmallPill(if (left) str(R.string.dock_right) else str(R.string.dock_left)) { store.update { it.copy(dockLeft = !left) } }
            SmallPill(str(R.string.look)) { ui.page = Page.Aspect }
            if (layout.dockOut.isNotEmpty()) {
                T(str(R.string.off_dock), 16, Modifier.padding(top = 10.dp), weight = 700)
                for (f in layout.dockOut) SmallPill(str(R.string.add_named, f.name), f.color(), on(f.color())) { store.update { it.restoreDock(f.id) } }
            }
        }
        Pill(str(R.string.done), Modifier.fillMaxWidth()) { ui.mode = Mode.NORMAL }
    }
}

@Composable
fun SmallPill(text: String, back: Color = Slab, color: Color = Cream, onClick: () -> Unit) = Pill(text, back = back, color = color, height = 44.dp, size = 15, onClick = onClick)
