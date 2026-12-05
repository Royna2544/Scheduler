package com.royna.sched

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun CommuteWeather(commutes: List<Commute>, site: Worksite?, now: LocalDateTime, onSettings: () -> Unit) {
    if (commutes.isEmpty()) return
    if (site == null) {
        TextButton(onClick = onSettings, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text("출퇴근 날씨 · 근무지 설정")
        }
        return
    }

    val context = LocalContext.current
    val store = remember(context) { Store(context) }
    val zone = ZoneId.systemDefault()
    val instant = now.atZone(zone).toInstant()
    val samples = commutes.map { forecastHour(it.time.atZone(zone).toInstant()) }
    val canFetch = samples.any { inForecastWindow(it, instant) }
    var forecast by remember(site) { mutableStateOf<HourlyForecast?>(null) }
    var failed by remember(site) { mutableStateOf(false) }
    var retry by remember(site) { mutableIntStateOf(0) }
    LaunchedEffect(site, canFetch, retry) {
        if (!canFetch) return@LaunchedEffect
        failed = false
        forecast = withContext(Dispatchers.IO) { store.cachedForecast(site) }
        while (true) {
            if (forecast?.usable(Instant.now(), forecastFreshness) != true) {
                try {
                    forecast = withContext(Dispatchers.IO) { store.fetchForecast(site) }
                    failed = false
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                }
            }
            val nextLoad = if (failed) Duration.ofMinutes(15) else {
                Duration.between(Instant.now(), forecast!!.fetched.plus(forecastFreshness))
            }
            delay(nextLoad.toMillis().coerceAtLeast(1_000))
        }
    }
    // Home's clock updates once a minute. A just-downloaded result can be newer than that tick.
    val clock = Instant.now()
    val available = forecast?.takeIf { it.usable(clock, forecastMaxAge) }
    val links = LocalUriHandler.current
    Surface(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("출퇴근 날씨", style = MaterialTheme.typography.titleSmall)
            commutes.forEachIndexed { i, commute ->
                val hour = samples[i]
                val report = when {
                    !inForecastWindow(hour, instant) -> "예보 범위 밖"
                    available?.hours?.get(hour) != null -> available.hours.getValue(hour).summary()
                    failed -> "예보를 불러올 수 없음"
                    available != null -> "예보 미제공"
                    else -> "예보 불러오는 중…"
                }
                Text("${commute.label} · ${commuteTimeLabel(commute.time, now.toLocalDate())}  $report",
                    style = MaterialTheme.typography.bodyMedium)
            }
            if (canFetch && (available != null || failed)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (available != null) {
                        val updatedAt = LocalDateTime.ofInstant(available.fetched, zone)
                        val credit = if (failed || !available.usable(clock, forecastFreshness)) {
                            "Open-Meteo · ${updatedAt.monthValue}/${updatedAt.dayOfMonth} ${"%02d:%02d".format(updatedAt.hour, updatedAt.minute)} 저장 예보"
                        } else "Open-Meteo"
                        Text(credit, Modifier.clickable { links.openUri("https://open-meteo.com/") },
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (failed) Text("다시 시도", Modifier.clickable { retry++ },
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
