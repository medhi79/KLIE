package com.karbi.llbot.ui

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.karbi.llbot.model.ChatMessage
import com.karbi.llbot.model.SideLanguage
import com.karbi.llbot.modules.SmolVlmDownloadState
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(viewModel: ChatViewModel) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()
    val smolVlmState by viewModel.smolVlmState.collectAsState()
    val onnxState by viewModel.onnxState.collectAsState()
    val paradeeState by viewModel.paradeeState.collectAsState()
    val indicTinyAsState by viewModel.indicTinyAsState.collectAsState()

    var inputText by remember { mutableStateOf("") }
    var showMenu by remember { mutableStateOf(false) }
    var showHybridDialog by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showModelsDialog by remember { mutableStateOf(false) }
    var draftIndicEnabled by remember(state.indicMultilingualEnabled) { mutableStateOf(state.indicMultilingualEnabled) }
    var draftIndicPair by remember(state.indicPairMode) { mutableStateOf(state.indicPairMode) }
    var showFeedbackDialog by remember { mutableStateOf(false) }
    var showKlieCamera by remember { mutableStateOf(false) }
    var zoomedImagePath by remember { mutableStateOf<String?>(null) }
    var confirmRemoveTarget by remember { mutableStateOf<String?>(null) }

    var editingMsgId by remember { mutableStateOf<String?>(null) }
    var editSource by remember { mutableStateOf("") }
    var editKarbi by remember { mutableStateOf("") }
    var editOriginal by remember { mutableStateOf("") }
    var showFixDialog by remember { mutableStateOf(false) }

    var galleryObjectMode by rememberSaveable { mutableStateOf(true) }
    var galleryCustomPrompt by rememberSaveable { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()
    val quickChips = listOf(
        "I will download the file.",
        "I am going to Hamren",
        "I ate rice yesterday.",
        "Did you remember me?"
    )
    val barColor = MaterialTheme.colorScheme.surface

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) listState.animateScrollToItem(state.messages.lastIndex)
    }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                ?.takeIf { it.isNotBlank() }?.let { viewModel.sendMessage(it) }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            viewModel.scanImage(uri, galleryObjectMode, galleryCustomPrompt)
            galleryCustomPrompt = null
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val ok = viewModel.exportCorrectionsToUri(uri)
            Toast.makeText(
                context,
                if (ok) "Saved corrections JSON to device" else "Failed to export JSON",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val importJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val count = viewModel.importCorrectionsFromUri(uri)
            Toast.makeText(
                context,
                if (count > 0) "Imported $count corrections & updated SLEEP memory" else "No valid corrections found in file",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    if (showKlieCamera) {
        Dialog(
            onDismissRequest = { showKlieCamera = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            KlieCameraScreen(
                initialObjectMode = smolVlmState is SmolVlmDownloadState.Ready || state.hybridSmartEnglishEnabled,
                onClose = { showKlieCamera = false },
                onGalleryPick = { objMode, prompt ->
                    showKlieCamera = false
                    galleryObjectMode = objMode
                    galleryCustomPrompt = prompt
                    galleryLauncher.launch("image/*")
                },
                onImageCaptured = { capturedUri, objMode, prompt ->
                    showKlieCamera = false
                    viewModel.scanImage(capturedUri, objMode, prompt)
                }
            )
        }
    }

    zoomedImagePath?.let { imgPath ->
        FullScreenImageDialog(imagePath = imgPath, onDismiss = { zoomedImagePath = null })
    }

    if (showFixDialog) {
        FixTranslationDialog(
            initialSource = editSource,
            initialKarbi = editKarbi,
            onDismiss = { showFixDialog = false },
            onSaveLocal = { src, karbi ->
                viewModel.saveUserFix(editingMsgId, src, karbi, editOriginal)
                Toast.makeText(context, "Saved fix & consolidated SLEEP memory", Toast.LENGTH_SHORT).show()
                showFixDialog = false
            },
            onSaveAndEmail = { src, karbi ->
                viewModel.saveUserFix(editingMsgId, src, karbi, editOriginal)
                val file = viewModel.exportCorrectionsFile("Single fix submitted from chat")
                val body = "KLIE Verified Karbi Correction:\n\nSource: ${src.trim()}\nVerified Karbi: ${karbi.trim()}\nPrevious Output: ${editOriginal.trim()}"
                launchEmailFeedbackWithAttachment(context, body, file)
                showFixDialog = false
            }
        )
    }

    if (showFeedbackDialog) {
        SavedFixesDialog(
            corrections = state.savedCorrections,
            sleepReport = state.sleepReport,
            onDismiss = { showFeedbackDialog = false },
            onEditFix = { fix ->
                editingMsgId = null; editSource = fix.sourceText; editKarbi = fix.correctedKarbi; editOriginal = fix.originalKarbi
                showFeedbackDialog = false; showFixDialog = true
            },
            onDeleteFix = { viewModel.deleteUserFix(it) },
            onRunSleep = {
                val report = viewModel.runSleepConsolidation()
                Toast.makeText(
                    context,
                    "SLEEP consolidated: ${report.templatesCount} templates, ${report.wordsCount} words",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onSaveJsonToDevice = { exportJsonLauncher.launch("klie_karbi_corrections.json") },
            onImportJsonFromDevice = { importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
            onEmailAll = { note ->
                val file = viewModel.exportCorrectionsFile(note)
                val body = buildString {
                    appendLine("KLIE App Feedback & Saved Karbi Corrections")
                    if (note.isNotBlank()) appendLine("\nNote: ${note.trim()}")
                    appendLine("\nAttached: ${file.name} (${state.savedCorrections.size} saved fixes)")
                }
                launchEmailFeedbackWithAttachment(context, body, file)
                showFeedbackDialog = false
            }
        )
    }

    if (showModelsDialog) {
        ModelSettingsDialog(
            state = state,
            smolVlmState = smolVlmState,
            onnxState = onnxState,
            paradeeState = paradeeState,
            indicTinyAsState = indicTinyAsState,
            onDismiss = { showModelsDialog = false },
            onSaveSideLang = { l, u, off -> viewModel.setSideLanguage(l, u, off) },
            onDownloadSmolVlm = { viewModel.downloadSmolVlmModel() },
            onRequestRemoveSmolVlm = { confirmRemoveTarget = "smolvlm" },
            onDownloadOnnx = { viewModel.downloadOnnxModel() },
            onRequestRemoveOnnx = { confirmRemoveTarget = "onnx" },
            onDownloadParadee = { viewModel.downloadParadeeVoice() },
            onRequestRemoveParadee = { confirmRemoveTarget = "paradee" },
            onDownloadIndicTinyAs = { viewModel.downloadIndicTinyAsVoice() },
            onRequestRemoveIndicTinyAs = { confirmRemoveTarget = "assamese" },
            onKarbiGender = { viewModel.setKarbiVoiceGender(it) },
            onKarbiSpeed = { viewModel.setKarbiSpeechSpeed(it) },
            onAssameseGender = { viewModel.setAssameseVoiceGender(it) },
            onAssameseSpeed = { viewModel.setAssameseSpeechSpeed(it) }
        )
    }

    confirmRemoveTarget?.let { target ->
        val (title, msg, action) = when (target) {
            "smolvlm" -> Triple("Remove SmolVLM-256M Vision?", "Delete the ~182 MB offline SmolVLM-256M vision model?", { viewModel.deleteSmolVlmModel() })
            "onnx" -> Triple("Remove IndicTrans2 ONNX?", "Delete the 219 MB IndicTrans2 offline model?", { viewModel.deleteOnnxModel() })
            "paradee" -> Triple("Remove Paradee-8M Voice?", "Delete the 8.5 MB Karbi voice pack?", { viewModel.deleteParadeeVoice() })
            else -> Triple("Remove Assamese Voice?", "Delete the 91 MB Assamese TTS voice pack?", { viewModel.deleteIndicTinyAsVoice() })
        }
        ConfirmActionDialog(title, msg, "Remove", isDestructive = true, onConfirm = { action(); confirmRemoveTarget = null }, onDismiss = { confirmRemoveTarget = null })
    }

    if (showThemeDialog) ThemePickerDialog(state.appTheme, { viewModel.setAppTheme(it); showThemeDialog = false }, { showThemeDialog = false })
    if (showHybridDialog) HybridSettingsDialog(state.geminiApiKey, { en, key -> viewModel.setHybridSmartEnglish(en, key); showHybridDialog = false }, { showHybridDialog = false })
    if (showClearDialog) ConfirmActionDialog("Clear Chat History?", "Delete all chat messages? Your saved Karbi fixes and SLEEP memory stay intact.", "Clear", onConfirm = { viewModel.clearHistory(); showClearDialog = false }, onDismiss = { showClearDialog = false })

    Scaffold(
        containerColor = barColor,
        topBar = {
            Surface(color = barColor, tonalElevation = 0.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("KLIE", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                        val modeLabel = if (state.hybridSmartEnglishEnabled) "Hybrid" else "Offline"
                        val sideTag = if (state.sideLanguage != SideLanguage.OFF) " • +${state.sideLanguage.shortName}" else ""
                        Text("$modeLabel • ${state.languageMode.name}$sideTag", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { showHybridDialog = true }, modifier = Modifier.size(38.dp)) {
                            Icon(
                                Icons.Default.AutoAwesome,
                                "Hybrid Smart English",
                                modifier = Modifier.size(20.dp),
                                tint = if (state.hybridSmartEnglishEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { viewModel.toggleVoice() }, modifier = Modifier.size(38.dp)) {
                            Icon(if (state.voiceEnabled) Icons.Default.VolumeUp else Icons.Default.VolumeOff, "Auto Voice Reply", modifier = Modifier.size(20.dp))
                        }
                        Box {
                            IconButton(onClick = { showMenu = true }, modifier = Modifier.size(38.dp)) {
                                Icon(Icons.Default.Menu, "Settings Menu", modifier = Modifier.size(22.dp))
                            }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                DropdownMenuItem(text = { Text("Languages, Models & Voices") }, leadingIcon = { Icon(Icons.Default.Translate, null) }, onClick = { showMenu = false; showModelsDialog = true })
                                DropdownMenuItem(text = { Text("Chat Theme") }, leadingIcon = { Icon(Icons.Default.Palette, null) }, onClick = { showMenu = false; showThemeDialog = true })
                                DropdownMenuItem(
                                    text = { Text(if (state.isDarkMode) "Switch to Day Mode" else "Switch to Night Mode") },
                                    leadingIcon = { Icon(if (state.isDarkMode) Icons.Default.LightMode else Icons.Default.DarkMode, null) },
                                    onClick = { showMenu = false; viewModel.toggleDarkMode() }
                                )
                                DropdownMenuItem(
                                    text = { Text("Corrections DB & SLEEP (${state.savedCorrections.size})") },
                                    leadingIcon = { Icon(Icons.Default.Feedback, null) },
                                    onClick = { showMenu = false; showFeedbackDialog = true }
                                )
                                HorizontalDivider(thickness = 0.5.dp)
                                DropdownMenuItem(text = { Text("Clear Chat History") }, leadingIcon = { Icon(Icons.Default.DeleteSweep, null) }, onClick = { showMenu = false; showClearDialog = true })
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                itemsIndexed(state.messages, key = { _, msg -> msg.id }) { idx, msg ->
                    val prevPrompt = if (!msg.isUser && idx > 0) state.messages.subList(0, idx).lastOrNull { it.isUser }?.primaryText ?: (msg.secondaryText ?: "") else ""
                    MessageBubble(
                        msg = msg,
                        onImageClick = { path -> zoomedImagePath = path },
                        onSpeak = { viewModel.speakMessage(msg) },
                        onSpeakIndic = { txt, lbl -> viewModel.speakIndicText(txt, lbl) },
                        onFix = if (!msg.isUser && msg.id != "welcome") {
                            {
                                editingMsgId = msg.id
                                editSource = prevPrompt.ifBlank { msg.secondaryText ?: "" }
                                editKarbi = if (msg.primaryText.startsWith("Labangso aning") || msg.primaryText.startsWith("Unable to")) "" else msg.primaryText
                                editOriginal = msg.primaryText
                                showFixDialog = true
                            }
                        } else null
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Surface(color = barColor, tonalElevation = 0.dp) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    LazyRow(contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(quickChips) { chip -> AssistChip(onClick = { viewModel.sendMessage(chip) }, label = { Text(chip, style = MaterialTheme.typography.labelSmall) }) }
                    }
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = inputText, onValueChange = { inputText = it }, modifier = Modifier.weight(1f),
                            placeholder = { Text("Type or speak...", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true, shape = MaterialTheme.shapes.large
                        )
                        Spacer(Modifier.width(4.dp))
                        FilledTonalIconButton(onClick = { showKlieCamera = true }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.PhotoCamera, "KLIE Camera", modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                        FilledTonalIconButton(
                            onClick = {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to translate to Hills Karbi")
                                }
                                runCatching { speechLauncher.launch(intent) }
                            },
                            modifier = Modifier.size(40.dp)
                        ) { Icon(Icons.Default.Mic, "Voice Input", modifier = Modifier.size(20.dp)) }
                        Spacer(Modifier.width(4.dp))
                        FilledIconButton(onClick = { viewModel.sendMessage(inputText); inputText = "" }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.AutoMirrored.Filled.Send, "Send", modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberLocalImageBitmap(path: String?): ImageBitmap? {
    if (path.isNullOrBlank()) return null
    return remember(path) {
        runCatching {
            val f = File(path)
            if (!f.exists()) return@runCatching null
            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
            BitmapFactory.decodeFile(f.absolutePath, opts)?.asImageBitmap()
        }.getOrNull()
    }
}

@Composable
private fun FullScreenImageDialog(imagePath: String, onDismiss: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val bmp = remember(imagePath) {
        runCatching { BitmapFactory.decodeFile(imagePath)?.asImageBitmap() }.getOrNull()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 5f)
                        offset = if (scale > 1f) offset + pan else Offset.Zero
                    }
                }
        ) {
            bmp?.let {
                Image(
                    bitmap = it,
                    contentDescription = "Zoomed Photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y
                        )
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(12.dp)
                    .background(Color.Black.copy(alpha = 0.6f), MaterialTheme.shapes.small)
            ) {
                Icon(Icons.Default.Close, contentDescription = "Close Zoom", tint = Color.White)
            }
        }
    }
}

@Composable
private fun MessageBubble(
    msg: ChatMessage,
    onImageClick: (String) -> Unit,
    onSpeak: () -> Unit,
    onSpeakIndic: (String, String?) -> Unit,
    onFix: (() -> Unit)?
) {
    var showTrace by remember { mutableStateOf(false) }
    val chatBitmap = rememberLocalImageBitmap(msg.imagePath)

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start) {
        Surface(
            color = if (msg.isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.widthIn(max = 315.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                if (chatBitmap != null && msg.imagePath != null) {
                    Image(
                        bitmap = chatBitmap,
                        contentDescription = "Captured Photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp, max = 210.dp)
                            .clip(MaterialTheme.shapes.small)
                            .clickable { onImageClick(msg.imagePath) }
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        msg.primaryText,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (!msg.isUser) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onSpeak, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.VolumeUp, "Speak", modifier = Modifier.size(18.dp))
                    }
                }
                msg.secondaryText?.let {
                    Spacer(Modifier.height(2.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!msg.sideTranslation.isNullOrBlank() && !msg.sideLangLabel.isNullOrBlank()) {
                    Spacer(Modifier.height(5.dp))
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "${msg.sideLangLabel}: ${msg.sideTranslation}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { onSpeakIndic(msg.sideTranslation, msg.sideLangLabel) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.VolumeUp, "Hear Side Language", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                if (!msg.disclaimer.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
                        shape = MaterialTheme.shapes.extraSmall,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            msg.disclaimer,
                            style = MaterialTheme.typography.labelSmall.copy(lineHeight = 14.sp),
                            fontStyle = FontStyle.Italic,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                }
                if (msg.trace != null || onFix != null) {
                    Spacer(Modifier.height(5.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (msg.trace != null) {
                            Text(
                                text = if (showTrace) "Hide Trace" else "How It Built This (${msg.trace.winningModule})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .clickable { showTrace = !showTrace }
                                    .padding(vertical = 2.dp)
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        if (onFix != null) {
                            Spacer(Modifier.width(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .clickable { onFix() }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "Fix", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("Fix", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    if (showTrace && msg.trace != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            buildString {
                                if (msg.trace.rulesApplied.isNotEmpty()) appendLine("Rules: ${msg.trace.rulesApplied.joinToString(", ")}")
                                if (msg.trace.rootsUsed.isNotEmpty()) appendLine("Roots: ${msg.trace.rootsUsed.joinToString(", ")}")
                                if (msg.trace.missingTier1Words.isNotEmpty()) append("Kept Unseen: ${msg.trace.missingTier1Words.joinToString(", ")}")
                            }.trim(),
                            style = MaterialTheme.typography.labelSmall.copy(lineHeight = 14.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!msg.isUser) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "Beta (can make mistakes): Still learning Karbi language from checked references; companion Indic translations & TTS are AI-generated.",
                        style = MaterialTheme.typography.labelSmall.copy(lineHeight = 13.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                    )
                }
            }
        }
    }
}
