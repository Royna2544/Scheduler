package com.royna.sched

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth

private val minimumRowHeight = 50.dp

@Composable
internal fun WorkerSchedule(
    month: YearMonth, today: LocalDate, rosters: Map<YearMonth, Roster>, prefs: Prefs,
    query: String, chosenName: String?, onMonth: (YearMonth) -> Unit,
    onQuery: (String) -> Unit, onChoose: (Person) -> Unit, onImport: () -> Unit, modifier: Modifier
) {
    val roster = rosters[month]
    val focus = LocalFocusManager.current
    val matches = remember(roster, prefs, query, chosenName) {
        roster?.matchingWorkers(query, prefs, chosenName).orEmpty()
    }
    fun select(person: Person) {
        focus.clearFocus()
        onChoose(person)
    }

    Box(modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            WorkerMonth(month, rosters.keys) {
                focus.clearFocus()
                onMonth(it)
            }
            OutlinedTextField(
                value = query, onValueChange = onQuery, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                label = { Text("이름 또는 별명 검색") },
                leadingIcon = { HomeIcon(R.drawable.home_search, null) },
                trailingIcon = if (query.isEmpty()) null else {
                    { TextButton(onClick = { onQuery("") }) { Text("지우기") } }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() })
            )
            Spacer(Modifier.height(8.dp))
            when {
                roster == null -> {
                    Text("이 달의 근무표가 없어요", Modifier.padding(top = 12.dp))
                    TextButton(onClick = onImport) { Text("근무표 가져오기") }
                }
                roster.people.all { it.name == prefs.myName } ->
                    Text("이 달에는 다른 근무자가 없어요.", Modifier.padding(top = 12.dp))
                matches.isEmpty() -> Text("이 달에 일치하는 근무자가 없어요.", Modifier.padding(top = 12.dp))
                query.isBlank() -> LazyColumn {
                    items(matches, key = { it.name }) { person ->
                        ListItem(
                            headlineContent = { Text(person.displayName(prefs)) },
                            supportingContent = { Text(if (person.role == Role.STAFF) "직원" else "사복") },
                            trailingContent = { HomeIcon(R.drawable.home_arrow_right, null) },
                            modifier = Modifier.clickable { select(person) }
                        )
                        HorizontalDivider()
                    }
                }
                else -> {
                    if (chosenName == null && matches.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(matches, key = { it.name }) { person ->
                                SuggestionChip(onClick = { select(person) }, label = { Text(person.displayName(prefs)) })
                            }
                        }
                    }
                    key(month, query, chosenName, matches.size) {
                        val first = month.workerStartIndex(today, matches.size)
                        val count = month.lengthOfMonth() * matches.size
                        val results = rememberLazyListState(initialFirstVisibleItemIndex = first)
                        BoxWithConstraints(Modifier.weight(1f)) {
                            // At month end the remaining rows may not fill a viewport below today.
                            val space = (maxHeight - minimumRowHeight * (count - first)).coerceAtLeast(0.dp)
                            LazyColumn(state = results, contentPadding = PaddingValues(bottom = space)) {
                                items(count) { index ->
                                    val date = month.atDay(index / matches.size + 1)
                                    val person = matches[index % matches.size]
                                    val mark = person.marks.getOrNull(date.dayOfMonth - 1).orEmpty().trim().ifEmpty { "?" }
                                    WorkerRow(date, date == today, person.displayName(prefs), mark,
                                        rosters.workerRelations(date, person, prefs))
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkerMonth(month: YearMonth, registered: Set<YearMonth>, onMonth: (YearMonth) -> Unit) {
    val months = remember(registered) { registered.sortedDescending() }
    val previous = months.firstOrNull { it < month }
    val next = months.lastOrNull { it > month }
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Row(Modifier.clickable(enabled = months.isNotEmpty()) { expanded = true }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(month.monthLabel(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (months.isNotEmpty()) HomeIcon(R.drawable.home_expand, "등록 월 선택")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                months.forEach { choice ->
                    DropdownMenuItem(text = { Text(choice.monthLabel()) }, onClick = {
                        expanded = false
                        onMonth(choice)
                    })
                }
            }
        }
        IconButton(enabled = previous != null, onClick = { previous?.let(onMonth) }) {
            HomeIcon(R.drawable.home_arrow_left, "이전 등록 월")
        }
        IconButton(enabled = next != null, onClick = { next?.let(onMonth) }) {
            HomeIcon(R.drawable.home_arrow_right, "다음 등록 월")
        }
    }
}

@Composable
private fun WorkerRow(date: LocalDate, today: Boolean, name: String, mark: String, relations: List<String>) {
    val colors = MaterialTheme.colorScheme
    val shift = Shift.entries.find { it.mark == dutyMark(mark) }
    val ink = if (shift == null) colors.onSurfaceVariant else shiftInk(shift)
    val surface = if (shift == null) colors.surfaceContainerLow else shiftSurface(shift)
    Row(Modifier.fillMaxWidth().heightIn(min = minimumRowHeight).semantics(mergeDescendants = true) {}.padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${date.dayOfMonth}일 (${date.weekday()})", Modifier.widthIn(min = 70.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = if (today) colors.primary else colors.onSurfaceVariant,
            fontWeight = if (today) FontWeight.Bold else FontWeight.Normal)
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Column(Modifier.weight(1.25f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Surface(color = surface, contentColor = ink, shape = RoundedCornerShape(8.dp)) {
                Text(dutyLabel(mark), Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
            relations.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}
