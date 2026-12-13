package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.AnimationLibrary
import com.example.model.CameraPreset
import com.example.renderer.CharacterPreviewView

@Composable
fun StudioScreen(viewModel: StudioViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val hfToken by viewModel.hfToken.collectAsStateWithLifecycle()
    val customSpace by viewModel.customSpace.collectAsStateWithLifecycle()
    val exportHistory by viewModel.exportHistory.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showCloudDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.statusSnackbar) {
        val msg = state.statusSnackbar ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearMessage()
    }

    if (showCloudDialog) {
        CloudSettingsDialog(
            initialToken = hfToken,
            initialSpace = customSpace,
            onDismiss = { showCloudDialog = false },
            onSave = { tok, sp ->
                viewModel.saveCloudSettings(tok, sp)
                showCloudDialog = false
            }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            val isWide = maxWidth >= 720.dp

            if (isWide) {
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.statusBarsPadding()
                    ) {
                        Spacer(Modifier.height(12.dp))
                        StudioTab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = state.activeTab == tab,
                                onClick = { viewModel.setTab(tab) },
                                icon = { TabIcon(tab) },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("tab_${tab.name.lowercase()}")
                            )
                        }
                    }

                    ViewportStage(
                        viewModel = viewModel,
                        state = state,
                        modifier = Modifier
                            .weight(0.50f)
                            .fillMaxHeight()
                    )

                    StudioDeckContent(
                        viewModel = viewModel,
                        state = state,
                        exportHistory = exportHistory,
                        onOpenCloudSettings = { showCloudDialog = true },
                        modifier = Modifier
                            .weight(0.50f)
                            .fillMaxHeight()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    ViewportStage(
                        viewModel = viewModel,
                        state = state,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.40f)
                    )

                    StudioDeckContent(
                        viewModel = viewModel,
                        state = state,
                        exportHistory = exportHistory,
                        onOpenCloudSettings = { showCloudDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.60f)
                    )

                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        modifier = Modifier.navigationBarsPadding()
                    ) {
                        StudioTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = state.activeTab == tab,
                                onClick = { viewModel.setTab(tab) },
                                icon = { TabIcon(tab) },
                                label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier.testTag("tab_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewportStage(
    viewModel: StudioViewModel,
    state: StudioUiState,
    modifier: Modifier = Modifier
) {
    val activeMoveName = if (state.comboSequenceIds.isNotEmpty()) {
        "${state.comboSequenceIds.size}-Move Combo"
    } else {
        AnimationLibrary.findById(state.activeAnimationId).name
    }

    Box(modifier = modifier.background(Color(0xFF0E131D))) {
        CharacterPreviewView(
            renderer = viewModel.renderer,
            character = state.character,
            animationId = state.activeAnimationId,
            comboSequenceIds = state.comboSequenceIds,
            isPlaying = state.isPlaying,
            playbackSpeed = state.playbackSpeed,
            backdrop = state.backdrop,
            showWireframe = state.showWireframe,
            autoOrbit = state.autoOrbit,
            modifier = Modifier.fillMaxSize()
        )

        // Clean, uncluttered Top HUD
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(
                        text = state.character?.name ?: "RigForge 3D",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White
                    )
                    val hudSubtitle = state.character?.let { ch ->
                        "${ch.subjectType.label} • ${ch.reconstructionSource.label} (${ch.viewAngleCount}-view)"
                    } ?: "Drag to rotate • Pinch to zoom"
                    Text(
                        text = hudSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ViewportRoundButton(
                    active = state.autoOrbit,
                    onClick = viewModel::toggleAutoOrbit,
                    icon = {
                        Icon(
                            Icons.Filled.Autorenew,
                            contentDescription = "Auto rotate",
                            tint = Color.White
                        )
                    }
                )
                ViewportRoundButton(
                    active = state.isPlaying,
                    onClick = viewModel::togglePlayPause,
                    icon = {
                        Icon(
                            if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = "Play or pause",
                            tint = Color.White
                        )
                    }
                )
            }
        }

        // Clean Bottom Camera Angle Bar + Current Move Label
        LazyRow(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.secondary,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = activeMoveName,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
            items(CameraPreset.entries) { preset ->
                FilterChip(
                    selected = state.cameraPreset == preset,
                    onClick = { viewModel.applyCameraPreset(preset) },
                    label = {
                        Text(
                            preset.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = Color.Black.copy(alpha = 0.48f),
                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.88f)
                    ),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                    modifier = Modifier.height(30.dp)
                )
            }
        }
    }
}

@Composable
private fun ViewportRoundButton(
    active: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Surface(
        color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.90f)
        else Color.Black.copy(alpha = 0.55f),
        shape = CircleShape
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(42.dp)
        ) {
            icon()
        }
    }
}

@Composable
private fun StudioDeckContent(
    viewModel: StudioViewModel,
    state: StudioUiState,
    exportHistory: List<com.example.export.ExportedVideoRecord>,
    onOpenCloudSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.background(MaterialTheme.colorScheme.background)) {
        when (state.activeTab) {
            StudioTab.FORGE -> ForgePanel(
                state = state,
                onSetInputMode = viewModel::setInputMode,
                onPickPhoto = viewModel::selectUserPhoto,
                onUploadSheet = viewModel::uploadTurnaroundSheet,
                onPickAnglePhoto = viewModel::selectAnglePhoto,
                onRemoveAnglePhoto = viewModel::removeAnglePhoto,
                onSelectSample = viewModel::selectStarterSample,
                onSetSubjectOverride = viewModel::setSubjectOverride,
                onSelectEngine = viewModel::selectEngine,
                onSelectEngineFilter = viewModel::setEngineFilter,
                onSelectBodyStyle = viewModel::setBodyStyle,
                onDepthScaleChange = viewModel::setDepthScale,
                onGenerate3D = { viewModel.generate3DCharacter() },
                onGoToMoves = { viewModel.setTab(StudioTab.MOVES) },
                onOpenCloudSettings = onOpenCloudSettings
            )
            StudioTab.MOVES -> MovesPanel(
                state = state,
                onSelectAnimation = viewModel::selectAnimation,
                onAddToCombo = viewModel::addToCombo,
                onRemoveFromCombo = viewModel::removeFromComboAt,
                onClearCombo = viewModel::clearCombo,
                onCategoryChange = viewModel::setMoveCategory,
                onSearchChange = viewModel::setMoveSearch,
                onTogglePlay = viewModel::togglePlayPause,
                onSpeedChange = viewModel::setPlaybackSpeed,
                onToggleAutoOrbit = viewModel::toggleAutoOrbit,
                onGoToExport = { viewModel.setTab(StudioTab.EXPORT) }
            )
            StudioTab.EXPORT -> ExportPanel(
                state = state,
                exportHistory = exportHistory,
                onSelectAspect = viewModel::setExportAspect,
                onSelectFps = viewModel::setExportFps,
                onSelectLoops = viewModel::setExportLoops,
                onSelectBackdrop = viewModel::setBackdrop,
                onExportMp4 = viewModel::exportMp4Video,
                onExportGlb = viewModel::exportAndShareGlb,
                onSaveToGallery = viewModel::saveRecordToGallery,
                onShareVideo = viewModel::shareRecord
            )
        }
    }
}

@Composable
private fun TabIcon(tab: StudioTab) {
    when (tab) {
        StudioTab.FORGE -> Icon(Icons.Filled.AutoAwesome, contentDescription = tab.label)
        StudioTab.MOVES -> Icon(Icons.AutoMirrored.Filled.DirectionsRun, contentDescription = tab.label)
        StudioTab.EXPORT -> Icon(Icons.Filled.MovieCreation, contentDescription = tab.label)
    }
}

@Composable
private fun CloudSettingsDialog(
    initialToken: String,
    initialSpace: String,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var token by remember(initialToken) { mutableStateOf(initialToken) }
    var space by remember(initialSpace) { mutableStateOf(initialSpace) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cloud AI Settings (Optional)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Only needed if you want to use your own Hugging Face token or a custom Gradio 3D Space.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("Hugging Face Token") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = space,
                    onValueChange = { space = it },
                    label = { Text("Custom Space ID") },
                    placeholder = { Text("stabilityai/TripoSR") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(token, space) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
