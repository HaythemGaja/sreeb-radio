package com.mizan.sreebradio

import java.net.URLEncoder
import kotlin.math.roundToInt

/** Weather from Open-Meteo (free, no key, no account). Temperatures arrive
 *  in °C; the UI always shows both °F and °C, primary unit from Settings. */
data class HourForecast(val time: String, val tempC: Double, val code: Int, val precipPct: Int)
data class DayForecast(val date: String, val hiC: Double, val loC: Double,
                       val code: Int, val precipPct: Int)
data class WeatherData(
    val place: String, val tempC: Double, val code: Int, val isDay: Boolean,
    val hours: List<HourForecast>, val days: List<DayForecast>, val fetchedAt: Long,
)

object Weather {
    fun cToF(c: Double): Double = c * 9.0 / 5.0 + 32.0
    /** "34°F / 1°C" or "1°C / 34°F" depending on the primary unit. */
    fun bothUnits(tempC: Double, primaryF: Boolean): String {
        val f = "${cToF(tempC).roundToInt()}°F"
        val c = "${tempC.roundToInt()}°C"
        return if (primaryF) "$f / $c" else "$c / $f"
    }
    fun condition(code: Int): String = when (code) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55, 56, 57 -> "Drizzle"
        61, 63, 65, 66, 67, 80, 81, 82 -> "Rain"
        71, 73, 75, 77, 85, 86 -> "Snow"
        95, 96, 99 -> "Thunderstorm"
        else -> "—"
    }
    enum class Icon { SUN, MOON, PARTLY, CLOUD, FOG, RAIN, SNOW, STORM }
    fun icon(code: Int, isDay: Boolean): Icon = when (code) {
        0, 1 -> if (isDay) Icon.SUN else Icon.MOON
        2 -> Icon.PARTLY
        3 -> Icon.CLOUD
        45, 48 -> Icon.FOG
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> Icon.RAIN
        71, 73, 75, 77, 85, 86 -> Icon.SNOW
        95, 96, 99 -> Icon.STORM
        else -> Icon.CLOUD
    }
    /** Known coordinates for his default places; anything else is geocoded. */
    fun knownCoords(place: String): Pair<Double, Double>? = when {
        place.startsWith("Bloomington") -> 39.1653 to -86.5264
        place.startsWith("Indianapolis") -> 39.7684 to -86.1581
        place.startsWith("Tripoli") -> 32.8966 to 13.1938
        place.startsWith("Benghazi") -> 32.1195 to 20.0868
        else -> null
    }
    fun geocodeUrl(place: String): String {
        val name = place.substringBefore(',').trim()
        return "https://geocoding-api.open-meteo.com/v1/search?name=" +
            URLEncoder.encode(name, "UTF-8") + "&count=1&language=en&format=json"
    }
    fun forecastUrl(lat: Double, lon: Double): String =
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,weather_code,is_day" +
            "&hourly=temperature_2m,precipitation_probability,weather_code" +
            "&daily=temperature_2m_max,temperature_2m_min,weather_code," +
            "precipitation_probability_max&forecast_days=2&timezone=auto"
}

object WeatherJson {
    private fun numAfter(json: String, key: String, from: Int = 0): Double? {
        val i = json.indexOf("\"$key\"", from); if (i < 0) return null
        val colon = json.indexOf(':', i); if (colon < 0) return null
        val m = Regex("-?\\d+(\\.\\d+)?").find(json, colon) ?: return null
        return m.value.toDoubleOrNull()
    }
    private fun numArray(json: String, key: String): List<Double> {
        val i = json.indexOf("\"$key\""); if (i < 0) return emptyList()
        val open = json.indexOf('[', i); val close = json.indexOf(']', open)
        if (open < 0 || close < 0) return emptyList()
        return Regex("-?\\d+(\\.\\d+)?").findAll(json.substring(open, close))
            .mapNotNull { it.value.toDoubleOrNull() }.toList()
    }
    private fun strArray(json: String, key: String): List<String> {
        val i = json.indexOf("\"$key\""); if (i < 0) return emptyList()
        val open = json.indexOf('[', i); val close = json.indexOf(']', open)
        if (open < 0 || close < 0) return emptyList()
        return Regex("\"([^\"]+)\"").findAll(json.substring(open, close))
            .map { it.groupValues[1] }.toList()
    }
    fun parseGeocode(json: String): Pair<Double, Double>? {
        val lat = numAfter(json, "latitude") ?: return null
        val lon = numAfter(json, "longitude") ?: return null
        return lat to lon
    }
    /** [nowHour] = current local hour label prefix "yyyy-MM-ddTHH" to slice next hours. */
    fun parseForecast(json: String, place: String, fetchedAt: Long,
                      nowHour: String = ""): WeatherData? {
        val curAt = json.indexOf("\"current\"")
        val temp = numAfter(json, "temperature_2m", curAt.coerceAtLeast(0)) ?: return null
        val code = numAfter(json, "weather_code", curAt.coerceAtLeast(0))?.toInt() ?: 0
        val isDay = (numAfter(json, "is_day", curAt.coerceAtLeast(0))?.toInt() ?: 1) == 1
        val hourlyAt = json.indexOf("\"hourly\"").coerceAtLeast(0)
        val dailyAt = json.indexOf("\"daily\"", hourlyAt).let { if (it < 0) json.length else it }
        val hourlyJson = json.substring(hourlyAt, dailyAt)
        val dailyJson = json.substring(dailyAt)
        val times = strArray(hourlyJson, "time")
        val temps = numArray(hourlyJson, "temperature_2m")
        val codes = numArray(hourlyJson, "weather_code")
        val precip = numArray(hourlyJson, "precipitation_probability")
        val hourCount = minOf(times.size, temps.size)
        var start = times.indexOfFirst { it.startsWith(nowHour) }
        if (start < 0) start = 0
        val hours = (start until minOf(start + 6, hourCount)).map { i ->
            HourForecast(times[i], temps[i],
                codes.getOrNull(i)?.toInt() ?: code,
                precip.getOrNull(i)?.toInt() ?: 0)
        }
        val dates = strArray(dailyJson, "time")
        val hi = numArray(dailyJson, "temperature_2m_max")
        val lo = numArray(dailyJson, "temperature_2m_min")
        val dPrecip = numArray(dailyJson, "precipitation_probability_max")
        val dCodes = numArray(dailyJson, "weather_code")
        val days = hi.indices.take(2).map { i ->
            DayForecast(dates.getOrElse(i) { "" }, hi[i], lo.getOrElse(i) { hi[i] },
                dCodes.getOrElse(i) { code }.toInt(), dPrecip.getOrElse(i) { 0.0 }.toInt())
        }
        return WeatherData(place, temp, code, isDay, hours, days, fetchedAt)
    }
}
