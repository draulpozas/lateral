package app.lateral.ui

import app.lateral.R
import app.lateral.data.Shortcut
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.lateral.core.*
import app.lateral.data.AppEntry
import app.lateral.data.Offer
import app.lateral.data.Store
import app.lateral.data.fetchCities
import app.lateral.data.shortcutIcon
import app.lateral.data.speech
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle

/** Lo que se abre por encima del inicio. */
@Composable
fun Pages(store: Store, ui: Control, host: Host) {
    val close = { ui.page = null }
    BackHandler(ui.page != null, close)
    AnimatedContent(
        ui.page, Modifier.fillMaxSize(), label = "página",
        transitionSpec = { (fadeIn(tween(180)) + slideInVertically(tween(240)) { it / 12 }) togetherWith fadeOut(tween(140)) },
    ) { page ->
        when (page) {
            null -> Unit
            is Page.AppMenu -> AppMenu(page, store, ui, host)
            is Page.Folder -> FolderPage(page.item, store, close)
            is Page.PieceColor -> PieceColor(page.item, store, close)
            Page.Aspect -> Aspect(store, host, close)
            Page.WeatherSetup -> WeatherSetup(store, ui, host, close)
            Page.AudioSetup -> AudioSetup(store, close)
            is Page.AudioPick -> AudioPick(page, store, ui, host)
            is Page.Day -> DayDrawer(page, store, ui, host)
            Page.CalendarSetup -> CalendarSetup(store, host, close)
            Page.Hidden -> Hidden(store, ui, host, close)
            Page.HidePick -> HidePick(store) { ui.page = Page.Hidden }
            is Page.Pick -> PickApp(if (page.row == null) str(R.string.add_to_dock) else str(R.string.add_to_home), store, close) { a ->
                store.update { l ->
                    when (page.row) {
                        null -> l.addDockApp(store.newId(), a.key)
                        "" -> l.addHomeApp(store.newId(), a.key)
                        else -> l.addToRow(page.row, a.key)
                    }
                }
                close()
            }
            Page.AddHome -> AddHome(store, ui, close)
            Page.Widgets -> Widgets(store, close) { w -> close(); w.info?.let(host::addWidget); w.maker?.let(host::addShortcut) }
            Page.Cities -> Cities(store) { ui.page = Page.WeatherSetup }
        }
    }
}

@Composable
private fun Sheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Ground).clickable(remember { MutableInteractionSource() }, null) {}
            .systemBarsPadding().imePadding().padding(horizontal = 20.dp).padding(top = 20.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            T(title, 28, Modifier.weight(1f), weight = 700, lines = 2, line = 1.1f)
            CircleButton(Glyphs.CLOSE, str(R.string.close), Slab, Cream, onClick = close)
        }
        content()
    }
}

@Composable
private fun Choice(text: String, detail: String? = null, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        Arrangement.Center,
    ) {
        T(text, 17, weight = 600, lines = 2)
        detail?.let { T(it, 14, color = Soft, lines = 2) }
    }
}

/** Un cajón que sale de abajo, cerca del pulgar. Al tocar fuera se cierra. */
@Composable
private fun Drawer(close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .55f)).clickable(remember { MutableInteractionSource() }, null, onClick = close)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Slab, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                .clickable(remember { MutableInteractionSource() }, null) {}.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp),
        ) {
            content()
        }
    }
}

// --- Menú de una app

@Composable
private fun AppMenu(page: Page.AppMenu, store: Store, ui: Control, host: Host) {
    val app = store.byKey[page.app] ?: return
    val layout = store.layout ?: return
    val close = { ui.page = null }
    val folder = layout.dock.find { it.id == page.folder }
    val shortcuts by produceState(emptyList<Shortcut>(), app.key) { value = store.shortcuts(app) }
    Drawer(close) {
        Row(Modifier.padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            AppCircle(app, 44.dp, 21.dp, Ink, Cream)
            T(app.label, 20, weight = 700, lines = 2)
        }
        // Van arriba: el menú crece hacia ese lado y lo demás no se mueve al llegar.
        for (s in shortcuts) Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(20.dp)).clickable { close(); host.open(s) }.padding(horizontal = 12.dp, vertical = 8.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(32.dp)) { s.icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
            T(s.label, 17, Modifier.weight(1f), weight = 600, lines = 2)
        }
        if (shortcuts.isNotEmpty()) Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().height(1.dp).background(Soft.copy(alpha = .25f)))
        Choice(str(R.string.add_to_home)) { store.update { it.addHomeApp(store.newId(), app.key) }; close() }
        if (layout.dock.none { it.app == app.key }) Choice(str(R.string.add_to_dock)) { store.update { it.addDockApp(store.newId(), app.key) }; close() }
        if (folder != null) {
            Choice(str(R.string.remove_from_folder, folder.name)) { store.update { it.putDock(folder.copy(apps = folder.apps - app.key)) }; close() }
            Choice(str(R.string.edit_this_folder)) { ui.page = Page.Folder(folder) }
        }
        val hidden = app.key in layout.hidden
        Choice(if (hidden) str(R.string.unhide) else str(R.string.hide)) { store.update { it.hide(app.key, !hidden) }; close() }
        Choice(str(R.string.app_info)) { store.openInfo(app); close() }
        if (app.removable) Choice(str(R.string.uninstall)) { host.uninstall(app); close() }
    }
}

// --- Acceso directo de otra app

/** Sale encima de la app que lo pide. [add]: true para el dock y false para el inicio. */
@Composable
fun PinScreen(offer: Offer, store: Store, close: () -> Unit, add: (Boolean) -> Unit) {
    val ground = store.layout?.ground ?: 0
    remember(ground) { Look.paint(ground) }
    LaunchedEffect(offer) { store.drawIcon(offer) }
    val app = offer.entry
    Drawer(close) {
        Row(Modifier.padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            AppCircle(app, 44.dp, 21.dp, Ink, Cream)
            Column(Modifier.weight(1f)) {
                T(app.label, 20, weight = 700, lines = 2)
                if (offer.from.isNotEmpty()) T(str(R.string.shortcut_from, offer.from), 14, color = Soft)
            }
        }
        Choice(str(R.string.add_to_home)) { add(false) }
        if (store.layout?.dock.orEmpty().none { it.app == app.key }) Choice(str(R.string.add_to_dock)) { add(true) }
    }
}

// --- Elegir una app

@Composable
private fun ColumnScope.AppList(store: Store, apps: List<AppEntry>, trailing: @Composable (AppEntry) -> Unit = {}, header: (@Composable () -> Unit)? = null, empty: String? = null, onClick: (AppEntry) -> Unit) {
    var query by remember { mutableStateOf("") }
    val found = remember(apps, query) { searchApps(apps, query) { it.label } }
    LazyColumn(Modifier.weight(1f)) {
        if (header != null && query.isBlank()) item { header() }
        items(found, { it.key }) { a ->
            Row(
                Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(20.dp)).clickable { onClick(a) }.padding(horizontal = 4.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                AppCircle(a, 44.dp, 21.dp, Slab, Cream)
                T(a.label, 17, Modifier.weight(1f), weight = 600)
                trailing(a)
            }
        }
        if (found.isEmpty() && store.apps.isNotEmpty()) item { T(empty?.takeIf { query.isBlank() } ?: str(R.string.no_app_found), 16, Modifier.padding(8.dp), color = Soft, lines = 4) }
    }
    Field(query, { query = it }, str(R.string.search_app), Modifier.padding(vertical = 12.dp))
}

@Composable
private fun PickApp(title: String, store: Store, close: () -> Unit, onPick: (AppEntry) -> Unit) = Sheet(title, close) { AppList(store, store.apps, onClick = onPick) }

// --- Carpeta

@Composable
private fun FolderPage(item: DockItem, store: Store, close: () -> Unit) {
    val isNew = remember { store.layout?.dock?.none { it.id == item.id } != false }
    var name by remember { mutableStateOf(item.name) }
    var color by remember { mutableStateOf(item.color()) }
    var chosen by remember { mutableStateOf(item.apps) }
    val unnamed = str(R.string.folder)
    // Las que ya estaban, primero; el orden no cambia mientras se marca.
    val apps = remember(store.apps) { store.apps.sortedBy { a -> item.apps.indexOf(a.key).let { if (it < 0) Int.MAX_VALUE else it } } }
    Sheet(if (isNew) str(R.string.new_folder) else str(R.string.edit_folder), close) {
        Field(name, { name = it.take(24) }, str(R.string.name), glyph = null)
        ColorRow(color, PieceColors, PieceLight) { color = it }
        AppList(store, apps, { a ->
            Check(a.key in chosen, color)
        }) { a -> chosen = if (a.key in chosen) chosen - a.key else chosen + a.key }
        Pill(if (isNew) str(R.string.create_folder) else str(R.string.save), Modifier.fillMaxWidth().padding(bottom = 16.dp), back = color, color = on(color)) {
            store.update {
                it.putDock(item.copy(name = name.trim().ifEmpty { unnamed }, color = color.toArgb(), apps = chosen))
             }
            close()
        }
    }
}

// --- Añadir al inicio

@Composable
private fun AddHome(store: Store, ui: Control, close: () -> Unit) = Sheet(str(R.string.add_to_home), close) {
    val have = store.layout?.home.orEmpty().filterIsInstance<BuiltInWidget>().map { it.type }
    Choice(str(R.string.an_app)) { ui.page = Page.Pick("") }
    fun add(type: BuiltIn) {
        store.update { it.copy(home = it.home + BuiltInWidget(store.newId(), type)) }
        when (type) { BuiltIn.WEATHER -> ui.page = Page.WeatherSetup; BuiltIn.AUDIO -> ui.page = Page.AudioSetup; else -> close() }
    }
    if (BuiltIn.AGENDA !in have) Choice(str(R.string.todays_agenda), str(R.string.agenda_about)) { add(BuiltIn.AGENDA) }
    if (BuiltIn.WEATHER !in have) Choice(str(R.string.weather), str(R.string.weather_about)) { add(BuiltIn.WEATHER) }
    if (BuiltIn.MONTH !in have) Choice(str(R.string.calendar), str(R.string.calendar_about)) { add(BuiltIn.MONTH) }
    if (BuiltIn.AUDIO !in have) Choice(str(R.string.audio), str(R.string.audio_about)) { add(BuiltIn.AUDIO) }
    Choice(str(R.string.another_apps_widget), str(R.string.another_apps_widget_about)) { ui.page = Page.Widgets }
}

// --- Widgets de otras apps

/** Un widget ([info]) o una pantalla que crea un acceso directo ([maker]). */
private class WidgetChoice(val key: String, val label: String, val app: String, val info: AppWidgetProviderInfo? = null, val maker: LauncherActivityInfo? = null)

private fun installedWidgets(context: Context, makers: List<LauncherActivityInfo>): List<WidgetChoice> {
    val pm = context.packageManager
    return sortApps(
        AppWidgetManager.getInstance(context).installedProviders
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .map { i ->
                val app = try { pm.getApplicationLabel(pm.getApplicationInfo(i.provider.packageName, 0)).toString() } catch (_: Exception) { i.provider.packageName }
                WidgetChoice(i.provider.flattenToShortString(), i.loadLabel(pm), app, info = i)
            } + makers.map { m ->
                WidgetChoice("${m.componentName.flattenToShortString()} ${m.user.hashCode()}", m.label.toString(), pm.getApplicationLabel(m.applicationInfo).toString(), maker = m)
            },
    ) { "${it.app} ${it.label}" }
}

@Composable
private fun Widgets(store: Store, close: () -> Unit, onPick: (WidgetChoice) -> Unit) = Sheet(str(R.string.widgets), close) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val all by produceState<List<WidgetChoice>?>(null) { value = withContext(Dispatchers.IO) { installedWidgets(context, store.shortcutMakers()) } }
    val found = remember(all, query) { searchApps(all.orEmpty(), query) { "${it.app} ${it.label}" } }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(found, { it.key }) { w ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Slab).clickable { onPick(w) }.padding(14.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                val picture by produceState<ImageBitmap?>(null, w) { value = withContext(Dispatchers.IO) { w.info?.let { preview(context, it) } ?: w.maker?.let(::makerIcon) } }
                Box(Modifier.size(96.dp, 72.dp), Alignment.Center) { picture?.let { Image(it, null, if (w.maker == null) Modifier.fillMaxSize() else Modifier.size(48.dp)) } }
                Column(Modifier.weight(1f)) {
                    T(w.label, 16, weight = 600, lines = 2)
                    T(if (w.maker == null) w.app else str(R.string.shortcut_from, w.app), 14, color = Soft, lines = 2)
                }
            }
        }
        if (all != null && found.isEmpty()) item { T(str(R.string.no_widget_found), 16, Modifier.padding(8.dp), color = Soft, lines = 2) }
    }
    Field(query, { query = it }, str(R.string.search_widget), Modifier.padding(vertical = 12.dp))
}

private fun makerIcon(m: LauncherActivityInfo): ImageBitmap? = try {
    m.getIcon(0)?.let { shortcutIcon(it, 144) }
} catch (_: Exception) {
    null
}

private fun preview(context: Context, info: AppWidgetProviderInfo): ImageBitmap? = try {
    (info.loadPreviewImage(context, 0) ?: info.loadIcon(context, 0))?.let { d ->
        val w = d.intrinsicWidth.coerceAtLeast(1)
        val h = d.intrinsicHeight.coerceAtLeast(1)
        val k = minOf(1f, 320f / maxOf(w, h))
        d.toBitmap((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1)).asImageBitmap()
    }
} catch (_: Exception) {
    null
}

// --- Ciudad

@Composable
private fun Cities(store: Store, close: () -> Unit) = Sheet(str(R.string.your_city), close) {
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Pair<City, String>>>(emptyList()) }
    var note by remember { mutableStateOf<Int?>(null) }
    val language = LocalContext.current.speech.language
    LaunchedEffect(query) {
        val q = query.trim()
        note = null
        if (q.length < 2) { found = emptyList(); return@LaunchedEffect }
        delay(400)
        try {
            found = withContext(Dispatchers.IO) { fetchCities(q, language) }
            if (found.isEmpty()) note = R.string.no_city_found
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            note = R.string.city_search_failed
        }
    }
    Field(query, { query = it }, str(R.string.search_city))
    Column(Modifier.weight(1f).padding(top = 12.dp).verticalScroll(rememberScrollState())) {
        val current = store.layout?.city
        if (query.isBlank() && current != null) T(str(R.string.city_now, current.name), 16, Modifier.padding(12.dp), color = Soft)
        note?.let { T(str(it), 16, Modifier.padding(12.dp), color = Soft, lines = 3) }
        for ((city, place) in found) Choice(city.name, place) { store.update { it.copy(city = city, autoCity = false) }; close() }
    }
    T(str(R.string.weather_credit), 13, Modifier.padding(vertical = 14.dp), color = Soft, lines = 2)
}

// --- Tiempo

private val WeatherWords = Regex("tiempo|weather|clima|meteo|aemet")

/** Dónde se mira el tiempo y qué app se abre al tocarlo. */
@Composable
private fun WeatherSetup(store: Store, ui: Control, host: Host, close: () -> Unit) = Sheet(str(R.string.weather), close) {
    val layout = store.layout ?: return@Sheet
    // Las del tiempo, primero.
    val apps = remember(store.apps) { store.apps.sortedByDescending { it.key == layout.weatherApp || WeatherWords.containsMatchIn(plain(it.label + " " + it.key)) } }
    AppList(
        store, apps, { Check(it.key == layout.weatherApp, Mint) },
        header = {
            Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
                val follows = layout.autoCity && store.canLocate
                T(str(R.string.place), 18, weight = 700)
                T(
                    when {
                        store.locating -> str(R.string.finding_you)
                        follows && layout.city != null -> str(R.string.city_from_location, layout.city.name)
                        follows && store.locationFailed -> str(R.string.location_failed)
                        layout.city != null -> layout.city.name
                        else -> str(R.string.not_chosen)
                    }, 16, color = Soft, lines = 3,
                )
                SmallPill(if (follows) str(R.string.update_location) else str(R.string.use_location), Mint, Ink) { host.askLocation() }
                SmallPill(str(R.string.choose_city)) { ui.page = Page.Cities }
                T(str(R.string.weather_app), 18, Modifier.padding(top = 14.dp), weight = 700, lines = 2)
            }
        },
    ) { a -> store.update { it.copy(weatherApp = if (it.weatherApp == a.key) null else a.key) } }
    Pill(str(R.string.done), Modifier.fillMaxWidth().padding(bottom = 16.dp), onClick = close)
}

// --- Audio

@Composable
private fun AudioSetup(store: Store, close: () -> Unit) = Sheet(str(R.string.audio), close) {
    val chosen = store.layout?.audioApps.orEmpty()
    // Las elegidas y las de audio, primero; el orden no cambia mientras se marca.
    val apps = remember(store.apps) { store.apps.sortedBy { if (it.key in chosen) 0 else if (it.category == ApplicationInfo.CATEGORY_AUDIO) 1 else 2 } }
    AppList(
        store, apps, { Check(it.key in chosen, Orange) },
        header = {
            Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(6.dp)) {
                T(str(R.string.audio_apps), 18, weight = 700, lines = 2)
                T(str(R.string.audio_one), 16, color = Soft, lines = 2)
            }
        },
    ) { a -> store.update { it.copy(audioApps = if (a.key in it.audioApps) it.audioApps - a.key else it.audioApps + a.key) } }
    Pill(str(R.string.done), Modifier.fillMaxWidth().padding(bottom = 16.dp), onClick = close)
}

@Composable
private fun AudioPick(page: Page.AudioPick, store: Store, ui: Control, host: Host) {
    val close = { ui.page = null }
    Drawer(close) {
        Row(Modifier.padding(start = 12.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            T(str(R.string.which_app), 20, Modifier.weight(1f), weight = 700)
            CircleButton(Glyphs.TUNE, str(R.string.audio_settings), Color.Transparent, Cream) { ui.page = Page.AudioSetup }
        }
        for (a in page.apps.mapNotNull(store.byKey::get)) Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp)).clickable { close(); host.open(a) }.padding(horizontal = 12.dp, vertical = 8.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            AppCircle(a, 48.dp, 23.dp, Ink, Cream)
            T(a.label, 17, Modifier.weight(1f), weight = 600, lines = 2)
        }
    }
}

// --- Calendario

/** Los eventos de un día. Es de Lateral y no de la app de calendario, porque cada una abre la vista que quiere. */
@Composable
private fun DayDrawer(page: Page.Day, store: Store, ui: Control, host: Host) {
    val close = { ui.page = null }
    val day = page.date
    val events = remember(store.calendar, day) { eventsOn(store.calendar, day) }
    val zone = ZoneId.systemDefault()
    Drawer(close) {
        Row(Modifier.padding(start = 12.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            val locale = LocalContext.current.speech
            val title = str(R.string.long_date, day.dayOfWeek.getDisplayName(TextStyle.FULL, locale), day.dayOfMonth, day.month.getDisplayName(TextStyle.FULL, locale))
            T(title.capital(), 20, Modifier.weight(1f), weight = 700, lines = 2)
            CircleButton(Glyphs.TUNE, str(R.string.choose_calendars), Color.Transparent, Cream) { ui.page = Page.CalendarSetup }
        }
        when {
            store.events == null -> Choice(str(R.string.see_events), str(R.string.asks_calendar)) { host.askCalendar() }
            events.isEmpty() -> T(str(R.string.no_events), 16, Modifier.padding(horizontal = 12.dp, vertical = 10.dp), color = Soft)
            // Con su propio scroll, para que los botones no se vayan de la pantalla.
            else -> Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                for (e in events) Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(20.dp)).clickable { host.openEvent(e) }.padding(horizontal = 12.dp, vertical = 8.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(5.dp, 38.dp).background(Color(e.color), CircleShape))
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        T(e.title, 17, weight = 600, lines = 2)
                        T(whenText(whenOf(e, day, zone)), 14, color = Soft)
                    }
                }
            }
        }
        // El cajón sigue abierto: al volver del calendario, el evento nuevo ya está en la lista.
        Pill(str(R.string.add_event), Modifier.fillMaxWidth().padding(top = 12.dp)) { host.newEvent(day) }
        Pill(str(R.string.open_calendar), Modifier.fillMaxWidth().padding(top = 8.dp), back = Color.Transparent, color = Cream) { close(); host.openCalendar(day) }
    }
}

@Composable
private fun whenText(w: When): String {
    val locale = LocalContext.current.speech
    fun month(d: LocalDate) = d.month.getDisplayName(TextStyle.FULL, locale)
    return when (w) {
        When.AllDay -> str(R.string.all_day)
        is When.Days ->
            if (YearMonth.from(w.first) == YearMonth.from(w.last)) str(R.string.days_in_month, w.first.dayOfMonth, w.last.dayOfMonth, month(w.last))
            else str(R.string.days_across, w.first.dayOfMonth, month(w.first), w.last.dayOfMonth, month(w.last))
        is When.Hours -> listOfNotNull(w.from, w.to).joinToString("\u2013") { it.format(Clock) }
        is When.Starts -> str(R.string.starts_at, w.at.format(Clock))
        is When.Ends -> str(R.string.ends_at, w.at.format(Clock))
    }
}

@Composable
private fun CalendarSetup(store: Store, host: Host, close: () -> Unit) = Sheet(str(R.string.calendars), close) {
    val hidden = store.layout?.hiddenCalendars.orEmpty()
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
        if (store.events == null) {
            Choice(str(R.string.see_calendars), str(R.string.asks_calendar)) { host.askCalendar() }
            return@Column
        }
        T(str(R.string.calendars_help), 16, Modifier.padding(bottom = 12.dp), color = Soft, lines = 2)
        for (c in store.calendars) {
            val on = c.key !in hidden
            Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(20.dp))
                    .toggleable(on, role = Role.Checkbox) { v -> store.update { it.showCalendar(c.key, v) } }.padding(horizontal = 4.dp, vertical = 8.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.size(22.dp).background(Color(c.color), CircleShape))
                Column(Modifier.weight(1f)) {
                    T(c.name, 17, weight = 600, lines = 2)
                    if (c.account.isNotBlank() && c.account != c.name) T(c.account, 14, color = Soft)
                }
                Check(on, Orange)
            }
        }
        T(
            if (store.calendars.isEmpty()) str(R.string.no_calendars) else str(R.string.calendars_hidden),
            14, Modifier.padding(vertical = 14.dp), color = Soft, lines = 3,
        )
    }
    Pill(str(R.string.done), Modifier.fillMaxWidth().padding(vertical = 16.dp), onClick = close)
}

// --- Apps ocultas

@Composable
private fun Hidden(store: Store, ui: Control, host: Host, close: () -> Unit) = Sheet(str(R.string.hidden_apps), close) {
    val hidden = store.layout?.hidden.orEmpty()
    AppList(
        store, remember(store.apps, hidden) { store.apps.filter { it.key in hidden } },
        { a -> SmallPill(str(R.string.show)) { store.update { it.hide(a.key, false) } } },
        empty = str(R.string.none_hidden),
    ) { host.open(it) }
    Pill(str(R.string.choose_hidden), Modifier.fillMaxWidth().padding(bottom = 16.dp)) { ui.page = Page.HidePick }
}

@Composable
private fun HidePick(store: Store, close: () -> Unit) = Sheet(str(R.string.choose_hidden), close) {
    val hidden = store.layout?.hidden.orEmpty()
    AppList(store, store.apps, { Check(it.key in hidden, Yellow) }) { a -> store.update { it.hide(a.key, a.key !in it.hidden) } }
    Pill(str(R.string.done), Modifier.fillMaxWidth().padding(bottom = 16.dp), onClick = close)
}

// --- Colores

@Composable
private fun PieceColor(item: DockItem, store: Store, close: () -> Unit) = Sheet(if (item.kind == DockKind.ALL) str(R.string.apps_color) else str(R.string.app_color), close) {
    val now = store.layout?.dock?.find { it.id == item.id } ?: return@Sheet
    fun paint(argb: Int) = store.update { l -> l.dock.find { it.id == item.id }?.let { l.putDock(it.copy(color = argb)) } ?: l }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(20.dp)) {
        Box(Modifier.size(DockWidth).background(now.color(), RoundedCornerShape(24.dp)), Alignment.Center) {
            val app = now.app?.let(store.byKey::get)
            val ink = on(now.color())
            if (app != null) AppCircle(app, 32.dp, 32.dp, Color.Transparent, ink) else Glyph(Glyphs.GRID, 32.dp, ink)
        }
        ColorPicker(now.color(), PieceColors, PieceLight) { paint(it.toArgb()) }
        SmallPill(str(R.string.original_color)) { paint(0) }
    }
    Pill(str(R.string.done), Modifier.fillMaxWidth().padding(vertical = 16.dp), onClick = close)
}

@Composable
private fun Aspect(store: Store, host: Host, close: () -> Unit) = Sheet(str(R.string.look), close) {
    DisposableEffect(Unit) { onDispose { store.forgetCopy() } }
    val scroll = rememberScrollState()
    // El resultado y «Deshacer» salen al final: que no queden fuera de la vista.
    LaunchedEffect(store.restored) { if (store.restored != null) snapshotFlow { scroll.maxValue }.collectLatest { scroll.animateScrollTo(it) } }
    Column(Modifier.weight(1f).verticalScroll(scroll), Arrangement.spacedBy(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            T(str(R.string.dark_mode), 18, weight = 700)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val now = store.layout?.dark
                for ((name, d) in listOf(str(R.string.no) to Dark.OFF, str(R.string.yes) to Dark.ON, str(R.string.like_phone) to Dark.AUTO)) Segment(name, now == d) { store.update { it.copy(dark = d) } }
            }
            T(str(R.string.dark_help), 15, color = Soft, lines = 3)
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            T(str(R.string.icons), 18, weight = 700)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val original = store.layout?.originalIcons == true
                Segment(str(R.string.icons_uniform), !original) { store.update { it.copy(originalIcons = false) } }
                Segment(str(R.string.icons_original), original) { store.update { it.copy(originalIcons = true) } }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            T(str(R.string.notice_dots), 18, weight = 700)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val dots = store.canNotice && store.layout?.dots == true
                Segment(str(R.string.no), !dots) { store.update { it.copy(dots = false) } }
                Segment(str(R.string.yes), dots) { store.update { it.copy(dots = true) }; if (!store.canNotice) host.askNotices() }
            }
            T(str(R.string.dots_help), 15, color = Soft, lines = 4)
        }
        T(str(R.string.background), 18, weight = 700)
        ColorPicker(Ground, GroundColors, GroundLight) { c -> store.update { it.copy(ground = if (c == OriginalGround) 0 else c.toArgb()) } }
        Box(Modifier.fillMaxWidth().background(Slab, RoundedCornerShape(26.dp)).padding(20.dp)) { T(str(R.string.background_help), 16, lines = 3) }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            T(str(R.string.layout_copy), 18, weight = 700)
            T(str(R.string.layout_copy_help), 15, color = Soft, lines = 4)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallPill(str(R.string.save_copy)) { host.saveCopy() }
                SmallPill(str(R.string.restore_copy)) { host.loadCopy() }
            }
            store.restored?.let {
                T(it.note, 16, weight = 600, lines = 6)
                SmallPill(str(R.string.undo), Yellow, Ink) { store.undoCopy() }
            }
        }
    }
    Pill(str(R.string.done), Modifier.fillMaxWidth().padding(vertical = 16.dp), onClick = close)
}
