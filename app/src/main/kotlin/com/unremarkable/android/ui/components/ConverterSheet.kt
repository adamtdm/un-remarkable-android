package com.unremarkable.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.unremarkable.core.converter.ConverterConfig
import com.unremarkable.core.converter.QualityProfiles
import com.unremarkable.core.model.DeviceProfile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConverterSheet(
    fileName: String,
    hasInputSource: Boolean = true,
    isBulkImport: Boolean = false,
    bulkFileCount: Int = 0,
    canUseNoConversion: Boolean = true,
    noConversionDisabledReason: String? = null,
    defaultNoConversion: Boolean = false,
    defaultProfile: DeviceProfile = DeviceProfile.PAPER_PRO,
    isConverting: Boolean = false,
    progressMessage: String = "",
    onPickFile: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onStartConversion: (ConverterConfig) -> Unit
) {
    var selectedProfile by remember(defaultProfile) { mutableStateOf(defaultProfile) }
    var qualityStop by remember { mutableFloatStateOf(3f) }
    var splitSpreads by remember { mutableStateOf(true) }
    var mangaOrder by remember { mutableStateOf(false) }
    var noConversion by remember(fileName, isBulkImport, canUseNoConversion) {
        mutableStateOf(canUseNoConversion && defaultNoConversion)
    }

    LaunchedEffect(defaultNoConversion, canUseNoConversion) {
        if (defaultNoConversion && canUseNoConversion) {
            noConversion = true
        }
    }

    val effectiveNoConversion = canUseNoConversion && noConversion
    val currentProfile = QualityProfiles.getProfile(qualityStop.toInt())

    ModalBottomSheet(
        onDismissRequest = { if (!isConverting) onDismiss() },
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = if (isBulkImport) "Bulk Import Files" else "Document & Comic Optimizer",
                style = MaterialTheme.typography.titleLarge
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        isBulkImport && bulkFileCount > 0 -> "$bulkFileCount files selected ($fileName)"
                        hasInputSource -> fileName
                        else -> "Select a PDF, EPUB, CBZ, ZIP, Office file, or image"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (onPickFile != null) {
                    Spacer(modifier = Modifier.width(12.dp))
                    OutlinedButton(
                        onClick = onPickFile,
                        enabled = !isConverting,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            when {
                                isBulkImport -> "Change Files"
                                hasInputSource -> "Change"
                                else -> "Choose File"
                            }
                        )
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "No conversion (keep original PDF/EPUB)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (canUseNoConversion) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Text(
                        text = when {
                            !canUseNoConversion && !noConversionDisabledReason.isNullOrBlank() -> noConversionDisabledReason
                            isBulkImport -> "Keeps PDF/EPUB unchanged; Office, images & CBZ still convert"
                            else -> "Adds the original PDF or EPUB to your library unchanged"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = effectiveNoConversion,
                    onCheckedChange = { noConversion = it },
                    enabled = canUseNoConversion && !isConverting
                )
            }

            if (!effectiveNoConversion || isBulkImport) {
                HorizontalDivider()

                // Target Device Profile
                Text(text = "Target Device Profile", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    val profiles = listOf(
                        DeviceProfile.PAPER_PRO,
                        DeviceProfile.PAPER_PRO_MOVE,
                        DeviceProfile.RM2,
                        DeviceProfile.RM1
                    )
                    profiles.forEachIndexed { index, profile ->
                        SegmentedButton(
                            selected = selectedProfile == profile,
                            onClick = { selectedProfile = profile },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = profiles.size)
                        ) {
                            val label = when (profile) {
                                DeviceProfile.PAPER_PRO -> "Paper Pro"
                                DeviceProfile.PAPER_PRO_MOVE -> "Move"
                                DeviceProfile.RM2 -> "RM2"
                                DeviceProfile.RM1 -> "RM1"
                            }
                            Text(label, maxLines = 1)
                        }
                    }
                }
                Text(
                    text = "${if (selectedProfile == DeviceProfile.PAPER_PRO_MOVE) "reMarkable Paper Pro Move" else selectedProfile.displayName} • ${selectedProfile.width}×${selectedProfile.height} (${if (selectedProfile.isColor) "Color" else "Monochrome"})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 5-Stop Quality Slider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "Quality Stop: ${currentProfile.name} (${currentProfile.stop}/5)", style = MaterialTheme.typography.labelLarge)
                }

                Slider(
                    value = qualityStop,
                    onValueChange = { qualityStop = it },
                    valueRange = 1f..5f,
                    steps = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = currentProfile.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }

                // Toggles
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Split two-page spreads", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Detects landscape double pages and splits into portrait halves",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = splitSpreads,
                        onCheckedChange = { splitSpreads = it }
                    )
                }

                if (splitSpreads) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "Manga reading order (RTL)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "Reads right-to-left: splits right half first, then left half",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = mangaOrder,
                            onCheckedChange = { mangaOrder = it }
                        )
                    }
                }
            }

            if (isConverting) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(text = progressMessage, style = MaterialTheme.typography.bodySmall)
                }
            } else {
                val buttonLabel = when {
                    isBulkImport && effectiveNoConversion -> "Import $bulkFileCount Files"
                    isBulkImport -> "Convert & Import $bulkFileCount Files"
                    effectiveNoConversion -> "Import Original to Library"
                    else -> "Optimize & Save to Library"
                }
                Button(
                    onClick = {
                        val config = ConverterConfig(
                            targetProfile = selectedProfile,
                            qualityStop = qualityStop.toInt(),
                            splitSpreads = splitSpreads,
                            mangaOrder = mangaOrder,
                            noConversion = effectiveNoConversion
                        )
                        onStartConversion(config)
                    },
                    enabled = hasInputSource,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(buttonLabel)
                }
            }
        }
    }
}
