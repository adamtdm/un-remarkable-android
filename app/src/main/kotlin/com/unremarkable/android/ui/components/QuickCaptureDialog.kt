package com.unremarkable.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickCaptureDialog(
    initialText: String = "",
    initialIsTask: Boolean = true,
    onDismiss: () -> Unit,
    onCapture: (text: String, isTask: Boolean) -> Unit
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    var isTask by remember(initialIsTask) { mutableStateOf(initialIsTask) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = "Quick Capture", style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = isTask,
                        onClick = { isTask = true },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                    ) {
                        Text("Task")
                    }
                    SegmentedButton(
                        selected = !isTask,
                        onClick = { isTask = false },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                    ) {
                        Text("Quick Note")
                    }
                }

                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = {
                        Text(if (isTask) "Enter one or more tasks (one per line)..." else "Enter quick note...")
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    shape = RoundedCornerShape(12.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (text.isNotBlank()) {
                        onCapture(text.trim(), isTask)
                        onDismiss()
                    }
                },
                enabled = text.isNotBlank()
            ) {
                Text(if (isTask) "Add Task" else "Save Note")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
