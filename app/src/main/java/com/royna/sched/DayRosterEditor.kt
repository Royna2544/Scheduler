package com.royna.sched

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayEditorTitle = DateTimeFormatter.ofPattern("M월 d일 (E) 근무 편집", Locale.KOREAN)
private val dayEditorOptions = listOf("주간", "야간", "비번", "휴무", "연차", "출장", "보상", "독휴", "특휴", "미확인")

@Composable
fun DayRosterEditor(
    date: LocalDate,
    roster: Roster,
    prefs: Prefs,
    onClose: () -> Unit,
    onSave: (Map<String, DayMarkChange>) -> String?,
) {
    // Keep the values the editor opened on, including across rotation. The store
    // compares changed cells with these before patching the latest saved month.
    val original = rememberSaveable(date) {
        HashMap(roster.people.associate { it.name to it.marks[date.dayOfMonth - 1] })
    }
    var edits by rememberSaveable(date) { mutableStateOf(hashMapOf<String, String>()) }
    var askToSave by rememberSaveable(date) { mutableStateOf(false) }
    var error by rememberSaveable(date) { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val changes = edits.mapValues { (name, text) -> DayMarkChange(original.getValue(name), dutyMark(text)) }
        .filterValues { it.original != it.revised }
    val canSave = changes.isNotEmpty() && changes.values.all { it.revised.isNotBlank() }

    fun save() {
        if (!canSave) return
        focus.clearFocus()
        askToSave = false
        error = onSave(changes)
        if (error == null) onClose()
    }
    fun close() {
        focus.clearFocus()
        if (changes.isEmpty()) onClose() else askToSave = true
    }

    BackHandler(onBack = ::close)
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = ::close) { Text("닫기") }
            Text(date.format(dayEditorTitle), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(enabled = canSave, onClick = ::save) { Text("저장") }
        }
        error?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (role in Role.entries) {
                val members = roster.people.filter { it.role == role }
                val group = if (role == Role.STAFF) "직원" else "사복"
                item { Text("$group ${members.size}명", style = MaterialTheme.typography.titleMedium) }
                items(members, key = { it.name }) { person ->
                    val display = staffDisplayName(person.name, prefs.titles[person.name].takeIf { role == Role.STAFF })
                    val initial = original[person.name].orEmpty()
                    val text = edits[person.name] ?: dutyLabel(initial)
                    var choosing by remember { mutableStateOf(false) }
                    val update: (String) -> Unit = { value ->
                        edits = HashMap(edits).apply {
                            if (value == dutyLabel(initial)) remove(person.name) else put(person.name, value)
                        }
                        error = null
                    }
                    OutlinedTextField(value = text, onValueChange = update, singleLine = true,
                        label = { Text(display) }, modifier = Modifier.fillMaxWidth(), isError = text.isBlank(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                        trailingIcon = {
                            Box {
                                IconButton(onClick = { focus.clearFocus(); choosing = true }) {
                                    Icon(painterResource(R.drawable.home_expand), "$display 근무 선택")
                                }
                                DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                                    dayEditorOptions.forEach { option ->
                                        DropdownMenuItem(text = { Text(option) },
                                            onClick = { update(option); choosing = false })
                                    }
                                }
                            }
                        })
                }
            }
        }
    }
    if (askToSave) UnsavedChangesDialog(onSave = ::save, onDiscard = onClose,
        onContinue = { askToSave = false }, saveEnabled = canSave)
}
