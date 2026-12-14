package com.unremarkable.android.ui.screens
import kotlinx.coroutines.launch

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.unremarkable.android.companion.CompanionConnectionState
import com.unremarkable.android.companion.CompanionTestResult
import com.unremarkable.android.companion.CompanionUiState
import com.unremarkable.android.storage.AccentColorPreset
import com.unremarkable.android.storage.AppSettings
import com.unremarkable.android.storage.PageTurnMode
import com.unremarkable.android.storage.ThemeMode
import com.unremarkable.android.ui.theme.computeOnAccentColor
import com.unremarkable.android.ui.theme.normalizeAccentHex
import com.unremarkable.android.ui.theme.parseHexColorOrNull
import com.unremarkable.android.ui.theme.resolveAccentColors
import com.unremarkable.android.update.RemoteReleaseInfo
import com.unremarkable.core.model.DeviceProfile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    isAuthenticated: Boolean,
    deviceId: String,
    totalCacheSizeMb: Float,
    cachedBlobCount: Int,
    appSettings: AppSettings,
    onBack: () -> Unit,
    onPairAccount: () -> Unit,
    onUnpairAccount: () -> Unit,
    onForceResync: () -> Unit,
    onClearCache: () -> Unit,
    onThemeChanged: (ThemeMode) -> Unit = {},
    onExperimentalMacUiChanged: (Boolean) -> Unit = {},
    onAccentColorChanged: (AccentColorPreset, String) -> Unit = { _, _ -> },
    defaultReadingMode: String = appSettings.defaultReadingMode,
    onDefaultReadingModeChange: (String) -> Unit = {},
    tasksNotebookSyncEnabled: Boolean = appSettings.tasksNotebookSyncEnabled,
    onTasksNotebookSyncChange: (Boolean) -> Unit = {},
    backgroundSyncEnabled: Boolean = appSettings.backgroundSyncEnabled,
    onBackgroundSyncChange: (Boolean) -> Unit = {},
    companionState: CompanionUiState = CompanionUiState(),
    initialCompanionToken: String = "",
    onSaveCompanionConfig: (url: String, token: String) -> Unit = { _, _ -> },
    onClearCompanionConfig: () -> Unit = {},
    onTestCompanionConnection: (suspend (url: String, token: String) -> CompanionTestResult)? = null,
    installedVersionName: String = "1.2.0",
    availableUpdate: RemoteReleaseInfo? = null,
    isCheckingUpdate: Boolean = false,
    isDownloadingUpdate: Boolean = false,
    updateProgress: Float = 0f,
    updateStatusMessage: String? = null,
    onCheckForUpdate: () -> Unit = {},
    onDownloadAndInstallUpdate: () -> Unit = {},
    hasTestData: Boolean = false,
    testDataDocCount: Int = 0,
    testDataTaskCount: Int = 0,
    isPopulatingTestData: Boolean = false,
    onPopulateTestData: () -> Unit = {},
    onClearTestData: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showUnpairDialog by remember { mutableStateOf(false) }
    var showCustomAccentDialog by remember { mutableStateOf(false) }
    var currentTheme by remember { mutableStateOf(appSettings.themeMode) }
    var experimentalMacUi by remember { mutableStateOf(appSettings.experimentalMacUi) }
    var currentAccentPreset by remember { mutableStateOf(appSettings.accentColorPreset) }
    var currentCustomAccentHex by remember { mutableStateOf(normalizeAccentHex(appSettings.customAccentHex)) }
    var currentProfile by remember { mutableStateOf(appSettings.defaultDeviceProfile) }
    var autoSync by remember { mutableStateOf(appSettings.autoSyncOnStart) }
    var bgSync by remember(backgroundSyncEnabled) { mutableStateOf(backgroundSyncEnabled) }
    var currentPageTurnMode by remember { mutableStateOf(appSettings.pageTurnMode) }
    var currentReadingMode by remember(defaultReadingMode) { mutableStateOf(defaultReadingMode) }
    var currentTasksSyncEnabled by remember(tasksNotebookSyncEnabled) { mutableStateOf(tasksNotebookSyncEnabled) }
    var companionUrlInput by remember(companionState.url) { mutableStateOf(companionState.url) }
    var companionTokenInput by remember(initialCompanionToken) { mutableStateOf(initialCompanionToken) }
    var showCompanionToken by remember { mutableStateOf(false) }
    var isTestingCompanion by remember { mutableStateOf(false) }
    var companionTestResult by remember { mutableStateOf<CompanionTestResult?>(null) }
    val coroutineScope = rememberCoroutineScope()

    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        modifier = modifier
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // 1. Account Section
            Text("reMarkable Account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = if (isAuthenticated) "Cloud Sync Connected" else "Not Connected",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = if (isAuthenticated) "Device ID: ${deviceId.take(8)}..." else "Pair to sync your library",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isAuthenticated) {
                            Button(
                                onClick = { showUnpairDialog = true },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Unpair")
                            }
                        } else {
                            Button(
                                onClick = onPairAccount,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Pair Now")
                            }
                        }
                    }
                }
            }

            // 1b. Companion Server Section
            Text("Companion Server", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val activeStatus = when (val tested = companionTestResult) {
                        is CompanionTestResult.Success -> tested.status
                        is CompanionTestResult.Failure -> tested.status ?: companionState.status
                        null -> companionState.status
                    }
                    val statusHeadline = when {
                        companionTestResult is CompanionTestResult.Success -> "Connected"
                        companionTestResult is CompanionTestResult.Failure ->
                            (companionTestResult as CompanionTestResult.Failure).message
                        !companionState.isConfigured -> "Not connected"
                        companionState.connectionState is CompanionConnectionState.Connected -> "Connected"
                        companionState.connectionState is CompanionConnectionState.Unreachable ->
                            companionState.unreachableBanner ?: "Companion unreachable"
                        else -> "Not connected"
                    }
                    val isErrorHeadline = companionTestResult is CompanionTestResult.Failure ||
                        companionState.connectionState is CompanionConnectionState.Unreachable
                    val isSuccessHeadline = companionTestResult is CompanionTestResult.Success ||
                        (companionTestResult == null && companionState.isConnected)

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = statusHeadline,
                            style = MaterialTheme.typography.titleSmall,
                            color = when {
                                isSuccessHeadline -> MaterialTheme.colorScheme.primary
                                isErrorHeadline -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                        )
                        if (activeStatus != null && (isSuccessHeadline || companionState.isConfigured)) {
                            val appLabel = activeStatus.app.ifBlank { "companion" }
                            val versionPart = activeStatus.version.takeIf { it.isNotBlank() }?.let { " v$it" }.orEmpty()
                            val engineLabel = if (activeStatus.engine) "Engine: On" else "Engine: Off"
                            Text(
                                text = "$appLabel$versionPart • $engineLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (activeStatus.capabilities.isNotEmpty()) {
                                Text(
                                    text = "Capabilities: ${activeStatus.capabilities.joinToString(", ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            Text(
                                text = "Connect to an Un-remarkable container or Mac server for full-text search, synced tasks, highlights, and Ask.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedTextField(
                        value = companionUrlInput,
                        onValueChange = {
                            companionUrlInput = it
                            companionTestResult = null
                        },
                        label = { Text("Companion URL") },
                        placeholder = { Text("http://192.168.1.20:8099") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = companionTokenInput,
                        onValueChange = {
                            companionTokenInput = it
                            companionTestResult = null
                        },
                        label = { Text("API Token (optional)") },
                        placeholder = { Text("Bearer token if auth is enabled") },
                        singleLine = true,
                        visualTransformation = if (showCompanionToken) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { showCompanionToken = !showCompanionToken }) {
                                Icon(
                                    imageVector = if (showCompanionToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showCompanionToken) "Hide token" else "Show token"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val tester = onTestCompanionConnection ?: return@OutlinedButton
                                if (!isTestingCompanion) {
                                    coroutineScope.launch {
                                        isTestingCompanion = true
                                        companionTestResult = tester(companionUrlInput, companionTokenInput)
                                        isTestingCompanion = false
                                    }
                                }
                            },
                            enabled = !isTestingCompanion && companionUrlInput.isNotBlank() && onTestCompanionConnection != null,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isTestingCompanion) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("Test connection")
                            }
                        }

                        Button(
                            onClick = {
                                companionTestResult = null
                                onSaveCompanionConfig(companionUrlInput, companionTokenInput)
                            },
                            enabled = !isTestingCompanion,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save")
                        }
                    }

                    if (companionState.isConfigured) {
                        TextButton(
                            onClick = {
                                companionUrlInput = ""
                                companionTokenInput = ""
                                companionTestResult = null
                                onClearCompanionConfig()
                            },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text("Disconnect companion", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            // 2. Appearance Section
            Text("Appearance & Theme", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = currentTheme == ThemeMode.SYSTEM,
                            onClick = {
                                currentTheme = ThemeMode.SYSTEM
                                appSettings.themeMode = ThemeMode.SYSTEM
                                onThemeChanged(ThemeMode.SYSTEM)
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
                        ) {
                            Text("System")
                        }
                        SegmentedButton(
                            selected = currentTheme == ThemeMode.DARK,
                            onClick = {
                                currentTheme = ThemeMode.DARK
                                appSettings.themeMode = ThemeMode.DARK
                                onThemeChanged(ThemeMode.DARK)
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3)
                        ) {
                            Text("Basalt Dark")
                        }
                        SegmentedButton(
                            selected = currentTheme == ThemeMode.LIGHT,
                            onClick = {
                                currentTheme = ThemeMode.LIGHT
                                appSettings.themeMode = ThemeMode.LIGHT
                                onThemeChanged(ThemeMode.LIGHT)
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3)
                        ) {
                            Text("Warm Paper")
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    // Accent Colour Picker (applies across Normal UI and Experimental Column Rules UI)
                    val isDarkPreview = currentTheme != ThemeMode.LIGHT
                    val resolvedActiveAccent = remember(currentAccentPreset, currentCustomAccentHex, isDarkPreview, experimentalMacUi) {
                        resolveAccentColors(
                            preset = currentAccentPreset,
                            customHex = currentCustomAccentHex,
                            darkTheme = isDarkPreview,
                            experimentalUi = experimentalMacUi
                        )
                    }
                    val resolvedMacPreviewAccent = remember(currentAccentPreset, currentCustomAccentHex, isDarkPreview) {
                        resolveAccentColors(
                            preset = currentAccentPreset,
                            customHex = currentCustomAccentHex,
                            darkTheme = isDarkPreview,
                            experimentalUi = true
                        ).accent
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Accent Colour",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Applies to buttons, tabs, switches, and highlights across both standard and experimental views.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = resolvedActiveAccent.accent.copy(alpha = 0.16f),
                            contentColor = resolvedActiveAccent.accent,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, resolvedActiveAccent.accent)
                        ) {
                            Text(
                                text = if (currentAccentPreset == AccentColorPreset.CUSTOM) currentCustomAccentHex else currentAccentPreset.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AccentColorPreset.entries.forEach { preset ->
                            val selected = currentAccentPreset == preset
                            val swatchColor = remember(preset, currentCustomAccentHex, isDarkPreview) {
                                resolveAccentColors(
                                    preset = preset,
                                    customHex = currentCustomAccentHex,
                                    darkTheme = isDarkPreview,
                                    experimentalUi = false
                                ).accent
                            }
                            Surface(
                                color = if (selected) resolvedActiveAccent.accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.background,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) resolvedActiveAccent.accent else MaterialTheme.colorScheme.outline
                                ),
                                modifier = Modifier.clickable {
                                    if (preset == AccentColorPreset.CUSTOM) {
                                        showCustomAccentDialog = true
                                    } else {
                                        currentAccentPreset = preset
                                        appSettings.accentColorPreset = preset
                                        onAccentColorChanged(preset, currentCustomAccentHex)
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val dotModifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                    when (preset) {
                                        AccentColorPreset.DEFAULT -> {
                                            val defaultLeft = if (isDarkPreview) Color(0xFFF5F4EF) else Color(0xFF181816)
                                            val defaultRight = if (isDarkPreview) Color(0xFFFF4D94) else Color(0xFFE0006B)
                                            Box(
                                                modifier = dotModifier.background(
                                                    Brush.linearGradient(listOf(defaultLeft, defaultLeft, defaultRight, defaultRight))
                                                )
                                            )
                                        }
                                        AccentColorPreset.CUSTOM -> {
                                            val customBrush = if (selected) {
                                                Brush.linearGradient(listOf(swatchColor, swatchColor))
                                            } else {
                                                Brush.sweepGradient(
                                                    listOf(
                                                        Color(0xFFFF4D94),
                                                        Color(0xFFFBBF24),
                                                        Color(0xFF34D399),
                                                        Color(0xFF5B9BFF),
                                                        Color(0xFFA78BFA),
                                                        Color(0xFFFF4D94)
                                                    )
                                                )
                                            }
                                            Box(modifier = dotModifier.background(customBrush))
                                        }
                                        else -> {
                                            Box(modifier = dotModifier.background(swatchColor))
                                        }
                                    }
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    // Experimental Mac UI ("Column Rules") Toggle with Mini Swatch
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ColumnRulesMiniSwatch(
                            isDark = isDarkPreview,
                            accentColor = resolvedMacPreviewAccent
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Experimental UI (Column Rules)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Mac app style: 1px hairline column rules, square covers, monospace chrome, customizable accent, and today & tablet panes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = experimentalMacUi,
                            onCheckedChange = { enabled ->
                                experimentalMacUi = enabled
                                appSettings.experimentalMacUi = enabled
                                onExperimentalMacUiChanged(enabled)
                            }
                        )
                    }
                }
            }

            // 3. Page Turn Interaction Section
            Text("Page Turn Interaction", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Choose whether a horizontal swipe or a tap changes pages in documents.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = currentPageTurnMode == PageTurnMode.SWIPE,
                            onClick = {
                                currentPageTurnMode = PageTurnMode.SWIPE
                                appSettings.pageTurnMode = PageTurnMode.SWIPE
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
                        ) {
                            Text("Swipe")
                        }
                        SegmentedButton(
                            selected = currentPageTurnMode == PageTurnMode.TAP,
                            onClick = {
                                currentPageTurnMode = PageTurnMode.TAP
                                appSettings.pageTurnMode = PageTurnMode.TAP
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3)
                        ) {
                            Text("Tap Edge")
                        }
                        SegmentedButton(
                            selected = currentPageTurnMode == PageTurnMode.BOTH,
                            onClick = {
                                currentPageTurnMode = PageTurnMode.BOTH
                                appSettings.pageTurnMode = PageTurnMode.BOTH
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3)
                        ) {
                            Text("Both")
                        }
                    }

                    Text(
                        text = when (currentPageTurnMode) {
                            PageTurnMode.SWIPE -> "Swipe left/right to change pages. Tapping anywhere toggles the reading controls."
                            PageTurnMode.TAP -> "Tap left or right screen edge to change pages. Swiping is disabled to avoid accidental flips."
                            PageTurnMode.BOTH -> "Both horizontal swipe and edge-tapping change pages."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = "Default Reading Mode",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Choose how documents open by default unless overridden per file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = currentReadingMode == "paged",
                            onClick = {
                                currentReadingMode = "paged"
                                appSettings.defaultReadingMode = "paged"
                                onDefaultReadingModeChange("paged")
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                        ) {
                            Text("Paged")
                        }
                        SegmentedButton(
                            selected = currentReadingMode == "scroll",
                            onClick = {
                                currentReadingMode = "scroll"
                                appSettings.defaultReadingMode = "scroll"
                                onDefaultReadingModeChange("scroll")
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                        ) {
                            Text("Continuous scroll")
                        }
                    }
                }
            }

            // 4. Default Hardware Target Profile
            Text("Default Device Profile", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val profiles = listOf(
                        DeviceProfile.PAPER_PRO,
                        DeviceProfile.PAPER_PRO_MOVE,
                        DeviceProfile.RM2,
                        DeviceProfile.RM1
                    )
                    profiles.forEach { profile ->
                        val profileLabel = if (profile == DeviceProfile.PAPER_PRO_MOVE) {
                            "reMarkable Paper Pro Move"
                        } else {
                            profile.displayName
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    currentProfile = profile
                                    appSettings.defaultDeviceProfile = profile
                                }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(profileLabel, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${profile.width}×${profile.height} (${if (profile.isColor) "Color Canvas" else "Monochrome"})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            RadioButton(
                                selected = currentProfile == profile,
                                onClick = {
                                    currentProfile = profile
                                    appSettings.defaultDeviceProfile = profile
                                }
                            )
                        }
                    }
                }
            }

            // 5. Synchronization & Cache
            Text("Sync & Storage Cache", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-sync on startup", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Checks for new notes when app opens",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = autoSync,
                            onCheckedChange = {
                                autoSync = it
                                appSettings.autoSyncOnStart = it
                            }
                        )
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Background sync", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Periodically syncs cloud library and companion cache every 30 minutes",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = bgSync,
                            onCheckedChange = { enabled ->
                                bgSync = enabled
                                appSettings.backgroundSyncEnabled = enabled
                                onBackgroundSyncChange(enabled)
                            }
                        )
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Sync Tasks from 'Tasks' notebook", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "When off, Un-remarkable won't pull tasks from the tablet's Tasks notebook so another app can manage it",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = currentTasksSyncEnabled,
                            onCheckedChange = { enabled ->
                                currentTasksSyncEnabled = enabled
                                appSettings.tasksNotebookSyncEnabled = enabled
                                onTasksNotebookSyncChange(enabled)
                            }
                        )
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Local Blob Cache", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "$cachedBlobCount blobs cached (${String.format(java.util.Locale.US, "%.1f", totalCacheSizeMb)} MB)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(onClick = onClearCache) {
                            Text("Clear")
                        }
                    }

                    HorizontalDivider()

                    OutlinedButton(
                        onClick = onForceResync,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Force Resync Entire Cloud Library")
                    }
                }
            }

            // 5. App Updates Section
            Text("App Updates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (availableUpdate != null) {
                                    "Update Ready: v${availableUpdate.versionName}"
                                } else {
                                    "Installed: v$installedVersionName"
                                },
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = updateStatusMessage ?: if (availableUpdate != null) {
                                    availableUpdate.notes.ifBlank { "A newer build is ready to install." }
                                } else {
                                    "Check for newer builds from your distribution server."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = onCheckForUpdate,
                            enabled = !isCheckingUpdate && !isDownloadingUpdate
                        ) {
                            if (isCheckingUpdate) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("Check")
                            }
                        }
                    }

                    if (isDownloadingUpdate) {
                        LinearProgressIndicator(
                            progress = { updateProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            gapSize = 0.dp,
                            drawStopIndicator = {}
                        )
                    } else if (availableUpdate != null) {
                        val sizeMb = if (availableUpdate.size > 0L) {
                            String.format(java.util.Locale.US, " (%.1f MB)", availableUpdate.size / (1024f * 1024f))
                        } else ""
                        Button(
                            onClick = onDownloadAndInstallUpdate,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Download & Install Update$sizeMb")
                        }
                    }
                }
            }

            // 6. Developer & Test Data Section
            Text("Developer & Test Data", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (hasTestData) {
                                "Test Data Loaded ($testDataDocCount items • $testDataTaskCount tasks)"
                            } else {
                                "Populate App with Test Data"
                            },
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "Adds sample folders, real .rm notebooks, multi-page PDFs, an EPUB book, a full-color comic, tasks, bookmarks, and annotations. Local only — never uploaded to reMarkable Cloud.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onPopulateTestData,
                            enabled = !isPopulatingTestData,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isPopulatingTestData) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Seeding...")
                            } else {
                                Icon(Icons.Default.Science, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(if (hasTestData) "Reset Test Data" else "Populate Test Data")
                            }
                        }

                        if (hasTestData) {
                            OutlinedButton(
                                onClick = onClearTestData,
                                enabled = !isPopulatingTestData,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Clear", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }

            // App info
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Un-remarkable for Android v$installedVersionName",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Open Source • Zero-Jailbreak Cloud Companion",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
        }
    }

    if (showCustomAccentDialog) {
        CustomAccentColorDialog(
            initialHex = currentCustomAccentHex,
            onDismiss = { showCustomAccentDialog = false },
            onConfirm = { pickedHex ->
                val normalized = normalizeAccentHex(pickedHex)
                currentCustomAccentHex = normalized
                currentAccentPreset = AccentColorPreset.CUSTOM
                appSettings.customAccentHex = normalized
                appSettings.accentColorPreset = AccentColorPreset.CUSTOM
                onAccentColorChanged(AccentColorPreset.CUSTOM, normalized)
                showCustomAccentDialog = false
            }
        )
    }

    if (showUnpairDialog) {
        AlertDialog(
            onDismissRequest = { showUnpairDialog = false },
            title = { Text("Unpair Account?") },
            text = { Text("This will unlink your device token and clear your local library and cached files.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUnpairDialog = false
                        onUnpairAccount()
                    }
                ) {
                    Text("Unpair", color = MaterialTheme.colorScheme.error)
                }
            },
                dismissButton = {
                    TextButton(onClick = { showUnpairDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }
}

@Composable
private fun CustomAccentColorDialog(
    initialHex: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val startColor = remember(initialHex) {
        parseHexColorOrNull(initialHex) ?: Color(0xFFFF4D94)
    }
    val initialHsv = remember(startColor) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(startColor.toArgb(), it) }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember { mutableFloatStateOf(initialHsv[1].coerceAtLeast(0.15f)) }
    var value by remember { mutableFloatStateOf(initialHsv[2].coerceAtLeast(0.25f)) }
    var hexInput by remember { mutableStateOf(normalizeAccentHex(initialHex)) }

    val previewColor = remember(hue, sat, value) {
        Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)))
    }
    val previewOnColor = remember(previewColor) { computeOnAccentColor(previewColor) }

    fun syncHexFromHsv(h: Float, s: Float, v: Float) {
        val rgb = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)) and 0xFFFFFF
        hexInput = String.format("#%06X", rgb)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom Accent Colour") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    color = previewColor,
                    contentColor = previewOnColor,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Accent Preview", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(hexInput, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Hue (${hue.toInt()}°)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = hue,
                        onValueChange = {
                            hue = it
                            syncHexFromHsv(hue, sat, value)
                        },
                        valueRange = 0f..360f
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Saturation (${(sat * 100).toInt()}%)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = sat,
                        onValueChange = {
                            sat = it
                            syncHexFromHsv(hue, sat, value)
                        },
                        valueRange = 0f..1f
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Brightness (${(value * 100).toInt()}%)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = value,
                        onValueChange = {
                            value = it
                            syncHexFromHsv(hue, sat, value)
                        },
                        valueRange = 0.2f..1f
                    )
                }

                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { raw ->
                        val trimmed = raw.take(7)
                        hexInput = trimmed
                        parseHexColorOrNull(trimmed)?.let { parsed ->
                            val hsv = FloatArray(3)
                            android.graphics.Color.colorToHSV(parsed.toArgb(), hsv)
                            hue = hsv[0]
                            sat = hsv[1]
                            value = hsv[2]
                        }
                    },
                    label = { Text("Hex Colour (#RRGGBB)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val finalHex = parseHexColorOrNull(hexInput)?.let { normalizeAccentHex(hexInput) }
                        ?: String.format("#%06X", previewColor.toArgb() and 0xFFFFFF)
                    onConfirm(finalHex)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = previewColor,
                    contentColor = previewOnColor
                )
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ColumnRulesMiniSwatch(
    isDark: Boolean,
    accentColor: Color = if (isDark) Color(0xFFFF4D94) else Color(0xFFE0006B)
) {
    val bg = if (isDark) Color(0xFF0B0B0C) else Color(0xFFFFFFFF)
    val line = if (isDark) Color(0xFF26272A) else Color(0xFFE3E3E3)
    val border = if (isDark) Color(0xFF4A4B4F) else Color(0xFFBDBDBD)

    Row(
        modifier = Modifier
            .size(width = 56.dp, height = 38.dp)
            .background(bg)
            .border(1.dp, border)
    ) {
        // Main library column (2fr) with customizable accent bar
        Box(
            modifier = Modifier
                .weight(2f)
                .fillMaxHeight()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp)
                    .height(1.dp)
                    .background(line)
            )
            Box(
                modifier = Modifier
                    .padding(start = 4.dp, top = 12.dp)
                    .size(width = 14.dp, height = 5.dp)
                    .background(accentColor)
            )
        }
        Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(line))
        // Today column (1fr)
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp)
                    .height(1.dp)
                    .background(line)
            )
        }
        Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(line))
        // Tablet column (1fr)
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp)
                    .height(1.dp)
                    .background(line)
            )
        }
    }
}
