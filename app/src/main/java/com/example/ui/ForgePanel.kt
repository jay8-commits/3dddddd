package com.example.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.BodyStyle
import com.example.model.EngineRuntimeType
import com.example.model.ImageTo3DEngine
import com.example.model.InputMode
import com.example.model.OpenSource3DEngines
import com.example.model.SubjectType
import com.example.model.ViewAngleSlot

@Composable
fun ForgePanel(
    state: StudioUiState,
    onSetInputMode: (InputMode) -> Unit,
    onPickPhoto: (Uri) -> Unit,
    onUploadSheet: (Uri) -> Unit,
    onPickAnglePhoto: (ViewAngleSlot, Uri) -> Unit,
    onRemoveAnglePhoto: (ViewAngleSlot) -> Unit,
    onSelectSample: (StarterSample) -> Unit,
    onSetSubjectOverride: (SubjectType?) -> Unit,
    onSelectEngine: (String) -> Unit,
    onSelectEngineFilter: (EngineFilter) -> Unit,
    onSelectBodyStyle: (BodyStyle) -> Unit,
    onDepthScaleChange: (Float) -> Unit,
    onGenerate3D: () -> Unit,
    onGoToMoves: () -> Unit,
    onOpenCloudSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingSlot by remember { mutableStateOf(ViewAngleSlot.FRONT) }

    val singlePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> uri?.let(onPickPhoto) }
    )
    val sheetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> uri?.let(onUploadSheet) }
    )
    val anglePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> uri?.let { onPickAnglePhoto(pendingSlot, it) } }
    )

    var showAdvanced by remember { mutableStateOf(false) }

    val filteredEngines = remember(state.engineFilter) {
        when (state.engineFilter) {
            EngineFilter.ALL -> OpenSource3DEngines.all
            EngineFilter.INSTANT -> OpenSource3DEngines.all.filter { it.runtimeType == EngineRuntimeType.ON_DEVICE_INSTANT }
            EngineFilter.CLOUD -> OpenSource3DEngines.all.filter { it.runtimeType == EngineRuntimeType.CLOUD_OPEN_SOURCE }
        }
    }

    val effectiveSubject = state.subjectOverride ?: state.aiProfile?.subjectType ?: SubjectType.HUMANOID

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // STEP 1: Pick Image / Character Sheet / Multi-Angle Set
        item {
            StepSectionHeader(step = "1", title = "Upload Reference (Any Object or Sheet)")
            Spacer(Modifier.height(8.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.large
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // 3-Mode Input Selector
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(InputMode.entries) { mode ->
                            FilterChip(
                                selected = state.inputMode == mode,
                                onClick = { onSetInputMode(mode) },
                                label = { Text(mode.label, maxLines = 1) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = when (mode) {
                                            InputMode.SINGLE_PHOTO -> Icons.Filled.PhotoLibrary
                                            InputMode.CHARACTER_SHEET -> Icons.Filled.ViewCarousel
                                            InputMode.MULTI_ANGLE -> Icons.Filled.GridView
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier.testTag("input_mode_${mode.name.lowercase()}")
                            )
                        }
                    }

                    when (state.inputMode) {
                        InputMode.SINGLE_PHOTO -> {
                            SinglePhotoSection(
                                state = state,
                                onUploadClick = {
                                    singlePhotoLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                onSelectSample = onSelectSample
                            )
                        }

                        InputMode.CHARACTER_SHEET -> {
                            CharacterSheetSection(
                                state = state,
                                onUploadSheetClick = {
                                    sheetLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                onReplaceSlotClick = { slot ->
                                    pendingSlot = slot
                                    anglePhotoLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                onRemoveSlotClick = onRemoveAnglePhoto
                            )
                        }

                        InputMode.MULTI_ANGLE -> {
                            MultiAngleGridSection(
                                angleBitmaps = state.angleBitmaps,
                                onPickSlot = { slot ->
                                    pendingSlot = slot
                                    anglePhotoLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                onRemoveSlot = onRemoveAnglePhoto
                            )
                        }
                    }

                    // AI Shape Classification + Subject Override Bar
                    AiShapeDetectionSection(
                        state = state,
                        effectiveSubject = effectiveSubject,
                        onSetSubjectOverride = onSetSubjectOverride
                    )
                }
            }
        }

        // STEP 2: Pick Open-Source 3D Engine
        item {
            StepSectionHeader(step = "2", title = "Pick a 3D Engine")
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Instant engines sculpt any car, prop, or multi-view sheet offline. Cloud AI connects to Hugging Face.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(EngineFilter.entries) { filter ->
                    FilterChip(
                        selected = state.engineFilter == filter,
                        onClick = { onSelectEngineFilter(filter) },
                        label = { Text(filter.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }
        }

        items(filteredEngines, key = { it.id }) { engine ->
            CleanEngineCard(
                engine = engine,
                selected = state.selectedEngineId == engine.id,
                onClick = { onSelectEngine(engine.id) }
            )
        }

        // STEP 3: Style & Generate
        item {
            StepSectionHeader(step = "3", title = "Style & Generate 3D")
            Spacer(Modifier.height(8.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.large
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (effectiveSubject.supportsHumanoidRig) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(BodyStyle.entries) { style ->
                                FilterChip(
                                    selected = state.bodyStyle == style,
                                    onClick = { onSelectBodyStyle(style) },
                                    label = { Text(style.label) }
                                )
                            }
                        }
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                text = "${effectiveSubject.label}: preserving real photo proportions & 360° surface detail without humanoid limb distortion.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showAdvanced = !showAdvanced }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Advanced Options (Depth & Cloud Token)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Icon(
                            imageVector = if (showAdvanced) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = "Toggle advanced options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    AnimatedVisibility(visible = showAdvanced) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("3D Thickness / Depth", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "${"%.1f".format(state.depthScale)}x",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = state.depthScale,
                                onValueChange = onDepthScaleChange,
                                valueRange = 0.5f..2.0f
                            )
                            OutlinedButton(
                                onClick = onOpenCloudSettings,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cloud_settings_button")
                            ) {
                                Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Hugging Face Token / Custom Space")
                            }
                        }
                    }

                    state.generationBanner?.let { banner ->
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                text = banner,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    Button(
                        onClick = onGenerate3D,
                        enabled = !state.isGenerating3D && (state.previewBitmap != null || state.angleBitmaps.isNotEmpty()),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("generate_3d_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        if (state.isGenerating3D) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (state.isAnalyzingAi) "Analyzing Angles & Shape..." else "Building 3D Model...",
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Create 3D Model", fontWeight = FontWeight.Bold)
                        }
                    }

                    if (state.character != null) {
                        TextButton(
                            onClick = onGoToMoves,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Text(
                                text = if (state.character.isArticulatedRig) "Next: Pick Moves & Animations"
                                else "Next: Showroom & 360° Showcase",
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SinglePhotoSection(
    state: StudioUiState,
    onUploadClick: () -> Unit,
    onSelectSample: (StarterSample) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                state.previewBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Selected photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.characterName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Upload any car, weapon, prop, or character",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = onUploadClick,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("upload_photo_button"),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                shape = MaterialTheme.shapes.medium
            ) {
                Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Upload")
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(STARTER_SAMPLES, key = { it.id }) { sample ->
                val selected = state.selectedSampleId == sample.id
                Surface(
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.medium)
                        .clickable { onSelectSample(sample) }
                        .testTag("sample_${sample.id}"),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Image(
                            painter = painterResource(id = sample.drawableRes),
                            contentDescription = sample.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                        )
                        Text(
                            text = sample.name,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CharacterSheetSection(
    state: StudioUiState,
    onUploadSheetClick: () -> Unit,
    onReplaceSlotClick: (ViewAngleSlot) -> Unit,
    onRemoveSlotClick: (ViewAngleSlot) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 76.dp, height = 56.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val displayBmp = state.sheetBitmap ?: state.previewBitmap
                if (displayBmp != null) {
                    Image(
                        bitmap = displayBmp.asImageBitmap(),
                        contentDescription = "Character turnaround sheet",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(Icons.Filled.ViewCarousel, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Turnaround Sheet Auto-Split",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Splits Front, Side & Back views into true 360° 3D geometry.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = onUploadSheetClick,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("upload_sheet_button"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                shape = MaterialTheme.shapes.medium
            ) {
                Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Sheet")
            }
        }

        if (state.angleBitmaps.isNotEmpty() && state.selectedSampleId == null) {
            Text(
                text = "Extracted Angles (${state.angleBitmaps.size}) — tap to swap any view",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ViewAngleSlot.entries) { slot ->
                    AngleSlotCard(
                        slot = slot,
                        bitmap = state.angleBitmaps[slot],
                        onPick = { onReplaceSlotClick(slot) },
                        onRemove = { onRemoveSlotClick(slot) },
                        modifier = Modifier.width(98.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MultiAngleGridSection(
    angleBitmaps: Map<ViewAngleSlot, Bitmap>,
    onPickSlot: (ViewAngleSlot) -> Unit,
    onRemoveSlot: (ViewAngleSlot) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Upload 2–4 photos of your car, prop, or character from different angles:",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AngleSlotCard(
                slot = ViewAngleSlot.FRONT,
                bitmap = angleBitmaps[ViewAngleSlot.FRONT],
                onPick = { onPickSlot(ViewAngleSlot.FRONT) },
                onRemove = { onRemoveSlot(ViewAngleSlot.FRONT) },
                modifier = Modifier.weight(1f)
            )
            AngleSlotCard(
                slot = ViewAngleSlot.RIGHT_SIDE,
                bitmap = angleBitmaps[ViewAngleSlot.RIGHT_SIDE],
                onPick = { onPickSlot(ViewAngleSlot.RIGHT_SIDE) },
                onRemove = { onRemoveSlot(ViewAngleSlot.RIGHT_SIDE) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AngleSlotCard(
                slot = ViewAngleSlot.BACK,
                bitmap = angleBitmaps[ViewAngleSlot.BACK],
                onPick = { onPickSlot(ViewAngleSlot.BACK) },
                onRemove = { onRemoveSlot(ViewAngleSlot.BACK) },
                modifier = Modifier.weight(1f)
            )
            AngleSlotCard(
                slot = ViewAngleSlot.LEFT_SIDE,
                bitmap = angleBitmaps[ViewAngleSlot.LEFT_SIDE],
                onPick = { onPickSlot(ViewAngleSlot.LEFT_SIDE) },
                onRemove = { onRemoveSlot(ViewAngleSlot.LEFT_SIDE) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun AngleSlotCard(
    slot: ViewAngleSlot,
    bitmap: Bitmap?,
    onPick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(92.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onPick)
            .testTag("angle_slot_${slot.name.lowercase()}"),
        color = if (bitmap != null) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = if (bitmap != null) 1.5.dp else 1.dp,
            color = if (bitmap != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = slot.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
                    shape = RoundedCornerShape(topEnd = 8.dp),
                    modifier = Modifier.align(Alignment.BottomStart)
                ) {
                    Text(
                        text = slot.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .minimumInteractiveComponentSize()
                        .testTag("clear_angle_${slot.name.lowercase()}")
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        shape = CircleShape,
                        modifier = Modifier.size(22.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Clear ${slot.label}",
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.AddPhotoAlternate,
                        contentDescription = "Add ${slot.label}",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (slot == ViewAngleSlot.FRONT) "Front *" else slot.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun AiShapeDetectionSection(
    state: StudioUiState,
    effectiveSubject: SubjectType,
    onSetSubjectOverride: (SubjectType?) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.isAnalyzingAi) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    val angleTag = "${state.angleBitmaps.size.coerceAtLeast(1)}-View"
                    val title = if (state.isAnalyzingAi) {
                        "Gemini AI Vision analyzing object shape & angles..."
                    } else {
                        "Detected: ${effectiveSubject.label} • $angleTag"
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    state.aiProfile?.summaryNote?.takeIf { it.isNotBlank() && !state.isAnalyzingAi }?.let { note ->
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        state.aiStatusNotice?.let { notice ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.testTag("ai_status_notice")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                FilterChip(
                    selected = state.subjectOverride == null,
                    onClick = { onSetSubjectOverride(null) },
                    label = { Text("Auto-Detect") },
                    modifier = Modifier.testTag("subject_override_auto")
                )
            }
            items(SubjectType.entries) { type ->
                FilterChip(
                    selected = state.subjectOverride == type,
                    onClick = { onSetSubjectOverride(type) },
                    label = { Text(type.label.substringBefore(" /")) },
                    modifier = Modifier.testTag("subject_override_${type.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
fun StepSectionHeader(step: String, title: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primary,
            shape = CircleShape,
            modifier = Modifier.size(24.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = step,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

@Composable
private fun CleanEngineCard(
    engine: ImageTo3DEngine,
    selected: Boolean,
    onClick: () -> Unit
) {
    val isOffline = engine.runtimeType == EngineRuntimeType.ON_DEVICE_INSTANT
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("engine_${engine.id}"),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = if (isOffline) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isOffline) Icons.Filled.Bolt else Icons.Filled.CloudQueue,
                        contentDescription = null,
                        tint = if (isOffline) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = engine.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        color = if (isOffline) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (isOffline) "Instant" else "Cloud",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOffline) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = engine.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (selected) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
