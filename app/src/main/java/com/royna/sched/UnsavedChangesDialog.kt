package com.royna.sched

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

@Composable
fun UnsavedChangesDialog(
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onContinue: () -> Unit,
    saveEnabled: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onContinue,
        title = { Text("저장할까요?") },
        text = { Text("아직 저장하지 않은 내용이 있어요.") },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                Button(onClick = onSave, enabled = saveEnabled) { Text("저장") }
                TextButton(onClick = onDiscard) { Text("저장하지 않고 닫기") }
                TextButton(onClick = onContinue) { Text("계속 편집") }
            }
        },
    )
}
