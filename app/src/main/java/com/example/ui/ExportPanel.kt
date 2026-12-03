package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.export.ExportedVideoRecord
import com.example.export.VideoAspectPreset
import com.example.model.AnimationLibrary
import com.example.model.StageBackdrop

@Composable
fun ExportPanel(
    state: StudioUiState,
    exportHistory: List<ExportedVideoRecord>,
    onSelectAspect: (VideoAspectPreset) -> Unit,
    onSelectFps: (Int) -> Unit,
    onSelectLoops: (Int) -> Unit,
    onSelectBackdrop: (StageBackdrop) -> Unit,
    onExportMp4: () -> Unit,
    onExportGlb: () -> Unit,
    onSaveToGallery: (ExportedVideoRecord) -> Unit,
    onShareVideo: (ExportedVideoRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeMoveSummary = if (state.comboSequenceIds.isNotEmpty()) {
        "${state.comboSequenceIds.size}-Move Combo"
    } else {
        AnimationLibrary.findById(state.activeAnimationId).name
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StepSectionHeader(step = "3", title = "Export Video & 3D File")
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Current animation: $activeMoveSummary",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        // Clean Export Settings Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.large
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Video Shape", style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(VideoAspectPreset.entries) { preset ->
                            FilterChip(
                                selected = state.exportAspect == preset,
                                onClick = { onSelectAspect(preset) },
                                label = { Text(preset.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                )
                            )
                        }
                    }

                    Text("Background Color", style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(StageBackdrop.entries) { bg ->
                            val selected = state.backdrop == bg
                            val swatchColor = Color(
                                red = bg.bgTopRgb[0],
                                green = bg.bgTopRgb[1],
                                blue = bg.bgTopRgb[2]
                            )
                            Surface(
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.medium)
                                    .clickable { onSelectBackdrop(bg) },
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(swatchColor)
                                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                    )
                                    Text(bg.label, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Smoothness", style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(30 to "30 fps", 60 to "60 fps").forEach { (fps, label) ->
                                    FilterChip(
                                        selected = state.exportFps == fps,
                                        onClick = { onSelectFps(fps) },
                                        label = { Text(label) }
                                    )
                                }
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Duration", style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(1 to "1x", 2 to "2x", 3 to "3x").forEach { (loop, label) ->
                                    FilterChip(
                                        selected = state.exportLoops == loop,
                                        onClick = { onSelectLoops(loop) },
                                        label = { Text(label) }
                                    )
                                }
                            }
                        }
                    }

                    if (state.isExportingVideo || state.exportStatusText.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (state.isExportingVideo) {
                                LinearProgressIndicator(
                                    progress = { state.exportProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(CircleShape),
                                    color = MaterialTheme.colorScheme.secondary,
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            }
                            Text(
                                text = state.exportStatusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.isExportingVideo) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }

                    Button(
                        onClick = onExportMp4,
                        enabled = !state.isExportingVideo && state.character != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("export_mp4_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        ),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(Icons.Filled.MovieCreation, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (state.isExportingVideo) "Saving Video..." else "Save Video (.MP4)",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = onExportGlb,
                        enabled = state.character != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("export_glb_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(Icons.Filled.ViewInAr, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Save 3D Model (.GLB)")
                    }
                }
            }
        }

        if (exportHistory.isNotEmpty()) {
            item {
                Text(
                    text = "Saved Videos (${exportHistory.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
            items(exportHistory, key = { it.id }) { record ->
                ExportRecordCard(
                    record = record,
                    onSaveGallery = { onSaveToGallery(record) },
                    onShare = { onShareVideo(record) }
                )
            }
        }
    }
}

@Composable
private fun ExportRecordCard(
    record: ExportedVideoRecord,
    onSaveGallery: () -> Unit,
    onShare: () -> Unit
) {
    val kb = (record.fileSizeBytes / 1024L).coerceAtLeast(1L)
    val sizeText = if (kb >= 1024L) "${"%.1f".format(kb / 1024f)} MB" else "$kb KB"

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(record.moveLabel, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "${"%.1f".format(record.durationSec)}s • $sizeText",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (record.savedToGallery) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "Saved to Gallery",
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onSaveGallery,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (record.savedToGallery) "Saved" else "Gallery")
                }
                Button(
                    onClick = onShare,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }
            }
        }
    }
}
