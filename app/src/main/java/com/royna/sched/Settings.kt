package com.royna.sched

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter

@Composable
fun SettingsScreen(prefs: Prefs, rosters: Map<YearMonth, Roster>, onSave: (Prefs) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(prefs.myName) }
    var dayTime by rememberSaveable { mutableIntStateOf(prefs.dayStart.toSecondOfDay() / 60) }
    var nightTime by rememberSaveable { mutableIntStateOf(prefs.nightStart.toSecondOfDay() / 60) }
    var dayAlarm by rememberSaveable { mutableStateOf(prefs.dayAlarmMinutes) }
    var nightAlarm by rememberSaveable { mutableStateOf(prefs.nightAlarmMinutes) }
    var calendar by rememberSaveable { mutableStateOf(prefs.calendarId) }
    var template by rememberSaveable { mutableStateOf(prefs.titleTemplate) }
    var titles by rememberSaveable { mutableStateOf(HashMap(prefs.titles)) }
    var latitude by rememberSaveable { mutableStateOf(prefs.worksite?.latitude) }
    var longitude by rememberSaveable { mutableStateOf(prefs.worksite?.longitude) }
    var pickWorksite by rememberSaveable { mutableStateOf(false) }
    var editingMyName by rememberSaveable { mutableStateOf(false) }
    var pickName by remember { mutableStateOf(false) }
    var pickCalendar by remember { mutableStateOf(false) }
    var noticeDenied by rememberSaveable { mutableStateOf(false) }
    var permissionVersion by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var confirmExit by rememberSaveable { mutableStateOf(false) }
    var triedSave by rememberSaveable { mutableStateOf(false) }
    val canReadCalendar = remember(permissionVersion) { Integrations.hasCalendarAccess(context) }
    val canNotify = remember(permissionVersion) { Integrations.canNotify(context) }
    val canSchedule = remember(permissionVersion) { Integrations.canScheduleExact(context) }
    val choices by produceState(initialValue = emptyList<WritableCalendar>(), canReadCalendar, permissionVersion) {
        value = if (canReadCalendar) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { Integrations.calendars(context) }.getOrDefault(emptyList())
        } else emptyList()
    }
    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionVersion++
        if (Integrations.hasCalendarAccess(context)) { pickCalendar = true; message = "" }
        else message = "캘린더를 선택하려면 캘린더 접근을 허용해 주세요."
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionVersion++
        noticeDenied = !it
        message = if (it) "" else "기기 설정에서 앱 알림을 켤 수 있어요."
    }
    val externalSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        permissionVersion++
    }
    val people = remember(rosters) {
        rosters.values.sortedByDescending { it.month }.flatMap { it.people }.distinctBy { it.name }
    }
    val selectedTitle = titles[name]?.takeIf { people.find { person -> person.name == name }?.role == Role.STAFF }
    val selectedDisplay = staffDisplayName(name, selectedTitle)
    val validTimes = dayTime < nightTime
    val validTitle = calendar == null || template.isNotBlank()
    val needsName = (calendar != null || dayAlarm != null || nightAlarm != null) && name.isBlank()
    val validationError = when {
        !validTimes -> "주간 교대를 야간 교대보다 이르게 설정해 주세요."
        !validTitle -> "캘린더 일정 제목을 입력해 주세요."
        needsName -> "출근 알림과 캘린더에 사용할 내 이름을 입력해 주세요."
        else -> null
    }
    val draft = prefs.copy(myName = name, dayStart = timeFromMinute(dayTime), nightStart = timeFromMinute(nightTime),
        dayAlarmMinutes = dayAlarm, nightAlarmMinutes = nightAlarm, calendarId = calendar, titleTemplate = template,
        titles = titles, worksite = latitude?.let { lat -> longitude?.let { lon -> Worksite(lat, lon) } })
    val initial = remember(prefs) {
        prefs.copy(dayStart = prefs.dayStart.withSecond(0).withNano(0), nightStart = prefs.nightStart.withSecond(0).withNano(0))
    }
    fun requestClose() {
        if (draft == initial) onBack() else confirmExit = true
    }
    fun save() {
        confirmExit = false
        triedSave = true
        if (validationError == null) {
            onSave(draft.copy(myName = name.trim(), titleTemplate = template.trim().ifEmpty { "[아성전자] {근무}근무" },
                titles = titles.toMap()))
        }
    }
    BackHandler { requestClose() }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { requestClose() }) { Text("뒤로") }
            Text("설정", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(enabled = validationError == null, onClick = { save() }) { Text("저장") }
        }
        if (triedSave && validationError != null) Text(validationError, Modifier.padding(horizontal = 16.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsSection("내 근무") {
                if (selectedDisplay != name && !editingMyName) {
                    OutlinedTextField(value = selectedDisplay, onValueChange = {}, readOnly = true,
                        label = { Text("내 이름") }, trailingIcon = {
                            TextButton(onClick = { editingMyName = true }) { Text("직접 입력") }
                        }, singleLine = true, modifier = Modifier.fillMaxWidth())
                } else {
                    OutlinedTextField(value = name, onValueChange = { editingMyName = true; name = it },
                        label = { Text("내 이름") }, singleLine = true, isError = needsName, modifier = Modifier.fillMaxWidth())
                }
                if (people.isNotEmpty()) TextButton(onClick = { pickName = true }) { Text("근무표 명단에서 선택") }
                if (needsName) Text("내 근무 알림과 일정 등록에 사용할 이름을 입력해 주세요.", color = MaterialTheme.colorScheme.error)
            }
            StaffTitleSettings(rosters, titles) { rowName, title ->
                titles = HashMap(titles).apply {
                    if (title.isEmpty()) remove(rowName) else put(rowName, title)
                }
            }
            SettingsSection("교대 시각") {
                TimeSetting("주간 시작", dayTime) { dayTime = it }
                TimeSetting("야간 시작", nightTime) { nightTime = it }
                if (!validTimes) Text("주간 시작은 야간 시작보다 빨라야 해요.", color = MaterialTheme.colorScheme.error)
            }
            SettingsSection("근무지 날씨") {
                Text(draft.worksite?.coordinates() ?: "출퇴근 예보를 볼 근무지를 선택해 주세요.",
                    style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickWorksite = true }) { Text("지도에서 선택") }
                    if (draft.worksite != null) TextButton(onClick = { latitude = null; longitude = null }) {
                        Text("위치 해제")
                    }
                }
            }
            SettingsSection("출근 알림") {
                AlarmSetting("주간", dayAlarm) { dayAlarm = it }
                AlarmSetting("야간", nightAlarm) { nightAlarm = it }
                if (dayAlarm != null || nightAlarm != null) {
                    if (!canNotify) OutlinedButton(onClick = {
                        if (Build.VERSION.SDK_INT >= 33 && !noticeDenied &&
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else externalSettings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }) { Text("알림 표시 허용") }
                    if (!canSchedule && Build.VERSION.SDK_INT >= 31) OutlinedButton(onClick = {
                        runCatching { externalSettings.launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + context.packageName))) }
                            .onFailure { message = "기기 설정에서 알람 및 리마인더 접근을 허용해 주세요." }
                    }) { Text("정시 알림 허용") }
                    if (!canSchedule || !canNotify) Text("권한을 허용해야 설정한 시각에 알림을 받을 수 있어요.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            SettingsSection("내 캘린더") {
                val selectedCalendar = choices.find { it.id == calendar }
                Text(selectedCalendar?.name ?: if (calendar == null) "등록 꺼짐" else "선택한 캘린더",
                    style = MaterialTheme.typography.titleMedium)
                if (selectedCalendar != null && selectedCalendar.account.isNotBlank())
                    Text(selectedCalendar.account, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = {
                        if (canReadCalendar) { permissionVersion++; pickCalendar = true }
                        else calendarPermission.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
                    }) { Text("캘린더 선택") }
                    if (calendar != null) TextButton(onClick = { calendar = null }) { Text("등록 끄기") }
                }
                if (calendar == null && prefs.calendarId != null)
                    Text("저장하면 앱이 등록한 근무 일정이 캘린더에서 삭제돼요.", color = MaterialTheme.colorScheme.error)
                if (calendar != null) {
                    OutlinedTextField(value = template, onValueChange = { template = it }, singleLine = true,
                        label = { Text("일정 제목") }, modifier = Modifier.fillMaxWidth(), isError = !validTitle)
                    Text("{근무} 자리에 주간 또는 야간이 들어가요.", style = MaterialTheme.typography.bodySmall)
                    if (template.isNotBlank()) Text(template.replace("{근무}", "주간") + "  ·  " + template.replace("{근무}", "야간"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
        }
    }
    if (pickWorksite) WorksiteMapDialog(initial = draft.worksite, onDismiss = { pickWorksite = false },
        onSelect = { selected ->
            latitude = selected.latitude
            longitude = selected.longitude
            pickWorksite = false
        })
    if (pickName) AlertDialog(onDismissRequest = { pickName = false }, title = { Text("내 이름 선택") }, text = {
        Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
            people.forEach { person ->
                val displayed = if (person.role == Role.STAFF) staffDisplayName(person.name, titles[person.name]) else person.name
                ListItem(headlineContent = { Text(displayed) }, supportingContent = { Text(if (person.role == Role.STAFF) "직원" else "사복") },
                    modifier = Modifier.clickable { name = person.name; editingMyName = false; pickName = false })
            }
        }
    }, confirmButton = { TextButton(onClick = { pickName = false }) { Text("닫기") } })
    if (pickCalendar) AlertDialog(onDismissRequest = { pickCalendar = false }, title = { Text("저장할 캘린더") }, text = {
        Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
            if (choices.isEmpty()) Text("일정을 쓸 수 있는 캘린더가 없어요. 캘린더 앱에서 계정을 설정한 뒤 다시 열어 주세요.")
            choices.forEach { option ->
                ListItem(headlineContent = { Text(option.name) }, supportingContent = { Text(option.account) },
                    modifier = Modifier.clickable { calendar = option.id; pickCalendar = false })
            }
        }
    }, confirmButton = { TextButton(onClick = { pickCalendar = false }) { Text("닫기") } })
    if (confirmExit) UnsavedChangesDialog(onSave = { save() },
        onDiscard = { confirmExit = false; onBack() }, onContinue = { confirmExit = false })
}

// Suggest a title only when the full source cell is itself a job title.
private val sourceJobTitles = setOf("사장", "소장", "팀장", "센터장", "시설장", "실장", "본부장", "부장", "차장", "과장", "대리", "주임")

@Composable
private fun StaffTitleSettings(rosters: Map<YearMonth, Roster>, titles: Map<String, String>,
                              onChange: (rowName: String, title: String) -> Unit) {
    var managing by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val staff = remember(rosters) {
        rosters.values.sortedByDescending { it.month }.flatMap { roster ->
            roster.people.filter { it.role == Role.STAFF }.map { it.name }
        }.distinct()
    }
    val rowNames = remember(staff, titles) { (staff + titles.keys.sorted()).distinct() }
    SettingsSection("직원 이름·직책") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (rowNames.isEmpty()) "근무표를 가져오면 등록할 수 있어요." else "표시 이름 ${titles.size}명 등록",
                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(enabled = rowNames.isNotEmpty(), onClick = { managing = true }) { Text("표시 이름 관리") }
        }
    }
    if (managing && editing == null) AlertDialog(onDismissRequest = { managing = false },
        title = { Text("직원 표시 이름") }, text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                items(rowNames, key = { it }) { rowName ->
                    val title = titles[rowName]
                    ListItem(headlineContent = { Text(staffDisplayName(rowName, title)) },
                        supportingContent = if (title.isNullOrBlank()) { { Text("미등록") } } else null,
                        modifier = Modifier.clickable { editing = rowName })
                }
            }
        }, confirmButton = { TextButton(onClick = { managing = false }) { Text("완료") } })
    editing?.let { rowName ->
        val registered = titles[rowName]
        var input by rememberSaveable(rowName) { mutableStateOf(registered.orEmpty()) }
        var confirmClose by rememberSaveable(rowName) { mutableStateOf(false) }
        var triedApply by rememberSaveable(rowName) { mutableStateOf(false) }
        fun applyAlias() {
            confirmClose = false
            triedApply = true
            if (input.isNotBlank()) {
                onChange(rowName, input.trim())
                editing = null
            }
        }
        AlertDialog(onDismissRequest = {
            if (input == registered.orEmpty()) editing = null else confirmClose = true
        }, title = { Text("표시 이름 편집") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("근무표 원문 · $rowName", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = input, onValueChange = { input = it }, label = { Text("표시할 이름 또는 직책") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, isError = triedApply && input.isBlank())
                if (triedApply && input.isBlank()) Text("표시할 이름을 입력해 주세요.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (input.isNotBlank()) Text("미리보기 · " + staffDisplayName(rowName, input),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                if (rowName in sourceJobTitles && input != rowName) {
                    AssistChip(onClick = { input = rowName }, label = { Text("원문 ‘$rowName’ 사용") })
                }
                if (registered != null) TextButton(onClick = { onChange(rowName, ""); editing = null }) {
                    Text("등록 해제", color = MaterialTheme.colorScheme.error)
                }
            }
        }, confirmButton = {
            TextButton(enabled = input.isNotBlank(), onClick = { applyAlias() }) { Text("적용") }
        }, dismissButton = { TextButton(onClick = { editing = null }) { Text("취소") } })
        if (confirmClose) UnsavedChangesDialog(onSave = { applyAlias() },
            onDiscard = { editing = null }, onContinue = { confirmClose = false })
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

private fun timeFromMinute(minutes: Int): LocalTime = LocalTime.of(minutes / 60, minutes % 60)

@Composable
private fun TimeSetting(label: String, minute: Int, onChange: (Int) -> Unit) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        OutlinedButton(onClick = { TimePickerDialog(context, { _, h, m -> onChange(h * 60 + m) },
            minute / 60, minute % 60, true).show() }) {
            Text(timeFromMinute(minute).format(DateTimeFormatter.ofPattern("HH:mm")))
        }
    }
}

@Composable
private fun AlarmSetting(label: String, minutes: Int?, onChange: (Int?) -> Unit) {
    var edit by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        if (minutes != null) TextButton(onClick = { edit = true }) {
            val h = minutes / 60
            val m = minutes % 60
            Text(when {
                minutes == 0 -> "출근 시각"
                h == 0 -> "${m}분 전"
                m == 0 -> "${h}시간 전"
                else -> "${h}시간 ${m}분 전"
            })
        }
        Switch(checked = minutes != null, onCheckedChange = { if (it) edit = true else onChange(null) })
    }
    if (edit) {
        var hours by rememberSaveable { mutableStateOf(((minutes ?: 60) / 60).toString()) }
        var mins by rememberSaveable { mutableStateOf(((minutes ?: 60) % 60).toString()) }
        var confirmClose by rememberSaveable { mutableStateOf(false) }
        var triedApply by rememberSaveable { mutableStateOf(false) }
        val hourValue = hours.ifBlank { "0" }.toLongOrNull()
        val minuteValue = mins.ifBlank { "0" }.toIntOrNull()
        val total = if (hourValue != null && hourValue in 0..(Int.MAX_VALUE / 60).toLong() && minuteValue != null && minuteValue in 0..59)
            hourValue * 60L + minuteValue else null
        val valid = total != null && total <= Int.MAX_VALUE
        fun applyAlarm() {
            confirmClose = false
            triedApply = true
            if (total != null && valid) {
                onChange(total.toInt())
                edit = false
            }
        }
        AlertDialog(onDismissRequest = {
            if (total == (minutes ?: 60).toLong()) edit = false else confirmClose = true
        }, title = { Text("$label 출근 알림") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(hours, { if (it.all(Char::isDigit)) hours = it }, label = { Text("시간") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(mins, { if (it.length <= 2 && it.all(Char::isDigit)) mins = it }, label = { Text("분 전") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                }
                if (triedApply && !valid) Text("시간을 확인하고 분은 0~59 사이로 입력해 주세요.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = {
            TextButton(enabled = valid, onClick = { applyAlarm() }) { Text("적용") }
        }, dismissButton = { TextButton(onClick = { edit = false }) { Text("취소") } })
        if (confirmClose) UnsavedChangesDialog(onSave = { applyAlarm() },
            onDiscard = { edit = false }, onContinue = { confirmClose = false })
    }
}
