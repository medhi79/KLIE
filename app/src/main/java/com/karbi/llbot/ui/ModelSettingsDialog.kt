package com.karbi.llbot.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.karbi.llbot.model.SideLanguage
import com.karbi.llbot.modules.MiniMindDownloadState
import com.karbi.llbot.modules.OnnxDownloadState
import com.karbi.llbot.voice.VoiceDownloadState
import kotlin.math.abs

@Composable
internal fun ModelSettingsDialog(
    state: ChatUiState,
    miniMindState: MiniMindDownloadState,
    onnxState: OnnxDownloadState,
    paradeeState: VoiceDownloadState,
    indicTinyAsState: VoiceDownloadState,
    onDismiss: () -> Unit,
    onSaveSideLang: (SideLanguage, String, Boolean) -> Unit,
    onDownloadMiniMind: () -> Unit,
    onRequestRemoveMiniMind: () -> Unit,
    onDownloadOnnx: () -> Unit,
    onRequestRemoveOnnx: () -> Unit,
    onDownloadParadee: () -> Unit,
    onRequestRemoveParadee: () -> Unit,
    onDownloadIndicTinyAs: () -> Unit,
    onRequestRemoveIndicTinyAs: () -> Unit,
    onKarbiGender: (Boolean) -> Unit,
    onKarbiSpeed: (Float) -> Unit,
    onAssameseGender: (Boolean) -> Unit,
    onAssameseSpeed: (Float) -> Unit
) {
    var indicUrlDraft by remember(state.indicTransUrl) { mutableStateOf(state.indicTransUrl) }
    var sideOfflineDraft by remember(state.sideOfflineOnly) { mutableStateOf(state.sideOfflineOnly) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Languages, Models & Voices") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "English → Karbi always remains default. Pick one companion language to display side-by-side:",
                    style = MaterialTheme.typography.bodySmall
                )
                SideLanguage.entries.forEach { lang ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        RadioButton(
                            selected = state.sideLanguage == lang,
                            onClick = { onSaveSideLang(lang, indicUrlDraft, sideOfflineDraft) }
                        )
                        TextButton(onClick = { onSaveSideLang(lang, indicUrlDraft, sideOfflineDraft) }) {
                            Text(lang.label)
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (sideOfflineDraft) "Mode: Offline Only (Local + Cache)" else "Mode: Auto (Offline + Online)",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = sideOfflineDraft,
                        onCheckedChange = {
                            sideOfflineDraft = it
                            onSaveSideLang(state.sideLanguage, indicUrlDraft, it)
                        }
                    )
                }

                HorizontalDivider(thickness = 0.5.dp)
                Text("Offline Multimodal AI (MiniMind-3V INT8)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                when (miniMindState) {
                    is MiniMindDownloadState.NotDownloaded -> Button(onClick = onDownloadMiniMind, modifier = Modifier.fillMaxWidth()) {
                        Text("Download MiniMind-3V INT8 (Vision + Karbi)")
                    }
                    is MiniMindDownloadState.Downloading -> {
                        Text("Downloading MiniMind-3V: ${miniMindState.percent}% (${miniMindState.downloadedMb}/${miniMindState.totalMb} MB)", style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { miniMindState.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    is MiniMindDownloadState.Extracting -> {
                        Text("Extracting MiniMind-3V ONNX...", style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is MiniMindDownloadState.Ready -> ReadyRow("MiniMind-3V Ready (Active)", "Remove", onRequestRemoveMiniMind)
                    is MiniMindDownloadState.Error -> {
                        Text("MiniMind error: ${miniMindState.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        Button(onClick = onDownloadMiniMind, modifier = Modifier.fillMaxWidth()) { Text("Retry MiniMind-3V Download") }
                    }
                }
                Text("MiniMind-V / MiniMind-3V • Apache 2.0 License", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                HorizontalDivider(thickness = 0.5.dp)
                Text("Offline Neural ONNX (Companion Indic)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                when (onnxState) {
                    is OnnxDownloadState.NotDownloaded -> Button(onClick = onDownloadOnnx, modifier = Modifier.fillMaxWidth()) {
                        Text("Download IndicTrans2 ONNX (219 MB)")
                    }
                    is OnnxDownloadState.Downloading -> {
                        Text("Downloading ONNX: ${onnxState.percent}% (${onnxState.downloadedMb}/${onnxState.totalMb} MB)", style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { onnxState.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    is OnnxDownloadState.Extracting -> {
                        Text("Extracting ONNX model...", style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is OnnxDownloadState.Ready -> ReadyRow("IndicTrans2 ONNX Ready", "Remove (219 MB)", onRequestRemoveOnnx)
                    is OnnxDownloadState.Error -> {
                        Text("Download error: ${onnxState.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        Button(onClick = onDownloadOnnx, modifier = Modifier.fillMaxWidth()) { Text("Retry ONNX Download (219 MB)") }
                    }
                }
                Text("IndicTrans2 200M • MIT License • Copyright (c) AI4Bharat", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                HorizontalDivider(thickness = 0.5.dp)
                Text("Offline Neural Voices (Optional)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                VoicePackSection("Paradee-8M", "Karbi Voice (Paradee-8M, 8.5 MB)", "8.5 MB", paradeeState, onDownloadParadee, onRequestRemoveParadee)
                VoicePackSection("Assamese TTS", "Assamese Voice (Indic Tiny TTS, 91 MB)", "91 MB", indicTinyAsState, onDownloadIndicTinyAs, onRequestRemoveIndicTinyAs)

                VoiceControls("Karbi Voice — Gender & Speed", state.karbiIsMaleVoice, state.karbiSpeechSpeed, onKarbiGender, onKarbiSpeed)
                VoiceControls("Assamese Voice — Gender & Speed", state.assameseIsMaleVoice, state.assameseSpeechSpeed, onAssameseGender, onAssameseSpeed)

                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = indicUrlDraft,
                    onValueChange = { indicUrlDraft = it },
                    label = { Text("IndicTrans2 /translate URL (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSaveSideLang(state.sideLanguage, indicUrlDraft, sideOfflineDraft)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun ReadyRow(status: String, removeLabel: String, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        TextButton(onClick = onRemove) { Text(removeLabel) }
    }
}

@Composable
private fun VoicePackSection(
    shortName: String,
    downloadLabel: String,
    sizeLabel: String,
    state: VoiceDownloadState,
    onDownload: () -> Unit,
    onRemove: () -> Unit
) {
    when (state) {
        is VoiceDownloadState.NotDownloaded -> Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) { Text("Download $downloadLabel") }
        is VoiceDownloadState.Downloading -> {
            Text("Downloading $shortName: ${state.percent}% (${state.downloadedMb}/${state.totalMb} MB)", style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
        }
        is VoiceDownloadState.Extracting -> {
            Text("Setting up $shortName...", style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        is VoiceDownloadState.Ready -> ReadyRow("$shortName Ready", "Remove ($sizeLabel)", onRemove)
        is VoiceDownloadState.Error -> {
            Text("$shortName error: ${state.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) { Text("Retry $shortName ($sizeLabel)") }
        }
    }
}

@Composable
private fun VoiceControls(
    title: String,
    isMale: Boolean,
    speed: Float,
    onGender: (Boolean) -> Unit,
    onSpeed: (Float) -> Unit
) {
    Spacer(Modifier.height(4.dp))
    Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        FilterChip(selected = !isMale, onClick = { onGender(false) }, label = { Text("Female") })
        FilterChip(selected = isMale, onClick = { onGender(true) }, label = { Text("Male") })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(0.75f to "0.75x", 0.95f to "0.95x", 1.15f to "1.15x").forEach { (spd, lbl) ->
            FilterChip(selected = abs(speed - spd) < 0.05f, onClick = { onSpeed(spd) }, label = { Text(lbl) })
        }
    }
}
