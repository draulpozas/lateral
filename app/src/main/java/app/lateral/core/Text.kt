package app.lateral.core

import java.text.Collator
import java.text.Normalizer
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

private val marks = Regex("\\p{Mn}+")
fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase(Locale.ROOT).trim()

/** Busca sin tildes. Primero lo que empieza por el texto, luego otra palabra, luego cualquier parte. */
fun <T> searchApps(apps: List<T>, query: String, label: (T) -> String): List<T> {
    val q = plain(query)
    if (q.isEmpty()) return apps
    return apps.mapNotNull { app ->
        val l = plain(label(app))
        val rank = when { l.startsWith(q) -> 0; l.contains(" $q") -> 1; l.contains(q) -> 2; else -> return@mapNotNull null }
        app to rank
    }.sortedBy { it.second }.map { it.first }
}

private val links = setOf("http", "https", "tel", "mailto", "geo", "sms", "smsto")

/** El texto, si es una dirección que se puede abrir tal cual. Muchos QR traen el esquema en mayúsculas, y Android las distingue. */
fun linkIn(text: String): String? {
    val t = text.trim()
    val scheme = t.substringBefore(':', "").lowercase(Locale.ROOT)
    return if (scheme in links && t.none { it.isWhitespace() }) scheme + t.substring(scheme.length) else null
}

enum class Lock { OPEN, WPA, WPA3, OTHER }

data class Wifi(val name: String, val password: String, val lock: Lock, val hidden: Boolean)

/** La red de un QR de wifi, como WIFI:T:WPA;S:nombre;P:clave;; con \ delante de los signos que no separan. */
fun wifiIn(text: String): Wifi? {
    val t = text.trim()
    if (!t.startsWith("WIFI:", ignoreCase = true)) return null
    val fields = HashMap<String, String>()
    val part = StringBuilder()
    var key: String? = null
    var i = 5
    while (i < t.length) {
        val c = t[i++]
        when {
            c == '\\' && i < t.length -> part.append(t[i++])
            c == ':' && key == null -> { key = part.toString().uppercase(Locale.ROOT); part.clear() }
            c == ';' -> { key?.let { fields.putIfAbsent(it, part.toString()) }; key = null; part.clear() }
            else -> part.append(c)
        }
    }
    key?.let { fields.putIfAbsent(it, part.toString()) }
    val name = fields["S"]?.takeIf { it.isNotEmpty() } ?: return null
    val password = fields["P"].orEmpty()
    val lock = when (fields["T"].orEmpty().uppercase(Locale.ROOT)) {
        "WPA", "WPA2", "WPA/WPA2" -> Lock.WPA
        "SAE", "WPA3" -> Lock.WPA3
        "NOPASS" -> Lock.OPEN
        "" -> if (password.isEmpty()) Lock.OPEN else Lock.WPA
        else -> Lock.OTHER
    }
    return Wifi(name, password, lock, fields["H"].equals("true", ignoreCase = true))
}

fun letterOf(label: String): String {
    val c = plain(label).firstOrNull() ?: return "#"
    return if (c.isLetter()) c.uppercase() else "#"
}

fun <T> sortApps(apps: List<T>, locale: Locale = Locale.getDefault(), label: (T) -> String): List<T> {
    val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
    return apps.sortedWith { a, b -> collator.compare(label(a), label(b)) }
}

/** Celdas del mes: null son los huecos antes del día 1. */
fun monthCells(month: YearMonth, first: DayOfWeek): List<Int?> {
    val blanks = (month.atDay(1).dayOfWeek.value - first.value + 7) % 7
    return List(blanks) { null } + (1..month.lengthOfMonth()).toList()
}

fun weekOrder(first: DayOfWeek): List<DayOfWeek> = (0L..6L).map { first.plus(it) }

/**
 * Un evento en el calendario, con su primer y su último día, los dos incluidos. [start] es null si dura todo el día.
 * [id], [begin] y [end] son los de Android, para poder abrirlo: uno que se repite tiene el mismo [id] todas las veces.
 */
data class DayEvent(
    val title: String, val color: Int, val first: LocalDate, val last: LocalDate, val start: LocalTime?,
    val id: Long = 0, val begin: Long = 0, val end: Long = 0,
) {
    /** Abarca varios días. */
    val long get() = first != last
    operator fun contains(day: LocalDate) = day in first..last
}

/** Los eventos de [day]: primero lo que dura todo el día o viene de antes; luego, por hora. */
fun eventsOn(events: List<DayEvent>, day: LocalDate): List<DayEvent> =
    events.filter { day in it }.sortedWith(compareBy(nullsFirst()) { e -> e.start?.takeIf { e.first == day } })

/** Cuándo es un evento, visto desde uno de sus días. */
sealed interface When {
    data object AllDay : When
    data class Days(val first: LocalDate, val last: LocalDate) : When
    data class Hours(val from: LocalTime, val to: LocalTime?) : When
    data class Starts(val at: LocalTime) : When
    data class Ends(val at: LocalTime) : When
}

fun whenOf(e: DayEvent, day: LocalDate, zone: ZoneId): When {
    if (e.start == null) return if (e.long) When.Days(e.first, e.last) else When.AllDay
    val end = Instant.ofEpochMilli(e.end).atZone(zone).toLocalTime()
    return when {
        !e.long -> When.Hours(e.start, end.takeIf { e.end > e.begin })
        day == e.first -> When.Starts(e.start)
        day == e.last -> When.Ends(end)
        else -> When.AllDay
    }
}

/** La hora que se propone para un evento nuevo: hoy, la siguiente en punto; otro día, las nueve. */
fun newEventTime(day: LocalDate, now: LocalDateTime): LocalDateTime =
    day.atTime(if (day == now.toLocalDate()) minOf(now.hour + 1, 23) else 9, 0)

/** Primer y último día de un evento. El instante final no cuenta; los de todo el día vienen en UTC. */
fun eventSpan(begin: Instant, end: Instant, allDay: Boolean, zone: ZoneId): ClosedRange<LocalDate> {
    val z = if (allDay) ZoneOffset.UTC else zone
    return begin.atZone(z).toLocalDate()..maxOf(begin, end.minusMillis(1)).atZone(z).toLocalDate()
}

/** Tramo de un evento largo dentro de una semana. [from] y [to] son días; [starts] y [ends], si empieza o acaba ahí de verdad. */
data class Bar(val color: Int, val from: LocalDate, val to: LocalDate, val lane: Int, val starts: Boolean, val ends: Boolean) {
    operator fun contains(day: LocalDate) = day in from..to
}

/** Las líneas de los eventos de varios días entre [from] y [to], cada una en un carril libre de principio a fin. */
fun weekBars(events: List<DayEvent>, from: LocalDate, to: LocalDate): List<Bar> {
    val busy = ArrayList<LocalDate>()
    return events.filter { it.long && it.first <= to && it.last >= from }
        .sortedWith(compareBy<DayEvent> { it.first }.thenByDescending { it.last })
        .map { e ->
            val a = maxOf(e.first, from)
            val b = minOf(e.last, to)
            var lane = busy.indexOfFirst { it < a }
            if (lane < 0) { lane = busy.size; busy += b } else busy[lane] = b
            Bar(e.color, a, b, lane, e.first >= from, e.last <= to)
        }
}
