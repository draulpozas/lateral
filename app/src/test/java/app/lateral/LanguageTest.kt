package app.lateral

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import app.lateral.core.Dark
import app.lateral.core.Forecast
import app.lateral.core.Hour
import app.lateral.core.Sky
import app.lateral.data.AppIcon
import app.lateral.data.Weather
import app.lateral.data.speech
import app.lateral.ui.Glyphs
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** Dibujos para las apps inventadas, de Feather Icons (ver docs/licensing.md). */
private val Drawings = mapOf(
    "Teléfono" to "M22 16.92v3a2 2 0 0 1-2.18 2 19.8 19.8 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6A19.8 19.8 0 0 1 2.12 4.18 2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72c.13.96.36 1.9.7 2.81a2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45c.91.34 1.85.57 2.81.7A2 2 0 0 1 22 16.92z",
    "Mensajes" to "M21 11.5a8.4 8.4 0 0 1-12.2 7.5L3 21l2-5.8A8.5 8.5 0 1 1 21 11.5z",
    "Grupos" to "M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2M13 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0zM23 21v-2a4 4 0 0 0-3-3.870M16 3.130a4 4 0 0 1 0 7.750",
    "Correo" to "M4 5h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2zM22 7l-10 7L2 7",
    "Fotos" to "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM10 8.500a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0zM21 15l-5-5L5 21",
    "Música" to "M9 18V5l12-2v13M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM21 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z",
    "Vídeo" to "M6 4l14 8-14 8z",
    "Pódcast" to "M3 18v-6a9 9 0 0 1 18 0v6M21 19a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3zM3 19a2 2 0 0 0 2 2h1a2 2 0 0 0 2-2v-3a2 2 0 0 0-2-2H3z",
    "Galería" to "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM10 8.500a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0zM21 15l-5-5L5 21",
    "Libros" to "M4 19.500A2.5 2.5 0 0 1 6.5 17H20V2H6.500A2.5 2.5 0 0 0 4 4.500v15A2.5 2.5 0 0 0 6.5 22H20v-5",
    "Juegos" to "M6 12h4M8 10v4M15 13h.01M18 11h.01M6 6h12a5 5 0 0 1 5 5v2a5 5 0 0 1-5 5c-2 0-3-2-4-2h-4c-1 0-2 2-4 2a5 5 0 0 1-5-5v-2a5 5 0 0 1 5-5z",
    "Tareas" to "M20 6L9 17l-5-5",
    "Archivos" to "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6",
    "Navegador" to "M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0zM2 12h20M12 2c3 3 4 6.5 4 10s-1 7-4 10c-3-3-4-6.5-4-10s1-7 4-10z",
    "Tienda" to "M6 2L3 6v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V6l-3-4zM3 6h18M16 10a4 4 0 0 1-8 0",
    "Banco" to "M3 5h18a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2zM1 10h22",
    "Cámara" to "M23 19a2 2 0 0 1-2 2H3a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4l2-3h6l2 3h4a2 2 0 0 1 2 2zM16 13a4 4 0 1 1-8 0 4 4 0 0 1 8 0z",
    "Mapas" to "M20 10c0 6-8 12-8 12S4 16 4 10a8 8 0 0 1 16 0zM15 10a3 3 0 1 1-6 0 3 3 0 0 1 6 0z",
    "Reloj" to "M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0zM12 6v6l4 2",
    "Ajustes" to Glyphs.TUNE,
)

/** Una silueta como la que saca Lateral de los iconos con capa monocroma. */
private fun drawing(d: String): AppIcon {
    val b = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
    val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    Canvas(b).apply { scale(8f, 8f) }.drawPath(PathParser().parsePathString(d).toPath().asAndroidPath(), pen)
    return AppIcon(b.asImageBitmap(), null, false)
}

/** Las pantallas en cada idioma. Sus capturas son las del README. */
abstract class Showcase(private val tag: String) : Screens() {
    protected fun text(id: Int, vararg args: Any) = app.getString(id, *args)

    protected fun showcase(check: (LocalDateTime) -> Unit = {}) {
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            fillCalendar()
            val now = LocalDateTime.now()
            val rain = now.truncatedTo(ChronoUnit.HOURS).plusHours(4)
            rule.runOnIdle {
                app.store.dismissHint()
                for (a in app.store.apps) a.icon = drawing(Drawings.getValue(a.key.removePrefix("p/")))
                set(app.store, "weather", Weather.Ready(Forecast(12, Sky.PARTLY, false, now, listOf(Hour(rain, Sky.RAIN, 80))), System.currentTimeMillis()))
            }
            shot("$tag-home")
            check(rain)

            val media = text(R.string.folder_named, names["Multimedia"] ?: "Multimedia")
            piece(media).performTouchInput { down(center); repeat(24) { moveBy(Offset(-30f, 0f)) }; up() }
            shot("$tag-folder")
            piece(text(R.string.all_apps)).performClick()
            shot("$tag-apps")
            rule.onNodeWithContentDescription(text(R.string.close)).performClick()
            rule.waitForIdle()

            rule.onNodeWithText("11").performScrollTo().performClick()
            shot("$tag-day")
            rule.onNodeWithText(text(R.string.open_calendar)).performClick()
            rule.waitForIdle()

            rule.runOnIdle { app.store.update { it.copy(dark = Dark.ON) } }
            shot("$tag-dark")
            rule.runOnIdle { app.store.update { it.copy(dark = Dark.OFF) } }
            piece(media).performTouchInput { longClick() }
            rule.onNodeWithText(text(R.string.arrange_dock)).assertExists()
            shot("$tag-arrange")
        }
    }
}

class SpanishTest : Showcase("es") {
    @Test fun speaksSpanish() = showcase { rain ->
        rule.onNodeWithText(if (rain.hour == 1) "Lluvia desde la 1 h" else "Lluvia desde las ${rain.hour} h").assertExists()
    }
}

@Config(qualifiers = "en-rGB-w393dp-h873dp-420dpi")
class EnglishTest : Showcase("en") {
    override val names = mapOf(
        "Teléfono" to "Phone", "Mensajes" to "Messages", "Grupos" to "Groups", "Correo" to "Mail", "Fotos" to "Photos", "Música" to "Music",
        "Vídeo" to "Video", "Pódcast" to "Podcasts", "Galería" to "Gallery", "Libros" to "Books", "Juegos" to "Games", "Tareas" to "Tasks",
        "Archivos" to "Files", "Navegador" to "Browser", "Tienda" to "Store", "Banco" to "Bank", "Cámara" to "Camera", "Mapas" to "Maps",
        "Reloj" to "Clock", "Ajustes" to "Settings", "Multimedia" to "Media", "Trabajo" to "Work", "Compras" to "Shopping",
        "Viaje" to "Trip", "Curso" to "Course", "Dentista" to "Dentist", "Cena" to "Dinner", "Pádel" to "Tennis", "Puente" to "Long weekend",
        "Cena de hoy" to "Dinner with friends", "Revisión" to "Check-up", "Oficina" to "Office",
    )

    @Test fun speaksEnglish() = showcase { rain ->
        rule.onNodeWithText("Rain from ${rain.hour}:00").assertExists()
        val today = LocalDate.now()
        rule.onNodeWithText("${today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)} ${today.dayOfMonth}").assertExists()
        rule.onNodeWithText(today.month.getDisplayName(TextStyle.FULL, Locale.UK)).assertExists()
    }

    /** Sin traducción, todo en inglés: también los meses. */
    @Test @Config(qualifiers = "fr-rFR-w393dp-h873dp-420dpi") fun otherLanguagesGetEnglish() {
        assertEquals("en", app.speech.language)
        ActivityScenario.launch(MainActivity::class.java).use {
            start()
            rule.onNodeWithText(LocalDate.now().month.getDisplayName(TextStyle.FULL, Locale.UK)).assertExists()
            rule.onAllNodesWithText("Tap to set up the weather").assertCountEquals(1)
        }
    }
}

class StringsTest {
    private fun read(folder: String): Map<String, String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$folder/strings.xml")).documentElement.childNodes
        return (0 until nodes.length).map(nodes::item).filterIsInstance<org.w3c.dom.Element>()
            .filter { it.getAttribute("translatable") != "false" }.associate { it.getAttribute("name") to it.textContent }
    }

    /** Cada idioma tiene los mismos textos, con los mismos huecos para los datos. */
    @Test fun translationsMatch() {
        val base = read("values")
        val holes = Regex("%(\\d\\$)?[ds]")
        assertTrue(base.size > 200)
        for (folder in File("src/main/res").list()!!.filter { it.startsWith("values-") && File("src/main/res/$it/strings.xml").exists() }) {
            val other = read(folder)
            assertEquals(folder, base.keys, other.keys)
            for ((k, v) in other) assertEquals("$folder: $k", holes.findAll(base.getValue(k)).map { it.value }.toSet(), holes.findAll(v).map { it.value }.toSet())
        }
    }
}
