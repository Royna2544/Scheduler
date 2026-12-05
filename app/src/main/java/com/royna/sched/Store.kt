package com.royna.sched

import android.content.Context
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import org.json.JSONArray
import org.json.JSONObject

class Store(context: Context) {
    private val db = context.applicationContext.getSharedPreferences("scheduler_v1", Context.MODE_PRIVATE)

    fun loadPrefs() = Prefs(
        myName = db.getString("myName", "").orEmpty(),
        dayStart = LocalTime.ofSecondOfDay(db.getInt("daySecond", 30600).toLong()),
        nightStart = LocalTime.ofSecondOfDay(db.getInt("nightSecond", 63000).toLong()),
        dayAlarmMinutes = db.getInt("dayAlarm", -1).takeIf { it >= 0 },
        nightAlarmMinutes = db.getInt("nightAlarm", -1).takeIf { it >= 0 },
        calendarId = if (db.contains("calendarId")) db.getLong("calendarId", -1) else null,
        titleTemplate = db.getString("titleTemplate", Prefs().titleTemplate) ?: Prefs().titleTemplate,
        titles = db.getString("staffTitles", null)?.let { encoded ->
            val entries = JSONObject(encoded)
            entries.keys().asSequence().associateWith { name -> entries.getString(name) }
        }.orEmpty(),
        worksite = db.getString("worksite", null)?.let { value ->
            runCatching {
                val coordinates = JSONArray(value)
                Worksite(coordinates.getDouble(0), coordinates.getDouble(1))
            }.getOrNull()
        }
    )

    fun savePrefs(p: Prefs) = synchronized(db) {
        require(p.dayStart < p.nightStart) { "주간 시작이 야간 시작보다 빨라야 해요." }
        db.edit().apply {
            putString("myName", p.myName.trim())
            putInt("daySecond", p.dayStart.toSecondOfDay())
            putInt("nightSecond", p.nightStart.toSecondOfDay())
            putInt("dayAlarm", p.dayAlarmMinutes ?: -1)
            putInt("nightAlarm", p.nightAlarmMinutes ?: -1)
            if (p.calendarId == null) remove("calendarId") else putLong("calendarId", p.calendarId)
            putString("titleTemplate", p.titleTemplate)
            putString("staffTitles", JSONObject(p.titles).toString())
            val encoded = p.worksite?.encoded()
            if (encoded != db.getString("worksite", null)) {
                remove("hourlyForecast")
                putString("worksite", encoded)
            }
        }.apply()
    }

    private fun Worksite.encoded() = JSONArray().put(latitude).put(longitude).toString()

    internal fun readWeather(site: Worksite): String? = synchronized(db) {
        if (site.encoded() == db.getString("worksite", null)) db.getString("hourlyForecast", null) else null
    }

    internal fun saveWeather(site: Worksite, encoded: String) = synchronized(db) {
        if (site.encoded() == db.getString("worksite", null)) db.edit().putString("hourlyForecast", encoded).apply()
    }

    fun saveRoster(roster: Roster) {
        require(roster.people.isNotEmpty()) { "근무자가 한 명 이상 필요해요." }
        require(roster.people.all { it.name.isNotBlank() && it.marks.size == roster.month.lengthOfMonth() }) {
            "이름과 월별 날짜 수를 확인해 주세요."
        }
        require(roster.people.distinctBy { it.name.trim() }.size == roster.people.size) { "이름이 같은 행을 구분해 주세요." }
        val rows = JSONArray()
        roster.people.forEach { p ->
            rows.put(JSONObject().put("name", p.name.trim()).put("role", p.role.name).put("marks", JSONArray(p.marks)))
        }
        synchronized(db) {
            db.edit().putString("roster:${roster.month}", rows.toString()).apply()
        }
    }

    fun saveDay(date: LocalDate, changes: Map<String, DayMarkChange>) = synchronized(db) {
        val month = YearMonth.from(date)
        val roster = loadRosters()[month] ?: error("이 달의 근무표가 없어요.")
        saveRoster(roster.withDayChanges(date, changes))
    }

    fun loadRosters(): Map<YearMonth, Roster> = buildMap {
        db.all.forEach { (key, value) ->
            if (key.startsWith("roster:") && value is String) {
                val month = YearMonth.parse(key.removePrefix("roster:"))
                val rows = JSONArray(value)
                val people = (0 until rows.length()).map { i ->
                    val row = rows.getJSONObject(i)
                    val marks = row.getJSONArray("marks")
                    Person(row.getString("name"), Role.valueOf(row.getString("role")), (0 until marks.length()).map { marks.getString(it) })
                }
                put(month, Roster(month, people))
            }
        }
    }
}
