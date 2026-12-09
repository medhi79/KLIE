package com.karbi.llbot.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.karbi.llbot.data.UserCorrection
import com.karbi.llbot.model.AppTheme
import java.io.File

internal const val KLIE_FEEDBACK_EMAIL = "klie.app.feedback@zohomail.in"

internal fun launchEmailFeedbackWithAttachment(context: Context, body: String, jsonFile: File) {
    runCatching {
        val fileUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", jsonFile)
        val emailSelector = Intent(Intent.ACTION_SENDTO).apply { data = Uri.parse("mailto:") }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(KLIE_FEEDBACK_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, "KLIE Feedback & Verified Karbi Corrections")
            putExtra(Intent.EXTRA_TEXT, body)
            putExtra(Intent.EXTRA_STREAM, fileUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            selector = emailSelector
        }
        context.startActivity(Intent.createChooser(sendIntent, "Send Feedback via Email"))
    }.onFailure {
        val fallback = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:$KLIE_FEEDBACK_EMAIL")
            putExtra(Intent.EXTRA_SUBJECT, "KLIE Feedback & Verified Karbi Corrections")
            putExtra(Intent.EXTRA_TEXT, body)
        }
        runCatching { context.startActivity(Intent.createChooser(fallback, "Send Feedback via Email")) }
    }
}

@Composable
internal fun FixTranslationDialog(
    initialSource: String,
    initialKarbi: String,
    onDismiss: () -> Unit,
    onSaveLocal: (String, String) -> Unit,
    onSaveAndEmail: (String, String) -> Unit
) {
    var src by remember(initialSource) { mutableStateOf(initialSource) }
    var karbi by remember(initialKarbi) { mutableStateOf(initialKarbi) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit & Save Translation Fix") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Saved fixes override future translations offline and can be emailed to $KLIE_FEEDBACK_EMAIL.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = src,
                    onValueChange = { src = it },
                    label = { Text("Source Phrase (English / Karbi)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = karbi,
                    onValueChange = { karbi = it },
                    label = { Text("Verified Hills Karbi Translation") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    enabled = src.isNotBlank() && karbi.isNotBlank(),
                    onClick = { onSaveAndEmail(src, karbi) }
                ) { Text("Save & Email") }
                TextButton(
                    enabled = src.isNotBlank() && karbi.isNotBlank(),
                    onClick = { onSaveLocal(src, karbi) }
                ) { Text("Save Fix") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun SavedFixesDialog(
    corrections: List<UserCorrection>,
    onDismiss: () -> Unit,
    onEditFix: (UserCorrection) -> Unit,
    onDeleteFix: (String) -> Unit,
    onEmailAll: (String) -> Unit
) {
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Saved Fixes & Email Feedback") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Saved local overrides (${corrections.size}) apply instantly offline. Tap any fix to edit, or email JSON to $KLIE_FEEDBACK_EMAIL.",
                    style = MaterialTheme.typography.bodySmall
                )
                if (corrections.isNotEmpty()) {
                    HorizontalDivider(thickness = 0.5.dp)
                    corrections.forEach { fix ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(fix.sourceText, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                Text(fix.correctedKarbi, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = { onEditFix(fix) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit Fix", modifier = Modifier.size(16.dp))
                            }
                            IconButton(onClick = { onDeleteFix(fix.sourceText) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete Fix", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    HorizontalDivider(thickness = 0.5.dp)
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Optional feedback note") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { TextButton(onClick = { onEmailAll(note) }) { Text("Email Fixes (JSON)") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
internal fun ThemePickerDialog(current: AppTheme, onSelect: (AppTheme) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose Chat Theme") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AppTheme.entries.forEach { theme ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        RadioButton(selected = current == theme, onClick = { onSelect(theme) })
                        Box(modifier = Modifier.size(16.dp).clip(CircleShape).background(Color(theme.swatchHex)))
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { onSelect(theme) }) { Text(theme.label) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
internal fun HybridSettingsDialog(
    initialKey: String,
    onSave: (Boolean, String) -> Unit,
    onDismiss: () -> Unit
) {
    var keyDraft by remember(initialKey) { mutableStateOf(initialKey) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Layer 2: Hybrid Smart English") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Optional fallback for complex English. Parses English to JSON only — KLIE still builds Hills Karbi offline.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    label = { Text("Gemini API Key (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(keyDraft.isNotBlank(), keyDraft) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onSave(false, "") }) { Text("Offline Only") } }
    )
}

@Composable
internal fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmLabel: String,
    isDestructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = if (isDestructive) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                else ButtonDefaults.textButtonColors()
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
