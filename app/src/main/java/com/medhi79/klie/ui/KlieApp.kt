package com.medhi79.klie.ui

import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.medhi79.klie.data.FeedbackExporter
import com.medhi79.klie.data.KlieDatabaseHelper
import com.medhi79.klie.data.TranslationMatch
import com.medhi79.klie.ml.MiniMindOnnxEngine
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KlieApp(dbHelper: KlieDatabaseHelper, onnxEngine: MiniMindOnnxEngine) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var modelReady by remember { mutableStateOf(false) }
    var showFeedback by remember { mutableStateOf(false) }

    val tts = remember {
        var inst: TextToSpeech? = null
        inst = TextToSpeech(context) {
            if (it == TextToSpeech.SUCCESS) {
                inst?.language = Locale("en", "IN")
                inst?.setSpeechRate(0.92f)
            }
        }
        inst
    }
    DisposableEffect(Unit) { onDispose { tts?.shutdown() } }
    LaunchedEffect(Unit) { modelReady = onnxEngine.initialize() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("KLIE • Hills Karbi (mjw)", fontWeight = FontWeight.Bold)
                        Text(
                            text = if (modelReady) "Offline INT8 + SQLite Active" else "Loading MiniMind-3V INT8...",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showFeedback = true }) {
                        Icon(Icons.Default.Feedback, contentDescription = "Send Feedback")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Icon(Icons.Default.Translate, null) }, label = { Text("Translate") })
                NavigationBarItem(selected = selectedTab == 1, onClick = { selectedTab = 1 }, icon = { Icon(Icons.Default.CameraAlt, null) }, label = { Text("Scan") })
                NavigationBarItem(selected = selectedTab == 2, onClick = { selectedTab = 2 }, icon = { Icon(Icons.Default.School, null) }, label = { Text("Drills") })
                NavigationBarItem(selected = selectedTab == 3, onClick = { selectedTab = 3 }, icon = { Icon(Icons.Default.Book, null) }, label = { Text("Lexicon") })
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val speak: (String) -> Unit = { tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, null) }
            when (selectedTab) {
                0 -> TranslateTab(dbHelper, onnxEngine, speak)
                1 -> VisualScanTab(onnxEngine, speak)
                2 -> DrillsTab(dbHelper, speak)
                3 -> LexiconTab(dbHelper, speak)
            }
        }
    }

    if (showFeedback) {
        var note by remember { mutableStateOf("") }
        val (_, cnt) = remember { FeedbackExporter.buildFeedbackPayload(dbHelper, "") }
        AlertDialog(
            onDismissRequest = { showFeedback = false },
            title = { Text("Send Feedback & Corrections") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Saved Verified Corrections: $cnt", fontWeight = FontWeight.Bold)
                    Text("Share corrected Hills Karbi translations to improve future Beta updates.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Optional feedback note") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Column {
                    Button(
                        onClick = { FeedbackExporter.shareCorrectionsFile(context, dbHelper, note); showFeedback = false },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Send .JSON File (Email / Chat)")
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { FeedbackExporter.submitViaGitHubIssue(context, dbHelper, note); showFeedback = false },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Submit Directly to GitHub Issues")
                    }
                }
            },
            dismissButton = { TextButton(onClick = { showFeedback = false }) { Text("Close") } }
        )
    }
}

@Composable
fun TranslateTab(dbHelper: KlieDatabaseHelper, onnxEngine: MiniMindOnnxEngine, onSpeak: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var enToMjw by remember { mutableStateOf(true) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(listOf<TranslationMatch>()) }
    var editing by remember { mutableStateOf<TranslationMatch?>(null) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        AssistChip(
            onClick = { enToMjw = !enToMjw },
            label = { Text(if (enToMjw) "English ➔ Hills Karbi (SOV)" else "Hills Karbi ➔ English") },
            leadingIcon = { Icon(Icons.Default.SwapHoriz, null) }
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(history) { item ->
                Card(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${item.sourceLabel} •${item.latencyMs} ms", style = MaterialTheme.typography.labelSmall)
                        Text("EN: ${item.english}")
                        Text("MJW: ${item.karbi}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onSpeak(item.karbi) }) { Text("Speak") }
                            OutlinedButton(onClick = { editing = item }) { Text("Fix") }
                        }
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text("Enter English or Karbi...") })
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = {
                val q = input.trim()
                if (q.isEmpty() || busy) return@FilledIconButton
                input = ""
                scope.launch {
                    busy = true
                    val hit = dbHelper.lookupExactOrVerified(q, enToMjw) ?: run {
                        val t0 = System.nanoTime()
                        val g = onnxEngine.translateText(q, enToMjw)
                        TranslationMatch(g.english, g.karbi, "MiniMind-3V INT8 (${String.format("%.1f", g.tokensPerSec)} tok/s)", (System.nanoTime() - t0) / 1_000_000L, false)
                    }
                    history = listOf(hit) + history
                    busy = false
                }
            }) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
        }
    }

    editing?.let { target ->
        var fixed by remember { mutableStateOf(target.karbi) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Verify Karbi Translation") },
            text = { OutlinedTextField(value = fixed, onValueChange = { fixed = it }, label = { Text("Verified Hills Karbi") }) },
            confirmButton = {
                Button(onClick = {
                    dbHelper.saveUserCorrection(target.english, fixed, target.karbi)
                    history = history.map { if (it == target) it.copy(karbi = fixed, sourceLabel = "User Verified Override") else it }
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } }
        )
    }
}

@Composable
fun VisualScanTab(onnxEngine: MiniMindOnnxEngine, onSpeak: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var res by remember { mutableStateOf<Pair<String, String>?>(null) }
    var busy by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            busy = true
            val bmp = if (Build.VERSION.SDK_INT >= 28) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, _, _ -> d.isMutableRequired = true }
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(ctx.contentResolver, uri)
            }
            val r = onnxEngine.describeAndTranslateImage(bmp)
            res = r.english to r.karbi
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Button(onClick = { picker.launch("image/*") }, enabled = !busy) { Text("Select Image for Karbi Scan") }
        if (busy) CircularProgressIndicator(Modifier.padding(12.dp))
        res?.let { (en, mjw) ->
            Card(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("EN: $en")
                    Text("MJW: $mjw", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { onSpeak(mjw) }) { Text("Pronounce") }
                }
            }
        }
    }
}

@Composable
fun DrillsTab(dbHelper: KlieDatabaseHelper, onSpeak: (String) -> Unit) {
    val drills = remember { dbHelper.getRandomDrills(20) }
    var idx by remember { mutableIntStateOf(0) }
    var show by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (drills.isEmpty()) { Text("No drills loaded"); return@Column }
        val (en, mjw) = drills[idx % drills.size]
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(en, style = MaterialTheme.typography.headlineSmall)
                if (show) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(mjw, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { onSpeak(mjw) }) { Text("Listen") }
                }
            }
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { show = !show }) { Text(if (show) "Hide" else "Show Karbi") }
            OutlinedButton(onClick = { idx++; show = false }) { Text("Next") }
        }
    }
}

@Composable
fun LexiconTab(dbHelper: KlieDatabaseHelper, onSpeak: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    val list by remember(q) { mutableStateOf(dbHelper.searchLexicon(q)) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        OutlinedTextField(value = q, onValueChange = { q = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Search Karbi or English...") })
        LazyColumn(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.id }) { e ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(e.karbi, fontWeight = FontWeight.Bold)
                            Text("${e.english} (${e.pos})")
                        }
                        IconButton(onClick = { onSpeak(e.karbi) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Speak") }
                    }
                }
            }
        }
    }
}
