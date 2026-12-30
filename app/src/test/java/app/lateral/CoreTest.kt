package app.lateral

import app.lateral.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.YearMonth
import java.util.Locale

class CoreTest {
    private val all = DockItem(ALL_APPS_ID, DockKind.ALL)
    private val folder = DockItem("f", DockKind.FOLDER, name = "Social", color = 2, apps = listOf("a", "b"))
    private val full = Layout(
        dock = listOf(DockItem("t", DockKind.APP, "a"), folder, all),
        home = listOf(AppRow("r", listOf("a", "b")), BuiltInWidget("w", BuiltIn.MONTH), SystemWidget("s", 7, 120, wide = true)),
        dockLeft = true, city = City("Ávila", 40.65, -4.69),
        autoCity = true, weatherApp = "b", audioApps = listOf("b", "a"), hidden = setOf("a"), hiddenCalendars = setOf("c1"), appsGrid = true, ground = -16777216, appsPerRow = 4, folderPerRow = 3, dark = Dark.AUTO, originalIcons = true, dots = false,
    )

    @Test fun jsonRoundTrip() = assertEquals(full, Layout.fromJson(full.toJson()))
    @Test fun shortcutKeys() {
        val key = pinKey("org.navegador", "https://x.es/a#b%23")
        assertEquals("org.navegador", key.substringBefore('/'))
        assertTrue(isPin(key)); assertFalse('#' in key); assertFalse(isPin("org.navegador/.Inicio"))
        assertNotEquals(pinKey("p", "a#b"), pinKey("p", "a%23b"))
    }
    @Test fun allAppsCannotBeRemoved() = assertEquals(full, full.removeDock(ALL_APPS_ID))
    @Test fun allAppsComesBackIfMissing() =
        assertEquals(listOf("f", ALL_APPS_ID), Layout.fromJson(Layout(dock = listOf(folder)).toJson()).dock.map { it.id })
    @Test fun allAppsIsAlwaysLast() {
        assertEquals(listOf("f", "t", ALL_APPS_ID), full.orderDock(listOf(ALL_APPS_ID, "f", "t")).dock.map { it.id })
        assertEquals(listOf("t", "f", ALL_APPS_ID), full.removeDock("f").restoreDock("f").dock.map { it.id })
        assertEquals(ALL_APPS_ID, full.addDockApp("n", "z").dock.last().id)
        val pink = full.putDock(all.copy(color = -5))
        assertEquals(-5, Layout.fromJson(pink.toJson()).dock.last().color)
    }

    /** Un diseño guardado por la versión 0.1 se abre igual. */
    @Test fun readsVersionOne() {
        val old = """{"v":1,"dock":[{"id":"all","kind":"ALL","name":"","color":0,"apps":[]},{"id":"f","kind":"FOLDER","name":"Social","color":2,"apps":["a"]}],
            "dockOut":[],"home":[{"id":"w","type":"MONTH"},{"id":"s","type":"widget","widgetId":7,"height":120}],"dockLeft":false,"city":{"name":"Ávila","lat":40.65,"lon":-4.69}}"""
        val l = Layout.fromJson(old)
        assertEquals(listOf("f", ALL_APPS_ID), l.dock.map { it.id })
        assertEquals(listOf(BuiltInWidget("w", BuiltIn.MONTH), SystemWidget("s", 7, 120)), l.home)
        assertEquals("Ávila", l.city?.name)
        assertFalse(l.autoCity); assertTrue(l.hidden.isEmpty()); assertEquals(0, l.ground)
        assertEquals(3, l.appsPerRow); assertEquals(2, l.folderPerRow); assertEquals(Dark.OFF, l.dark)
    }

    private fun day(n: Int) = LocalDate.of(2026, 12, n)

    @Test fun eventsKnowTheirDays() {
        val madrid = ZoneId.of("Europe/Madrid")
        fun days(a: String, b: String, all: Boolean = false) = eventSpan(Instant.parse(a), Instant.parse(b), all, madrid)
        assertEquals(day(29)..day(29), days("2026-12-29T09:30:00Z", "2026-12-29T10:30:00Z"))
        assertEquals("medianoche justa no cuenta", day(29)..day(29), days("2026-12-29T20:00:00Z", "2026-12-29T23:00:00Z"))
        assertEquals("día local, no UTC", day(30)..day(30), days("2026-12-29T23:30:00Z", "2026-12-30T00:30:00Z"))
        assertEquals(day(24)..day(25), days("2026-12-24T00:00:00Z", "2026-12-26T00:00:00Z", all = true))
        assertEquals("sin duración", day(5)..day(5), days("2026-12-05T10:00:00Z", "2026-12-05T10:00:00Z"))
    }

    @Test fun aDayTellsItsEvents() {
        val madrid = ZoneId.of("Europe/Madrid")
        fun ms(d: Int, h: Int) = day(d).atTime(h, 0).atZone(madrid).toInstant().toEpochMilli()
        fun timed(name: String, a: Int, h: Int, b: Int, k: Int) = DayEvent(name, 1, day(a), day(b), LocalTime.of(h, 0), 5, ms(a, h), ms(b, k))
        val party = timed("fiesta", 9, 23, 10, 2)
        val padel = timed("pádel", 10, 19, 10, 20)
        val trip = DayEvent("viaje", 1, day(9), day(17), null)
        val list = listOf(padel, timed("médico", 10, 9, 10, 9), trip, party, timed("otro día", 12, 9, 12, 10))
        assertEquals(listOf("viaje", "fiesta", "médico", "pádel"), eventsOn(list, day(10)).map { it.title })
        assertEquals(When.Hours(LocalTime.of(19, 0), LocalTime.of(20, 0)), whenOf(padel, day(10), madrid))
        assertEquals("sin duración", When.Hours(LocalTime.of(9, 0), null), whenOf(list[1], day(10), madrid))
        assertEquals(When.Starts(LocalTime.of(23, 0)), whenOf(party, day(9), madrid))
        assertEquals(When.Ends(LocalTime.of(2, 0)), whenOf(party, day(10), madrid))
        assertEquals(When.Days(day(9), day(17)), whenOf(trip, day(10), madrid))
        assertEquals("en medio", When.AllDay, whenOf(party.copy(last = day(11)), day(10), madrid))
        assertEquals(When.AllDay, whenOf(trip.copy(last = day(9)), day(9), madrid))
    }

    @Test fun newEventsGetASensibleTime() {
        assertEquals(day(29).atTime(18, 0), newEventTime(day(29), day(29).atTime(17, 20)))
        assertEquals("sin pasar a mañana", day(29).atTime(23, 0), newEventTime(day(29), day(29).atTime(23, 40)))
        assertEquals(day(30).atTime(9, 0), newEventTime(day(30), day(29).atTime(17, 20)))
    }

    @Test fun longEventsBecomeLines() {
        fun event(name: String, color: Int, a: Int, b: Int) = DayEvent(name, color, day(a), day(b), null)
        val events = listOf(event("corto", 9, 8, 8), event("viaje", 1, 9, 17), event("curso", 2, 10, 11), event("feria", 3, 12, 13), event("fuera", 4, 21, 22))
        // La semana del 7: el viaje sigue en la siguiente; la feria aprovecha el carril que deja el curso.
        assertEquals(
            listOf(
                Bar(1, day(9), day(13), 0, starts = true, ends = false),
                Bar(2, day(10), day(11), 1, starts = true, ends = true),
                Bar(3, day(12), day(13), 1, starts = true, ends = true),
            ),
            weekBars(events, day(7), day(13)),
        )
        assertEquals(listOf(Bar(1, day(14), day(17), 0, starts = false, ends = true)), weekBars(events, day(14), day(20)))
        assertTrue(weekBars(events, day(28), day(31)).isEmpty())
    }

    @Test fun calendarRemembersItsMode() {
        val week = full.setWeek("w", true)
        assertTrue((week.home[1] as BuiltInWidget).week)
        assertEquals(week, Layout.fromJson(week.toJson()))
    }

    @Test fun removedFolderKeepsItsApps() {
        val out = full.removeDock("f")
        assertFalse(out.dock.contains(folder))
        assertTrue(out.restoreDock("f").dock.contains(folder))
    }

    @Test fun uninstallCleansEverything() {
        val l = full.forget { it == "a" }
        assertEquals(listOf("f", ALL_APPS_ID), l.dock.map { it.id })
        assertEquals(listOf("b"), l.dock[0].apps)
        assertEquals(AppRow("r", listOf("b")), l.home[0])
        assertTrue(l.hidden.isEmpty()); assertEquals("b", l.weatherApp); assertEquals(listOf("b"), l.audioApps); assertNull(l.forget { it == "b" }.weatherApp)
        assertEquals(2, l.forget { it == "b" }.home.size)
    }

    @Test fun homeRowsFillUpToThree() {
        var l = Layout()
        listOf("a", "b", "c", "d").forEachIndexed { i, a -> l = l.addHomeApp("r$i", a) }
        assertEquals(listOf(listOf("a", "b", "c"), listOf("d")), l.home.map { (it as AppRow).apps })
    }

    @Test fun swipes() {
        assertEquals(Swipe.DRAG, swipeAction(0f, opens = true, inward = true))
        assertEquals(Swipe.IGNORE, swipeAction(0f, opens = true, inward = false))
        assertEquals(Swipe.IGNORE, swipeAction(0f, opens = false, inward = true))
        assertEquals(Swipe.SWITCH, swipeAction(1f, opens = true, inward = true))
        assertEquals(Swipe.DRAG, swipeAction(1f, opens = false, inward = false))
        assertTrue(settlesOpen(0f, .1f, 2f)); assertFalse(settlesOpen(1f, .9f, -2f))
        assertFalse(settlesOpen(0f, .2f, 0f)); assertTrue(settlesOpen(1f, .8f, 0f))
    }

    @Test fun reorderPassesHalfNeighbour() {
        val o = listOf("a", "b", "c")
        assertEquals(Reordered(o, 49f, 0f), reorder(o, "a", 49f) { 100f })
        assertEquals(Reordered(listOf("b", "a", "c"), -49f, 100f), reorder(o, "a", 51f) { 100f })
        assertEquals(listOf("c", "a", "b"), reorder(o, "c", -500f) { 100f }.order)
        assertEquals(listOf("b", "c", "a"), reorder(o, "a", 500f) { 100f }.order)
    }

    @Test fun searchIgnoresAccentsAndRanks() {
        val apps = listOf("Amazon Music", "Música", "Mi música", "Reloj")
        assertEquals(listOf("Música", "Amazon Music", "Mi música"), searchApps(apps, "mus") { it })
        assertEquals(listOf("Álbum", "Banco", "Zara"), sortApps(listOf("Zara", "Banco", "Álbum"), Locale("es")) { it })
        assertEquals("A", letterOf("Álbum")); assertEquals("#", letterOf("1Password"))
    }

    @Test fun linksAreToldFromText() {
        assertEquals("https://ejemplo.es/A?b=1", linkIn(" HTTPS://ejemplo.es/A?b=1\n"))
        assertEquals("tel:600000000", linkIn("tel:600000000"))
        for (t in listOf("receta: tortilla", "http", "tel: mañana", "WIFI:S:casa;T:WPA;P:x;;", "intent://x#Intent;end", "")) assertNull(t, linkIn(t))
    }

    @Test fun moonPhases() {
        fun near(a: Float, b: Float) = kotlin.math.abs(a - b).let { minOf(it, 1 - it) } < .03f
        // Los eclipses de sol son en luna nueva y los de luna, en llena.
        for (t in listOf("2024-04-08T18:21:00Z", "2026-08-12T17:46:00Z", "2027-08-02T10:07:00Z")) assertTrue(t, near(0f, moonPhase(Instant.parse(t))))
        for (t in listOf("2025-03-14T06:55:00Z", "2025-09-07T18:09:00Z")) assertTrue(t, near(.5f, moonPhase(Instant.parse(t))))
        assertTrue(near(.25f, moonPhase(Instant.parse("2024-04-15T19:13:00Z"))))
    }

    @Test fun wifiCodes() {
        assertEquals(Wifi("Casa", "clave1234", Lock.WPA, false), wifiIn("WIFI:T:WPA;S:Casa;P:clave1234;;"))
        // En otro orden, con signos escapados, dos puntos en la clave y oculta.
        assertEquals(Wifi("Bar; Pepe", "a:b\\c;d,e", Lock.WPA3, true), wifiIn("wifi:S:Bar\\; Pepe;P:a:b\\\\c\\;d\\,e;H:true;T:SAE;;"))
        assertEquals(Wifi("Plaza", "", Lock.OPEN, false), wifiIn("WIFI:S:Plaza;T:nopass;P:;;"))
        assertEquals(Lock.WPA, wifiIn("WIFI:S:Casa;P:clave1234")!!.lock)
        assertEquals(Lock.OTHER, wifiIn("WIFI:S:Vieja;T:WEP;P:12345;;")!!.lock)
        for (t in listOf("WIFI:T:WPA;P:clave1234;;", "WIFI gratis", "https://wifi.es", "")) assertNull(t, wifiIn(t))
    }

    @Test fun december2026StartsOnTuesday() {
        val c = monthCells(YearMonth.of(2026, 12), DayOfWeek.MONDAY)
        assertEquals(listOf(null, 1), c.take(2)); assertEquals(32, c.size)
        assertEquals(2, monthCells(YearMonth.of(2026, 12), DayOfWeek.SUNDAY).count { it == null })
    }

    private fun sample(code: Int, hours: List<Pair<Int, Int>>) = """{"current":{"time":"2026-12-29T14:15","temperature_2m":11.6,"weather_code":$code,"is_day":1},
        "hourly":{"time":[${hours.indices.joinToString { "\"2026-12-29T%02d:00\"".format(14 + it) }}],
        "weather_code":[${hours.joinToString { "${it.first}" }}],"precipitation_probability":[${hours.joinToString { "${it.second}" }}]}}"""

    @Test fun weatherHeadlines() {
        val later = parseForecast(sample(3, listOf(3 to 0, 3 to 10, 61 to 20, 3 to 10, 61 to 80)))
        assertEquals(12, later.temp)
        assertEquals(Outlook(Turn.STARTS, Sky.RAIN, 18), outlook(later))
        assertEquals(Outlook(Turn.STOPS, Sky.RAIN, 16), outlook(parseForecast(sample(61, listOf(61 to 90, 61 to 90, 3 to 5)))))
        val wet = parseForecast(sample(95, listOf(95 to 90, 95 to 90)))
        assertEquals(Outlook(Turn.AFTERNOON, Sky.STORM), outlook(wet))
        assertEquals(Outlook(Turn.HOURS, Sky.STORM), outlook(wet, wet.at.withHour(9)))
        assertEquals(Outlook(Turn.NONE, Sky.CLEAR), outlook(parseForecast(sample(0, listOf(0 to 0, 0 to 0)))))
    }

    @Test fun cities() {
        assertEquals("Castilla y León, España", parseCities("""{"results":[{"name":"Ávila","latitude":40.6,"longitude":-4.7,"admin1":"Castilla y León","country":"España"}]}""")[0].second)
        assertTrue(parseCities("""{"generationtime_ms":0.5}""").isEmpty())
    }
}
