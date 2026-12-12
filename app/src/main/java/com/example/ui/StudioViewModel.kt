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
import com.example.engine.Cloud3DResult
import com.example.engine.HuggingFaceGradioClient
import com.example.engine.ImageAnalyzer
import com.example.engine.OnDevice3DGenerator
import com.example.export.ExportedVideoRecord
import com.example.export.Mp4VideoExporter
import com.example.export.StudioPreferencesStore
import com.example.export.VideoAspectPreset
import com.example.export.VideoExportConfig
import com.example.model.AnimationCategory
import com.example.model.AnimationLibrary
import com.example.model.BodyStyle
import com.example.model.CameraPreset
import com.example.model.EngineRuntimeType
import com.example.model.OpenSource3DEngines
import com.example.model.RiggedCharacter
import com.example.model.StageBackdrop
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
    val selectedSampleId: String? = "cyber_knight",
    val selectedPhotoUri: Uri? = null,
    val previewBitmap: Bitmap? = null,
    val characterName: String = "Cyber Knight",
    val selectedEngineId: String = "autorig_humanoid",
    val engineFilter: EngineFilter = EngineFilter.ALL,
    val bodyStyle: BodyStyle = BodyStyle.HEROIC,
    val depthScale: Float = 1.0f,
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

    fun selectStarterSample(sample: StarterSample) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                BitmapFactory.decodeResource(getApplication<Application>().resources, sample.drawableRes)
            }
            _uiState.update {
                it.copy(
                    selectedSampleId = sample.id,
                    selectedPhotoUri = null,
                    previewBitmap = bmp,
                    characterName = sample.name
                )
            }
            generate3DCharacter()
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
                    selectedSampleId = null,
                    selectedPhotoUri = uri,
                    previewBitmap = bmp,
                    characterName = "Custom Hero"
                )
            }
            generate3DCharacter()
        }
    }

    fun selectEngine(engineId: String) {
        _uiState.update { it.copy(selectedEngineId = engineId) }
        viewModelScope.launch { prefsStore.saveSelectedEngine(engineId) }
        if (_uiState.value.previewBitmap != null &&
            OpenSource3DEngines.findById(engineId).runtimeType == EngineRuntimeType.ON_DEVICE_INSTANT
        ) {
            generate3DCharacter()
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
            generate3DCharacter()
        }
    }

    fun setDepthScale(scale: Float) {
        _uiState.update { it.copy(depthScale = scale) }
    }

    fun generate3DCharacter() {
        val state = _uiState.value
        val bitmap = state.previewBitmap ?: return
        val engine = OpenSource3DEngines.findById(state.selectedEngineId)

        viewModelScope.launch {
            _uiState.update { it.copy(isGenerating3D = true, generationBanner = null) }
            try {
                val analysis = withContext(Dispatchers.Default) {
                    ImageAnalyzer.analyze(bitmap)
                }
                if (engine.runtimeType == EngineRuntimeType.ON_DEVICE_INSTANT) {
                    val generated = withContext(Dispatchers.Default) {
                        OnDevice3DGenerator.generate(
                            engineId = engine.id,
                            engineName = engine.name,
                            characterName = state.characterName,
                            analysis = analysis,
                            style = state.bodyStyle,
                            depthScale = state.depthScale
                        )
                    }
                    _uiState.update {
                        it.copy(
                            isGenerating3D = false,
                            character = generated,
                            generationBanner = "3D character ready using ${engine.name}!"
                        )
                    }
                } else {
                    when (
                        val res = HuggingFaceGradioClient.generateFromCloudOrFallback(
                            engine = engine,
                            bitmap = bitmap,
                            analysis = analysis,
                            characterName = state.characterName,
                            bodyStyle = state.bodyStyle,
                            depthScale = state.depthScale,
                            hfToken = hfToken.value,
                            customSpaceOverride = customSpace.value.takeIf { it.isNotBlank() }
                        )
                    ) {
                        is Cloud3DResult.Success -> {
                            _uiState.update {
                                it.copy(
                                    isGenerating3D = false,
                                    character = res.character,
                                    generationBanner = "3D model ready from ${engine.name}!",
                                    statusSnackbar = "3D mesh ready from ${engine.name}!"
                                )
                            }
                        }
                        is Cloud3DResult.FallbackToLocal -> {
                            _uiState.update {
                                it.copy(
                                    isGenerating3D = false,
                                    character = res.character,
                                    generationBanner = res.cloudNotice,
                                    statusSnackbar = res.cloudNotice
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isGenerating3D = false,
                        statusSnackbar = "3D generation error: ${e.localizedMessage ?: "Unknown error"}"
                    )
                }
            }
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
            showMessage("Generate a 3D character first!")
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

                // Auto-save into Movies/RigForge3D via MediaStore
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
        Mp4VideoExporter.shareFile(getApplication(), file, "video/mp4", "Share 3D Character Video")
    }

    fun exportAndShareGlb() {
        val ch = _uiState.value.character ?: run {
            showMessage("Generate a 3D character first!")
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
