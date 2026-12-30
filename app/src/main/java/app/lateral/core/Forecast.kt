package app.lateral.core

import org.json.JSONObject
import java.time.LocalDateTime

enum class Sky { CLEAR, PARTLY, CLOUDY, FOG, RAIN, SNOW, STORM }

data class Hour(val time: LocalDateTime, val sky: Sky, val rainChance: Int)
data class Forecast(val temp: Int, val sky: Sky, val night: Boolean, val at: LocalDateTime, val hours: List<Hour>)

/** Códigos WMO, tal como los da Open-Meteo. */
fun skyOf(code: Int): Sky = when (code) {
    0, 1 -> Sky.CLEAR
    2 -> Sky.PARTLY
    3 -> Sky.CLOUDY
    45, 48 -> Sky.FOG
    in 51..67, in 80..82 -> Sky.RAIN
    in 71..77, 85, 86 -> Sky.SNOW
    in 95..99 -> Sky.STORM
    else -> Sky.CLOUDY
}

private val Sky.wet get() = this == Sky.RAIN || this == Sky.SNOW || this == Sky.STORM
private val Hour.wet get() = sky.wet && rainChance >= 40

fun parseForecast(json: String): Forecast {
    val o = JSONObject(json)
    val now = o.getJSONObject("current")
    val h = o.getJSONObject("hourly")
    val times = h.getJSONArray("time")
    val codes = h.getJSONArray("weather_code")
    val chance = h.getJSONArray("precipitation_probability")
    return Forecast(
        temp = Math.round(now.getDouble("temperature_2m")).toInt(),
        sky = skyOf(now.getInt("weather_code")),
        night = now.optInt("is_day", 1) == 0,
        at = LocalDateTime.parse(now.getString("time")),
        hours = (0 until times.length()).map { Hour(LocalDateTime.parse(times.getString(it)), skyOf(codes.optInt(it, 3)), chance.optInt(it, 0)) },
    )
}

fun parseCities(json: String): List<Pair<City, String>> =
    JSONObject(json).optJSONArray("results")?.objects().orEmpty().map {
        val place = listOf(it.optString("admin1"), it.optString("country")).filter(String::isNotEmpty).distinct().joinToString(", ")
        City(it.getString("name"), it.getDouble("latitude"), it.getDouble("longitude")) to place
    }

enum class Turn { NONE, STARTS, STOPS, AFTERNOON, HOURS }

/** Lo próximo que cambia: a qué hora empieza o para [sky], o que sigue así. */
data class Outlook(val turn: Turn, val sky: Sky, val hour: Int = 0)

/** Mira doce horas. */
fun outlook(f: Forecast, now: LocalDateTime = f.at): Outlook {
    val next = f.hours.filter { it.time > now && it.time <= now.plusHours(12) }
    if (f.sky.wet) {
        val dry = next.firstOrNull { !it.wet } ?: return Outlook(if (now.hour in 12..17) Turn.AFTERNOON else Turn.HOURS, f.sky)
        return Outlook(Turn.STOPS, f.sky, dry.time.hour)
    }
    next.firstOrNull { it.wet }?.let { return Outlook(Turn.STARTS, it.sky, it.time.hour) }
    return Outlook(Turn.NONE, f.sky)
}
