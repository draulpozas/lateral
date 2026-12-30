package app.lateral

import android.Manifest
import android.app.SearchManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.app.Notification
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.service.notification.StatusBarNotification
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import android.provider.ContactsContract.Intents.Insert
import android.provider.Settings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.lateral.core.*
import app.lateral.data.AppEntry
import app.lateral.data.Notices
import app.lateral.data.Store
import app.lateral.data.Weather
import app.lateral.data.renderIcon
import app.lateral.ui.*
import com.google.mlkit.vision.barcode.common.Barcode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLauncherApps
import org.robolectric.shadows.ShadowMediaSessionManager
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle

private val Spanish = java.util.Locale.forLanguageTag("es-ES")

/** Responde a la misma consulta que el calendario de Android. Los eventos se colocan en el mes actual y el siguiente. */
class FakeCalendar(private val names: Map<String, String> = emptyMap()) : ContentProvider() {
    private class Row(val title: String, val begin: Instant, val end: Instant, val allDay: Boolean, val color: Long, val calendar: Long)

    private val rows = YearMonth.now().let { m ->
        fun days(title: String, a: LocalDate, b: LocalDate, color: Long, calendar: Long = 1) =
            Row(title, a.atStartOfDay(ZoneOffset.UTC).toInstant(), b.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant(), true, color, calendar)
        fun at(title: String, d: LocalDate, hour: Int, color: Long, calendar: Long = 1) =
            d.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().let { Row(title, it, it.plusSeconds(3600), false, color, calendar) }
        listOf(
            days("Viaje", m.atDay(9), m.atDay(17), 0xFF7986CB), days("Curso", m.atDay(10), m.atDay(12), 0xFF33B679, 2),
            at("Dentista", m.atDay(3), 10, 0xFFD50000), at("Cena", m.atDay(11), 21, 0xFFF6BF26), at("Pádel", m.atDay(11), 19, 0xFF039BE5, 2),
            days("Puente", m.atEndOfMonth(), m.plusMonths(1).atDay(3), 0xFFF4511E),
            at("Cena de hoy", LocalDate.now(), 23, 0xFF8E24AA), at("Revisión", m.plusMonths(1).atDay(14), 9, 0xFF0B8043),
        )
    }

    override fun onCreate() = true
    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor {
        if (uri == Calendars.CONTENT_URI) return MatrixCursor(columns!!).apply {
            for ((id, name) in listOf(1L to "Personal", 2L to "Oficina")) addRow(columns.map {
                when (it) {
                    Calendars._ID -> id
                    Calendars.CALENDAR_DISPLAY_NAME, Calendars.NAME, Calendars.OWNER_ACCOUNT -> names[name] ?: name
                    Calendars.ACCOUNT_NAME -> "prueba@example.com"
                    Calendars.ACCOUNT_TYPE -> "com.example"
                    Calendars.CALENDAR_COLOR -> if (id == 1L) 0x7986CB else 0x33B679
                    else -> error(it)
                }
            })
        }
        val (from, to) = uri.pathSegments.takeLast(2).map { Instant.ofEpochMilli(it.toLong()) }
        return MatrixCursor(columns!!).apply {
            for (r in rows.filter { it.begin <= to && it.end >= from }.sortedBy { it.begin }) addRow(columns.map {
                when (it) {
                    Instances.TITLE -> names[r.title] ?: r.title
                    Instances.BEGIN -> r.begin.toEpochMilli()
                    Instances.END -> r.end.toEpochMilli()
                    Instances.ALL_DAY -> if (r.allDay) 1 else 0
                    Instances.DISPLAY_COLOR -> r.color.toInt()
                    Instances.CALENDAR_ID -> r.calendar
                    Instances.EVENT_ID -> rows.indexOf(r) + 100L
                    else -> error(it)
                }
            })
        }
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

/** Robolectric no sabe buscar los atajos fijos: responde aquí, filtrando por app como Android. */
@Implements(LauncherApps::class)
class FakeShortcuts : ShadowLauncherApps() {
    companion object {
        val all = mutableListOf<ShortcutInfo>()
        /** Los puestos en el inicio. */
        val pinned = mutableListOf<ShortcutInfo>()
        val opened = mutableListOf<String>()
    }

    /** Uno trae su icono y el otro no. */
    @Implementation
    fun getShortcutIconDrawable(shortcut: ShortcutInfo, density: Int): android.graphics.drawable.Drawable? =
        if (shortcut.id == "canciones") null else ColorDrawable(0xFFD50000.toInt())

    @Implementation
    public override fun getShortcutConfigActivityIntent(maker: LauncherActivityInfo): android.content.IntentSender =
        android.app.PendingIntent.getActivity(ApplicationProvider.getApplicationContext(), 0, Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(maker.componentName), android.app.PendingIntent.FLAG_IMMUTABLE).intentSender

    @Implementation
    public override fun startShortcut(shortcut: ShortcutInfo, from: android.graphics.Rect?, options: android.os.Bundle?) { opened += shortcut.id }

    @Implementation
    public override fun pinShortcuts(name: String, ids: List<String>, user: UserHandle) { pinned.removeAll { it.`package` == name && it.id !in ids } }

    @Implementation
    public override fun getShortcuts(query: LauncherApps.ShortcutQuery, user: UserHandle): List<ShortcutInfo>? {
        fun field(name: String) = query.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(query)
        if (field("mPackage") == null) return pinned.toList()
        return all.filter { it.activity == field("mActivity") && it.activity!!.packageName == field("mPackage") }
    }
}

/** Arranca la actividad de verdad y deja capturas en build/capturas. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "es-rES-w393dp-h873dp-420dpi")
abstract class Screens {
    @get:Rule val rule = createEmptyComposeRule()

    /** Cómo se llaman en otro idioma las apps, las carpetas y los eventos inventados. */
    protected open val names = emptyMap<String, String>()

    protected val app get() = ApplicationProvider.getApplicationContext<App>()

    /** El dock y el inicio del boceto, con apps inventadas. */
    protected fun seed() {
        val list = listOf("Teléfono", "Mensajes", "Grupos", "Correo", "Fotos", "Música", "Vídeo", "Pódcast", "Galería", "Libros", "Juegos", "Tareas", "Archivos", "Navegador", "Tienda", "Banco", "Cámara", "Mapas", "Reloj", "Ajustes")
        val info = LauncherActivityInfo::class.java.declaredConstructors
        assertTrue(info.isNotEmpty())
        val store = app.store
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe
        val blank = unsafe.allocateInstance(LauncherActivityInfo::class.java) as LauncherActivityInfo
        val entries = list.map { n ->
            AppEntry("p/$n", names[n] ?: n, ComponentName("p.$n", n), Process.myUserHandle(), true, -1, true, blank).apply {
                icon = renderIcon(AdaptiveIconDrawable(ColorDrawable(n.hashCode() or (0xFF shl 24)), null), 200, 90, false)
            }
        }
        fun k(vararg n: String) = n.map { "p/$it" }
        fun folder(id: String, name: String, c: Int, vararg n: String) = DockItem(id, DockKind.FOLDER, name = names[name] ?: name, color = c, apps = k(*n))
        set(store, "apps", sortApps(entries) { it.label })
        set(store, "byKey", entries.associateBy { it.key })
        set(store, "layout", Layout(
            dock = listOf(
                DockItem("tel", DockKind.APP, "p/Teléfono"), folder("social", "Social", 0, "Mensajes", "Grupos", "Correo", "Fotos"),
                folder("media", "Multimedia", 1, "Música", "Vídeo", "Pódcast", "Galería", "Libros", "Juegos"), folder("work", "Trabajo", 2, "Correo", "Tareas", "Archivos"),
                DockItem("web", DockKind.APP, "p/Navegador"), folder("shop", "Compras", 3, "Tienda", "Banco"), DockItem(ALL_APPS_ID, DockKind.ALL),
            ),
            home = listOf(
                AppRow("r1", k("Mensajes", "Mapas", "Correo")), BuiltInWidget("a", BuiltIn.AGENDA), BuiltInWidget("w", BuiltIn.WEATHER),
                AppRow("r2", k("Música", "Galería")), BuiltInWidget("m", BuiltIn.MONTH), AppRow("r3", k("Reloj", "Ajustes")),
            ),
        ))
    }

    /** Pone las apps inventadas cuando la app ya ha acabado de buscar las de verdad: si no, las pisaría. */
    protected fun start() {
        val loading = app.store.javaClass.getDeclaredField("loading").apply { isAccessible = true }
        rule.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); (loading.get(app.store) as kotlinx.coroutines.Job?)?.isCompleted == true }
        rule.runOnIdle { seed() }
    }

    /** Con permiso y con eventos. */
    protected fun fillCalendar() {
        val calendar = FakeCalendar(names)
        calendar.attachInfo(app, android.content.pm.ProviderInfo().apply { authority = "com.android.calendar"; applicationInfo = app.applicationInfo })
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("com.android.calendar", calendar)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        rule.runOnIdle { app.store.refreshEvents() }
        rule.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); app.store.calendar.isNotEmpty() }
    }

    protected fun bounds(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().boundsInRoot

    protected fun set(target: Any, name: String, value: Any) =
        target.javaClass.declaredMethods.first { it.name.startsWith("set" + name.replaceFirstChar(Char::uppercase)) && it.parameterCount == 1 }
            .apply { isAccessible = true }.invoke(target, value)

    protected fun shot(name: String) {
        rule.waitForIdle()
        val dir = File("build/capturas").apply { mkdirs() }
        val image = rule.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun piece(name: String) = rule.onNodeWithContentDescription(name)
}

class ScreenTest : Screens() {
    @Test fun walkThroughTheScreens() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            shot("1-inicio")

            // Deslizar desde una carpeta hacia el centro la abre; hacia el borde la cierra.
            piece("Carpeta Multimedia").performTouchInput { down(center); repeat(12) { moveBy(Offset(-30f, 0f)) } }
            shot("2-deslizando")
            piece("Carpeta Multimedia").performTouchInput { repeat(12) { moveBy(Offset(-30f, 0f)) }; up() }
            rule.onNodeWithContentDescription("Cerrar").assertExists()
            shot("3-carpeta")

            // Con una abierta, tocar otra cambia a esa.
            piece("Carpeta Social").performClick()
            rule.onNodeWithText("Grupos").assertExists()
            piece("Todas las apps").performClick()
            rule.onNodeWithContentDescription("Buscar app").performTextInput("musica")
            shot("4-buscar")
            // Una en la lista y otra en el inicio, que sigue ahí fuera de pantalla.
            rule.onAllNodesWithText("Música").assertCountEquals(2)
            rule.onNodeWithText("Banco").assertDoesNotExist()
            rule.onNodeWithContentDescription("Cerrar").performClick()
            rule.waitForIdle()
            rule.onNodeWithContentDescription("Cerrar").assertDoesNotExist()

            // Pulsación larga en el dock: ordenar. Arrastrar cambia el orden y «Apps» no se puede quitar.
            piece("Teléfono").performTouchInput { longClick() }
            rule.onNodeWithText("Ordenar el dock").assertExists()
            rule.onNodeWithContentDescription("Quitar Apps del dock").assertDoesNotExist()
            piece("Teléfono").performTouchInput { down(center); repeat(10) { moveBy(Offset(0f, 40f)) }; up() }
            rule.waitForIdle()
            assertNotEquals("tel", app.store.layout!!.dock.first().id)
            rule.onNodeWithContentDescription("Quitar Compras del dock").performClick()
            shot("5-ordenar")
            rule.onNodeWithText("Añadir Compras").performScrollTo().performClick()
            assertEquals(listOf("shop", ALL_APPS_ID), app.store.layout!!.dock.takeLast(2).map { it.id })
            rule.onNodeWithText("Dock a la izquierda").performScrollTo().performClick()
            rule.onNodeWithText("Listo").performClick()
            shot("6-izquierda")
            piece("Carpeta Social").performClick()
            shot("7-izquierda-carpeta")
            // Con el dock a la izquierda, la que sobra se queda a la izquierda.
            piece("Carpeta Trabajo").performClick()
            assertEquals(bounds(rule.onAllNodesWithText("Correo").onLast()).center.x, bounds(rule.onNodeWithText("Archivos")).center.x, 1f)
        }
    }

    @Test fun editHomeAndPages() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            rule.onNodeWithText("Mapas").performTouchInput { longClick() }
            rule.onNodeWithText("Listo").assertExists()
            shot("8-editar-inicio")
            rule.onNodeWithContentDescription("Quitar Mapas").performClick()
            assertEquals(listOf("p/Mensajes", "p/Correo"), (app.store.layout!!.home[0] as AppRow).apps)
            rule.onNodeWithText("Añadir").performClick()
            rule.onNodeWithText("Un widget de otra app").assertExists()
            shot("9-anadir")
            rule.onNodeWithContentDescription("Cerrar").performClick()
            rule.onNodeWithText("Listo").performClick()
            rule.onNodeWithText("Toca para configurar el tiempo").performClick()
            rule.onNodeWithText("Usar mi ubicación").assertExists()
            shot("10-tiempo")
            rule.onNodeWithContentDescription("Buscar app").performTextInput("reloj")
            rule.onAllNodesWithText("Reloj").onLast().performClick()
            assertEquals("p/Reloj", app.store.layout!!.weatherApp)
        }
    }

    @Test fun foldersReorderAndAppsHide() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            fun media() = app.store.layout!!.dock.first { it.id == "media" }.apps.map { it.drop(2) }
            piece("Carpeta Multimedia").performClick()
            rule.waitForIdle()
            // Pulsación larga y arrastre: del segundo hueco al tercero.
            // El dedo se mide sobre la pantalla: la pieza se mueve con él.
            val from = rule.onNodeWithText("Vídeo").fetchSemanticsNode().boundsInRoot.center
            val to = rule.onNodeWithText("Pódcast").fetchSemanticsNode().boundsInRoot.center
            val screen = rule.onAllNodes(isRoot())[0]
            screen.performTouchInput { down(from) }
            rule.mainClock.advanceTimeBy(700)
            screen.performTouchInput { for (i in 1..10) moveTo(from + (to - from) * (i / 10f * .85f)) }
            shot("11-recolocando")
            screen.performTouchInput { up() }
            rule.waitForIdle()
            assertEquals(listOf("Música", "Pódcast", "Vídeo", "Galería", "Libros", "Juegos"), media())
            rule.onNodeWithContentDescription("Cerrar").assertExists()

            // Sin arrastrar, sale el menú.
            rule.onNodeWithText("Juegos").performTouchInput { longClick() }
            rule.onNodeWithText("Ocultar de la lista de apps").performClick()
            assertEquals(setOf("p/Juegos"), app.store.layout!!.hidden)
            piece("Todas las apps").performClick()
            rule.waitForIdle()
            rule.onNodeWithText("Juegos").assertDoesNotExist()
            rule.onNodeWithContentDescription("Apps por fila").performClick()
            rule.onNodeWithContentDescription("3 por fila").performClick()
            assertTrue(app.store.layout!!.appsGrid)
            shot("12-cuadricula")
            // 19 apps de tres en tres: la que sobra queda en la columna del dock.
            assertEquals(bounds(rule.onNodeWithText("Banco")).center.x, bounds(rule.onNodeWithText("Vídeo")).center.x, 1f)
            rule.onNodeWithContentDescription("Hecho").performClick()
            rule.onNodeWithContentDescription("Apps ocultas").performClick()
            rule.onNodeWithText("Mostrar").assertExists()
            shot("13-ocultas")
            rule.onNodeWithText("Mostrar").performClick()
            assertTrue(app.store.layout!!.hidden.isEmpty())
        }
    }

    @Test fun colorsAndWideWidgets() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            rule.onNodeWithText("Mapas").performTouchInput { longClick() }
            rule.onAllNodesWithContentDescription("Ancho completo")[1].performClick()
            assertTrue((app.store.layout!!.home[2] as BuiltInWidget).wide)
            shot("14-ancho")
            rule.onNodeWithContentDescription("Aspecto").performClick()
            rule.onNodeWithContentDescription("Vino").performClick()
            shot("15-fondo")
            rule.onNodeWithContentDescription("Tono").performTouchInput { click(centerLeft) }
            rule.onNodeWithContentDescription("Vino").performClick()
            rule.onAllNodesWithText("Listo").onLast().performClick()
            rule.onNodeWithText("Listo").performClick()
            piece("Teléfono").performTouchInput { longClick() }
            piece("Teléfono").performClick()
            rule.onNodeWithContentDescription("Cielo").performClick()
            rule.onAllNodesWithText("Listo").onLast().performClick()
            piece("Carpeta Social").performClick()
            shot("16-carpeta")
            rule.onNodeWithContentDescription("Verde").performScrollTo().performClick()
            rule.onNodeWithText("Guardar").performClick()
            rule.onNodeWithText("Listo").performClick()
            shot("17-colores")
            assertEquals(0xFF3A1020.toInt(), app.store.layout!!.ground)
            assertEquals(0xFF8EC5F0.toInt(), app.store.layout!!.dock.first().color)
        }
    }

    @Test fun calendarMovesAndChangesMode() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            fillCalendar()
            val now = YearMonth.now()
            fun name(m: YearMonth) = m.month.getDisplayName(TextStyle.FULL_STANDALONE, Spanish).replaceFirstChar { it.titlecase(Spanish) }
            rule.onNodeWithContentDescription("Mes siguiente").performScrollTo()
            shot("18-mes")
            rule.onNodeWithText(name(now)).assertExists()

            // Con las flechas y deslizando.
            rule.onNodeWithContentDescription("Mes siguiente").performClick()
            rule.onNodeWithText(name(now.plusMonths(1))).assertExists()
            shot("19-mes-siguiente")
            rule.onNodeWithText(name(now.plusMonths(1))).performTouchInput { down(center); repeat(8) { moveBy(Offset(-40f, 0f)) }; up() }
            rule.onNodeWithText(name(now.plusMonths(2))).assertExists()
            rule.onNodeWithText(name(now.plusMonths(2))).performClick()
            rule.onNodeWithText(name(now)).assertExists()

            rule.onNodeWithContentDescription("Ver la semana").performClick()
            assertTrue((app.store.layout!!.home.first { it.id == "m" } as BuiltInWidget).week)
            rule.onNodeWithContentDescription("Semana siguiente").performScrollTo()
            // Uno en la agenda y otro en la semana.
            rule.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); rule.onAllNodesWithText("Cena de hoy").fetchSemanticsNodes().size == 2 }
            shot("20-semana")
            repeat(2) { rule.onNodeWithContentDescription("Semana anterior").performClick() }
            shot("21-semana-anterior")
            rule.onNodeWithContentDescription("Ver el mes").performClick()
            rule.onNodeWithContentDescription("Mes siguiente").assertExists()
        }
    }
}

class MoreScreensTest : Screens() {
    @Test fun aDayOpensItsEvents() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            start()
            fun ui(): Control {
                lateinit var c: Control
                scenario.onActivity { a -> c = a.javaClass.getDeclaredField("ui").apply { isAccessible = true }.get(a) as Control }
                return c
            }
            fun started() = shadowOf(app).nextStartedActivity
            fun dayOf(i: Intent) = Instant.ofEpochMilli(i.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0)).atZone(ZoneId.systemDefault()).toLocalDate()
            val eleven = YearMonth.now().atDay(11)
            // Un día libre que no sea hoy, que siempre tiene cena.
            val free = YearMonth.now().atDay(if (LocalDate.now().dayOfMonth == 5) 6 else 5)

            // Sin permiso también se abre, y ofrece darlo.
            rule.onNodeWithText("11").performScrollTo().performClick()
            assertEquals(Page.Day(eleven), ui().page)
            rule.onNodeWithText("Ver aquí tus eventos").assertExists()
            rule.onNodeWithText("Añadir evento").assertExists()
            rule.runOnIdle { ui().page = null }
            fillCalendar()
            while (started() != null) Unit

            rule.onNodeWithText("11").performClick()
            val rows = listOf("Viaje", "Curso", "Pádel", "Cena").map { bounds(rule.onAllNodesWithText(it).onLast()).top }
            assertEquals(rows.sorted(), rows)
            rule.onNodeWithText("Del 9 al 17 de ${eleven.month.getDisplayName(TextStyle.FULL, Spanish)}").assertExists()
            rule.onNodeWithText("19:00\u201320:00").assertExists()
            shot("49-dia")
            // Un gestor de archivos que dice abrir cualquier cosa no estorba al calendario.
            fun install(name: String, vararg can: Pair<String, String>) = ComponentName(name, "$name.Principal").let { c ->
                shadowOf(app.packageManager).addActivityIfNotPresent(c)
                for ((action, type) in can) shadowOf(app.packageManager).addIntentFilterForActivity(c, IntentFilter(action, type).apply { addCategory(Intent.CATEGORY_DEFAULT) })
            }
            val item = Intent.ACTION_VIEW to "vnd.android.cursor.item/event"
            val new = Intent.ACTION_INSERT to "vnd.android.cursor.dir/event"
            install("org.archivos", Intent.ACTION_VIEW to "*/*")
            install("org.calendario", item, new)
            rule.onAllNodesWithText("Cena").onLast().performClick()
            started().let { i ->
                assertEquals("org.calendario", i.`package`)
                assertEquals(Intent.ACTION_VIEW, i.action)
                assertEquals("content://com.android.calendar/events/103", i.dataString)
                assertEquals(eleven, dayOf(i))
            }

            // Con dos calendarios elige el usuario.
            install("org.otro", item, new)
            rule.onAllNodesWithText("Cena").onLast().performClick()
            assertNull(started().`package`)

            // El cajón sigue ahí para ver el evento nuevo al volver.
            rule.onNodeWithText("Añadir evento").performClick()
            started().let { i ->
                assertEquals(Intent.ACTION_INSERT, i.action)
                assertEquals(CalendarContract.Events.CONTENT_URI, i.data)
                assertEquals(eleven, dayOf(i))
            }
            assertEquals(Page.Day(eleven), ui().page)
            rule.onNodeWithText("Abrir el calendario").performClick()
            assertTrue(started().dataString!!.startsWith("content://com.android.calendar/time/"))
            rule.waitForIdle()
            assertNull(ui().page)

            rule.onNodeWithText("${free.dayOfMonth}").performClick()
            rule.onNodeWithText("Sin eventos").assertExists()
            shot("50-dia-libre")

            // Quitar un calendario lo quita de todas partes, y se recuerda.
            rule.onNodeWithContentDescription("Elegir calendarios").performClick()
            rule.onNodeWithText("Personal").assertIsOn()
            rule.onNodeWithText("Oficina").assertIsOn().performClick()
            rule.onNodeWithText("Oficina").assertIsOff()
            rule.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); app.store.calendar.none { it.title == "Pádel" } }
            assertTrue(app.store.calendar.any { it.title == "Cena" })
            assertEquals(1, app.store.layout!!.hiddenCalendars.size)
            assertFalse("sin correos en el diseño", "example" in app.store.layout!!.toJson())
            shot("51-calendarios")
            rule.onNodeWithText("Oficina").performClick()
            rule.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); app.store.calendar.any { it.title == "Pádel" } }
            assertTrue(app.store.layout!!.hiddenCalendars.isEmpty())
            rule.onNodeWithText("Listo").performClick()
            rule.waitForIdle()

            // En la semana, igual.
            rule.onNodeWithContentDescription("Ver la semana").performClick()
            rule.onAllNodesWithText("Cena de hoy").onLast().performScrollTo().performClick()
            assertEquals(Page.Day(LocalDate.now()), ui().page)
            shot("52-dia-hoy")
            rule.runOnIdle { ui().page = null }

            // Y desde la edición del inicio, en la agenda y en el calendario.
            rule.onNodeWithContentDescription("Semana siguiente").performTouchInput { longClick() }
            rule.waitForIdle()
            rule.onAllNodesWithContentDescription("Elegir calendarios").assertCountEquals(2)
            shot("53-calendario-editar")
        }
    }

    @Test fun pullingDownTheHomeSearchesTheWeb() {
        // El navegador del móvil: abre páginas y admite búsquedas.
        val browser = ComponentName("org.navegador", "org.navegador.Principal")
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(browser)
            for (a in listOf(Intent.ACTION_VIEW to "https", Intent.ACTION_WEB_SEARCH to null)) addIntentFilterForActivity(browser, IntentFilter(a.first).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                a.second?.let(::addDataScheme)
            })
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            start()
            rule.waitForIdle()
            val screen = rule.onAllNodes(isRoot())[0]
            fun field() = rule.onNodeWithContentDescription("Buscar en internet")
            fun drag(vararg steps: Float) = screen.performTouchInput { down(Offset(300f, 700f)); for (s in steps) moveBy(Offset(0f, s)); up() }
            fun many(n: Int, y: Float) = FloatArray(n) { y }
            val home = bounds(rule.onNodeWithText("Mapas")).top

            // Un tirón corto, o arrepentirse a medias, no lo deja abierto.
            drag(*many(5, 30f))
            field().assertDoesNotExist()
            drag(*many(16, 30f), *many(8, -30f))
            field().assertDoesNotExist()
            assertEquals(home, bounds(rule.onNodeWithText("Mapas")).top, 1f)

            // Si el inicio no está arriba, primero sube.
            drag(*many(10, -60f))
            rule.waitForIdle()
            assertTrue(bounds(rule.onNodeWithText("Mapas")).top < home)
            drag(*many(5, 30f))
            field().assertDoesNotExist()
            screen.performTouchInput { swipeDown() }
            rule.waitForIdle()
            if (rule.onAllNodesWithContentDescription("Buscar en internet").fetchSemanticsNodes().isNotEmpty()) screen.performTouchInput { click(Offset(300f, 1500f)) }
            rule.waitForIdle()

            screen.performTouchInput { down(Offset(300f, 700f)); repeat(8) { moveBy(Offset(0f, 25f)) } }
            shot("37-tirando")
            screen.performTouchInput { repeat(8) { moveBy(Offset(0f, 25f)) }; up() }
            field().assertIsFocused()
            shot("38-buscador")
            assertTrue(bounds(rule.onNodeWithText("Mapas")).top > home + 100)

            // Tocar fuera lo cierra sin abrir lo de debajo.
            val center = bounds(rule.onNodeWithText("Mapas")).center
            screen.performTouchInput { click(center) }
            field().assertDoesNotExist()
            assertNull(shadowOf(app).nextStartedActivity)

            drag(*many(16, 30f))
            field().performTextInput("tortilla de patatas")
            shot("39-buscando")
            field().performImeAction()
            val i = shadowOf(app).nextStartedActivity
            assertEquals(Intent.ACTION_WEB_SEARCH, i.action)
            assertEquals("tortilla de patatas", i.getStringExtra(SearchManager.QUERY))
            assertEquals("org.navegador", i.`package`)
            field().assertDoesNotExist()

            // Abrir una carpeta también lo cierra.
            drag(*many(16, 30f))
            piece("Carpeta Social").performClick()
            field().assertDoesNotExist()
            rule.onNodeWithContentDescription("Cerrar").performClick()
            rule.waitForIdle()

            // Lo que lee el QR: una dirección se abre; otro texto se queda a la vista.
            scenario.onActivity { it.read("HTTPS://ejemplo.es/carta") }
            assertEquals(Uri.parse("https://ejemplo.es/carta"), shadowOf(app).nextStartedActivity.data)
            scenario.onActivity { it.read("Mesa 4,\nturno 2") }
            field().assertTextEquals("Mesa 4, turno 2")
            assertNull(shadowOf(app).nextStartedActivity)

            // A una wifi se conecta, sin dejar la clave en el buscador.
            scenario.onActivity { it.read("WIFI:T:WPA;S:Casa;P:clave1234;;") }
            field().assertDoesNotExist()
            shadowOf(app).nextStartedActivity.let {
                assertEquals(Settings.ACTION_WIFI_ADD_NETWORKS, it.action)
                @Suppress("DEPRECATION")
                val net = it.getParcelableArrayListExtra<WifiNetworkSuggestion>(Settings.EXTRA_WIFI_NETWORK_LIST)!!.single()
                assertEquals("Casa" to "clave1234", net.ssid to net.passphrase)
            }
            // Las que Android no guarda así: por tipo o por una clave demasiado corta.
            val clip = app.getSystemService(ClipboardManager::class.java)
            for ((kind, key) in listOf("WEP" to "12345", "WPA" to "corta", "WPA" to "contrase\u00f1a1")) {
                scenario.onActivity { it.read("WIFI:T:$kind;S:Vieja;P:$key;;") }
                assertEquals(Settings.ACTION_WIFI_SETTINGS, shadowOf(app).nextStartedActivity.action)
                assertEquals(key, clip.primaryClip!!.getItemAt(0).text)
            }

            val ana = Barcode.ContactInfo(
                Barcode.PersonName("Ana Gil", null, null, "Ana", null, "Gil", null), "Taller Gil", null,
                listOf(Barcode.Phone("600000001", 0), Barcode.Phone("600000002", 0)), listOf(Barcode.Email(0, "ana@ejemplo.es", null, null)), emptyList(), emptyList(),
            )
            scenario.onActivity { assertTrue(it.addContact(ana)) }
            shadowOf(app).nextStartedActivity.let {
                assertEquals(Intent.ACTION_INSERT, it.action)
                assertEquals(listOf("Ana Gil", "Taller Gil", "600000001", "600000002", "ana@ejemplo.es"), listOf(Insert.NAME, Insert.COMPANY, Insert.PHONE, Insert.SECONDARY_PHONE, Insert.EMAIL).map(it::getStringExtra))
            }
        }
    }

    /** Una app que reproduce audio, tal como la ve Android. */
    private fun player(name: String, title: String, by: String, state: Int, actions: Long, long: Boolean = true): MediaController {
        val c = MediaSession(app, name).controller
        shadowOf(c).setPackageName("p.$name")
        shadowOf(c).setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, by).apply {
            if (long) putLong(MediaMetadata.METADATA_KEY_DURATION, 200_000)
        }.build())
        shadowOf(c).setPlaybackState(PlaybackState.Builder().setState(state, 76_000, 1f).setActions(actions).build())
        return c
    }

    @Test fun audioCardFollowsWhatPlays() {
        val sessions = Shadow.extract<ShadowMediaSessionManager>(app.getSystemService(MediaSessionManager::class.java))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun ui(): Control {
                var c: Control? = null
                scenario.onActivity { a -> c = a.javaClass.getDeclaredField("ui").apply { isAccessible = true }.get(a) as Control }
                return c!!
            }
            start()
            rule.runOnIdle { app.store.update { l -> l.copy(home = listOf(BuiltInWidget("p", BuiltIn.AUDIO)) + l.home.take(3)) } }
            rule.onNodeWithText("Toca para ver aquí lo que suena").assertExists()
            shot("40-audio-permiso")

            rule.runOnIdle { set(app.store, "canNotice", true) }
            rule.onNodeWithText("No suena nada").assertExists()
            shot("41-audio-nada")

            // Sin apps elegidas, lleva a elegirlas. Con una, la abre; con más, pregunta.
            rule.onNodeWithText("No suena nada").performClick()
            rule.onNodeWithText("Apps para abrir cuando no suena nada").assertExists()
            rule.onNodeWithContentDescription("Buscar app").performTextInput("musica")
            rule.onAllNodesWithText("Música").onLast().performClick()
            rule.onNodeWithText("Listo").performClick()
            assertEquals(listOf("p/Música"), app.store.layout!!.audioApps)
            rule.onNodeWithText("Abrir Música").assertExists().performClick()
            rule.waitForIdle()
            assertNull(ui().page)
            rule.runOnIdle { app.store.update { it.copy(audioApps = it.audioApps + "p/Vídeo" + "p/Libros") } }
            rule.onNodeWithText("No suena nada").performClick()
            rule.onNodeWithText("¿Qué abrimos?").assertExists()
            rule.onNodeWithText("Libros").assertExists()
            shot("47-audio-elegir")
            rule.onNodeWithContentDescription("Ajustes del audio").performClick()
            shot("48-audio-ajustes")
            rule.onNodeWithText("Listo").performClick()
            rule.waitForIdle()

            val skip = PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
            val paused = player("Pódcast", "Episodio 12", "La tertulia", PlaybackState.STATE_PAUSED, PlaybackState.ACTION_FAST_FORWARD)
            rule.runOnIdle { sessions.addController(paused) }
            rule.onNodeWithText("Episodio 12").assertExists()
            rule.onNodeWithContentDescription("Reproducir").assertExists()
            rule.onNodeWithContentDescription("Anterior").assertDoesNotExist()
            shot("42-audio-pausa")
            // En pausa, la suya sale la primera.
            rule.onNodeWithText("Episodio 12").performClick()
            assertEquals(listOf("p/Pódcast", "p/Música", "p/Vídeo", "p/Libros"), (ui().page as Page.AudioPick).apps)
            rule.runOnIdle { ui().page = null }
            rule.waitForIdle()

            // Lo que suena manda sobre lo que está en pausa.
            val music = player("Música", "Tarde de radio", "Los del Mirador", PlaybackState.STATE_PLAYING, skip)
            rule.runOnIdle { sessions.addController(music) }
            rule.onNodeWithText("Tarde de radio").assertExists()
            rule.onNodeWithContentDescription("Pausar").assertExists()
            rule.onNodeWithContentDescription("Siguiente").assertExists()
            // Sonando, se abre la suya sin preguntar.
            rule.onNodeWithText("Tarde de radio").performClick()
            rule.waitForIdle()
            assertNull(ui().page)
            assertEquals(.38f, app.store.audio.now!!.progress(0), .01f)
            shot("43-audio")

            // Al pausarla sigue ella, y no vuelve el pódcast.
            rule.runOnIdle { shadowOf(music).executeOnPlaybackStateChanged(PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, 80_000, 0f).setActions(skip).build()) }
            rule.onNodeWithText("Tarde de radio").assertExists()
            rule.onNodeWithContentDescription("Reproducir").assertExists()
            rule.runOnIdle { app.store.update { it.copy(dark = Dark.ON) } }
            rule.onNodeWithText("Tarde de radio").performTouchInput { longClick() }
            shot("44-audio-editar")
        }
    }

    @Test fun moonFollowsItsPhase() {
        // La parte iluminada de cada fase, medida en el dibujo: a la derecha si crece, a la izquierda si mengua.
        fun lit(phase: Float): Pair<Int, Int> {
            val b = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(b).apply { scale(10f, 10f) }.drawPath(moonPath(phase).asAndroidPath(), android.graphics.Paint().apply { color = -1 })
            fun count(xs: IntRange) = xs.sumOf { x -> (0 until 240).count { y -> b.getPixel(x, y) != 0 } }
            return count(0..119) to count(120..239)
        }
        val half = (Math.PI * 90 * 90 / 2).toInt()
        fun check(phase: Float, left: Double, right: Double) = lit(phase).let { (l, r) ->
            assertEquals("izquierda $phase", left, l.toDouble() / half, .04)
            assertEquals("derecha $phase", right, r.toDouble() / half, .04)
        }
        check(0f, .0, .0)
        check(.125f, .0, .29)
        check(.25f, .0, 1.0)
        check(.375f, .71, 1.0)
        check(.5f, 1.0, 1.0)
        check(.625f, 1.0, .71)
        check(.75f, 1.0, .0)
        check(.875f, .29, .0)
    }

    @Test fun nightWeatherShowsTheMoon() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            for ((i, sky) in listOf(Sky.CLEAR, Sky.PARTLY).withIndex()) for (dark in Dark.entries.take(2)) {
                rule.runOnIdle {
                    app.store.update { it.copy(dark = dark) }
                    set(app.store, "weather", Weather.Ready(Forecast(9, sky, true, java.time.LocalDateTime.now(), emptyList()), System.currentTimeMillis()))
                }
                shot("${45 + i}-luna-${dark.name.lowercase()}")
            }
        }
    }

    @Test fun foldersOpenNextToTheFinger() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            // Las piezas se juntan abajo, pegadas a «Apps».
            val gap = bounds(piece("Todas las apps")).top - bounds(piece("Carpeta Compras")).bottom
            assertTrue("hueco de $gap", gap in 0f..30f)

            // Compras cabe por debajo: sus iconos salen a la altura de los del dock.
            piece("Carpeta Compras").performClick()
            shot("22-abajo")
            val shop = bounds(piece("Carpeta Compras")).top + 18 * 2.625f
            assertEquals(shop, bounds(rule.onNodeWithText("Banco")).top, 2f)
            assertEquals(shop, bounds(rule.onNodeWithText("Tienda")).top, 2f)
            rule.onNodeWithContentDescription("Cerrar").performClick()
            rule.waitForIdle()

            // Sola en lo alto de un dock lleno, el título deja sitio a los iconos.
            rule.runOnIdle {
                app.store.update { l ->
                    val many = (1..6).map { l.dock.first { d -> d.id == "work" }.copy(id = "x$it", name = "Copia $it") }
                    l.copy(dock = listOf(l.dock.first { it.id == "media" }) + many + l.dock.last())
                }
            }
            rule.waitForIdle()
            piece("Carpeta Multimedia").performScrollTo().performClick()
            shot("23-arriba")
            val media = bounds(piece("Carpeta Multimedia")).top + 18 * 2.625f
            assertEquals(media, bounds(rule.onAllNodesWithText("Música").onLast()).top, 2f)
            assertEquals(media, bounds(rule.onNodeWithText("Vídeo")).top, 2f)
        }
    }

    @Test fun darkColorsAndColumns() {
        // Con cualquier color de pieza, el texto se distingue.
        for (h in 0..350 step 10) for (l in 6..92 step 2) {
            val c = Color.hsl(h.toFloat(), .7f, l / 100f)
            assertTrue("$h $l", ColorUtils.calculateContrast(on(c).toArgb(), c.toArgb()) > 3.4)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            fillCalendar()
            rule.runOnIdle { app.store.update { l -> l.putDock(l.dock.first { it.id == "media" }.copy(color = 0xFF1E3A6E.toInt())) } }

            piece("Carpeta Multimedia").performClick()
            shot("24-carpeta-oscura")
            rule.onNodeWithContentDescription("Apps por fila").performClick()
            rule.onNodeWithContentDescription("4 por fila").performClick()
            shot("25-carpeta-4")
            val row = listOf("Vídeo", "Pódcast").map { bounds(rule.onNodeWithText(it)).top }
            assertEquals(row[0], row[1], 1f)
            // Las dos que sobran, hacia el dock y en su orden.
            assertEquals(bounds(rule.onNodeWithText("Pódcast")).center.x, bounds(rule.onNodeWithText("Libros")).center.x, 1f)
            assertEquals(bounds(rule.onAllNodesWithText("Galería").onLast()).center.x, bounds(rule.onNodeWithText("Juegos")).center.x, 1f)
            assertEquals(4, app.store.layout!!.folderPerRow)
            rule.onNodeWithContentDescription("Hecho").performClick()
            shot("26-carpeta-4-titulo")

            piece("Todas las apps").performClick()
            rule.onNodeWithContentDescription("Apps por fila").performClick()
            rule.onNodeWithContentDescription("4 por fila").performClick()
            shot("27-lista-4")
            rule.onNodeWithContentDescription("2 por fila").performClick()
            assertEquals(2, app.store.layout!!.appsPerRow)
            rule.onNodeWithContentDescription("Hecho").performClick()
            shot("28-lista-2")
            rule.onNodeWithContentDescription("Cerrar").performClick()
            rule.waitForIdle()

            rule.onNodeWithText("Mapas").performTouchInput { longClick() }
            rule.onNodeWithContentDescription("Aspecto").performClick()
            rule.onAllNodesWithText("Sí").onFirst().performClick()
            shot("29-aspecto")
            rule.onNodeWithText("Originales").performClick()
            assertTrue(app.store.layout!!.originalIcons)
            rule.onNodeWithText("Homogéneos").performClick()
            assertFalse(app.store.layout!!.originalIcons)
            rule.onAllNodesWithText("Listo").onLast().performClick()
            rule.onNodeWithText("Listo").performClick()
            assertEquals(Dark.ON, app.store.layout!!.dark)
            shot("30-oscuro")
            piece("Todas las apps").performClick()
            shot("31-oscuro-apps")
        }
    }

    @Test @Config(qualifiers = "+night") fun darkModeFollowsThePhone() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            rule.waitForIdle()
            assertFalse(Look.dark)
            rule.runOnIdle { app.store.update { it.copy(dark = Dark.AUTO) } }
            rule.waitForIdle()
            assertTrue(Look.dark)
        }
    }

    @Test fun iconsInBothStyles() {
        val red = 0xFFCC0000.toInt()
        val modern = AdaptiveIconDrawable(ColorDrawable(red), null, InsetDrawable(ColorDrawable(red), .3f))
        renderIcon(modern, 200, 90, original = false).let { assertNotNull(it.glyph); assertNull(it.full) }
        renderIcon(modern, 200, 90, original = true).let {
            assertNull(it.glyph)
            assertEquals(red, it.full!!.asAndroidBitmap().getPixel(100, 100))
        }
        // Los antiguos, sin el círculo claro de detrás.
        val old = InsetDrawable(ColorDrawable(red), .3f)
        assertEquals(0, renderIcon(old, 200, 90, original = true).full!!.asAndroidBitmap().getPixel(100, 20))
        assertNotEquals(0, renderIcon(old, 200, 90, original = false).full!!.asAndroidBitmap().getPixel(100, 20))
    }

    private fun notice(name: String, id: Int, flags: Int = 0) = Notification().apply { this.flags = flags }.let {
        @Suppress("DEPRECATION")
        StatusBarNotification("p.$name", "p.$name", id, null, 10_000, 0, 0, it, Process.myUserHandle(), 0L)
    }

    @Test fun dotsFollowTheNotifications() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            val listener = Robolectric.buildService(Notices::class.java).create().get()
            fun with() = app.store.apps.filter { it.notice }.map { it.label }.toSet()
            val seen = SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Con avisos")
            rule.runOnIdle {
                for (n in listOf("Mensajes", "Juegos", "Navegador", "Banco", "Reloj")) listener.onNotificationPosted(notice(n, 1), null)
                // Ni las permanentes ni la cabecera de un grupo.
                listener.onNotificationPosted(notice("Música", 1, Notification.FLAG_ONGOING_EVENT), null)
                listener.onNotificationPosted(notice("Correo", 1, Notification.FLAG_GROUP_SUMMARY), null)
            }
            assertEquals(setOf("Mensajes", "Juegos", "Navegador", "Banco", "Reloj"), with())
            shot("32-puntos")
            // Juegos es la sexta de su carpeta y no sale en la vista previa: el punto va con el nombre.
            piece("Carpeta Multimedia").assert(seen)
            piece("Carpeta Social").assert(seen)
            piece("Carpeta Trabajo").assert(seen.not())
            piece("Carpeta Multimedia").performClick()
            shot("33-puntos-carpeta")
            piece("Todas las apps").performClick()
            shot("34-puntos-lista")

            // Con dos notificaciones, el punto aguanta hasta quitar la última.
            rule.runOnIdle {
                listener.onNotificationPosted(notice("Banco", 2), null)
                listener.onNotificationRemoved(notice("Banco", 1), null)
            }
            assertTrue("Banco" in with())
            rule.runOnIdle { listener.onNotificationRemoved(notice("Banco", 2), null) }
            assertFalse("Banco" in with())
            rule.runOnIdle { app.store.update { it.copy(dots = false) } }
            assertTrue(with().isEmpty())
            rule.runOnIdle { app.store.update { it.copy(dots = true) } }
            assertEquals(4, with().size)
            rule.runOnIdle { listener.onListenerDisconnected() }
            assertTrue(with().isEmpty())
        }
    }

    @Test @Config(shadows = [FakeShortcuts::class]) fun appMenuOffersItsShortcuts() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            val launcher = shadowOf(app.getSystemService(LauncherApps::class.java))
            launcher.setHasShortcutHostPermission(true)
            FakeShortcuts.all.clear()
            for ((i, n) in listOf("Pestaña privada" to "Navegador", "Nueva pestaña" to "Navegador", "Escribir correo" to "Correo").withIndex()) FakeShortcuts.all +=
                ShortcutInfo.Builder(app, "s$i").setShortLabel(n.first).setLongLabel(n.first).setRank(9 - i)
                    .setActivity(ComponentName("p.${n.second}", n.second)).setIntent(android.content.Intent("x")).build()
            piece("Todas las apps").performClick()
            rule.onNodeWithContentDescription("Buscar app").performTextInput("nave")
            // La de la lista; la otra es la del dock.
            rule.onAllNodesWithText("Navegador").onFirst().performTouchInput { longClick() }
            rule.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); rule.onAllNodesWithText("Nueva pestaña").fetchSemanticsNodes().isNotEmpty() }
            // Los suyos y por su orden.
            assertTrue(bounds(rule.onNodeWithText("Nueva pestaña")).top < bounds(rule.onNodeWithText("Pestaña privada")).top)
            rule.onNodeWithText("Escribir correo").assertDoesNotExist()
            rule.onNodeWithText("Desinstalar").assertExists()
            shot("35-atajos")
            rule.onNodeWithText("Nueva pestaña").performClick()
            rule.waitForIdle()
            rule.onNodeWithText("Desinstalar").assertDoesNotExist()
        }
    }

    /** La petición que manda Android cuando una app quiere poner un acceso directo. */
    private fun pinRequest(info: ShortcutInfo): Intent {
        val inner = Class.forName("android.content.pm.IPinItemRequest")
        var valid = true
        val answers = java.lang.reflect.Proxy.newProxyInstance(inner.classLoader, arrayOf(inner)) { _, m, _ ->
            when (m.name) {
                "isValid" -> valid
                "getShortcutInfo" -> info
                "accept" -> { valid = false; FakeShortcuts.pinned += info; true }
                else -> null
            }
        }
        val request = LauncherApps.PinItemRequest::class.java.getDeclaredConstructor(inner, Int::class.javaPrimitiveType).apply { isAccessible = true }
            .newInstance(answers, LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT)
        return Intent(app, PinActivity::class.java).setAction(LauncherApps.ACTION_CONFIRM_PIN_SHORTCUT).putExtra(LauncherApps.EXTRA_PIN_ITEM_REQUEST, request)
    }

    /** Como pantalla de inicio predeterminada y con el móvil desbloqueado. */
    private fun allowShortcuts() {
        shadowOf(app.getSystemService(LauncherApps::class.java)).setHasShortcutHostPermission(true)
        shadowOf(app.getSystemService(android.os.UserManager::class.java)).setUserState(Process.myUserHandle(), org.robolectric.shadows.ShadowUserManager.UserState.STATE_RUNNING_UNLOCKED)
    }

    private fun web(id: String, name: String) = ShortcutInfo.Builder(app, id).setShortLabel(name).setIntent(Intent("x")).build()

    @Test @Config(shadows = [FakeShortcuts::class]) fun otherAppsAddShortcuts() {
        FakeShortcuts.pinned.clear(); FakeShortcuts.opened.clear()
        allowShortcuts()
        shadowOf(app.packageManager).setApplicationIcon(app.packageName, ColorDrawable(0xFF1E3A6E.toInt()))
        // Android busca así la pantalla que confirma: si no la encuentra, las apps no ofrecen poner accesos directos.
        assertEquals(PinActivity::class.java.name, app.packageManager.queryIntentActivities(Intent(LauncherApps.ACTION_CONFIRM_PIN_SHORTCUT).setPackage(app.packageName), 0).single().activityInfo.name)

        ActivityScenario.launch(MainActivity::class.java).use { start() }
        fun loaded(key: String) = rule.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); key in app.store.byKey }
        val news = pinKey(app.packageName, "https://noticias.es/#hoy")
        val songs = pinKey(app.packageName, "canciones")
        ActivityScenario.launch<PinActivity>(pinRequest(web("https://noticias.es/#hoy", "Noticias"))).use {
            rule.onNodeWithText("Noticias").assertIsDisplayed()
            Thread.sleep(500); shadowOf(Looper.getMainLooper()).idle()
            shot("54-acceso-directo")
            rule.onNodeWithText("Añadir al inicio").performClick()
            loaded(news)
        }
        ActivityScenario.launch<PinActivity>(pinRequest(web("canciones", "Buscar canción"))).use {
            rule.onNodeWithText("Añadir al dock").performClick()
            loaded(songs)
        }
        val layout = app.store.layout!!
        assertTrue(layout.onHome(news))
        assertEquals(1, layout.dock.count { it.app == songs })
        // No son apps: no salen en la lista.
        assertTrue(app.store.apps.none { isPin(it.key) })

        ActivityScenario.launch(MainActivity::class.java).use {
            rule.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); listOf(news, songs).all { app.store.byKey[it]?.icon != null } }
            rule.onNodeWithText("Buscar canción").performClick()
            rule.onNodeWithText("Noticias").performScrollTo().performClick()
            rule.waitForIdle()
            shot("55-accesos-directos")
            assertEquals(listOf("canciones", "https://noticias.es/#hoy"), FakeShortcuts.opened)
        }
    }

    /** Una pantalla de otra app que crea accesos directos, como la de reconocer canciones de Google. */
    private fun maker(): LauncherActivityInfo {
        val activity = ActivityInfo().apply {
            packageName = "p.google"; name = "p.google.Crear"; nonLocalizedLabel = "Reconocer canción"
            applicationInfo = ApplicationInfo().apply { packageName = "p.google"; nonLocalizedLabel = "Google" }
        }
        fun make(name: String, vararg args: Any) = Class.forName("android.content.pm.$name").declaredConstructors
            .first { it.parameterCount == args.size && it.parameterTypes[0] != android.os.Parcel::class.java }.apply { isAccessible = true }.newInstance(*args)
        val inner = make("LauncherActivityInfoInternal", activity, make("IncrementalStatesInfo", false, 1f))
        return make("LauncherActivityInfo", app, Process.myUserHandle(), inner) as LauncherActivityInfo
    }

    @Test @Config(shadows = [FakeShortcuts::class]) fun widgetListOffersShortcutsToo() {
        FakeShortcuts.pinned.clear()
        allowShortcuts()
        shadowOf(app.getSystemService(LauncherApps::class.java)).addShortcutConfigActivity(Process.myUserHandle(), maker())
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            start()
            rule.onNodeWithText("Mapas").performTouchInput { longClick() }
            rule.onNodeWithText("Añadir").performClick()
            rule.onNodeWithText("Un widget de otra app").performClick()
            rule.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); rule.onAllNodesWithText("Reconocer canción").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Acceso directo de Google").assertIsDisplayed()
            shot("56-creadores")
            rule.onNodeWithText("Reconocer canción").performClick()
            rule.waitForIdle()
            s.onActivity { assertNotNull(shadowOf(it).lastIntentSenderRequest) }

            // Lo que devuelve Google. Si no trae un acceso directo, no se añade nada.
            val before = app.store.layout
            s.onActivity { it.addMade(Intent()); it.addMade(null) }
            assertEquals(before, app.store.layout)
            s.onActivity { it.addMade(pinRequest(web("canciones", "Reconocer canción"))) }
            val key = pinKey(app.packageName, "canciones")
            assertTrue(app.store.layout!!.onHome(key))
            rule.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); key in app.store.byKey }
            assertTrue(app.store.layout!!.onHome(key))
        }
    }

    @Test @Config(shadows = [FakeShortcuts::class]) fun cancelledOrFalseShortcutsAddNothing() {
        FakeShortcuts.pinned.clear()
        ActivityScenario.launch(MainActivity::class.java).use { start() }
        val before = app.store.layout
        ActivityScenario.launch<PinActivity>(pinRequest(web("a", "Noticias"))).use {
            rule.onNodeWithText("Noticias").assertIsDisplayed()
            it.onActivity { a -> a.onBackPressedDispatcher.onBackPressed(); assertTrue(a.isFinishing) }
        }
        // Cualquier app puede abrir la pantalla sin una petición de Android.
        ActivityScenario.launch<PinActivity>(Intent(app, PinActivity::class.java)).use { assertEquals(androidx.lifecycle.Lifecycle.State.DESTROYED, it.state) }
        assertEquals(before, app.store.layout)
        assertTrue(FakeShortcuts.pinned.isEmpty())
    }

    /** Los quitados se sueltan al arrancar, y los que Android ya no tiene se olvidan. */
    @Test @Config(shadows = [FakeShortcuts::class]) fun shortcutsAreTidiedUp() {
        FakeShortcuts.pinned.clear()
        FakeShortcuts.pinned += listOf(web("puesto", "Puesto"), web("quitado", "Quitado"))
        fun key(id: String) = pinKey(app.packageName, id)
        File(app.filesDir, "layout.json").writeText(Layout(home = listOf(AppRow("r", listOf(key("puesto"), key("perdido"))))).toJson())
        // Con el móvil sin desbloquear no se sabe cuáles hay: no se olvida ninguno.
        shadowOf(app.getSystemService(LauncherApps::class.java)).setHasShortcutHostPermission(true)
        val locked = Store(app)
        val loading = Store::class.java.getDeclaredField("loading").apply { isAccessible = true }
        rule.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); (loading.get(locked) as kotlinx.coroutines.Job).isCompleted }
        assertEquals(2, (locked.layout!!.home.single() as AppRow).apps.size)
        assertEquals(2, FakeShortcuts.pinned.size)

        allowShortcuts()
        val store = Store(app)
        rule.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); key("puesto") in store.byKey }
        assertEquals(listOf(AppRow("r", listOf(key("puesto")))), store.layout!!.home)
        assertEquals(listOf("puesto"), FakeShortcuts.pinned.map { it.id })
    }

    @Test fun layoutCopySavesAndComesBack() {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            val file = Uri.fromFile(File(app.cacheDir, "copia.json"))
            fun wait(run: ((Boolean) -> Unit) -> Unit): Boolean {
                var result: Boolean? = null
                rule.runOnIdle { run { result = it } }
                rule.waitUntil(5_000) { shadowOf(Looper.getMainLooper()).idle(); result != null }
                return result!!
            }
            rule.runOnIdle { app.store.update { l -> l.copy(dockLeft = true, home = l.home + SystemWidget("s1", 7, 120) + SystemWidget("s2", 8, 120) + AppRow("r9", listOf("falta.del.todo/X"))) } }
            assertTrue(wait { app.store.saveCopy(file, it) })
            rule.runOnIdle { app.store.update { it.copy(dockLeft = false, home = emptyList(), dock = it.dock.takeLast(1)) } }
            val before = app.store.layout!!

            rule.onNodeWithText("El inicio está vacío. Mantén pulsado aquí para añadir cosas.").performTouchInput { longClick() }
            rule.onNodeWithContentDescription("Aspecto").performClick()
            // El widget 8 ya no existe.
            assertTrue(wait { app.store.loadCopy(file, { id -> id == 7 }, it) })
            val now = app.store.layout!!
            assertTrue(now.dockLeft)
            assertEquals(7, now.dock.size)
            assertEquals(listOf("r1", "a", "w", "r2", "m", "r3", "s1"), now.home.map { it.id })
            rule.onNodeWithText("Diseño recuperado. Falta 1 app que no está instalada. Hay que volver a añadir 1 widget de otra app.", useUnmergedTree = true).assertIsDisplayed()
            shot("36-copia")
            // La página baja sola hasta el botón.
            rule.onNodeWithText("Deshacer").assertIsDisplayed().performClick()
            assertEquals(before, app.store.layout)

            // Un archivo cualquiera no toca nada.
            File(app.cacheDir, "copia.json").writeText("{\"hola\": 1}")
            assertFalse(wait { app.store.loadCopy(file, { true }, it) })
            assertEquals(before, app.store.layout)
        }
    }
}
