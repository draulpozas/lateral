package app.lateral.data

import android.Manifest
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.database.ContentObserver
import android.location.Location
import android.net.Uri
import android.os.Handler
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.CalendarContract
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import app.lateral.R
import app.lateral.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.Locale
import java.util.UUID

private const val TAG = "Lateral"

/** El idioma en que salen los textos, que no siempre es el del móvil: si no está traducido, es el inglés. */
val Context.speech: Locale get() {
    val language = getString(R.string.language)
    return resources.configuration.locales[0].takeIf { it.language == language } ?: Locale.forLanguageTag(language)
}

/** Una app que se puede abrir. [main]: del perfil personal, no del de trabajo. */
@Stable
class AppEntry(
    val key: String,
    val label: String,
    val component: ComponentName,
    val user: UserHandle,
    val main: Boolean,
    val category: Int,
    val removable: Boolean,
    internal val info: LauncherActivityInfo,
) {
    var icon by mutableStateOf<AppIcon?>(null)
    /** Tiene notificaciones y hay que enseñarlo. */
    var notice by mutableStateOf(false)
}

/** Una acción que ofrece una app, como «Nueva pestaña». */
class Shortcut(val label: String, val icon: ImageBitmap?, internal val info: ShortcutInfo)

/** Un diseño recién recuperado. [before]: el que había, por si hay que volver. */
class Restored(val before: Layout, val note: String)

private const val MAX_SHORTCUTS = 5
/** Un diseño ocupa unos pocos KB. */
private const val MAX_COPY = 1_000_000

sealed interface Weather {
    data object NoCity : Weather
    data object Loading : Weather
    data object Failed : Weather
    data class Ready(val forecast: Forecast, val fetched: Long) : Weather {
        /** La hora actual en la ciudad del pronóstico. */
        fun now(): LocalDateTime = forecast.at.plusSeconds(((System.currentTimeMillis() - fetched) / 1000).coerceAtLeast(0))
    }
}

/** Todo el estado que sobrevive a la pantalla. Solo se toca desde el hilo principal. */
@Stable
class Store(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val launcher = app.getSystemService(LauncherApps::class.java)
    private val users = app.getSystemService(UserManager::class.java)
    private val prefs = app.getSharedPreferences("lateral", Context.MODE_PRIVATE)
    private val layoutFile = AtomicFile(File(app.filesDir, "layout.json"))
    private val weatherFile = AtomicFile(File(app.cacheDir, "weather.json"))

    val audio = Audio(app)

    /** null hasta que hay algo que enseñar. */
    var layout by mutableStateOf(readLayout()); private set
    var apps by mutableStateOf<List<AppEntry>>(emptyList()); private set
    var byKey by mutableStateOf<Map<String, AppEntry>>(emptyMap()); private set
    var today by mutableStateOf<LocalDate>(LocalDate.now()); private set
    /** null: sin permiso para leer el calendario. */
    var events by mutableStateOf<List<Event>?>(emptyList()); private set
    /** Eventos del mes que se está viendo en el calendario y de los dos de al lado. */
    var calendar by mutableStateOf<List<DayEvent>>(emptyList()); private set
    /** Los calendarios que hay para elegir. */
    var calendars by mutableStateOf<List<CalendarInfo>>(emptyList()); private set
    var weather by mutableStateOf<Weather>(Weather.NoCity); private set
    var locating by mutableStateOf(false); private set
    var locationFailed by mutableStateOf(false); private set
    var isDefaultHome by mutableStateOf(true); private set
    var hintDismissed by mutableStateOf(prefs.getBoolean("hintDismissed", false)); private set

    /** Android deja a Lateral ver las notificaciones. */
    var canNotice by mutableStateOf(false); private set
    var restored by mutableStateOf<Restored?>(null); private set

    private var noticed: Set<Pair<String, UserHandle>> = emptySet()
    private var saving: Job? = null
    private var loading: Job? = null
    private var drawing: Job? = null
    private var fetching: Job? = null
    private var reading: Job? = null
    /** null: el mes de hoy. */
    private var month: YearMonth? = null
    private var locatedAt = 0L
    private var observing = false
    private val stale = HashSet<String>()

    init {
        launcher.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageAdded(name: String, user: UserHandle) = loadApps(name)
            override fun onPackageChanged(name: String, user: UserHandle) = loadApps(name)
            override fun onPackageRemoved(name: String, user: UserHandle) = loadApps(name)
            override fun onPackagesAvailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = loadApps()
            override fun onPackagesUnavailable(names: Array<out String>, user: UserHandle, replacing: Boolean) = loadApps()
        })
        val clock = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refreshDay()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(app, clock, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        readWeather()
        loadApps()
    }

    // --- Diseño

    private fun readLayout(): Layout? {
        if (!layoutFile.baseFile.exists()) return null
        return try {
            Layout.fromJson(layoutFile.readFully().decodeToString())
        } catch (e: Exception) {
            // Se guarda aparte en vez de perderlo sin más.
            Log.e(TAG, "Diseño ilegible", e)
            layoutFile.baseFile.renameTo(File(app.filesDir, "layout.bad.json"))
            null
        }
    }

    fun update(change: (Layout) -> Layout) {
        val old = layout ?: return
        val next = change(old)
        if (next == old) return
        layout = next
        save()
        if (next.originalIcons != old.originalIcons) drawIcons()
        if (next.dots != old.dots) markNotices()
        if (next.hiddenCalendars != old.hiddenCalendars) refreshEvents()
        if (next.city != old.city) {
            // Siguiendo la ubicación, el dato anterior aguanta hasta que llega el nuevo.
            if (!next.autoCity || weather !is Weather.Ready) weather = Weather.Loading
            refreshWeather(force = true)
        }
    }

    private fun save() {
        saving?.cancel()
        saving = scope.launch {
            delay(250)
            val text = layout?.toJson() ?: return@launch
            withContext(NonCancellable + Dispatchers.IO) { write(layoutFile, text) }
        }
    }

    private fun write(file: AtomicFile, text: String) = synchronized(file) {
        try {
            val out = file.startWrite()
            try {
                out.write(text.encodeToByteArray())
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo guardar ${file.baseFile.name}", e)
        }
    }

    /** Escribe el diseño en el archivo que ha elegido el usuario. */
    fun saveCopy(to: Uri, done: (Boolean) -> Unit) {
        val text = layout?.toJson() ?: return done(false)
        scope.launch {
            done(withContext(Dispatchers.IO) {
                try {
                    checkNotNull(app.contentResolver.openOutputStream(to, "wt")).use { it.write(text.encodeToByteArray()) }
                    true
                } catch (e: Exception) {
                    Log.w(TAG, "Guardar copia", e)
                    false
                }
            })
        }
    }

    /** [alive]: si un widget de otra app sigue existiendo; los de otra instalación no se pueden recuperar. */
    fun loadCopy(from: Uri, alive: (Int) -> Boolean, done: (Boolean) -> Unit) {
        scope.launch {
            val copy = withContext(Dispatchers.IO) {
                try {
                    val bytes = checkNotNull(app.contentResolver.openInputStream(from)).use { s ->
                        val buffer = java.io.ByteArrayOutputStream()
                        val part = ByteArray(8192)
                        while (true) {
                            val n = s.read(part)
                            if (n < 0) break
                            buffer.write(part, 0, n)
                            check(buffer.size() <= MAX_COPY) { "Demasiado grande" }
                        }
                        buffer.toByteArray()
                    }
                    Layout.fromJson(bytes.decodeToString())
                } catch (e: Exception) {
                    Log.w(TAG, "Recuperar copia", e)
                    null
                }
            }
            val before = layout
            if (copy == null || before == null) return@launch done(false)
            val home = copy.home.filter { it !is SystemWidget || alive(it.widgetId) }
            val gone = missing(copy)
            val widgets = copy.home.size - home.size
            update { copy.copy(home = home).forget(gone::contains) }
            restored = Restored(before, buildList {
                add(app.getString(R.string.restored))
                if (gone.isNotEmpty()) add(app.resources.getQuantityString(R.plurals.apps_missing, gone.size, gone.size))
                if (widgets > 0) add(app.resources.getQuantityString(R.plurals.widgets_missing, widgets, widgets))
            }.joinToString(" "))
            done(true)
        }
    }

    fun undoCopy() {
        val r = restored ?: return
        restored = null
        update { r.before }
    }

    /** Al salir de la página ya no se ofrece volver atrás. */
    fun forgetCopy() { restored = null }

    fun newId(): String = UUID.randomUUID().toString().take(8)

    // --- Apps

    /** [changed]: paquete cuyos iconos hay que volver a dibujar. */
    private fun loadApps(changed: String? = null) {
        changed?.let(stale::add)
        loading?.cancel()
        loading = scope.launch {
            val list = withContext(Dispatchers.Default) { queryApps() }
            for (a in list) if (a.component.packageName !in stale) a.icon = byKey[a.key]?.icon
            stale.clear()
            markNotices(list)
            byKey = list.associateBy { it.key }
            apps = list
            if (layout == null) {
                layout = defaultLayout(app, list)
                save()
            } else {
                forgetUninstalled()
            }
            drawIcons()
        }
    }

    private fun queryApps(): List<AppEntry> {
        val me = Process.myUserHandle()
        val found = launcher.profiles.flatMap { user ->
            val main = user == me
            val suffix = if (main) "" else "#${users.getSerialNumberForUser(user)}"
            launcher.getActivityList(null, user).filter { it.componentName.packageName != app.packageName }.map { i ->
                AppEntry(
                    key = i.componentName.flattenToShortString() + suffix,
                    label = i.label?.toString().orEmpty().ifBlank { i.componentName.packageName },
                    component = i.componentName,
                    user = user,
                    main = main,
                    category = i.applicationInfo.category,
                    removable = i.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0,
                    info = i,
                )
            }
        }
        return sortApps(found.distinctBy { it.key }) { it.label }
    }

    /** Los iconos que faltan o que son del otro estilo, empezando por los que ya se están viendo. */
    private fun drawIcons() {
        drawing?.cancel()
        drawing = scope.launch { drawIcons(apps, layout?.originalIcons == true) }
    }

    private suspend fun drawIcons(list: List<AppEntry>, original: Boolean) {
        val shown = layout?.mentioned().orEmpty()
        val metrics = app.resources.displayMetrics
        val full = (78 * metrics.density).toInt()
        val glyph = (36 * metrics.density).toInt()
        for (a in list.filter { it.icon?.original != original }.sortedByDescending { it.key in shown }) {
            a.icon = withContext(Dispatchers.Default) {
                try {
                    renderIcon(a.info.getIcon(metrics.densityDpi * 3 / 2), full, glyph, original)
                } catch (e: Exception) {
                    Log.w(TAG, "Icono de ${a.key}", e)
                    a.icon
                }
            }
        }
    }

    /** Una app suspendida o de un perfil en pausa no sale en la lista, pero no hay que olvidarla. */
    private fun missing(l: Layout) = l.mentioned().filterTo(HashSet()) { key ->
        key !in byKey && '#' !in key && try {
            app.packageManager.getPackageInfo(key.substringBefore('/'), 0)
            false
        } catch (_: PackageManager.NameNotFoundException) {
            true
        }
    }

    private fun forgetUninstalled() {
        val gone = missing(layout ?: return)
        if (gone.isNotEmpty()) update { it.forget(gone::contains) }
    }

    fun open(a: AppEntry): Boolean = try {
        launcher.startMainActivity(a.component, a.user, null, null)
        true
    } catch (e: Exception) {
        Log.w(TAG, "No se pudo abrir ${a.key}", e)
        false
    }

    /** Android solo los enseña a la pantalla de inicio predeterminada. */
    suspend fun shortcuts(a: AppEntry): List<Shortcut> = withContext(Dispatchers.IO) {
        try {
            if (!launcher.hasShortcutHostPermission()) return@withContext emptyList()
            val query = LauncherApps.ShortcutQuery().setPackage(a.component.packageName).setActivity(a.component)
                .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
            val metrics = app.resources.displayMetrics
            launcher.getShortcuts(query, a.user).orEmpty().filter { it.isEnabled }.distinctBy { it.id }
                .sortedWith(compareByDescending<ShortcutInfo> { it.isDeclaredInManifest }.thenBy { it.rank }).take(MAX_SHORTCUTS)
                .mapNotNull { i ->
                    val label = (i.longLabel ?: i.shortLabel)?.toString()?.trim().orEmpty()
                    if (label.isEmpty()) return@mapNotNull null
                    val icon = try {
                        launcher.getShortcutIconDrawable(i, metrics.densityDpi)?.let { shortcutIcon(it, (32 * metrics.density).toInt()) }
                    } catch (e: Exception) {
                        Log.w(TAG, "Icono de atajo", e)
                        null
                    }
                    Shortcut(label, icon, i)
                }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Atajos de ${a.key}", e)
            emptyList()
        }
    }

    fun open(s: Shortcut): Boolean = try {
        launcher.startShortcut(s.info, null, null)
        true
    } catch (e: Exception) {
        Log.w(TAG, "No se pudo abrir el atajo", e)
        false
    }

    // --- Puntos de aviso

    /** Paquete y perfil de cada app con notificaciones. */
    fun onNotices(from: Set<Pair<String, UserHandle>>) {
        if (from == noticed) return
        noticed = from
        markNotices()
    }

    private fun markNotices(list: List<AppEntry> = apps) {
        val on = layout?.dots != false
        for (a in list) a.notice = on && (a.component.packageName to a.user) in noticed
    }

    fun checkNotices() {
        canNotice = app.packageName in NotificationManagerCompat.getEnabledListenerPackages(app)
    }

    fun openInfo(a: AppEntry) {
        try {
            launcher.startAppDetailsActivity(a.component, a.user, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "Información de ${a.key}", e)
        }
    }

    // --- Día, agenda y tiempo

    fun onResume() {
        refreshDay()
        tick()
        checkHome()
        checkNotices()
    }

    /** Cada minuto con el inicio a la vista. Cada cosa decide si ya le toca. */
    fun tick() {
        locate()
        refreshWeather()
    }

    fun retryWeather() = if (layout?.autoCity == true && layout?.city == null) locate(force = true) else refreshWeather(force = true)

    fun checkHome() {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        isDefaultHome = app.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == app.packageName
    }

    fun dismissHint() {
        hintDismissed = true
        prefs.edit { putBoolean("hintDismissed", true) }
    }

    private fun refreshDay() {
        today = LocalDate.now()
        refreshEvents()
    }

    fun refreshEvents() {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            events = null
            calendar = emptyList()
            calendars = emptyList()
            return
        }
        if (!observing) {
            observing = true
            app.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, object : ContentObserver(Handler(app.mainLooper)) {
                override fun onChange(selfChange: Boolean, uri: Uri?) = refreshEvents()
            })
        }
        reading?.cancel()
        reading = scope.launch {
            val day = today
            val shown = month ?: YearMonth.from(day)
            val without = layout?.hiddenCalendars.orEmpty()
            val (list, around, all) = withContext(Dispatchers.IO) {
                try {
                    val all = readCalendars(app)
                    val hidden = all.filter { it.key in without }.mapTo(HashSet()) { it.id }
                    Triple(readEvents(app, day, hidden), readMonths(app, shown, hidden), all)
                } catch (e: Exception) {
                    Log.w(TAG, "Calendario", e)
                    Triple(emptyList<Event>(), emptyList<DayEvent>(), emptyList<CalendarInfo>())
                }
            }
            events = list
            calendar = around
            calendars = all
        }
    }

    /** El calendario pasa a enseñar otro mes; null es el de hoy. */
    fun lookAt(shown: YearMonth?) {
        if (shown == month) return
        month = shown
        refreshEvents()
    }

    val canLocate get() =
        ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Pone la ciudad donde está el móvil, si el usuario lo ha pedido. Basta con la ubicación aproximada. */
    fun locate(force: Boolean = false) {
        if (layout?.autoCity != true || !canLocate || locating) return
        if (!force && System.currentTimeMillis() - locatedAt in 0..30 * 60_000L) return
        locatedAt = System.currentTimeMillis()
        locating = true
        locationFailed = false
        if (layout?.city == null) weather = Weather.Loading
        scope.launch {
            try {
                val here = currentLocation(app)
                val old = layout?.city
                if (here == null) {
                    locationFailed = true
                    // Sin sitio anterior no hay nada que enseñar; se reintenta en unos minutos.
                    if (old == null) weather = Weather.Failed
                    locatedAt = System.currentTimeMillis() - 25 * 60_000L
                } else if (old == null || force || distance(old, here) > 3_000) {
                    val name = placeName(app, here)
                    // Dos decimales, como un kilómetro: de sobra para el tiempo.
                    val city = City(name, Math.round(here.latitude * 100) / 100.0, Math.round(here.longitude * 100) / 100.0)
                    update { if (it.autoCity) it.copy(city = city) else it }
                }
            } finally {
                locating = false
            }
        }
    }

    private fun distance(a: City, b: Location) = FloatArray(1).also { Location.distanceBetween(a.lat, a.lon, b.latitude, b.longitude, it) }[0]

    private fun readWeather() {
        val city = layout?.city ?: return
        weather = try {
            val o = JSONObject(weatherFile.readFully().decodeToString())
            check(o.getDouble("lat") == city.lat && o.getDouble("lon") == city.lon)
            Weather.Ready(parseForecast(o.getString("body")), o.getLong("at"))
        } catch (_: Exception) {
            Weather.Loading
        }
    }

    fun refreshWeather(force: Boolean = false) {
        val city = layout?.city
        if (city == null) {
            if (layout?.autoCity != true || !canLocate) weather = Weather.NoCity
            return
        }
        val age = (weather as? Weather.Ready)?.let { System.currentTimeMillis() - it.fetched }
        if (!force && (age in 0L..30 * 60_000L || fetching?.isActive == true)) return
        fetching?.cancel()
        fetching = scope.launch {
            try {
                val now = System.currentTimeMillis()
                val (body, forecast) = withContext(Dispatchers.IO) { fetchForecast(city).let { it to parseForecast(it) } }
                weather = Weather.Ready(forecast, now)
                val o = JSONObject().put("at", now).put("lat", city.lat).put("lon", city.lon).put("body", body)
                withContext(Dispatchers.IO) { write(weatherFile, o.toString()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Tiempo", e)
                // Un dato de hace más de seis horas ya no dice nada útil.
                val last = weather as? Weather.Ready
                if (last == null || System.currentTimeMillis() - last.fetched > 6 * 3_600_000L) weather = Weather.Failed
            }
        }
    }
}
