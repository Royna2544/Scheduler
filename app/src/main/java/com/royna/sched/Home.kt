@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.royna.sched

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role as UiRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

private val firstDate = LocalDate.of(1, 1, 1)
private val lastDate = LocalDate.of(9999, 12, 31)
private val pageCount = ((lastDate.toEpochDay() - firstDate.toEpochDay() + 1) * 2).toInt()

private fun Slot.page() = ((date.toEpochDay() - firstDate.toEpochDay()) * 2 +
    if (shift == Shift.NIGHT) 1 else 0).coerceIn(0, pageCount - 1L).toInt()

private fun slotAt(page: Int) = Slot(firstDate.plusDays(page / 2L), if (page % 2 == 0) Shift.DAY else Shift.NIGHT)
private fun Shift.title() = if (this == Shift.DAY) "주간" else "야간"
private fun Slot.title() = "${date.dayOfMonth}일 ${shift.title()}"
internal fun LocalDate.weekday() = dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN)
internal fun YearMonth.monthLabel() = "${year}년 ${monthValue}월"
private fun List<Person>.assigned(slot: Slot) = filter {
    it.marks.getOrNull(slot.date.dayOfMonth - 1) == slot.shift.mark
}

@Composable
internal fun shiftSurface(shift: Shift): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .45f
    return when (shift) {
        Shift.DAY -> if (dark) Color(0xFF3E321D) else Color(0xFFFFF3D8)
        Shift.NIGHT -> if (dark) Color(0xFF302F4C) else Color(0xFFEBE8FF)
    }
}

@Composable
internal fun shiftInk(shift: Shift): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .45f
    return when (shift) {
        Shift.DAY -> if (dark) Color(0xFFFFCD70) else Color(0xFF8A5A00)
        Shift.NIGHT -> if (dark) Color(0xFFC9C0FF) else Color(0xFF6154A0)
    }
}

@Composable
internal fun HomeIcon(image: Int, description: String?, modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    Icon(painterResource(image), description, modifier, tint = color)
}

private enum class HomeTab { WORK, CALENDAR, WORKERS }

@Composable
fun HomeScreen(
    rosters: Map<YearMonth, Roster>,
    prefs: Prefs,
    onImport: () -> Unit,
    onSettings: () -> Unit,
    focusMonth: YearMonth? = null,
    onSaveDay: (LocalDate, Map<String, DayMarkChange>) -> String?,
) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }
    val live = activeSlot(now, prefs)
    val liveMonth = YearMonth.from(live.date)
    val initial = if (focusMonth == null || focusMonth == liveMonth) live else Slot(focusMonth.atDay(1), Shift.DAY)
    val pager = rememberPagerState(initialPage = initial.page()) { pageCount }
    val scope = rememberCoroutineScope()
    val selected = slotAt(pager.currentPage)
    var tab by rememberSaveable { mutableStateOf(HomeTab.WORK) }
    var workerMonth by rememberSaveable { mutableStateOf<String?>(null) }
    var workerQuery by rememberSaveable { mutableStateOf("") }
    var chosenWorker by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(prefs.myName) {
        if (chosenWorker == prefs.myName) {
            chosenWorker = null
            workerQuery = ""
        }
    }
    var editingDay by rememberSaveable { mutableStateOf<String?>(null) }
    var shownMonth by rememberSaveable { mutableStateOf(YearMonth.from(selected.date).toString()) }
    var previousLive by remember { mutableStateOf(live.page()) }
    LaunchedEffect(live) {
        if (tab == HomeTab.WORK && previousLive != live.page() && pager.currentPage == previousLive) {
            pager.scrollToPage(live.page())
        }
        previousLive = live.page()
    }
    fun goTo(slot: Slot, animate: Boolean = false) {
        tab = HomeTab.WORK
        scope.launch {
            if (animate && abs(slot.page() - pager.currentPage) == 1) pager.animateScrollToPage(slot.page())
            else pager.scrollToPage(slot.page())
        }
    }
    fun showCalendar() {
        if (tab == HomeTab.WORK) shownMonth = YearMonth.from(selected.date).toString()
        if (tab == HomeTab.WORKERS) shownMonth = workerMonth ?: shownMonth
        tab = HomeTab.CALENDAR
    }
    fun showWorkers() {
        if (tab == HomeTab.CALENDAR) workerMonth = shownMonth
        if (workerMonth == null) {
            val date = if (selected == live) now.toLocalDate() else selected.date
            workerMonth = YearMonth.from(date).toString()
        }
        tab = HomeTab.WORKERS
    }
    androidx.activity.compose.BackHandler(enabled = tab != HomeTab.WORK && editingDay == null) { tab = HomeTab.WORK }

    val dayToEdit = editingDay?.let(LocalDate::parse)
    if (dayToEdit != null) {
        val monthRoster = rosters[YearMonth.from(dayToEdit)]
        if (monthRoster != null) {
            DayRosterEditor(dayToEdit, monthRoster, prefs, onClose = { editingDay = null },
                onSave = { changes -> onSaveDay(dayToEdit, changes) })
            return
        }
        AlertDialog(onDismissRequest = { editingDay = null }, title = { Text("등록된 근무표가 없어요") },
            text = { Text("${dayToEdit.monthValue}월 근무표를 가져오면 이 날의 근무를 편집할 수 있어요.") },
            confirmButton = { TextButton(onClick = { editingDay = null; onImport() }) { Text("근무표 가져오기") } },
            dismissButton = { TextButton(onClick = { editingDay = null }) { Text("닫기") } })
    }

    Scaffold(
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 58.dp)
                    .padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("근무표", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                IconButton(onClick = onImport) { HomeIcon(R.drawable.home_import, "근무표 사진 가져오기") }
                IconButton(onClick = onSettings) { HomeIcon(R.drawable.home_settings, "설정") }
            }
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                Surface(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        HomeIcon(R.drawable.home_info, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("사진 인식에 오류가 있을 수 있어요. 중요한 일정은 원본 근무표에서 다시 확인해 주세요.",
                            modifier = Modifier.weight(1f, fill = false).widthIn(max = 540.dp),
                            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
                    }
                }
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    NavigationBarItem(selected = tab == HomeTab.WORK, onClick = { tab = HomeTab.WORK },
                        icon = { HomeIcon(R.drawable.home_people, null) }, label = { Text("근무") })
                    NavigationBarItem(selected = tab == HomeTab.CALENDAR, onClick = ::showCalendar,
                        icon = { HomeIcon(R.drawable.home_calendar, null) }, label = { Text("달력") })
                    NavigationBarItem(selected = tab == HomeTab.WORKERS, onClick = ::showWorkers,
                        icon = { HomeIcon(R.drawable.home_search, null) }, label = { Text("근무자") })
                }
            }
        }
    ) { insets ->
        if (tab == HomeTab.WORKERS) {
            WorkerSchedule(
                month = YearMonth.parse(workerMonth ?: shownMonth), today = now.toLocalDate(), rosters = rosters, prefs = prefs,
                query = workerQuery, chosenName = chosenWorker, onMonth = { workerMonth = it.toString() },
                onQuery = { workerQuery = it; chosenWorker = null },
                onChoose = { workerQuery = it.name; chosenWorker = it.name },
                onImport = onImport, modifier = Modifier.padding(insets).consumeWindowInsets(insets)
            )
        } else if (tab == HomeTab.CALENDAR) {
            val month = YearMonth.parse(shownMonth)
            HomeCalendar(month, selected.date, now.toLocalDate(), rosters, prefs,
                onMonth = { shownMonth = it.toString() }, onToday = { goTo(live) },
                onDate = { workerMonth = shownMonth; goTo(Slot(it, selected.shift)) }, onEditDay = { editingDay = it.toString() },
                onImport = onImport, modifier = Modifier.padding(insets))
        } else {
            Column(Modifier.padding(insets).fillMaxSize().verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showCalendar() }) {
                        HomeIcon(R.drawable.home_calendar, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("${selected.date.monthValue}월 ${selected.date.dayOfMonth}일 (${selected.date.weekday()})",
                            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        HomeIcon(R.drawable.home_expand, null, Modifier.size(18.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { goTo(live) }) { Text("오늘") }
                }
                val label = personalLabel(rosters, prefs, now)
                val status = personalStatus(rosters, prefs, now)
                val nextShift = nextShiftDetail(rosters, prefs, now)
                val personalShift = if ("야간" in label) Shift.NIGHT else Shift.DAY
                val hasShift = "야간" in label || "주간" in label
                val statusColor = if (hasShift) shiftSurface(personalShift) else MaterialTheme.colorScheme.surfaceVariant
                Surface(onClick = if (rosters.isEmpty()) onImport else onSettings,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(22.dp), color = statusColor, contentColor = MaterialTheme.colorScheme.onSurface) {
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(5.dp))
                            Text(status, fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
                            if (nextShift != null) {
                                Spacer(Modifier.height(6.dp))
                                Text(nextShift, style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (hasShift) HomeIcon(if (personalShift == Shift.DAY) R.drawable.home_sun else R.drawable.home_moon,
                            null, Modifier.padding(start = 8.dp).size(29.dp), shiftInk(personalShift))
                    }
                }
                CommuteWeather(commuteTimes(rosters, prefs, now), prefs.worksite, now, onSettings)
                ShiftSelector(selected.shift, { goTo(Slot(selected.date, it), true) },
                    Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 28.dp, vertical = 15.dp)
                        .widthIn(max = 380.dp).fillMaxWidth())
                HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) { index ->
                    val slot = slotAt(index)
                    val roster = rosters[YearMonth.from(slot.date)]
                    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            val before = slot.previous()
                            val after = slot.next()
                            AdjacentShift(before, true, rosters, { goTo(before, true) }, Modifier.weight(.91f).fillMaxHeight())
                            RosterCard(slot, roster, prefs, Modifier.weight(1.9f).fillMaxHeight())
                            AdjacentShift(after, false, rosters, { goTo(after, true) }, Modifier.weight(.91f).fillMaxHeight())
                        }
                        if (roster == null) {
                            val nearest = rosters.keys.minByOrNull { abs(ChronoUnit.MONTHS.between(YearMonth.from(slot.date), it)) }
                            Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                FilledTonalButton(onClick = onImport) { Text("근무표 가져오기") }
                                if (nearest != null) TextButton(onClick = { goTo(Slot(nearest.atDay(1), Shift.DAY)) }) {
                                    Text("${nearest.monthLabel()} 근무표 보기")
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun ShiftSelector(selected: Shift, choose: (Shift) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Row(modifier.clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
        .padding(3.dp).selectableGroup()) {
        for (shift in listOf(Shift.DAY, Shift.NIGHT)) {
            val current = shift == selected
            Box(Modifier.weight(1f).clip(shape)
                .background(if (current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .selectable(selected = current, role = UiRole.Tab, onClick = { choose(shift) })
                .heightIn(min = 42.dp), contentAlignment = Alignment.Center) {
                Text(shift.title(), fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                    color = if (current) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun AdjacentShift(slot: Slot, previous: Boolean, rosters: Map<YearMonth, Roster>, go: () -> Unit, modifier: Modifier) {
    val count = rosters[YearMonth.from(slot.date)]?.people?.assigned(slot)?.size
    val label = if (previous) "전 근무자" else "다음 근무자"
    val colors = MaterialTheme.colorScheme
    Surface(onClick = go, modifier = modifier, shape = RoundedCornerShape(16.dp),
        color = colors.surfaceVariant.copy(alpha = .47f), contentColor = colors.onSurface) {
        Column(Modifier.padding(horizontal = 3.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            HomeIcon(if (previous) R.drawable.home_arrow_left else R.drawable.home_arrow_right, null, Modifier.size(21.dp))
            Spacer(Modifier.height(12.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
            Text(slot.title(), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(count?.let { "${it}명" } ?: "미등록", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun RosterCard(slot: Slot, roster: Roster?, prefs: Prefs, modifier: Modifier) {
    val cardHeight = (LocalConfiguration.current.screenHeightDp * .32f).coerceIn(185f, 300f).dp
    Surface(modifier = modifier, shape = RoundedCornerShape(18.dp), color = shiftSurface(slot.shift),
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.heightIn(min = cardHeight).padding(horizontal = 12.dp, vertical = 15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HomeIcon(if (slot.shift == Shift.DAY) R.drawable.home_sun else R.drawable.home_moon, null,
                    Modifier.size(21.dp), shiftInk(slot.shift))
                Spacer(Modifier.width(5.dp))
                Text(slot.title(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))
            if (roster == null) {
                Text("이 달의 근무표가 없어요", style = MaterialTheme.typography.bodyMedium)
            } else {
                val people = roster.people.assigned(slot)
                RoleNames("직원", people.filter { it.role == Role.STAFF }, prefs)
                Spacer(Modifier.height(9.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = .17f))
                Spacer(Modifier.height(9.dp))
                RoleNames("사복", people.filter { it.role == Role.SERVICE }, prefs)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun RoleNames(label: String, people: List<Person>, prefs: Prefs) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (people.isEmpty()) Text("없음", style = MaterialTheme.typography.bodyMedium)
    people.forEach { person ->
        val displayName = person.displayName(prefs)
        FlowRow(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(displayName, Modifier.align(Alignment.CenterVertically),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (person.name == prefs.myName) {
                Text("나", Modifier.align(Alignment.CenterVertically)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .1f), CircleShape)
                    .padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun CalendarMonthPicker(month: YearMonth, registered: Set<YearMonth>, onMonth: (YearMonth) -> Unit) {
    val selectedIndex = month.monthValue - 1
    val strip = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
    LaunchedEffect(month) {
        val layout = strip.layoutInfo
        val fullyVisible = layout.visibleItemsInfo.any {
            it.index == selectedIndex && it.offset >= layout.viewportStartOffset &&
                it.offset + it.size <= layout.viewportEndOffset
        }
        if (!fullyVisible) strip.scrollToItem(selectedIndex)
    }
    LazyRow(state = strip, modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(12) { index ->
            val choice = YearMonth.of(month.year, index + 1)
            FilterChip(selected = choice == month, onClick = { onMonth(choice) }, label = {
                Column(Modifier.padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(choice.monthLabel(), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    Text(if (choice in registered) "등록됨" else "미등록", style = MaterialTheme.typography.labelSmall)
                }
            })
        }
    }
}

@Composable
private fun HomeCalendar(
    month: YearMonth, selected: LocalDate, today: LocalDate, rosters: Map<YearMonth, Roster>, prefs: Prefs,
    onMonth: (YearMonth) -> Unit, onToday: () -> Unit, onDate: (LocalDate) -> Unit,
    onEditDay: (LocalDate) -> Unit, onImport: () -> Unit, modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    val roster = rosters[month]
    val person = roster?.people?.firstOrNull { it.name == prefs.myName }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(month.monthLabel(), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            TextButton(onClick = onToday) { Text("오늘") }
            IconButton(onClick = { onMonth(month.minusMonths(1)) }, enabled = month > YearMonth.from(firstDate)) {
                HomeIcon(R.drawable.home_arrow_left, "이전 달")
            }
            IconButton(onClick = { onMonth(month.plusMonths(1)) }, enabled = month < YearMonth.from(lastDate)) {
                HomeIcon(R.drawable.home_arrow_right, "다음 달")
            }
        }
        CalendarMonthPicker(month, rosters.keys, onMonth)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf("일", "월", "화", "수", "목", "금", "토").forEach {
                Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                    color = if (it == "일") colors.error else colors.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(6.dp))
        val offset = month.atDay(1).dayOfWeek.value % 7
        val rows = (month.lengthOfMonth() + offset + 6) / 7
        repeat(rows) { week ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { column ->
                    val day = week * 7 + column - offset + 1
                    if (day !in 1..month.lengthOfMonth()) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        val date = month.atDay(day)
                        val mark = person?.marks?.getOrNull(day - 1).orEmpty()
                        val duty = dutyLabel(mark)
                        val shape = RoundedCornerShape(12.dp)
                        val selectedColor = if (date == selected) colors.secondaryContainer else Color.Transparent
                        val ink = when (mark) {
                            "○" -> shiftInk(Shift.DAY)
                            "★" -> shiftInk(Shift.NIGHT)
                            else -> colors.onSurfaceVariant
                        }
                        Column(Modifier.weight(1f).padding(1.dp).clip(shape).background(selectedColor)
                            .then(if (today == date) Modifier.border(1.dp, colors.primary, shape) else Modifier)
                            .combinedClickable(onLongClickLabel = "이 날짜의 근무 편집",
                                onLongClick = { onEditDay(date) }, onClick = { onDate(date) }).semantics {
                                contentDescription = "${month.monthValue}월 ${day}일 $duty".trimEnd()
                            }.heightIn(min = 60.dp).padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(day.toString(), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                                color = if (column == 0 && selected != date) colors.error else colors.onSurface)
                            if (duty.isNotEmpty()) {
                                Text(duty, color = ink, style = MaterialTheme.typography.labelSmall,
                                    textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
        if (roster == null) {
            Spacer(Modifier.height(14.dp))
            Text("이 달의 근무표가 없어요", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onImport) { Text("근무표 가져오기") }
        }
    }
}
