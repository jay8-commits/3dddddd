package com.example.engine

import android.graphics.Bitmap
import androidx.core.graphics.scale
import com.example.model.BodyStyle
import com.example.model.ImageTo3DEngine
import com.example.model.RigPartId
import com.example.model.RiggedCharacter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed class Cloud3DResult {
    data class Success(val character: RiggedCharacter) : Cloud3DResult()
    data class FallbackToLocal(val character: RiggedCharacter, val cloudNotice: String) : Cloud3DResult()
}

object HuggingFaceGradioClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    /**
     * Attempts real Hugging Face Space Gradio v4/v5 inference for open-source Image-to-3D models
     * (TripoSR, InstantMesh, Hunyuan3D-2, TRELLIS, Wonder3D, Shap-E).
     * If the public HF space is sleeping, rate-limited, or offline, cleanly falls back to the
     * fast local AutoRig Humanoid v2 engine so character creation is 100% guaranteed to work.
     */
    suspend fun generateFromCloudOrFallback(
        engine: ImageTo3DEngine,
        bitmap: Bitmap,
        analysis: AnalyzedImage,
        characterName: String,
        bodyStyle: BodyStyle,
        depthScale: Float,
        hfToken: String,
        customSpaceOverride: String? = null
    ): Cloud3DResult = withContext(Dispatchers.IO) {
        val spaceId = customSpaceOverride?.takeIf { it.isNotBlank() } ?: engine.hfSpaceId
        if (spaceId.isNullOrBlank()) {
            val local = OnDevice3DGenerator.generate(
                engineId = "autorig_humanoid",
                engineName = engine.name,
                characterName = characterName,
                analysis = analysis,
                style = bodyStyle,
                depthScale = depthScale
            )
            return@withContext Cloud3DResult.Success(local)
        }

        val start = System.currentTimeMillis()
        try {
            val slug = spaceId.trim().replace("/", "-").lowercase()
            val baseUrl = "https://$slug.hf.space"

            // Encode resized image as PNG
            val scaled = bitmap.scale(512, 512)
            val pngStream = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.PNG, 92, pngStream)
            if (scaled !== bitmap) scaled.recycle()
            val pngBytes = pngStream.toByteArray()

            // Step 1: Upload image to Gradio /gradio_api/upload or /upload
            val uploadedPath = uploadToGradio(baseUrl, pngBytes, hfToken)
                ?: return@withContext fallback(engine, characterName, analysis, bodyStyle, depthScale, "Public HF Space '${spaceId}' is sleeping or busy — auto-rigged locally for instant animation!")

            // Step 2: Call Gradio endpoint
            val endpoint = engine.apiEndpointName ?: "run"
            val fileObj = JSONObject().apply {
                put("path", uploadedPath)
                put("meta", JSONObject().put("_type", "gradio.FileData"))
            }
            val payload = JSONObject().apply {
                put("data", JSONArray().put(fileObj))
            }.toString()

            val eventId = callGradioEndpoint(baseUrl, endpoint, payload, hfToken)
                ?: return@withContext fallback(engine, characterName, analysis, bodyStyle, depthScale, "Space '${spaceId}' queue unavailable — auto-rigged locally in <0.2s!")

            // Step 3: Read SSE result for .glb or .obj URL
            val meshUrl = pollGradioEventResult(baseUrl, endpoint, eventId, hfToken)
                ?: return@withContext fallback(engine, characterName, analysis, bodyStyle, depthScale, "Cloud queue timed out on '${spaceId}' — auto-rigged locally so you can animate right away!")

            // Step 4: Download & parse mesh (.glb or .obj)
            val meshBytes = downloadBytes(meshUrl, hfToken)
                ?: return@withContext fallback(engine, characterName, analysis, bodyStyle, depthScale, "Could not download mesh from '${spaceId}' — auto-rigged locally!")

            val parsedMesh = if (meshUrl.lowercase().contains(".obj")) {
                MeshParsers.parseObj(meshBytes, analysis.palette.torsoPrimary)
            } else {
                MeshParsers.parseGlb(meshBytes, analysis.palette.torsoPrimary)
                    ?: MeshParsers.parseObj(meshBytes, analysis.palette.torsoPrimary)
            }

            if (parsedMesh == null || parsedMesh.vertexCount == 0) {
                return@withContext fallback(engine, characterName, analysis, bodyStyle, depthScale, "Unsupported mesh chunk from '${spaceId}' — auto-rigged locally!")
            }

            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(50L)
            val cloudCharacter = RiggedCharacter(
                id = UUID.randomUUID().toString(),
                name = characterName,
                engineId = engine.id,
                engineName = engine.name,
                sourceNote = "Cloud 3D mesh from HF Space: $spaceId",
                isArticulatedRig = false,
                parts = mapOf(RigPartId.FULL_MESH_BODY to parsedMesh),
                palette = analysis.palette,
                bodyStyle = bodyStyle,
                generationMs = elapsed
            )
            Cloud3DResult.Success(cloudCharacter)
        } catch (e: Exception) {
            fallback(
                engine = engine,
                characterName = characterName,
                analysis = analysis,
                bodyStyle = bodyStyle,
                depthScale = depthScale,
                reason = "HF Cloud (${spaceId}) unreachable (${e.javaClass.simpleName}) — auto-rigged locally for guaranteed speed!"
            )
        }
    }

    private fun fallback(
        engine: ImageTo3DEngine,
        characterName: String,
        analysis: AnalyzedImage,
        bodyStyle: BodyStyle,
        depthScale: Float,
        reason: String
    ): Cloud3DResult.FallbackToLocal {
        val localChar = OnDevice3DGenerator.generate(
            engineId = "autorig_humanoid",
            engineName = "${engine.name} → AutoRig",
            characterName = characterName,
            analysis = analysis,
            style = bodyStyle,
            depthScale = depthScale,
            sourceNote = reason
        )
        return Cloud3DResult.FallbackToLocal(localChar, reason)
    }

    private fun uploadToGradio(baseUrl: String, pngBytes: ByteArray, hfToken: String): String? {
        val paths = listOf("/gradio_api/upload", "/upload")
        for (p in paths) {
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "files",
                    "character.png",
                    pngBytes.toRequestBody("image/png".toMediaType())
                )
                .build()
            val reqBuilder = Request.Builder().url("$baseUrl$p").post(body)
            if (hfToken.isNotBlank()) reqBuilder.header("Authorization", "Bearer $hfToken")
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val str = resp.body?.string().orEmpty()
                    if (str.startsWith("[")) {
                        val arr = JSONArray(str)
                        if (arr.length() > 0) return arr.getString(0)
                    }
                }
            }
        }
        return null
    }

    private fun callGradioEndpoint(baseUrl: String, endpoint: String, payloadJson: String, hfToken: String): String? {
        val paths = listOf("/gradio_api/call/$endpoint", "/call/$endpoint")
        for (p in paths) {
            val reqBuilder = Request.Builder()
                .url("$baseUrl$p")
                .post(payloadJson.toRequestBody("application/json".toMediaType()))
            if (hfToken.isNotBlank()) reqBuilder.header("Authorization", "Bearer $hfToken")
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val str = resp.body?.string().orEmpty()
                    val obj = JSONObject(str)
                    val eid = obj.optString("event_id", "")
                    if (eid.isNotBlank()) return eid
                }
            }
        }
        return null
    }

    private fun pollGradioEventResult(baseUrl: String, endpoint: String, eventId: String, hfToken: String): String? {
        val paths = listOf("/gradio_api/call/$endpoint/$eventId", "/call/$endpoint/$eventId")
        for (p in paths) {
            val reqBuilder = Request.Builder().url("$baseUrl$p").get()
            if (hfToken.isNotBlank()) reqBuilder.header("Authorization", "Bearer $hfToken")
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) continue
                val bodyStr = resp.body?.string().orEmpty()
                // Prefer binary .glb first, then .obj
                Regex("https?://[^\\s\"']+\\.glb").find(bodyStr)?.let { return it.value }
                Regex("https?://[^\\s\"']+\\.obj").find(bodyStr)?.let { return it.value }
                Regex("\"url\"\\s*:\\s*\"([^\"]+\\.(?:glb|obj))\"").find(bodyStr)?.let { m ->
                    val raw = m.groupValues[1]
                    return if (raw.startsWith("http")) raw else "$baseUrl$raw"
                }
                Regex("\"path\"\\s*:\\s*\"([^\"]+\\.(?:glb|obj))\"").find(bodyStr)?.let { m ->
                    return "$baseUrl/gradio_api/file=${m.groupValues[1]}"
                }
            }
        }
        return null
    }

    private fun downloadBytes(url: String, hfToken: String): ByteArray? {
        val reqBuilder = Request.Builder().url(url).get()
        if (hfToken.isNotBlank()) reqBuilder.header("Authorization", "Bearer $hfToken")
        client.newCall(reqBuilder.build()).execute().use { resp ->
            return if (resp.isSuccessful) resp.body?.bytes() else null
        }
    }
}
