package app.lateral.core

import org.json.JSONArray
import org.json.JSONObject

enum class DockKind { APP, FOLDER, ALL }

/**
 * Una pieza del dock. [app] solo en APP; [name] y [apps] solo en FOLDER.
 * [color]: ARGB opaco (siempre negativo) si lo ha elegido el usuario; si no, posición en la paleta.
 */
data class DockItem(
    val id: String,
    val kind: DockKind,
    val app: String? = null,
    val name: String = "",
    val color: Int = 0,
    val apps: List<String> = emptyList(),
) {
    /** Las apps sueltas se lanzan; las carpetas y la lista completa abren un panel. */
    val opens get() = kind != DockKind.APP
}

enum class BuiltIn { AGENDA, WEATHER, MONTH, AUDIO }

/** Modo oscuro de lo que dibuja la app. AUTO sigue al móvil. */
enum class Dark { OFF, ON, AUTO }

sealed interface HomeItem { val id: String }
data class AppRow(override val id: String, val apps: List<String>) : HomeItem
/** [wide]: de lado a lado, sin márgenes. [week]: el calendario enseña una semana en vez del mes. */
data class BuiltInWidget(override val id: String, val type: BuiltIn, val wide: Boolean = false, val week: Boolean = false) : HomeItem
data class SystemWidget(override val id: String, val widgetId: Int, val heightDp: Int, val wide: Boolean = false) : HomeItem

data class City(val name: String, val lat: Double, val lon: Double)

const val ALL_APPS_ID = "all"
const val ROW_SIZE = 3
/** Apps por fila que se pueden elegir en la lista y en las carpetas. */
val PER_ROW = 2..4
const val MIN_WIDGET_DP = 80
const val MAX_WIDGET_DP = 560

/**
 * Un acceso directo que otra app ha puesto en Lateral se coloca como una app más, con esta clave.
 * El id lo elige esa app: se escapa `#`, que separa el perfil.
 */
fun pinKey(pkg: String, id: String) = "$pkg/@" + id.replace("%", "%25").replace("#", "%23")
/** Ninguna actividad se llama empezando por `@`. */
fun isPin(key: String) = "/@" in key

/** Todo lo que el usuario coloca. Inmutable: cada cambio devuelve una copia. */
data class Layout(
    val dock: List<DockItem> = emptyList(),
    /** Carpetas quitadas del dock, para poder recuperarlas con su contenido. */
    val dockOut: List<DockItem> = emptyList(),
    val home: List<HomeItem> = emptyList(),
    val dockLeft: Boolean = false,
    val city: City? = null,
    /** La ciudad sigue a la ubicación del móvil. */
    val autoCity: Boolean = false,
    /** La app que se abre al tocar el tiempo. */
    val weatherApp: String? = null,
    /** Las que ofrece el widget de audio cuando no suena nada. */
    val audioApps: List<String> = emptyList(),
    /** Calendarios que no se enseñan. Se guardan estos y no los elegidos para que uno nuevo salga solo. */
    val hiddenCalendars: Set<String> = emptySet(),
    /** Apps que no salen en la lista general. */
    val hidden: Set<String> = emptySet(),
    /** La lista de apps, en cuadrícula. */
    val appsGrid: Boolean = false,
    val appsPerRow: Int = 3,
    /** En todas las carpetas. */
    val folderPerRow: Int = 2,
    /** Color de fondo en ARGB; 0 es el original. */
    val ground: Int = 0,
    val dark: Dark = Dark.OFF,
    /** Los iconos tal como son, en vez de su silueta teñida. */
    val originalIcons: Boolean = false,
    /** Un punto en las apps con notificaciones, si Android deja verlas. */
    val dots: Boolean = true,
) {
    /** La lista de apps está siempre, una sola vez y al final. */
    fun normalized(): Layout {
        val all = DockItem(ALL_APPS_ID, DockKind.ALL)
        val seen = HashSet<String>()
        val clean = dock.filter { seen.add(it.id) && (it.kind != DockKind.ALL || it.id == ALL_APPS_ID) }
        return copy(
            dock = clean.filter { it.kind != DockKind.ALL } + (clean.find { it.kind == DockKind.ALL } ?: all),
            dockOut = dockOut.filter { it.kind == DockKind.FOLDER },
        )
    }

    fun orderDock(ids: List<String>) = copy(dock = dock.sortedByOrder(ids) { it.id }).normalized()
    fun orderHome(ids: List<String>) = copy(home = home.sortedByOrder(ids) { it.id })

    fun removeDock(id: String): Layout {
        val item = dock.find { it.id == id } ?: return this
        if (item.kind == DockKind.ALL) return this
        val out = if (item.kind == DockKind.FOLDER) (listOf(item) + dockOut).take(6) else dockOut
        return copy(dock = dock - item, dockOut = out)
    }

    fun restoreDock(id: String): Layout {
        val item = dockOut.find { it.id == id } ?: return this
        return copy(dock = dock + item, dockOut = dockOut - item).normalized()
    }

    fun addDockApp(id: String, app: String) =
        if (dock.any { it.app == app }) this else copy(dock = dock + DockItem(id, DockKind.APP, app)).normalized()

    /** Crea la pieza si su id es nuevo; si no, la sustituye. */
    fun putDock(item: DockItem) =
        if (dock.any { it.id == item.id }) copy(dock = dock.map { if (it.id == item.id) item else it })
        else copy(dock = dock + item).normalized()

    /** Añade a la última fila de iconos si es lo último del inicio y tiene hueco. */
    fun addHomeApp(id: String, app: String): Layout {
        val last = home.lastOrNull()
        return if (last is AppRow && last.apps.size < ROW_SIZE) addToRow(last.id, app)
        else copy(home = home + AppRow(id, listOf(app)))
    }

    fun onHome(app: String) = home.any { it is AppRow && app in it.apps }

    fun addToRow(rowId: String, app: String) = copy(home = home.map {
        if (it is AppRow && it.id == rowId && it.apps.size < ROW_SIZE && app !in it.apps) it.copy(apps = it.apps + app) else it
    })

    fun removeFromRow(rowId: String, app: String) = copy(home = home.mapNotNull {
        if (it is AppRow && it.id == rowId) (it.apps - app).let { left -> if (left.isEmpty()) null else it.copy(apps = left) } else it
    })

    fun hide(app: String, on: Boolean) = copy(hidden = if (on) hidden + app else hidden - app)

    fun showCalendar(key: String, on: Boolean) = copy(hiddenCalendars = if (on) hiddenCalendars - key else hiddenCalendars + key)

    fun removeHome(id: String) = copy(home = home.filter { it.id != id })

    fun resizeWidget(id: String, delta: Int) = copy(home = home.map {
        if (it is SystemWidget && it.id == id) it.copy(heightDp = (it.heightDp + delta).coerceIn(MIN_WIDGET_DP, MAX_WIDGET_DP)) else it
    })

    fun setWide(id: String, on: Boolean) = copy(home = home.map {
        when {
            it.id != id -> it
            it is SystemWidget -> it.copy(wide = on)
            it is BuiltInWidget -> it.copy(wide = on)
            else -> it
        }
    })

    fun setWeek(id: String, on: Boolean) = copy(home = home.map { if (it is BuiltInWidget && it.id == id) it.copy(week = on) else it })

    /** Limpia todo rastro de las apps desinstaladas. */
    fun forget(gone: (String) -> Boolean) = copy(
        dock = dock.filterNot { it.app != null && gone(it.app) }.map { it.copy(apps = it.apps.filterNot(gone)) },
        dockOut = dockOut.map { it.copy(apps = it.apps.filterNot(gone)) },
        home = home.mapNotNull {
            if (it is AppRow) it.apps.filterNot(gone).let { left -> if (left.isEmpty()) null else it.copy(apps = left) } else it
        },
        weatherApp = weatherApp?.takeUnless(gone),
        audioApps = audioApps.filterNot(gone),
        hidden = hidden.filterNotTo(LinkedHashSet(), gone),
    )

    /** Todas las apps que el diseño menciona. */
    fun mentioned(): Set<String> =
        (home.flatMap { (it as? AppRow)?.apps.orEmpty() } + (dock + dockOut).flatMap { it.apps + listOfNotNull(it.app) } + hidden + audioApps + listOfNotNull(weatherApp)).toSet()

    fun toJson(): String = JSONObject()
        .put("v", 1)
        .put("dock", JSONArray(dock.map(::dockJson)))
        .put("dockOut", JSONArray(dockOut.map(::dockJson)))
        .put("home", JSONArray(home.map(::homeJson)))
        .put("dockLeft", dockLeft)
        .put("autoCity", autoCity)
        .put("audioApps", JSONArray(audioApps))
        .put("hiddenCalendars", JSONArray(hiddenCalendars.toList()))
        .put("hidden", JSONArray(hidden.toList()))
        .put("appsGrid", appsGrid)
        .put("appsPerRow", appsPerRow)
        .put("folderPerRow", folderPerRow)
        .put("ground", ground)
        .put("dark", dark.name)
        .put("originalIcons", originalIcons)
        .put("dots", dots)
        .apply { weatherApp?.let { put("weatherApp", it) } }
        .apply { city?.let { put("city", JSONObject().put("name", it.name).put("lat", it.lat).put("lon", it.lon)) } }
        .toString()

    companion object {
        /** Lanza excepción si el texto no es un diseño válido. */
        fun fromJson(text: String): Layout {
            val o = JSONObject(text)
            return Layout(
                dock = o.getJSONArray("dock").objects().map(::dockOf),
                dockOut = o.optJSONArray("dockOut")?.objects().orEmpty().map(::dockOf),
                home = o.getJSONArray("home").objects().mapNotNull(::homeOf),
                dockLeft = o.optBoolean("dockLeft"),
                city = o.optJSONObject("city")?.let { City(it.getString("name"), it.getDouble("lat"), it.getDouble("lon")) },
                autoCity = o.optBoolean("autoCity"),
                weatherApp = if (o.has("weatherApp")) o.getString("weatherApp") else null,
                audioApps = o.optJSONArray("audioApps")?.strings().orEmpty(),
                hiddenCalendars = o.optJSONArray("hiddenCalendars")?.strings().orEmpty().toSet(),
                hidden = o.optJSONArray("hidden")?.strings().orEmpty().toSet(),
                appsGrid = o.optBoolean("appsGrid"),
                appsPerRow = o.optInt("appsPerRow", 3).coerceIn(PER_ROW),
                folderPerRow = o.optInt("folderPerRow", 2).coerceIn(PER_ROW),
                ground = o.optInt("ground"),
                dark = Dark.entries.find { it.name == o.optString("dark") } ?: Dark.OFF,
                originalIcons = o.optBoolean("originalIcons"),
                dots = o.optBoolean("dots", true),
            ).normalized()
        }
    }
}

private fun <T> List<T>.sortedByOrder(ids: List<String>, id: (T) -> String): List<T> {
    val at = ids.withIndex().associate { it.value to it.index }
    return sortedBy { at[id(it)] ?: Int.MAX_VALUE }
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
private fun JSONArray.strings(): List<String> = (0 until length()).map(::getString)

private fun dockJson(i: DockItem) = JSONObject().put("id", i.id).put("kind", i.kind.name).put("name", i.name)
    .put("color", i.color).put("apps", JSONArray(i.apps)).apply { i.app?.let { put("app", it) } }

private fun dockOf(o: JSONObject) = DockItem(
    o.getString("id"), DockKind.valueOf(o.getString("kind")), if (o.has("app")) o.getString("app") else null,
    o.optString("name"), o.optInt("color"), o.optJSONArray("apps")?.strings().orEmpty(),
)

private fun homeJson(i: HomeItem): JSONObject = JSONObject().put("id", i.id).apply {
    when (i) {
        is AppRow -> put("type", "row").put("apps", JSONArray(i.apps))
        is BuiltInWidget -> put("type", i.type.name).put("wide", i.wide).put("week", i.week)
        is SystemWidget -> put("type", "widget").put("widgetId", i.widgetId).put("height", i.heightDp).put("wide", i.wide)
    }
}

private fun homeOf(o: JSONObject): HomeItem? {
    val id = o.getString("id")
    return when (val type = o.getString("type")) {
        "row" -> AppRow(id, o.getJSONArray("apps").strings())
        "widget" -> SystemWidget(id, o.getInt("widgetId"), o.getInt("height"), o.optBoolean("wide"))
        else -> BuiltIn.entries.find { it.name == type }?.let { BuiltInWidget(id, it, o.optBoolean("wide"), o.optBoolean("week")) }
    }
}
