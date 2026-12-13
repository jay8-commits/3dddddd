package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.DrawableRes
import androidx.core.graphics.scale
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.ai.AiAnalysisOutcome
import com.example.ai.AiShapeAnalyzer
import com.example.engine.AnalyzedImage
import com.example.engine.Cloud3DResult
import com.example.engine.HuggingFaceGradioClient
import com.example.engine.ImageAnalyzer
import com.example.engine.MultiViewAnalyzedSet
import com.example.engine.Universal3DReconstructor
import com.example.export.ExportedVideoRecord
import com.example.export.Mp4VideoExporter
import com.example.export.StudioPreferencesStore
import com.example.export.VideoAspectPreset
import com.example.export.VideoExportConfig
import com.example.model.AiShapeProfile
import com.example.model.AnimationCategory
import com.example.model.BodyStyle
import com.example.model.CameraPreset
import com.example.model.CrossSectionStyle
import com.example.model.EngineRuntimeType
import com.example.model.InputMode
import com.example.model.OpenSource3DEngines
import com.example.model.RiggedCharacter
import com.example.model.StageBackdrop
import com.example.model.SubjectType
import com.example.model.ViewAngleSlot
import com.example.renderer.GlCharacterRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

data class StarterSample(
    val id: String,
    val name: String,
    val subtitle: String,
    @DrawableRes val drawableRes: Int
)

val STARTER_SAMPLES = listOf(
    StarterSample("cyber_knight", "Cyber Knight", "Titanium Armor", R.drawable.img_char_cyber_knight),
    StarterSample("neon_dancer", "Neon Dancer", "Street Hoodie", R.drawable.img_char_neon_dancer),
    StarterSample("mecha_chibi", "Mecha Chibi", "Emerald Bot", R.drawable.img_char_mecha_chibi)
)

enum class StudioTab(val label: String) {
    FORGE("1. Create"),
    MOVES("2. Moves"),
    EXPORT("3. Export")
}

enum class EngineFilter(val label: String) {
    ALL("All (10)"),
    INSTANT("Instant (4)"),
    CLOUD("Cloud AI (6)")
}

data class StudioUiState(
    val activeTab: StudioTab = StudioTab.FORGE,
    val inputMode: InputMode = InputMode.SINGLE_PHOTO,
    val selectedSampleId: String? = "cyber_knight",
    val selectedPhotoUri: Uri? = null,
    val previewBitmap: Bitmap? = null,
    val sheetBitmap: Bitmap? = null,
    val angleBitmaps: Map<ViewAngleSlot, Bitmap> = emptyMap(),
    val characterName: String = "Cyber Knight",
    val selectedEngineId: String = "autorig_humanoid",
    val engineFilter: EngineFilter = EngineFilter.ALL,
    val bodyStyle: BodyStyle = BodyStyle.HEROIC,
    val depthScale: Float = 1.0f,
    val isAnalyzingAi: Boolean = false,
    val aiProfile: AiShapeProfile? = null,
    val subjectOverride: SubjectType? = null,
    val aiStatusNotice: String? = null,
    val isGenerating3D: Boolean = false,
    val generationBanner: String? = null,
    val character: RiggedCharacter? = null,

    // Animation & viewport
    val activeAnimationId: String = "dance_hiphop",
    val comboSequenceIds: List<String> = emptyList(),
    val moveCategory: AnimationCategory = AnimationCategory.ALL,
    val moveSearchQuery: String = "",
    val isPlaying: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val showWireframe: Boolean = false,
    val autoOrbit: Boolean = false,
    val backdrop: StageBackdrop = StageBackdrop.OBSIDIAN_GRID,
    val cameraPreset: CameraPreset = CameraPreset.THREE_QUARTER,

    // Export
    val exportAspect: VideoAspectPreset = VideoAspectPreset.REELS_HD,
    val exportFps: Int = 30,
    val exportLoops: Int = 2,
    val isExportingVideo: Boolean = false,
    val exportProgress: Float = 0f,
    val exportStatusText: String = "",
    val statusSnackbar: String? = null
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    val renderer = GlCharacterRenderer()
    private val prefsStore = StudioPreferencesStore(application)

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    val hfToken: StateFlow<String> = prefsStore.hfTokenFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val customSpace: StateFlow<String> = prefsStore.customSpaceFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val exportHistory: StateFlow<List<ExportedVideoRecord>> = prefsStore.exportHistoryFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        selectStarterSample(STARTER_SAMPLES.first())
    }

    fun setTab(tab: StudioTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun setInputMode(mode: InputMode) {
        val prev = _uiState.value
        if (prev.inputMode == mode) return

        if (mode == InputMode.CHARACTER_SHEET && prev.selectedSampleId == null && prev.previewBitmap != null) {
            val sourceSheet = prev.sheetBitmap ?: prev.previewBitmap
            _uiState.update {
                it.copy(
                    inputMode = mode,
                    sheetBitmap = sourceSheet,
                    aiProfile = null,
                    aiStatusNotice = null
                )
            }
            generate3DCharacter()
        } else {
            _uiState.update { it.copy(inputMode = mode) }
        }
    }

    fun selectStarterSample(sample: StarterSample) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                BitmapFactory.decodeResource(getApplication<Application>().resources, sample.drawableRes)
            }
            val starterProfile = AiShapeProfile(
                subjectType = SubjectType.HUMANOID,
                crossSectionStyle = CrossSectionStyle.ORGANIC_ROUNDED,
                depthToWidthRatio = 0.72f,
                suggestedName = sample.name,
                summaryNote = "Starter 3D Hero Character (${sample.subtitle})",
                fromGeminiAi = false
            )
            _uiState.update {
                it.copy(
                    inputMode = InputMode.SINGLE_PHOTO,
                    selectedSampleId = sample.id,
                    selectedPhotoUri = null,
                    previewBitmap = bmp,
                    sheetBitmap = null,
                    angleBitmaps = if (bmp != null) mapOf(ViewAngleSlot.FRONT to bmp) else emptyMap(),
                    characterName = sample.name,
                    aiProfile = starterProfile,
                    subjectOverride = null,
                    aiStatusNotice = null
                )
            }
            generate3DCharacter(skipAiAnalysis = true)
        }
    }

    fun selectUserPhoto(uri: Uri) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                loadBitmapFromUri(uri)
            }
            if (bmp == null) {
                showMessage("Could not decode selected image.")
                return@launch
            }
            _uiState.update {
                it.copy(
                    inputMode = InputMode.SINGLE_PHOTO,
                    selectedSampleId = null,
                    selectedPhotoUri = uri,
                    previewBitmap = bmp,
                    sheetBitmap = null,
                    angleBitmaps = mapOf(ViewAngleSlot.FRONT to bmp),
                    characterName = "Custom 3D Model",
                    aiProfile = null,
                    subjectOverride = null,
                    aiStatusNotice = null
                )
            }
            generate3DCharacter()
        }
    }

    fun uploadTurnaroundSheet(uri: Uri) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                loadBitmapFromUri(uri)
            }
            if (bmp == null) {
                showMessage("Could not decode character sheet image.")
                return@launch
            }
            _uiState.update {
                it.copy(
                    inputMode = InputMode.CHARACTER_SHEET,
                    selectedSampleId = null,
                    selectedPhotoUri = uri,
                    previewBitmap = bmp,
                    sheetBitmap = bmp,
                    angleBitmaps = mapOf(ViewAngleSlot.FRONT to bmp),
                    characterName = "Turnaround Model",
                    aiProfile = null,
                    subjectOverride = null,
                    aiStatusNotice = null
                )
            }
            generate3DCharacter()
        }
    }

    fun selectAnglePhoto(slot: ViewAngleSlot, uri: Uri) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                loadBitmapFromUri(uri)
            }
            if (bmp == null) {
                showMessage("Could not decode ${slot.label} image.")
                return@launch
            }
            _uiState.update { cur ->
                val baseAngles = if (cur.selectedSampleId != null) emptyMap() else cur.angleBitmaps
                val updated = LinkedHashMap<ViewAngleSlot, Bitmap>(baseAngles).apply {
                    put(slot, bmp)
                }
                val primaryPreview = updated[ViewAngleSlot.FRONT] ?: updated.values.firstOrNull()
                val nextName = if (cur.selectedSampleId != null || cur.characterName.isBlank()) {
                    "Multi-Angle Model"
                } else {
                    cur.characterName
                }
                cur.copy(
                    inputMode = if (cur.inputMode == InputMode.SINGLE_PHOTO) InputMode.MULTI_ANGLE else cur.inputMode,
                    selectedSampleId = null,
                    selectedPhotoUri = uri,
                    angleBitmaps = updated,
                    previewBitmap = primaryPreview,
                    characterName = nextName,
                    aiProfile = null,
                    aiStatusNotice = null
                )
            }
            generate3DCharacter()
        }
    }

    fun removeAnglePhoto(slot: ViewAngleSlot) {
        val cur = _uiState.value
        val updated = LinkedHashMap(cur.angleBitmaps).apply { remove(slot) }
        val primaryPreview = updated[ViewAngleSlot.FRONT] ?: updated.values.firstOrNull()
        _uiState.update {
            it.copy(
                angleBitmaps = updated,
                previewBitmap = primaryPreview,
                aiProfile = null,
                aiStatusNotice = null
            )
        }
        if (updated.isNotEmpty()) {
            generate3DCharacter()
        }
    }

    fun setSubjectOverride(override: SubjectType?) {
        _uiState.update { it.copy(subjectOverride = override) }
        if (_uiState.value.previewBitmap != null) {
            generate3DCharacter(reuseCachedAiProfile = true)
        }
    }

    fun selectEngine(engineId: String) {
        _uiState.update { it.copy(selectedEngineId = engineId) }
        viewModelScope.launch { prefsStore.saveSelectedEngine(engineId) }
        if (_uiState.value.previewBitmap != null &&
            OpenSource3DEngines.findById(engineId).runtimeType == EngineRuntimeType.ON_DEVICE_INSTANT
        ) {
            generate3DCharacter(reuseCachedAiProfile = true)
        }
    }

    fun setEngineFilter(filter: EngineFilter) {
        _uiState.update { it.copy(engineFilter = filter) }
    }

    fun setBodyStyle(style: BodyStyle) {
        _uiState.update { it.copy(bodyStyle = style) }
        if (_uiState.value.previewBitmap != null &&
            OpenSource3DEngines.findById(_uiState.value.selectedEngineId).runtimeType == EngineRuntimeType.ON_DEVICE_INSTANT
        ) {
            generate3DCharacter(reuseCachedAiProfile = true)
        }
    }

    fun setDepthScale(scale: Float) {
        _uiState.update { it.copy(depthScale = scale) }
    }

    fun generate3DCharacter(
        skipAiAnalysis: Boolean = false,
        reuseCachedAiProfile: Boolean = false
    ) {
        val state = _uiState.value
        val rawAngles = if (state.angleBitmaps.isNotEmpty()) {
            state.angleBitmaps
        } else {
            state.previewBitmap?.let { mapOf(ViewAngleSlot.FRONT to it) } ?: emptyMap()
        }
        val primaryBitmap = rawAngles[ViewAngleSlot.FRONT] ?: rawAngles.values.firstOrNull() ?: return
        val engine = OpenSource3DEngines.findById(state.selectedEngineId)

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isGenerating3D = true,
                    generationBanner = null
                )
            }
            try {
                // 1. Analyze primary image & compute local heuristic fallback
                val initialFrontAnalysis = withContext(Dispatchers.Default) {
                    ImageAnalyzer.analyze(primaryBitmap)
                }
                val localFallback = withContext(Dispatchers.Default) {
                    ImageAnalyzer.inferLocalHeuristicProfile(initialFrontAnalysis, state.characterName)
                }

                // 2. Run Gemini AI shape + sheet detection unless starter sample or reusing cached profile
                var workingAngles = rawAngles
                val analyzedProfile: AiShapeProfile
                if (skipAiAnalysis) {
                    analyzedProfile = state.aiProfile ?: localFallback
                } else if (reuseCachedAiProfile && state.aiProfile != null) {
                    analyzedProfile = state.aiProfile
                } else {
                    _uiState.update { it.copy(isAnalyzingAi = true) }
                    val aiInput = if (state.inputMode == InputMode.CHARACTER_SHEET && state.sheetBitmap != null && rawAngles.size <= 1) {
                        mapOf(ViewAngleSlot.FRONT to state.sheetBitmap)
                    } else {
                        rawAngles
                    }
                    val outcome = AiShapeAnalyzer.analyzeImages(
                        angleBitmaps = aiInput,
                        preferSheetDetection = (state.inputMode == InputMode.CHARACTER_SHEET),
                        fallbackProfile = localFallback,
                        context = getApplication()
                    )
                    when (outcome) {
                        is AiAnalysisOutcome.Success -> {
                            analyzedProfile = outcome.profile
                            _uiState.update {
                                it.copy(
                                    isAnalyzingAi = false,
                                    aiProfile = analyzedProfile,
                                    aiStatusNotice = null
                                )
                            }
                        }
                        is AiAnalysisOutcome.Unavailable -> {
                            analyzedProfile = outcome.fallbackProfile
                            _uiState.update {
                                it.copy(
                                    isAnalyzingAi = false,
                                    aiProfile = analyzedProfile,
                                    aiStatusNotice = outcome.errorNotice
                                )
                            }
                        }
                    }

                    // 3. Auto-split Turnaround Character Sheet if requested OR detected by AI
                    val sheetCandidate = state.sheetBitmap ?: primaryBitmap
                    val shouldTrySheetSplit = state.selectedSampleId == null &&
                        rawAngles.size <= 1 &&
                        (state.inputMode == InputMode.CHARACTER_SHEET || analyzedProfile.isTurnaroundSheet)
                    if (shouldTrySheetSplit) {
                        val splitViews = withContext(Dispatchers.Default) {
                            ImageAnalyzer.splitTurnaroundSheet(sheetCandidate, analyzedProfile.detectedPanels)
                        }
                        if (splitViews.size >= 2) {
                            workingAngles = splitViews
                            _uiState.update { cur ->
                                cur.copy(
                                    inputMode = if (cur.inputMode == InputMode.SINGLE_PHOTO) InputMode.CHARACTER_SHEET else cur.inputMode,
                                    sheetBitmap = sheetCandidate,
                                    angleBitmaps = splitViews,
                                    previewBitmap = splitViews[ViewAngleSlot.FRONT] ?: splitViews.values.first()
                                )
                            }
                        }
                    }
                }

                // 4. Apply explicit user SubjectType override if chosen
                val effectiveProfile = state.subjectOverride?.let { ov ->
                    val ovCross = when (ov) {
                        SubjectType.VEHICLE -> CrossSectionStyle.BOX_CHAMFERED
                        SubjectType.WEAPON_TOOL -> CrossSectionStyle.BLADE_TAPERED
                        SubjectType.HUMANOID -> CrossSectionStyle.ORGANIC_ROUNDED
                        else -> analyzedProfile.crossSectionStyle
                    }
                    val ovDepth = when (ov) {
                        SubjectType.VEHICLE -> max(analyzedProfile.depthToWidthRatio, 0.56f)
                        SubjectType.HUMANOID -> analyzedProfile.depthToWidthRatio.coerceIn(0.45f, 0.90f)
                        else -> analyzedProfile.depthToWidthRatio
                    }
                    analyzedProfile.copy(
                        subjectType = ov,
                        crossSectionStyle = ovCross,
                        depthToWidthRatio = ovDepth
                    )
                } ?: analyzedProfile

                // 5. Analyze all angle views in workingAngles
                val analyzedViews = withContext(Dispatchers.Default) {
                    val map = LinkedHashMap<ViewAngleSlot, AnalyzedImage>(workingAngles.size)
                    if (workingAngles === rawAngles && workingAngles.size == 1) {
                        val onlyKey = workingAngles.keys.first()
                        map[onlyKey] = initialFrontAnalysis
                    } else {
                        workingAngles.forEach { (slot, bmp) ->
                            map[slot] = ImageAnalyzer.analyze(bmp)
                        }
                    }
                    map
                }

                val primaryAnalyzed = analyzedViews[ViewAngleSlot.FRONT] ?: analyzedViews.values.first()
                val multiViewSet = MultiViewAnalyzedSet(
                    views = analyzedViews,
                    primaryFront = primaryAnalyzed,
                    aiProfile = effectiveProfile
                )

                val latestName = _uiState.value.characterName
                val finalName = if (effectiveProfile.fromGeminiAi &&
                    effectiveProfile.suggestedName.isNotBlank() &&
                    (latestName == "Custom 3D Model" ||
                        latestName == "Turnaround Model" ||
                        latestName == "Multi-Angle Model" ||
                        latestName == "Custom Hero")
                ) {
                    effectiveProfile.suggestedName
                } else {
                    latestName
                }

                val cloudSingleBmp = workingAngles[ViewAngleSlot.FRONT] ?: primaryBitmap

                // 6. Run Instant Universal / Multi-View 3D or Cloud HF + Universal Fallback
                if (engine.runtimeType == EngineRuntimeType.ON_DEVICE_INSTANT) {
                    val generated = withContext(Dispatchers.Default) {
                        Universal3DReconstructor.generateUniversal(
                            engineId = engine.id,
                            engineName = engine.name,
                            characterName = finalName,
                            multiViewSet = multiViewSet,
                            style = _uiState.value.bodyStyle,
                            depthScale = _uiState.value.depthScale
                        )
                    }
                    applyGeneratedCharacter(
                        generated = generated,
                        resolvedName = finalName,
                        banner = "${generated.subjectType.label} ready (${generated.viewAngleCount}-view • ${engine.name})"
                    )
                } else {
                    when (
                        val res = HuggingFaceGradioClient.generateFromCloudOrFallback(
                            engine = engine,
                            bitmap = cloudSingleBmp,
                            multiViewSet = multiViewSet,
                            characterName = finalName,
                            bodyStyle = _uiState.value.bodyStyle,
                            depthScale = _uiState.value.depthScale,
                            hfToken = hfToken.value,
                            customSpaceOverride = customSpace.value.takeIf { it.isNotBlank() }
                        )
                    ) {
                        is Cloud3DResult.Success -> {
                            applyGeneratedCharacter(
                                generated = res.character,
                                resolvedName = finalName,
                                banner = "Cloud 3D ready from ${engine.name} (${res.character.subjectType.label})!",
                                snackbar = "Cloud 3D mesh ready from ${engine.name}!"
                            )
                        }
                        is Cloud3DResult.FallbackToLocal -> {
                            applyGeneratedCharacter(
                                generated = res.character,
                                resolvedName = finalName,
                                banner = res.cloudNotice,
                                snackbar = res.cloudNotice
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isAnalyzingAi = false,
                        isGenerating3D = false,
                        statusSnackbar = "3D generation error: ${e.localizedMessage ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    private fun applyGeneratedCharacter(
        generated: RiggedCharacter,
        resolvedName: String,
        banner: String,
        snackbar: String? = null
    ) {
        _uiState.update { cur ->
            val wasObjAnim = cur.activeAnimationId.startsWith("obj_")
            val nextAnimId = when {
                !generated.isArticulatedRig && !wasObjAnim -> "obj_turntable"
                generated.isArticulatedRig && wasObjAnim -> "dance_hiphop"
                else -> cur.activeAnimationId
            }
            val nextCombos = if (nextAnimId != cur.activeAnimationId) emptyList() else cur.comboSequenceIds
            cur.copy(
                isAnalyzingAi = false,
                isGenerating3D = false,
                characterName = resolvedName,
                character = generated,
                activeAnimationId = nextAnimId,
                comboSequenceIds = nextCombos,
                generationBanner = banner,
                statusSnackbar = snackbar ?: cur.statusSnackbar
            )
        }
    }

    // --- Moves & Viewport controls ---
    fun selectAnimation(animationId: String) {
        _uiState.update { it.copy(activeAnimationId = animationId, isPlaying = true) }
    }

    fun addToCombo(animationId: String) {
        _uiState.update { st ->
            val updated = (st.comboSequenceIds + animationId).take(8)
            st.copy(comboSequenceIds = updated, isPlaying = true)
        }
    }

    fun removeFromComboAt(index: Int) {
        _uiState.update { st ->
            val list = st.comboSequenceIds.toMutableList()
            if (index in list.indices) list.removeAt(index)
            st.copy(comboSequenceIds = list)
        }
    }

    fun clearCombo() {
        _uiState.update { it.copy(comboSequenceIds = emptyList()) }
    }

    fun setMoveCategory(cat: AnimationCategory) {
        _uiState.update { it.copy(moveCategory = cat) }
    }

    fun setMoveSearch(q: String) {
        _uiState.update { it.copy(moveSearchQuery = q) }
    }

    fun togglePlayPause() {
        _uiState.update { it.copy(isPlaying = !it.isPlaying) }
    }

    fun setPlaybackSpeed(speed: Float) {
        _uiState.update { it.copy(playbackSpeed = speed) }
    }

    fun toggleWireframe() {
        _uiState.update { it.copy(showWireframe = !it.showWireframe) }
    }

    fun toggleAutoOrbit() {
        _uiState.update { it.copy(autoOrbit = !it.autoOrbit) }
    }

    fun setBackdrop(backdrop: StageBackdrop) {
        _uiState.update { it.copy(backdrop = backdrop) }
    }

    fun applyCameraPreset(preset: CameraPreset) {
        renderer.applyCameraPreset(preset)
        _uiState.update {
            it.copy(
                cameraPreset = preset,
                autoOrbit = (preset == CameraPreset.TURNTABLE_AUTO)
            )
        }
    }

    // --- Export Controls ---
    fun setExportAspect(aspect: VideoAspectPreset) {
        _uiState.update { it.copy(exportAspect = aspect) }
    }

    fun setExportFps(fps: Int) {
        _uiState.update { it.copy(exportFps = fps) }
    }

    fun setExportLoops(loops: Int) {
        _uiState.update { it.copy(exportLoops = loops) }
    }

    fun exportMp4Video() {
        val st = _uiState.value
        val ch = st.character ?: run {
            showMessage("Generate a 3D model first!")
            return
        }
        if (st.isExportingVideo) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isExportingVideo = true,
                    exportProgress = 0.01f,
                    exportStatusText = "Preparing 3D stage..."
                )
            }
            try {
                val config = VideoExportConfig(
                    aspectPreset = st.exportAspect,
                    fps = st.exportFps,
                    loops = st.exportLoops,
                    playbackSpeed = st.playbackSpeed,
                    backdrop = st.backdrop,
                    cameraYawDeg = renderer.cameraYawDeg,
                    cameraPitchDeg = renderer.cameraPitchDeg,
                    cameraDistance = renderer.cameraDistance,
                    autoOrbit = st.autoOrbit,
                    wireframe = st.showWireframe
                )
                val record = Mp4VideoExporter.exportMp4(
                    context = getApplication(),
                    character = ch,
                    sequenceIds = st.comboSequenceIds,
                    activeAnimId = st.activeAnimationId,
                    config = config
                ) { prog, msg ->
                    _uiState.update { it.copy(exportProgress = prog, exportStatusText = msg) }
                }

                val savedGallery = Mp4VideoExporter.saveToMoviesGallery(getApplication(), record)
                val finalRecord = record.copy(savedToGallery = savedGallery)
                prefsStore.addExportRecord(finalRecord)

                _uiState.update {
                    it.copy(
                        isExportingVideo = false,
                        exportProgress = 1f,
                        exportStatusText = if (savedGallery) {
                            "Saved MP4 to Movies/RigForge3D (${finalRecord.fileName})"
                        } else {
                            "Rendered MP4 (${finalRecord.fileName})"
                        },
                        statusSnackbar = "MP4 exported & saved to Gallery!"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isExportingVideo = false,
                        exportProgress = 0f,
                        exportStatusText = "Export failed: ${e.localizedMessage ?: "Encoder error"}",
                        statusSnackbar = "Video export failed: ${e.localizedMessage ?: "Unsupported encoder"}"
                    )
                }
            }
        }
    }

    fun saveRecordToGallery(record: ExportedVideoRecord) {
        viewModelScope.launch {
            val ok = Mp4VideoExporter.saveToMoviesGallery(getApplication(), record)
            if (ok) {
                prefsStore.markSavedToGallery(record.id)
                showMessage("Saved ${record.fileName} to Movies/RigForge3D!")
            } else {
                showMessage("File missing or could not write to Gallery.")
            }
        }
    }

    fun shareRecord(record: ExportedVideoRecord) {
        val file = java.io.File(record.filePath)
        if (!file.exists()) {
            showMessage("Video file not found on cache.")
            return
        }
        Mp4VideoExporter.shareFile(getApplication(), file, "video/mp4", "Share 3D Model Video")
    }

    fun exportAndShareGlb() {
        val ch = _uiState.value.character ?: run {
            showMessage("Generate a 3D model first!")
            return
        }
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                Mp4VideoExporter.exportGlbFile(getApplication(), ch)
            }
            val saved = Mp4VideoExporter.saveGlbToDownloads(getApplication(), file)
            if (saved) {
                showMessage("Saved ${file.name} to Downloads/RigForge3D!")
            }
            Mp4VideoExporter.shareFile(getApplication(), file, "model/gltf-binary", "Export 3D .GLB Model")
        }
    }

    fun saveCloudSettings(token: String, space: String) {
        viewModelScope.launch {
            prefsStore.saveCloudSettings(token, space)
            showMessage("Cloud Hugging Face settings saved.")
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(statusSnackbar = null) }
    }

    private fun showMessage(msg: String) {
        _uiState.update { it.copy(statusSnackbar = msg) }
    }

    private fun loadBitmapFromUri(uri: Uri): Bitmap? {
        val resolver = getApplication<Application>().contentResolver
        return try {
            val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val src = ImageDecoder.createSource(resolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                    val maxDim = maxOf(info.size.width, info.size.height)
                    if (maxDim > 1024) {
                        val scale = 1024f / maxDim
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(1),
                            (info.size.height * scale).toInt().coerceAtLeast(1)
                        )
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val raw = MediaStore.Images.Media.getBitmap(resolver, uri) ?: return null
                val maxDim = maxOf(raw.width, raw.height)
                if (maxDim > 1024) {
                    val scale = 1024f / maxDim
                    val scaled = raw.scale(
                        (raw.width * scale).toInt().coerceAtLeast(1),
                        (raw.height * scale).toInt().coerceAtLeast(1)
                    )
                    if (scaled !== raw) raw.recycle()
                    scaled
                } else {
                    raw
                }
            }
            if (decoded.config != Bitmap.Config.ARGB_8888) {
                val argb = decoded.copy(Bitmap.Config.ARGB_8888, false)
                if (argb !== decoded) decoded.recycle()
                argb
            } else {
                decoded
            }
        } catch (_: Exception) {
            null
        }
    }
}
