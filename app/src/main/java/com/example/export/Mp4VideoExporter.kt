package com.example.export

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import androidx.core.content.FileProvider
import com.example.engine.MeshParsers
import com.example.model.AnimationLibrary
import com.example.model.RiggedCharacter
import com.example.model.StageBackdrop
import com.example.renderer.GlCharacterRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext

enum class VideoAspectPreset(
    val label: String,
    val width: Int,
    val height: Int,
    val subtitle: String
) {
    REELS_HD("9:16 HD", 720, 1280, "720×1280 TikTok / Reels"),
    SQUARE_1_1("1:1 Square", 1024, 1024, "1024×1024 Feed / Avatar"),
    YOUTUBE_HD("16:9 Wide", 1280, 720, "1280×720 YouTube / Landscape"),
    REELS_FHD("9:16 Full HD", 1088, 1920, "1088×1920 Crisp Vertical")
}

data class VideoExportConfig(
    val aspectPreset: VideoAspectPreset = VideoAspectPreset.REELS_HD,
    val fps: Int = 30,
    val loops: Int = 2,
    val playbackSpeed: Float = 1.0f,
    val backdrop: StageBackdrop = StageBackdrop.OBSIDIAN_GRID,
    val cameraYawDeg: Float = 28f,
    val cameraPitchDeg: Float = 14f,
    val cameraDistance: Float = 3.35f,
    val autoOrbit: Boolean = true,
    val wireframe: Boolean = false
)

data class ExportedVideoRecord(
    val id: String,
    val fileName: String,
    val filePath: String,
    val moveLabel: String,
    val resolutionLabel: String,
    val durationSec: Float,
    val fileSizeBytes: Long,
    val createdAtMs: Long,
    val savedToGallery: Boolean = false
)

object Mp4VideoExporter {

    private const val EGL_RECORDABLE_ANDROID = 0x3142

    suspend fun exportMp4(
        context: Context,
        character: RiggedCharacter,
        sequenceIds: List<String>,
        activeAnimId: String,
        config: VideoExportConfig,
        onProgress: (Float, String) -> Unit
    ): ExportedVideoRecord = withContext(Dispatchers.Default) {
        var width = (config.aspectPreset.width / 16) * 16
        var height = (config.aspectPreset.height / 16) * 16
        val fps = config.fps.coerceIn(24, 60)

        val effectiveIds = if (sequenceIds.isNotEmpty()) sequenceIds else listOf(activeAnimId)
        val seqAnims = effectiveIds.map { AnimationLibrary.findById(it) }
        val baseCycleSec = seqAnims.sumOf { it.durationSec.toDouble() }.toFloat().coerceAtLeast(1.0f)
        val totalDurationSec = (baseCycleSec * config.loops.coerceIn(1, 5)) / config.playbackSpeed.coerceIn(0.25f, 2.5f)
        val totalFrames = (totalDurationSec * fps).toInt().coerceIn(24, 1800)

        val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeChar = character.name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(18).ifBlank { "char" }
        val outFile = File(exportsDir, "RigForge_${safeChar}_$stamp.mp4")

        var encoder: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        var trackIndex = -1
        var muxerStarted = false

        try {
            onProgress(0.02f, "Initializing H.264 hardware encoder...")
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, if (width >= 1024) 5_000_000 else 3_200_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (_: Exception) {
                width = ((width * 0.65f).toInt() / 16).coerceAtLeast(30) * 16
                height = ((height * 0.65f).toInt() / 16).coerceAtLeast(30) * 16
                val fallbackFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, 2_400_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                encoder.reset()
                encoder.configure(fallbackFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            inputSurface = encoder.createInputSurface()
            encoder.start()

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            // Setup EGL14 offscreen context bound to MediaCodec input Surface
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
                throw IllegalStateException("EGL14 initialization failed")
            }

            val attribList = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
            if (numConfigs[0] <= 0 || configs[0] == null) {
                val fallbackAttribs = intArrayOf(
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_DEPTH_SIZE, 16,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_NONE
                )
                EGL14.eglChooseConfig(eglDisplay, fallbackAttribs, 0, configs, 0, 1, numConfigs, 0)
            }
            val eglConfig = configs[0] ?: throw IllegalStateException("No matching EGLConfig found")

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (eglContext === EGL14.EGL_NO_CONTEXT) {
                throw IllegalStateException("Failed to create EGLContext")
            }
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, inputSurface, intArrayOf(EGL14.EGL_NONE), 0)
            if (eglSurface === EGL14.EGL_NO_SURFACE) {
                throw IllegalStateException("Failed to create EGLSurface")
            }
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                throw IllegalStateException("eglMakeCurrent failed")
            }

            val offscreenRenderer = GlCharacterRenderer().apply {
                initGl()
                resize(width, height)
            }

            val activeEncoder = encoder
            val activeMuxer = muxer
            val bufferInfo = MediaCodec.BufferInfo()
            val frameDurationNs = 1_000_000_000L / fps

            fun drain(endOfStream: Boolean) {
                if (endOfStream) activeEncoder.signalEndOfInputStream()
                var eosTries = 0

                while (true) {
                    val outIdx = activeEncoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                    if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!endOfStream) break
                        eosTries++
                        if (eosTries > 150) break
                    } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (muxerStarted) throw IllegalStateException("Format changed twice")
                        trackIndex = activeMuxer.addTrack(activeEncoder.outputFormat)
                        activeMuxer.start()
                        muxerStarted = true
                    } else if (outIdx >= 0) {
                        eosTries = 0
                        val encodedBuf = activeEncoder.getOutputBuffer(outIdx) ?: continue
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            bufferInfo.size = 0
                        }
                        if (bufferInfo.size != 0 && muxerStarted) {
                            encodedBuf.position(bufferInfo.offset)
                            encodedBuf.limit(bufferInfo.offset + bufferInfo.size)
                            activeMuxer.writeSampleData(trackIndex, encodedBuf, bufferInfo)
                        }
                        activeEncoder.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            }

            for (frameIdx in 0 until totalFrames) {
                coroutineContext.ensureActive()
                drain(false)

                val animTimeSec = (frameIdx.toFloat() / fps) * config.playbackSpeed
                offscreenRenderer.drawExportFrame(
                    exportCharacter = character,
                    sequenceIds = effectiveIds,
                    fallbackAnimId = activeAnimId,
                    elapsedSec = animTimeSec,
                    backdrop = config.backdrop,
                    yawDeg = config.cameraYawDeg,
                    pitchDeg = config.cameraPitchDeg,
                    distance = config.cameraDistance,
                    autoOrbitExport = config.autoOrbit,
                    wireframe = config.wireframe
                )

                EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, frameIdx.toLong() * frameDurationNs)
                EGL14.eglSwapBuffers(eglDisplay, eglSurface)

                if (frameIdx % 4 == 0 || frameIdx == totalFrames - 1) {
                    val pct = (frameIdx + 1).toFloat() / totalFrames
                    onProgress(0.05f + pct * 0.90f, "Rendering frame ${frameIdx + 1} / $totalFrames (${fps}fps)")
                }
            }

            onProgress(0.97f, "Finalizing MP4 container...")
            drain(true)
            if (muxerStarted) {
                activeMuxer.stop()
                muxerStarted = false
            }
            if (!outFile.exists() || outFile.length() == 0L) {
                throw IllegalStateException("Encoded MP4 file is empty")
            }

            val moveLabel = if (seqAnims.size > 1) "${seqAnims.size}-Move Combo" else seqAnims.first().name
            return@withContext ExportedVideoRecord(
                id = stamp,
                fileName = outFile.name,
                filePath = outFile.absolutePath,
                moveLabel = moveLabel,
                resolutionLabel = "${width}×${height} • ${fps}fps",
                durationSec = totalDurationSec,
                fileSizeBytes = outFile.length(),
                createdAtMs = System.currentTimeMillis(),
                savedToGallery = false
            )
        } finally {
            try {
                if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (eglSurface !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                    if (eglContext !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                    EGL14.eglReleaseThread()
                    EGL14.eglTerminate(eglDisplay)
                }
            } catch (_: Exception) { }
            try { encoder?.stop() } catch (_: Exception) { }
            try { encoder?.release() } catch (_: Exception) { }
            try { inputSurface?.release() } catch (_: Exception) { }
            try { if (muxerStarted) muxer?.stop() } catch (_: Exception) { }
            try { muxer?.release() } catch (_: Exception) { }
        }
    }

    suspend fun saveToMoviesGallery(context: Context, record: ExportedVideoRecord): Boolean = withContext(Dispatchers.IO) {
        val srcFile = File(record.filePath)
        if (!srcFile.exists()) return@withContext false

        return@withContext if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, record.fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/RigForge3D")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
            val outStream = resolver.openOutputStream(uri)
            if (outStream == null) {
                resolver.delete(uri, null, null)
                return@withContext false
            }
            outStream.use { out ->
                srcFile.inputStream().use { inp -> inp.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } else {
            val appMovies = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: return@withContext false
            val dest = File(appMovies, record.fileName)
            srcFile.copyTo(dest, overwrite = true)
            true
        }
    }

    fun exportGlbFile(context: Context, character: RiggedCharacter): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeName = character.name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(18).ifBlank { "model" }
        val file = File(dir, "RigForge_${safeName}_$stamp.glb")
        file.writeBytes(MeshParsers.exportCharacterToGlb(character))
        return file
    }

    suspend fun saveGlbToDownloads(context: Context, srcFile: File): Boolean = withContext(Dispatchers.IO) {
        if (!srcFile.exists()) return@withContext false
        return@withContext if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, srcFile.name)
                put(MediaStore.Downloads.MIME_TYPE, "model/gltf-binary")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/RigForge3D")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
            val outStream = resolver.openOutputStream(uri)
            if (outStream == null) {
                resolver.delete(uri, null, null)
                return@withContext false
            }
            outStream.use { out ->
                srcFile.inputStream().use { inp -> inp.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } else {
            val appDocs = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: return@withContext false
            val dest = File(appDocs, srcFile.name)
            srcFile.copyTo(dest, overwrite = true)
            true
        }
    }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }
}
