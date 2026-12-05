package com.royna.sched

import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

internal const val FORECAST_DAYS = 16
internal val forecastFreshness: Duration = Duration.ofHours(1)
internal val forecastMaxAge: Duration = Duration.ofHours(24)

internal data class WeatherHour(val code: Int?, val celsius: Double?, val precipitation: Int?) {
    fun summary(): String {
        val condition = when (code) {
            0 -> "맑음"
            1 -> "대체로 맑음"
            2 -> "구름 조금"
            3 -> "흐림"
            45 -> "안개"
            48 -> "착빙 안개"
            51, 53, 55 -> "이슬비"
            56, 57 -> "어는 이슬비"
            61 -> "약한 비"
            63 -> "비"
            65 -> "강한 비"
            66, 67 -> "어는 비"
            71 -> "약한 눈"
            73 -> "눈"
            75 -> "강한 눈"
            77 -> "싸락눈"
            80, 81, 82 -> "소나기"
            85, 86 -> "소낙눈"
            95 -> "뇌우"
            96, 99 -> "우박 동반 뇌우"
            else -> null
        }
        if (condition == null && celsius == null && precipitation == null) return "예보 미제공"
        return listOf(condition ?: "날씨 미제공",
            celsius?.let { "${it.roundToInt()}°C" } ?: "기온 미제공",
            precipitation?.let { "☂️ $it%" } ?: "강수확률 미제공").joinToString("  ")
    }
}

internal data class HourlyForecast(val fetched: Instant, val hours: Map<Instant, WeatherHour>) {
    fun usable(now: Instant, maxAge: Duration): Boolean {
        val age = Duration.between(fetched, now)
        return !age.isNegative && age < maxAge
    }
}

internal fun forecastHour(instant: Instant): Instant {
    // Open-Meteo's rain probability at 09:00 covers the hour ending at 09:00.
    val hour = instant.truncatedTo(ChronoUnit.HOURS)
    return if (hour == instant) hour else hour.plus(1, ChronoUnit.HOURS)
}

internal fun inForecastWindow(hour: Instant, now: Instant): Boolean {
    val start = now.atOffset(ZoneOffset.UTC).toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC)
    return hour >= start && hour < start.plus(FORECAST_DAYS.toLong(), ChronoUnit.DAYS)
}

internal fun commuteTimeLabel(time: LocalDateTime, today: LocalDate): String {
    val date = when (time.toLocalDate()) {
        today -> "오늘"
        today.plusDays(1) -> "내일"
        else -> "${time.monthValue}월 ${time.dayOfMonth}일"
    }
    return if (time.minute == 0) "$date ${time.hour}시" else "$date ${time.hour}시 ${time.minute}분"
}

private fun decodeForecast(data: JSONObject): HourlyForecast {
    val hourly = data.getJSONObject("hourly")
    val times = hourly.getJSONArray("time")
    val codes = hourly.getJSONArray("weather_code")
    val temperatures = hourly.getJSONArray("temperature_2m")
    val probabilities = hourly.getJSONArray("precipitation_probability")
    require(times.length() > 0 && listOf(codes, temperatures, probabilities).all { it.length() == times.length() })
    fun JSONArray.number(i: Int) = (opt(i) as? Number)?.toDouble()?.takeIf { it.isFinite() }
    return HourlyForecast(Instant.ofEpochSecond(data.getLong("fetched")), buildMap {
        for (i in 0 until times.length()) {
            put(Instant.ofEpochSecond(times.getLong(i)), WeatherHour(codes.number(i)?.toInt(), temperatures.number(i),
                probabilities.number(i)?.takeIf { it in 0.0..100.0 }?.roundToInt()))
        }
    })
}

internal fun Store.cachedForecast(site: Worksite): HourlyForecast? =
    readWeather(site)?.let { runCatching { decodeForecast(JSONObject(it)) }.getOrNull() }

internal fun Store.fetchForecast(site: Worksite): HourlyForecast {
    val url = URL("https://api.open-meteo.com/v1/forecast?latitude=${site.latitude}&longitude=${site.longitude}" +
        "&hourly=temperature_2m,precipitation_probability,weather_code&forecast_days=$FORECAST_DAYS" +
        "&timezone=GMT&timeformat=unixtime&temperature_unit=celsius")
    val connection = url.openConnection() as HttpURLConnection
    val hourly = try {
        connection.connectTimeout = 8_000
        connection.readTimeout = 12_000
        connection.setRequestProperty("Accept", "application/json")
        if (connection.responseCode !in 200..299) throw java.io.IOException("HTTP ${connection.responseCode}")
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()).getJSONObject("hourly") }
    } finally {
        connection.disconnect()
    }
    val data = JSONObject().put("fetched", Instant.now().epochSecond).put("hourly", hourly)
    return decodeForecast(data).also { saveWeather(site, data.toString()) }
}
