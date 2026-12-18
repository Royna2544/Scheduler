package com.royna.sched

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

enum class Role { STAFF, SERVICE }
enum class Shift(val mark: String) { DAY("○"), NIGHT("★") }

data class Person(val name: String, val role: Role, val marks: List<String>)
data class Roster(val month: YearMonth, val people: List<Person>)

data class DayMarkChange(val original: String, val revised: String)

fun dutyLabel(mark: String) = when (mark) {
    "○" -> "주간"
    "★" -> "야간"
    "비" -> "비번"
    "휴" -> "휴무"
    "?" -> "미확인"
    else -> mark
}

fun dutyMark(label: String) = when (val value = label.trim()) {
    "주간" -> "○"
    "야간" -> "★"
    "비번" -> "비"
    "휴무" -> "휴"
    "미확인" -> "?"
    else -> value
}

fun Roster.withDayChanges(date: LocalDate, changes: Map<String, DayMarkChange>): Roster {
    require(YearMonth.from(date) == month) { "편집할 날짜와 근무표의 월이 달라요." }
    val index = date.dayOfMonth - 1
    val names = people.map { it.name }.toSet()
    require(names.containsAll(changes.keys)) { "근무자 명단이 바뀌었어요. 다시 열어 확인해 주세요." }
    return copy(people = people.map { person ->
        val change = changes[person.name] ?: return@map person
        require(change.revised.isNotBlank()) { "근무를 입력해 주세요." }
        val current = person.marks.getOrNull(index)
        require(current == change.original || current == change.revised) {
            "${person.name}의 근무가 바뀌었어요. 다시 열어 확인해 주세요."
        }
        person.copy(marks = person.marks.toMutableList().also { it[index] = change.revised })
    })
}

fun staffDisplayName(original: String, saved: String?): String {
    val display = saved?.trim().orEmpty()
    return if (display.isEmpty() || display == original) original else "$display ($original)"
}

fun Person.displayName(prefs: Prefs) =
    staffDisplayName(name, prefs.titles[name].takeIf { role == Role.STAFF })

fun Roster.matchingWorkers(query: String, prefs: Prefs, chosenName: String? = null): List<Person> {
    val term = query.filterNot(Char::isWhitespace)
    return people.filter { person ->
        when {
            person.name == prefs.myName -> false
            chosenName != null -> person.name == chosenName
            term.isEmpty() -> true
            else -> person.displayName(prefs).filterNot(Char::isWhitespace).contains(term, ignoreCase = true)
        }
    }
}

internal fun YearMonth.workerStartIndex(today: LocalDate, workersPerDay: Int): Int =
    if (this == YearMonth.from(today)) (today.dayOfMonth - 1) * workersPerDay else 0

data class Prefs(
    val myName: String = "",
    val dayStart: LocalTime = LocalTime.of(8, 30),
    val nightStart: LocalTime = LocalTime.of(17, 30),
    val dayAlarmMinutes: Int? = null,
    val nightAlarmMinutes: Int? = null,
    val calendarId: Long? = null,
    val titleTemplate: String = "[아성전자] {근무}근무",
    val titles: Map<String, String> = emptyMap(),
    val worksite: Worksite? = null
)

data class Worksite(val latitude: Double, val longitude: Double) {
    init {
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    }
}

data class Slot(val date: LocalDate, val shift: Shift) {
    fun next() = if (shift == Shift.DAY) Slot(date, Shift.NIGHT) else Slot(date.plusDays(1), Shift.DAY)
    fun previous() = if (shift == Shift.NIGHT) Slot(date, Shift.DAY) else Slot(date.minusDays(1), Shift.NIGHT)
    fun start(p: Prefs): LocalDateTime = date.atTime(if (shift == Shift.DAY) p.dayStart else p.nightStart)
    fun end(p: Prefs): LocalDateTime = next().start(p)
}

fun activeSlot(now: LocalDateTime, p: Prefs): Slot {
    val date = now.toLocalDate()
    val time = now.toLocalTime()
    return when {
        time < p.dayStart -> Slot(date.minusDays(1), Shift.NIGHT)
        time < p.nightStart -> Slot(date, Shift.DAY)
        else -> Slot(date, Shift.NIGHT)
    }
}

private fun Map<YearMonth, Roster>.myMark(date: LocalDate, name: String): String? =
    get(YearMonth.from(date))?.people?.find { it.name == name }?.marks?.getOrNull(date.dayOfMonth - 1)

fun Map<YearMonth, Roster>.workerRelations(date: LocalDate, person: Person, prefs: Prefs): List<String> {
    if (prefs.myName.isBlank() || person.name == prefs.myName) return emptyList()
    val mark = person.marks.getOrNull(date.dayOfMonth - 1) ?: return emptyList()
    val shift = Shift.entries.find { it.mark == dutyMark(mark) } ?: return emptyList()
    val slot = Slot(date, shift)
    fun working(at: Slot) = myMark(at.date, prefs.myName)?.let(::dutyMark) == at.shift.mark

    return buildList {
        if (working(slot)) add("함께 근무")
        if (working(slot.previous())) {
            add(if (shift == Shift.DAY) "전날 내 야간 후 교대" else "내 주간 후 교대")
        }
        if (working(slot.next())) {
            add(if (shift == Shift.DAY) "내 야간과 교대" else "다음 날 내 주간과 교대")
        }
    }
}

private fun nextPersonalSlot(rosters: Map<YearMonth, Roster>, p: Prefs, now: LocalDateTime): Slot? {
    var slot = activeSlot(now, p).next()
    while (true) {
        val mark = rosters.myMark(slot.date, p.myName) ?: return null
        if (mark.isBlank() || mark == "?") return null
        if (mark == slot.shift.mark) return slot
        slot = slot.next()
    }
}

data class Commute(val label: String, val time: LocalDateTime)

fun commuteTimes(rosters: Map<YearMonth, Roster>, prefs: Prefs, now: LocalDateTime): List<Commute> {
    if (prefs.myName.isBlank()) return emptyList()
    val current = activeSlot(now, prefs)
    val working = rosters.myMark(current.date, prefs.myName) == current.shift.mark
    val next = nextPersonalSlot(rosters, prefs, now)
    return buildList {
        if (working) add(Commute("퇴근", current.end(prefs)))
        if (next != null) {
            add(Commute("다음 출근", next.start(prefs)))
            if (!working) add(Commute("퇴근", next.end(prefs)))
        }
    }
}

private val nextShiftDateFormat = DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN)

fun nextShiftDetail(rosters: Map<YearMonth, Roster>, p: Prefs, now: LocalDateTime): String? {
    if (p.myName.isBlank()) return null
    val next = nextPersonalSlot(rosters, p, now) ?: return null
    val days = ChronoUnit.DAYS.between(now.toLocalDate(), next.date)
    if (days <= 0) return null
    val shift = if (next.shift == Shift.DAY) "주간" else "야간"
    return "다음 근무: ${next.date.format(nextShiftDateFormat)} $shift · ${days}일 남음"
}

private fun remaining(now: LocalDateTime, until: LocalDateTime): String {
    val duration = Duration.between(now, until)
    val minutes = (duration.seconds / 60 + if (duration.seconds % 60 != 0L || duration.nano != 0) 1 else 0).coerceAtLeast(0)
    val days = minutes / 1440
    val hours = minutes % 1440 / 60
    val remainder = minutes % 60
    return buildList {
        if (days > 0) add("${days}일")
        if (hours > 0) add("${hours}시간")
        if (remainder > 0 && days == 0L) add("${remainder}분")
        if (isEmpty()) add("0분")
    }.joinToString(" ")
}

fun personalStatus(rosters: Map<YearMonth, Roster>, p: Prefs, now: LocalDateTime): String {
    if (rosters.isEmpty()) return "근무표를 가져와 주세요"
    if (p.myName.isBlank()) return "내 이름을 선택해 주세요"
    val slot = activeSlot(now, p)
    if (rosters.myMark(slot.date, p.myName) == slot.shift.mark)
        return "퇴근까지 ${remaining(now, slot.end(p))}"
    val upcoming = nextPersonalSlot(rosters, p, now)
    if (upcoming != null) return "${remaining(now, upcoming.start(p))} 뒤 출근"
    return when (val mark = rosters.myMark(now.toLocalDate(), p.myName)) {
        "비" -> "오늘은 비번"
        "휴" -> "오늘은 휴무"
        null -> "내 근무표가 없어요"
        "", "?" -> "근무표 확인 필요"
        "○", "★" -> "예정된 근무가 없어요"
        else -> "오늘은 ${mark}"
    }
}

fun personalLabel(rosters: Map<YearMonth, Roster>, p: Prefs, now: LocalDateTime): String {
    val slot = activeSlot(now, p)
    val current = rosters.myMark(slot.date, p.myName)
    if (current == slot.shift.mark) return "내 근무 · " + if (slot.shift == Shift.DAY) "주간" else "야간"
    val today = rosters.myMark(now.toLocalDate(), p.myName)
    when (today) {
        "비" -> return "내 근무 · 오늘 비번"
        "휴" -> return "내 근무 · 오늘 휴무"
    }
    if (!today.isNullOrBlank() && today !in listOf("○","★","?")) return "내 근무 · 오늘 ${today}"
    val next = nextPersonalSlot(rosters, p, now) ?: return "내 근무"
    return "내 근무 · " + if (next.shift == Shift.DAY) "주간" else "야간"
}
