package app.lateral.data

import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import app.lateral.R
import app.lateral.core.City
import app.lateral.core.DayEvent
import app.lateral.core.eventSpan
import app.lateral.core.parseCities
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

/** [start] es null si dura todo el día o empezó antes de hoy. */
data class Event(val title: String, val start: LocalTime?, val end: Instant)

/** Un calendario del móvil. [key] lo reconoce aunque Android le cambie el [id]. */
data class CalendarInfo(val id: Long, val key: String, val name: String, val account: String, val color: Int)

/** Los que Android tiene como visibles. Requiere READ_CALENDAR. */
fun readCalendars(context: Context): List<CalendarInfo> {
    val columns = arrayOf(
        Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE,
        Calendars.OWNER_ACCOUNT, Calendars.NAME, Calendars.CALENDAR_COLOR,
    )
    val out = ArrayList<CalendarInfo>()
    context.contentResolver.query(Calendars.CONTENT_URI, columns, "${Calendars.VISIBLE} = 1", null, null)?.use { c ->
        while (c.moveToNext()) {
            // Resumido, porque lleva correos y acaba en la copia del diseño.
            val who = (2..5).joinToString("\n") { c.getString(it).orEmpty() }
            val key = MessageDigest.getInstance("SHA-256").digest(who.encodeToByteArray()).take(8).joinToString("") { "%02x".format(it) }
            val account = c.getString(2).orEmpty()
            out += CalendarInfo(c.getLong(0), key, c.getString(1).orEmpty().ifBlank { account.ifBlank { context.getString(R.string.unnamed) } }, account, c.getInt(6) or (0xFF shl 24))
        }
    }
    return out.sortedWith(compareBy({ it.account.lowercase() }, { it.name.lowercase() }))
}

/** Eventos de hoy, de los calendarios visibles menos los de [hidden]. Requiere READ_CALENDAR. */
fun readEvents(context: Context, day: LocalDate, hidden: Set<Long>): List<Event> {
    val zone = ZoneId.systemDefault()
    val from = day.atStartOfDay(zone).toInstant()
    val to = day.plusDays(1).atStartOfDay(zone).toInstant()
    val uri = Instances.CONTENT_URI.buildUpon().let {
        ContentUris.appendId(it, from.toEpochMilli())
        ContentUris.appendId(it, to.toEpochMilli() - 1)
        it.build()
    }
    val columns = arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.CALENDAR_ID)
    val out = ArrayList<Event>()
    context.contentResolver.query(uri, columns, "${Instances.VISIBLE} = 1", null, "${Instances.BEGIN} ASC")?.use { c ->
        while (c.moveToNext()) {
            if (c.getLong(4) in hidden) continue
            val title = c.getString(0).orEmpty().ifBlank { context.getString(R.string.untitled) }
            val begin = Instant.ofEpochMilli(c.getLong(1))
            val end = Instant.ofEpochMilli(c.getLong(2))
            if (c.getInt(3) == 1) {
                // Los de todo el día vienen en UTC, y el día final no cuenta.
                val first = begin.atZone(ZoneOffset.UTC).toLocalDate()
                val last = end.atZone(ZoneOffset.UTC).toLocalDate()
                if (first <= day && last > day) out += Event(title, null, to)
            } else {
                out += Event(title, if (begin < from) null else begin.atZone(zone).toLocalTime(), end)
            }
        }
    }
    return out.distinct().sortedWith(compareBy(nullsFirst()) { it.start })
}

/** Eventos del mes y de sus vecinos, para que pasar de uno a otro no enseñe un hueco. El color es el del evento o el de su calendario. */
fun readMonths(context: Context, month: YearMonth, hidden: Set<Long>): List<DayEvent> {
    val zone = ZoneId.systemDefault()
    // Una semana de margen: la primera y la última pueden asomar a otro mes.
    val from = month.minusMonths(1).atDay(1).minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
    val to = month.plusMonths(1).atEndOfMonth().plusDays(8).atStartOfDay(zone).toInstant().toEpochMilli()
    val uri = Instances.CONTENT_URI.buildUpon().let {
        ContentUris.appendId(it, from)
        ContentUris.appendId(it, to)
        it.build()
    }
    val columns = arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.DISPLAY_COLOR, Instances.CALENDAR_ID, Instances.EVENT_ID)
    val out = ArrayList<DayEvent>()
    context.contentResolver.query(uri, columns, "${Instances.VISIBLE} = 1", null, "${Instances.BEGIN} ASC")?.use { c ->
        while (c.moveToNext()) {
            if (c.getLong(5) in hidden) continue
            val begin = Instant.ofEpochMilli(c.getLong(1))
            val allDay = c.getInt(3) == 1
            val days = eventSpan(begin, Instant.ofEpochMilli(c.getLong(2)), allDay, zone)
            out += DayEvent(
                c.getString(0).orEmpty().ifBlank { context.getString(R.string.untitled) }, c.getInt(4) or (0xFF shl 24),
                days.start, days.endInclusive, if (allDay) null else begin.atZone(zone).toLocalTime(),
                c.getLong(6), c.getLong(1), c.getLong(2),
            )
        }
    }
    // El mismo evento puede estar en dos calendarios.
    return out.distinctBy { it.copy(id = 0, begin = 0, end = 0) }
}

private fun get(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 10_000
    c.readTimeout = 10_000
    try {
        check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }
}

fun fetchForecast(city: City): String = get(
    "https://api.open-meteo.com/v1/forecast?latitude=${city.lat}&longitude=${city.lon}" +
        "&current=temperature_2m,weather_code,is_day&hourly=weather_code,precipitation_probability&forecast_days=2&timezone=auto",
)

/** [language]: en el que se quieren los nombres, como «es». */
fun fetchCities(name: String, language: String): List<Pair<City, String>> = parseCities(
    get("https://geocoding-api.open-meteo.com/v1/search?count=10&language=$language&format=json&name=" + URLEncoder.encode(name, "UTF-8")),
)
