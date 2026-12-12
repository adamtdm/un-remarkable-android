package com.unremarkable.android.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.unremarkable.android.audio.MeetingNotebookGenerator
import com.unremarkable.android.audio.MeetingRecorderEngine
import com.unremarkable.android.audio.MeetingSubmissionPayload
import com.unremarkable.android.audio.MeetingSubmitOutcome
import com.unremarkable.android.audio.MeetingTranscriptLine
import com.unremarkable.android.audio.PendingMeetingNotebook
import com.unremarkable.android.storage.PersistentDocumentRepository
import com.unremarkable.android.ui.theme.Zinc800
import com.unremarkable.android.ui.theme.Zinc900
import com.unremarkable.core.cloud.BlobStore
import com.unremarkable.core.cloud.SyncEngine
import com.unremarkable.core.model.DocumentItem
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun MeetingRecorderDialog(
    repository: PersistentDocumentRepository,
    blobStore: BlobStore,
    syncEngine: SyncEngine? = null,
    directCompanionSubmit: (suspend (MeetingSubmissionPayload) -> Boolean)? = null,
    onNotebookCreated: (DocumentItem) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val stableMeetingId = remember { UUID.randomUUID().toString().lowercase(Locale.US) }
    val defaultTitle = remember {
        val dateStr = SimpleDateFormat("EEEE, MMM d • h:mm a", Locale.US).format(Date())
        "Meeting - $dateStr"
    }
    var meetingTitle by remember { mutableStateOf(defaultTitle) }
    var attendeesInput by remember { mutableStateOf("") }
    var userAgenda by remember { mutableStateOf("") }

    // Live Recording Engine State
    val engine = remember { MeetingRecorderEngine(context) }
    var isRecording by remember { mutableStateOf(false) }
    var durationSeconds by remember { mutableLongStateOf(0L) }
    var startedAtMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var endedAtMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var rmsVolume by remember { mutableFloatStateOf(0.1f) }
    var accumulatedTranscript by remember { mutableStateOf("") }
    var recordedSegments by remember { mutableStateOf<List<MeetingTranscriptLine>>(emptyList()) }
    var livePartialText by remember { mutableStateOf("") }
    var recordedAudioFile by remember { mutableStateOf<File?>(null) }
    var isCreatingNotebook by remember { mutableStateOf(false) }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    // Permission launcher
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasMicPermission = isGranted
        if (isGranted) {
            startedAtMs = System.currentTimeMillis()
            isRecording = true
            engine.startRecording(meetingTitle)
        } else {
            Toast.makeText(context, "Microphone permission is required to record & transcribe meetings.", Toast.LENGTH_LONG).show()
        }
    }

    // Auto-prompt permission on open if not yet granted
    LaunchedEffect(Unit) {
        if (!hasMicPermission) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Connect engine callbacks
    LaunchedEffect(engine) {
        engine.onTranscriptChanged = { full, partial ->
            accumulatedTranscript = full
            livePartialText = partial
        }
        engine.onRmsChanged = { rms ->
            rmsVolume = rms
        }
        engine.onDurationTick = { sec ->
            durationSeconds = sec
        }
        engine.onErrorOccurred = { err ->
            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(engine) {
        onDispose {
            engine.release()
        }
    }

    Dialog(
        onDismissRequest = {
            if (isRecording) {
                engine.stopRecording()
            }
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = CircleShape,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Mic,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Meeting Companion",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Saves directly to your Meeting Notes folder",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(onClick = {
                        if (isRecording) engine.stopRecording()
                        onDismiss()
                    }) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Meeting Title
                OutlinedTextField(
                    value = meetingTitle,
                    onValueChange = { meetingTitle = it },
                    label = { Text("Meeting Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Microphone Permission Banner (if not yet granted)
                if (!hasMicPermission) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.MicOff, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                                Text(
                                    text = "Microphone Permission Needed",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            Text(
                                text = "Android requires your permission to access the microphone for live meeting audio recording and voice transcription.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Button(
                                onClick = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                )
                            ) {
                                Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Grant Microphone Permission")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                }

                // Live Audio & Voice Transcription View
                Surface(
                    color = Zinc900,
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Zinc800),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        // Status Bar: Pulsing indicator & Timer
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isRecording) {
                                    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
                                    val scale by infiniteTransition.animateFloat(
                                        initialValue = 0.8f,
                                        targetValue = 1.3f,
                                        animationSpec = infiniteRepeatable(
                                            animation = tween(600, easing = FastOutSlowInEasing),
                                            repeatMode = RepeatMode.Reverse
                                        ),
                                        label = "scale"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .scale(scale)
                                            .background(Color(0xFFEF4444), CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "RECORDING & TRANSCRIBING",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFEF4444)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .background(Color(0xFF71717A), CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (hasMicPermission) "MIC READY" else "MIC WAITING",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFFA1A1AA)
                                    )
                                }
                            }

                            Text(
                                text = MeetingRecorderEngine.formatDuration(durationSeconds),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Sound Waveform Bars Animation
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val barCount = 20
                            for (i in 0 until barCount) {
                                val factor = if (isRecording) {
                                    ((Math.sin((i.toDouble() + (durationSeconds * 2)) * 0.8).toFloat() + 1.2f) * rmsVolume * 0.5f).coerceIn(0.1f, 1.0f)
                                } else {
                                    0.1f
                                }
                                Box(
                                    modifier = Modifier
                                        .width(4.dp)
                                        .fillMaxHeight(factor)
                                        .background(
                                            if (isRecording) Color(0xFF3B82F6) else Color(0xFF3F3F46),
                                            RoundedCornerShape(2.dp)
                                        )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Live Transcript Box
                        Text(
                            text = "Live Meeting Transcript",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFA1A1AA)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp, max = 220.dp)
                                .padding(top = 4.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF18181B))
                                .border(1.dp, Color(0xFF27272A), RoundedCornerShape(8.dp))
                                .padding(10.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            val displayString = buildString {
                                if (accumulatedTranscript.isNotBlank()) {
                                    append(accumulatedTranscript)
                                }
                                if (livePartialText.isNotBlank()) {
                                    if (isNotEmpty()) append(" ")
                                    append("⏳ $livePartialText...")
                                }
                            }

                            if (displayString.isBlank()) {
                                Text(
                                    text = if (isRecording) "Listening... Speak naturally." else "Press Start Recording to begin live speech-to-text.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF71717A)
                                )
                            } else {
                                Text(
                                    text = displayString,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFF4F4F5),
                                    lineHeight = MaterialTheme.typography.bodySmall.lineHeight
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // Recording Toggle Button
                        if (!isRecording) {
                            Button(
                                onClick = {
                                    if (hasMicPermission) {
                                        startedAtMs = System.currentTimeMillis()
                                        isRecording = true
                                        engine.startRecording(meetingTitle)
                                    } else {
                                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Mic, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Start Meeting Recording")
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    val result = engine.stopRecording()
                                    isRecording = false
                                    recordedAudioFile = result.audioFile
                                    accumulatedTranscript = result.transcript
                                    recordedSegments = result.transcriptLines
                                    startedAtMs = result.startedAtMs
                                    endedAtMs = result.endedAtMs
                                },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Stop Recording")
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Optional Attendees Input (used by UNREMARKABLE-MEETING v1 header)
                OutlinedTextField(
                    value = attendeesInput,
                    onValueChange = { attendeesInput = it },
                    label = { Text("Attendees (optional, comma-separated)") },
                    placeholder = { Text("e.g. Alice, Bob") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Agenda / Personal Notes Input
                OutlinedTextField(
                    value = userAgenda,
                    onValueChange = { userAgenda = it },
                    label = { Text("Agenda / My Meeting Notes") },
                    placeholder = { Text("e.g. Key decisions, action items, and personal notes") },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Default Handoff Action: Send for AI notes (Companion API or pending-meeting typed notebook)
                if (syncEngine != null) {
                    Button(
                        onClick = {
                            coroutineScope.launch {
                                isCreatingNotebook = true
                                try {
                                    if (isRecording) {
                                        val res = engine.stopRecording()
                                        isRecording = false
                                        recordedAudioFile = res.audioFile
                                        accumulatedTranscript = res.transcript
                                        recordedSegments = res.transcriptLines
                                        startedAtMs = res.startedAtMs
                                        endedAtMs = res.endedAtMs
                                    } else if (endedAtMs < startedAtMs) {
                                        endedAtMs = System.currentTimeMillis()
                                    }

                                    val segments = recordedSegments.ifEmpty {
                                        PendingMeetingNotebook.parseTranscriptText(accumulatedTranscript)
                                    }
                                    val attendees = attendeesInput
                                        .split(",")
                                        .map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                    val payload = MeetingSubmissionPayload(
                                        id = stableMeetingId,
                                        title = meetingTitle.ifBlank { defaultTitle },
                                        startedAtMs = startedAtMs,
                                        endedAtMs = endedAtMs.coerceAtLeast(startedAtMs),
                                        attendees = attendees,
                                        notes = userAgenda,
                                        transcript = segments
                                    )

                                    when (
                                        val outcome = PendingMeetingNotebook.submitMeeting(
                                            payload = payload,
                                            syncEngine = syncEngine,
                                            repository = repository,
                                            directCompanionSubmit = directCompanionSubmit
                                        )
                                    ) {
                                        is MeetingSubmitOutcome.SentToCompanion -> {
                                            Toast.makeText(
                                                context,
                                                "Sent meeting for AI notes",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            onDismiss()
                                        }
                                        is MeetingSubmitOutcome.SavedPendingNotebook -> {
                                            Toast.makeText(
                                                context,
                                                "Queued \"${outcome.document.visibleName}\" in Meeting Notes for AI notes",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            onNotebookCreated(outcome.document)
                                            onDismiss()
                                        }
                                    }
                                } catch (e: Exception) {
                                    Toast.makeText(context, "Submission error: ${e.message}", Toast.LENGTH_LONG).show()
                                } finally {
                                    isCreatingNotebook = false
                                }
                            }
                        },
                        enabled = !isCreatingNotebook,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isCreatingNotebook) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Sending for AI Notes...")
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Send for AI notes")
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                }

                // Alternative Action: Save transcript as PDF
                OutlinedButton(
                    onClick = {
                        coroutineScope.launch {
                            isCreatingNotebook = true
                            try {
                                if (isRecording) {
                                    val res = engine.stopRecording()
                                    isRecording = false
                                    recordedAudioFile = res.audioFile
                                    accumulatedTranscript = res.transcript
                                    recordedSegments = res.transcriptLines
                                    startedAtMs = res.startedAtMs
                                    endedAtMs = res.endedAtMs
                                }

                                val notebook = MeetingNotebookGenerator.generateMeetingNotebook(
                                    repository = repository,
                                    blobStore = blobStore,
                                    meetingTitle = meetingTitle,
                                    durationSeconds = durationSeconds,
                                    userAgenda = userAgenda,
                                    transcriptText = accumulatedTranscript,
                                    audioFile = recordedAudioFile
                                )

                                Toast.makeText(context, "Saved \"${notebook.visibleName}\" to Meeting Notes", Toast.LENGTH_SHORT).show()
                                onNotebookCreated(notebook)
                                onDismiss()
                            } catch (e: Exception) {
                                Toast.makeText(context, "Creation error: ${e.message}", Toast.LENGTH_LONG).show()
                            } finally {
                                isCreatingNotebook = false
                            }
                        }
                    },
                    enabled = !isCreatingNotebook,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.PictureAsPdf, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Save transcript as PDF")
                }
            }
        }
    }
}
