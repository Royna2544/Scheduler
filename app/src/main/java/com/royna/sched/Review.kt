package com.royna.sched

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import org.json.JSONArray

private data class ReviewRow(val person: Person, val sourceRow: Int?)
private val reviewRowsSaver = Saver<SnapshotStateList<ReviewRow>, String>(
    save = { rows ->
        JSONArray().apply {
            rows.forEach { row ->
                put(JSONArray().put(row.sourceRow ?: -1).put(row.person.name)
                    .put(row.person.role.name).put(JSONArray(row.person.marks)))
            }
        }.toString()
    },
    restore = { saved ->
        val records = JSONArray(saved)
        mutableStateListOf<ReviewRow>().apply {
            for (i in 0 until records.length()) {
                val row = records.getJSONArray(i)
                val marks = row.getJSONArray(3)
                add(ReviewRow(Person(row.getString(1), Role.valueOf(row.getString(2)),
                    List(marks.length()) { marks.getString(it) }), row.getInt(0).takeIf { it >= 0 }))
            }
        }
    }
)
private fun ReviewRow.at(day: Int) = person.marks.getOrNull(day - 1)?.takeIf { it.isNotBlank() } ?: "?"
private fun markLabel(mark: String) = when (mark) {
    "○" -> "○ 주간"
    "★" -> "★ 야간"
    "비" -> "비번"
    "휴" -> "휴무"
    "?" -> "미확인"
    else -> mark
}

@Composable
fun ReviewScreen(scan: ScanResult, uri: Uri, rosters: Map<YearMonth, Roster>, onSave: (Roster) -> Unit,
                 onBack: () -> Unit, onAdjust: (() -> Unit)? = null) {
    var monthValue by rememberSaveable(uri.toString()) { mutableStateOf(scan.roster.month.toString()) }
    val month = YearMonth.parse(monthValue)
    val rows = rememberSaveable(uri.toString(), saver = reviewRowsSaver) { mutableStateListOf<ReviewRow>().apply {
        addAll(scan.roster.people.mapIndexed { i, person -> ReviewRow(person, i) })
    } }
    val days = month.lengthOfMonth()
    val draft = Roster(month, rows.map { row -> row.person.copy(marks = List(days) { row.at(it + 1) }) })
    val warnings = remember(draft, scan) { scan.validationIssues(draft) }
    val unknownCount = draft.people.sumOf { it.marks.count { mark -> mark == "?" } }
    val cellsWithIssues = remember(draft) {
        (1..days).flatMap { d -> rows.indices.filter { rows[it].at(d) == "?" }.map { it to d } }
    }
    val previous = rosters[month]
    val changes = remember(draft, previous) { if (previous == null) emptyList() else rosterChanges(previous, draft) }
    var day by rememberSaveable { mutableIntStateOf(1) }
    val currentDay = day.coerceIn(1, days)
    var editCell by rememberSaveable { mutableStateOf<Pair<Int, Int>?>(null) }
    var editPerson by rememberSaveable { mutableStateOf<Int?>(null) }
    var checkMonth by rememberSaveable { mutableStateOf(false) }
    var reviewedMonth by rememberSaveable { mutableStateOf(!scan.yearMissing && !scan.monthMissing) }
    var showSource by remember { mutableStateOf(false) }
    var validationExpanded by rememberSaveable { mutableStateOf(true) }
    var showChanges by remember { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var askToSave by rememberSaveable { mutableStateOf(false) }
    var adjustConfirm by remember { mutableStateOf(false) }
    val dayStrip = rememberLazyListState()
    LaunchedEffect(currentDay) { dayStrip.animateScrollToItem((currentDay - 2).coerceAtLeast(0)) }
    val duplicateNames = rows.map { it.person.name.trim() }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    val missingNames = rows.any { it.person.name.isBlank() || it.person.name.matches(Regex("이름 확인 [0-9]+")) }
    val canSave = rows.isNotEmpty() && !missingNames && duplicateNames.isEmpty() && reviewedMonth
    val edited = month != scan.roster.month || rows.map { it.person } != scan.roster.people
    fun requestSave() {
        when {
            !reviewedMonth -> checkMonth = true
            rows.isEmpty() -> editPerson = 0
            missingNames || duplicateNames.isNotEmpty() -> editPerson = rows.indexOfFirst {
                val name = it.person.name.trim()
                name.isEmpty() || name.matches(Regex("이름 확인 [0-9]+")) || name in duplicateNames
            }
            unknownCount > 0 || warnings.isNotEmpty() || previous != null -> confirm = true
            else -> onSave(draft)
        }
    }
    // The imported roster is pending until applied, including immediately after a successful scan.
    val leave = { askToSave = true }
    BackHandler(onBack = leave)
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = leave) { Text("뒤로") }
            Text("근무표 검토", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(enabled = canSave, onClick = ::requestSave) { Text("적용") }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${month.year}년 ${month.monthValue}월", style = MaterialTheme.typography.titleLarge)
                                Text("직원 ${rows.count { it.person.role == Role.STAFF }}명 · 사복 ${rows.count { it.person.role == Role.SERVICE }}명")
                            }
                            TextButton(onClick = { checkMonth = true }) { Text("연월 확인") }
                        }
                        if (!reviewedMonth) Text("사진에서 연월을 확인한 뒤 적용해 주세요.", color = MaterialTheme.colorScheme.error)
                        if (missingNames) Text("읽지 못한 이름을 눌러 실제 이름을 입력해 주세요.", color = MaterialTheme.colorScheme.error)
                        if (duplicateNames.isNotEmpty()) Text("이름이 겹쳐요. 이름을 눌러 소속 또는 구분자를 붙여 주세요. " +
                            duplicateNames.joinToString(), color = MaterialTheme.colorScheme.error)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { showSource = true }) { Text("원본 보기") }
                            if (onAdjust != null) TextButton(onClick = { if (edited) adjustConfirm = true else onAdjust() }) { Text("사진 영역 조정") }
                        }
                        if (unknownCount > 0) {
                            TextButton(onClick = {
                                val cell = cellsWithIssues.firstOrNull { it.second >= currentDay } ?: cellsWithIssues.first()
                                day = cell.second
                                editCell = cell
                            }) { Text("미확인 ${unknownCount}칸 검토", color = MaterialTheme.colorScheme.error) }
                        }
                        if (previous != null) TextButton(onClick = { showChanges = true }) { Text("기존 근무표와 다른 항목 ${changes.size}건") }
                    }
                }
            }
            item {
                TextButton(onClick = { validationExpanded = !validationExpanded }, modifier = Modifier.fillMaxWidth()) {
                    Text("검증 결과 ${warnings.size}건", modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall)
                    Text(if (validationExpanded) "접기" else "펼치기")
                }
            }
            if (validationExpanded) {
                if (warnings.isEmpty()) item {
                    Text("현재 입력한 근무표에서 검증 오류를 찾지 못했어요.", style = MaterialTheme.typography.bodyMedium)
                }
                items(warnings) { Text(it, style = MaterialTheme.typography.bodyMedium) }
                if (scan.issues.isNotEmpty()) {
                    item { Text("사진 판독 안내 ${scan.issues.size}건", style = MaterialTheme.typography.labelLarge) }
                    items(scan.issues.distinct()) { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            item {
                LazyRow(state = dayStrip, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items((1..days).toList()) { d ->
                        val weekday = month.atDay(d).dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.KOREAN)
                        FilterChip(selected = d == currentDay, onClick = { day = d }, label = { Text("${d}일 $weekday") })
                    }
                }
            }
            itemsIndexed(rows) { index, row ->
                val mark = row.at(currentDay)
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { editPerson = index }, modifier = Modifier.weight(1f)) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(if (row.person.role == Role.STAFF) "직원" else "사복", style = MaterialTheme.typography.labelSmall)
                                Text(row.person.name.ifBlank { "이름 입력" }, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                        OutlinedButton(onClick = { editCell = index to currentDay }) {
                            Text(markLabel(mark), color = if (mark == "?") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            item { TextButton(onClick = { editPerson = rows.size }) { Text("근무자 추가") } }
        }
    }
    if (checkMonth) MonthReviewDialog(month, onClose = { checkMonth = false }) { selected ->
        monthValue = selected.toString(); reviewedMonth = true; day = day.coerceAtMost(selected.lengthOfMonth()); checkMonth = false
    }
    editCell?.let { (r, d) ->
        val row = rows.getOrNull(r)
        if (row != null) {
            val bounds = row.sourceRow?.let { scan.cellRects.getOrNull(it)?.getOrNull(d - 1) }
            CellReviewDialog(row.person.name, d, row.at(d), scan.source, bounds, onClose = { editCell = null }) { newValue ->
                val marks = row.person.marks.toMutableList()
                while (marks.size < d) marks.add("?")
                marks[d - 1] = newValue
                rows[r] = row.copy(person = row.person.copy(marks = marks)); editCell = null
            }
        }
    }
    editPerson?.let { index ->
        val existing = rows.getOrNull(index)
        PersonReviewDialog(existing?.person, onClose = { editPerson = null },
            onDelete = { if (existing != null) rows.removeAt(index); editPerson = null }) { name, role ->
            if (existing == null) rows.add(ReviewRow(Person(name, role, List(days) { "?" }), null))
            else rows[index] = existing.copy(person = existing.person.copy(name = name, role = role))
            editPerson = null
        }
    }
    if (showSource) SourceDialog(scan.source) { showSource = false }
    if (showChanges) ReviewListDialog("근무표 변경 내용", changes.ifEmpty { listOf("같은 달에 저장한 근무표와 일치해요.") }) { showChanges = false }
    if (adjustConfirm) AlertDialog(onDismissRequest = { adjustConfirm = false }, title = { Text("사진을 다시 읽을까요?") },
        text = { Text("새 영역으로 다시 읽으면 방금 검토한 수정 내용이 새 판독 결과로 바뀌어요.") },
        confirmButton = { TextButton(onClick = { adjustConfirm = false; onAdjust?.invoke() }) { Text("영역 조정") } },
        dismissButton = { TextButton(onClick = { adjustConfirm = false }) { Text("계속 검토") } })
    if (askToSave) UnsavedChangesDialog(
        onSave = { askToSave = false; requestSave() },
        onDiscard = { askToSave = false; onBack() },
        onContinue = { askToSave = false },
    )
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("${month.monthValue}월 근무표를 적용할까요?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (previous != null) Text("저장된 근무표가 바뀌어요. 변경 ${changes.size}건")
                if (unknownCount > 0) Text("미확인 ${unknownCount}칸은 '?'로 저장되며 출근 알림과 캘린더 일정에서 빠져요.")
                if (warnings.isNotEmpty()) Text("날짜·인원 검증에서 확인할 항목이 ${warnings.size}건 남아 있어요.")
            }
        }, confirmButton = { TextButton(onClick = { confirm = false; onSave(draft) }) { Text("적용") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("계속 검토") } })
}

private fun rosterChanges(before: Roster, after: Roster): List<String> = buildList {
    val oldRows = before.people.associateBy { it.name }
    val newNames = after.people.map { it.name }.toSet()
    before.people.filter { it.name !in newNames }.forEach { add("${it.name} · 근무자 삭제") }
    after.people.forEach { person ->
        val old = oldRows[person.name]
        if (old == null) add("${person.name} · 근무자 추가")
        else {
            if (old.role != person.role) add("${person.name} · 소속 변경")
            person.marks.forEachIndexed { index, mark ->
                val prev = old.marks.getOrNull(index) ?: "?"
                if (prev != mark) add("${index + 1}일 ${person.name} · ${markLabel(prev)} → ${markLabel(mark)}")
            }
        }
    }
}

@Composable
private fun MonthReviewDialog(month: YearMonth, onClose: () -> Unit, onConfirm: (YearMonth) -> Unit) {
    var y by rememberSaveable { mutableStateOf(month.year.toString()) }
    var m by rememberSaveable { mutableStateOf(month.monthValue.toString()) }
    val year = y.toIntOrNull()
    val mm = m.toIntOrNull()
    val ok = year != null && year in 1000..9999 && mm != null && mm in 1..12
    ReviewEditorDialog("연월 확인", y != month.year.toString() || m != month.monthValue.toString(),
        ok, onClose, onSave = { if (ok) onConfirm(YearMonth.of(year, mm)) }, saveLabel = "확인") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(y, { if (it.length <= 4 && it.all(Char::isDigit)) y = it }, label = { Text("연도") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1.3f))
            OutlinedTextField(m, { if (it.length <= 2 && it.all(Char::isDigit)) m = it }, label = { Text("월") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun CellReviewDialog(name: String, day: Int, original: String, source: Bitmap, bounds: Rect?,
                             onClose: () -> Unit, onSave: (String) -> Unit) {
    var selected by rememberSaveable(name, day) { mutableStateOf(original) }
    val crop = remember(source, bounds) {
        bounds?.let {
            val rect = Rect(it)
            if (rect.intersect(0, 0, source.width, source.height) && !rect.isEmpty)
                Bitmap.createBitmap(source, rect.left, rect.top, rect.width(), rect.height()).asImageBitmap() else null
        }
    }
    ReviewEditorDialog("${day}일 · $name", selected.trim() != original, selected.isNotBlank(),
        onClose, onSave = { onSave(selected.trim()) }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (crop != null) {
                Text("사진 속 원본", style = MaterialTheme.typography.labelMedium)
                Image(crop, "근무 셀 원본", modifier = Modifier.fillMaxWidth().height(72.dp), contentScale = ContentScale.Fit)
            }
            listOf(listOf("○", "★", "비", "휴"), listOf("연차", "출장", "보상", "독휴")).forEach { group ->
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    group.forEach { mark -> FilterChip(selected == mark, { selected = mark }, label = { Text(
                        when (mark) { "○" -> "주간"; "★" -> "야간"; else -> markLabel(mark) }) }) }
                }
            }
            OutlinedTextField(selected, { selected = it }, label = { Text("근무 기호 또는 원문") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PersonReviewDialog(person: Person?, onClose: () -> Unit, onDelete: () -> Unit, onSave: (String, Role) -> Unit) {
    var name by rememberSaveable { mutableStateOf(person?.name.orEmpty()) }
    var role by rememberSaveable { mutableStateOf(person?.role ?: Role.STAFF) }
    var deleting by remember { mutableStateOf(false) }
    val changed = name.trim() != person?.name.orEmpty() || role != (person?.role ?: Role.STAFF)
    ReviewEditorDialog(if (person == null) "근무자 추가" else "근무자 수정", changed, name.isNotBlank(),
        onClose, onSave = { onSave(name.trim(), role) }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("이름") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(role == Role.STAFF, { role = Role.STAFF }, label = { Text("직원") })
                FilterChip(role == Role.SERVICE, { role = Role.SERVICE }, label = { Text("사복") })
            }
            if (person != null) TextButton(onClick = { deleting = true }) { Text("이 근무자 행 삭제", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("근무자 행 삭제") },
        text = { Text("${person?.name}의 이번 달 근무 칸이 모두 삭제돼요.") },
        confirmButton = { TextButton(onClick = onDelete) { Text("삭제") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("취소") } })
}

@Composable
private fun ReviewEditorDialog(
    title: String,
    changed: Boolean,
    canSave: Boolean,
    onClose: () -> Unit,
    onSave: () -> Unit,
    saveLabel: String = "저장",
    content: @Composable () -> Unit,
) {
    var askToSave by rememberSaveable { mutableStateOf(false) }
    val close = { if (changed) askToSave = true else onClose() }
    if (askToSave) {
        UnsavedChangesDialog(onSave = onSave, onDiscard = onClose, onContinue = { askToSave = false },
            saveEnabled = canSave)
    } else {
        AlertDialog(onDismissRequest = close, title = { Text(title) }, text = content,
            confirmButton = { TextButton(enabled = canSave, onClick = onSave) { Text(saveLabel) } },
            dismissButton = { TextButton(onClick = close) { Text("취소") } })
    }
}

@Composable
private fun ReviewListDialog(title: String, messages: List<String>, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(title) }, text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(messages) { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }, confirmButton = { TextButton(onClick = onClose) { Text("닫기") } })
}

@Composable
private fun SourceDialog(bitmap: Bitmap, onClose: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var tx by remember { mutableFloatStateOf(0f) }
    var ty by remember { mutableFloatStateOf(0f) }
    Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("근무표 원본", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { scale = 1f; tx = 0f; ty = 0f }) { Text("맞춤") }
                TextButton(onClick = onClose) { Text("닫기") }
            }
            Box(Modifier.fillMaxSize().clipToBounds().background(Color.DarkGray).pointerInput(bitmap) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 12f)
                    val factor = newScale / scale
                    tx = ((tx - centroid.x + size.width / 2f) * factor + centroid.x - size.width / 2f + pan.x)
                        .coerceIn(-size.width * (newScale - 1) / 2f, size.width * (newScale - 1) / 2f)
                    ty = ((ty - centroid.y + size.height / 2f) * factor + centroid.y - size.height / 2f + pan.y)
                        .coerceIn(-size.height * (newScale - 1) / 2f, size.height * (newScale - 1) / 2f)
                    scale = newScale
                }
            }) {
                Image(bitmap.asImageBitmap(), "근무표 원본", modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = tx; translationY = ty
                }, contentScale = ContentScale.Fit)
            }
        }
    }
}
