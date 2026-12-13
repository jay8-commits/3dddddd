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
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.max

sealed class Cloud3DResult {
    data class Success(val character: RiggedCharacter) : Cloud3DResult()
    data class FallbackToLocal(val character: RiggedCharacter, val cloudNotice: String) : Cloud3DResult()
}

object HuggingFaceGradioClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(95, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private data class GradioCallSpec(
        val endpointName: String,
        val payloadJson: String
    )

    private data class SpaceAttemptResult(
        val meshUrl: String?,
        val errorReason: String?
    )

    /**
     * Real Gradio v4/v5 schema-aware inference client:
     * 1) Preserves photo aspect ratio (up to 768px) instead of distorting portrait characters.
     * 2) Inspects `/gradio_api/info` (or `/info`) to dynamically bind the image slot and auto-populate
     *    all parameter defaults (caption, seed, steps, guidance_scale, rembg, resolution, etc.).
     * 3) Streams SSE events line-by-line so heartbeats don't stall and errors return immediately.
     * 4) Tries mirror fallback spaces, parses GLB/OBJ with PBR textures, and auto-rigs humanoid meshes.
     */
    suspend fun generateFromCloudOrFallback(
        engine: ImageTo3DEngine,
        bitmap: Bitmap,
        multiViewSet: MultiViewAnalyzedSet,
        characterName: String,
        bodyStyle: BodyStyle,
        depthScale: Float,
        hfToken: String,
        customSpaceOverride: String? = null
    ): Cloud3DResult = withContext(Dispatchers.IO) {
        val analysis = multiViewSet.primaryFront
        val aiProfile = multiViewSet.aiProfile
        val candidateSpaces = buildList {
            customSpaceOverride?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
            engine.hfSpaceId?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
            engine.fallbackHfSpaces.forEach { sp ->
                if (sp.isNotBlank() && !contains(sp)) add(sp)
            }
        }

        if (candidateSpaces.isEmpty()) {
            val local = Universal3DReconstructor.generateUniversal(
                engineId = "autorig_humanoid",
                engineName = engine.name,
                characterName = characterName,
                multiViewSet = multiViewSet,
                style = bodyStyle,
                depthScale = depthScale
            )
            return@withContext Cloud3DResult.Success(local)
        }

        val start = System.currentTimeMillis()
        val maxDim = max(bitmap.width, bitmap.height).coerceAtLeast(1)
        val scaleFactor = if (maxDim > 768) 768f / maxDim else 1f
        val targetW = (bitmap.width * scaleFactor).toInt().coerceAtLeast(64)
        val targetH = (bitmap.height * scaleFactor).toInt().coerceAtLeast(64)
        val resized = if (targetW == bitmap.width && targetH == bitmap.height) bitmap else bitmap.scale(targetW, targetH)
        val pngBytes = ByteArrayOutputStream().use { out ->
            resized.compress(Bitmap.CompressFormat.PNG, 92, out)
            out.toByteArray()
        }
        if (resized !== bitmap) resized.recycle()

        var lastFailureReason = "Cloud Space busy or sleeping"

        for (spaceId in candidateSpaces) {
            val slug = spaceId.trim().replace("/", "-").lowercase()
            val baseUrl = "https://$slug.hf.space"

            try {
                val uploadedPath = uploadToGradio(baseUrl, pngBytes, hfToken)
                if (uploadedPath == null) {
                    lastFailureReason = "Space '$spaceId' is sleeping or unreachable"
                    continue
                }

                val fileObj = JSONObject().apply {
                    put("path", uploadedPath)
                    put("url", "$baseUrl/gradio_api/file=$uploadedPath")
                    put("orig_name", "character.png")
                    put("mime_type", "image/png")
                    put("meta", JSONObject().put("_type", "gradio.FileData"))
                }

                val callSpec = resolveCallSpec(baseUrl, engine, fileObj, hfToken)
                val attempt = invokeAndStreamSse(baseUrl, callSpec, hfToken)
                val meshUrl = attempt.meshUrl
                if (meshUrl == null) {
                    lastFailureReason = attempt.errorReason ?: "Space '$spaceId' returned no 3D mesh"
                    continue
                }

                val meshBytes = downloadBytes(meshUrl, hfToken)
                if (meshBytes == null || meshBytes.isEmpty()) {
                    lastFailureReason = "Could not download 3D mesh from '$spaceId'"
                    continue
                }

                val parsedMesh = if (meshUrl.lowercase().contains(".obj")) {
                    MeshParsers.parseObj(meshBytes, analysis.palette.torsoPrimary)
                } else {
                    MeshParsers.parseGlb(meshBytes, analysis.palette.torsoPrimary)
                        ?: MeshParsers.parseObj(meshBytes, analysis.palette.torsoPrimary)
                }

                if (parsedMesh == null || parsedMesh.vertexCount == 0) {
                    lastFailureReason = "Unsupported mesh payload from '$spaceId'"
                    continue
                }

                val autoRigged = if (aiProfile.subjectType == com.example.model.SubjectType.HUMANOID) {
                    OnDevice3DGenerator.autoRigCloudMeshIfHumanoid(parsedMesh, analysis.palette)
                } else null
                val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(50L)

                val cloudCharacter = if (autoRigged != null) {
                    RiggedCharacter(
                        id = UUID.randomUUID().toString(),
                        name = characterName,
                        engineId = engine.id,
                        engineName = "${engine.name} (Cloud + Rig)",
                        sourceNote = "Cloud 3D mesh from $spaceId • Auto-Rigged for 36+ moves",
                        isArticulatedRig = true,
                        parts = autoRigged.first,
                        palette = analysis.palette,
                        bodyStyle = bodyStyle,
                        generationMs = elapsed,
                        partPivots = autoRigged.second.first,
                        armRestOutwardDeg = autoRigged.second.second,
                        subjectType = aiProfile.subjectType,
                        reconstructionSource = com.example.model.ReconstructionSource.CLOUD_HF_GLB,
                        viewAngleCount = multiViewSet.views.size,
                        aiSummaryNote = aiProfile.summaryNote
                    )
                } else {
                    RiggedCharacter(
                        id = UUID.randomUUID().toString(),
                        name = characterName,
                        engineId = engine.id,
                        engineName = "${engine.name} (Cloud 3D)",
                        sourceNote = "Cloud 3D mesh from HF Space: $spaceId (${aiProfile.subjectType.label})",
                        isArticulatedRig = false,
                        parts = mapOf(RigPartId.FULL_MESH_BODY to parsedMesh),
                        palette = analysis.palette,
                        bodyStyle = bodyStyle,
                        generationMs = elapsed,
                        subjectType = aiProfile.subjectType,
                        reconstructionSource = com.example.model.ReconstructionSource.CLOUD_HF_GLB,
                        viewAngleCount = multiViewSet.views.size,
                        aiSummaryNote = aiProfile.summaryNote
                    )
                }
                return@withContext Cloud3DResult.Success(cloudCharacter)
            } catch (e: Exception) {
                lastFailureReason = "HF Cloud ($spaceId): ${e.javaClass.simpleName}"
            }
        }

        fallback(
            engine = engine,
            characterName = characterName,
            multiViewSet = multiViewSet,
            bodyStyle = bodyStyle,
            depthScale = depthScale,
            reason = "$lastFailureReason — built ${multiViewSet.views.size}-view 3D locally!"
        )
    }

    /**
     * Queries `/gradio_api/info` (or `/info`) to inspect exact endpoint parameters & defaults
     * just like official `@gradio/client`, falling back to known engine parameter layouts.
     */
    private fun resolveCallSpec(
        baseUrl: String,
        engine: ImageTo3DEngine,
        fileObj: JSONObject,
        hfToken: String
    ): GradioCallSpec {
        val preferred = (engine.apiEndpointName ?: "run").trimStart('/')
        val infoJson = fetchGradioInfo(baseUrl, hfToken)
        if (infoJson != null) {
            val named = infoJson.optJSONObject("named_endpoints")
            if (named != null) {
                val selectedKey = pickBestEndpointKey(named, preferred)
                if (selectedKey != null) {
                    val endpointObj = named.optJSONObject(selectedKey)
                    val params = endpointObj?.optJSONArray("parameters")
                    if (params != null && params.length() > 0) {
                        val arr = buildDataFromSchema(params, fileObj)
                        return GradioCallSpec(
                            endpointName = selectedKey.trimStart('/'),
                            payloadJson = JSONObject().put("data", arr).toString()
                        )
                    }
                }
            }
            val unnamed = infoJson.optJSONObject("unnamed_endpoints")
            if (unnamed != null) {
                val selectedKey = pickBestEndpointKey(unnamed, preferred)
                if (selectedKey != null) {
                    val params = unnamed.optJSONObject(selectedKey)?.optJSONArray("parameters")
                    if (params != null && params.length() > 0) {
                        val arr = buildDataFromSchema(params, fileObj)
                        return GradioCallSpec(
                            endpointName = selectedKey.trimStart('/'),
                            payloadJson = JSONObject().put("data", arr).toString()
                        )
                    }
                }
            }
        }

        val fallbackArr = buildFallbackGradioDataArray(engine.id, fileObj)
        return GradioCallSpec(
            endpointName = preferred,
            payloadJson = JSONObject().put("data", fallbackArr).toString()
        )
    }

    private fun fetchGradioInfo(baseUrl: String, hfToken: String): JSONObject? {
        for (path in listOf("/gradio_api/info", "/info")) {
            try {
                val req = Request.Builder().url("$baseUrl$path").get().apply {
                    if (hfToken.isNotBlank()) header("Authorization", "Bearer $hfToken")
                }.build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string()?.trim().orEmpty()
                        if (body.startsWith("{")) return JSONObject(body)
                    }
                }
            } catch (_: Exception) { }
        }
        return null
    }

    private fun pickBestEndpointKey(named: JSONObject, preferred: String): String? {
        val keys = ArrayList<String>()
        val iter = named.keys()
        while (iter.hasNext()) keys.add(iter.next())

        // 1. Exact preferred name match if it accepts an image
        val prefSlash = "/$preferred"
        for (candidate in listOf(prefSlash, preferred)) {
            if (named.has(candidate) && endpointTakesImage(named.optJSONObject(candidate))) {
                return candidate
            }
        }

        // 2. Score endpoints that take an image AND output a 3D model/file
        var bestKey: String? = null
        var bestScore = Int.MIN_VALUE
        for (k in keys) {
            val obj = named.optJSONObject(k) ?: continue
            if (!endpointTakesImage(obj)) continue
            var score = 10
            val rets = obj.optJSONArray("returns")
            if (rets != null) {
                for (i in 0 until rets.length()) {
                    val r = rets.optJSONObject(i) ?: continue
                    val comp = r.optString("component", "").lowercase()
                    val label = r.optString("label", "").lowercase()
                    if (comp.contains("model3d") || label.contains("3d") || label.contains("mesh") || label.contains("glb")) {
                        score += 50
                    } else if (comp.contains("file")) {
                        score += 20
                    }
                }
            }
            if (k.contains("shape", true) || k.contains("3d", true) || k.contains("run", true) || k.contains("generate", true)) {
                score += 15
            }
            if (score > bestScore) {
                bestScore = score
                bestKey = k
            }
        }
        return bestKey
    }

    private fun endpointTakesImage(obj: JSONObject?): Boolean {
        val params = obj?.optJSONArray("parameters") ?: return false
        for (i in 0 until params.length()) {
            val p = params.optJSONObject(i) ?: continue
            val comp = p.optString("component", "").lowercase()
            val name = p.optString("parameter_name", "").lowercase()
            if (comp.contains("image") || name.contains("image")) return true
        }
        return false
    }

    private fun buildDataFromSchema(params: JSONArray, fileObj: JSONObject): JSONArray {
        val data = JSONArray()
        var injectedImage = false
        for (i in 0 until params.length()) {
            val p = params.optJSONObject(i) ?: continue
            val comp = p.optString("component", "").lowercase()
            val name = p.optString("parameter_name", "").lowercase()
            val isImageParam = comp.contains("image") || name == "image" || name == "input_image"

            if (isImageParam && !injectedImage) {
                data.put(fileObj)
                injectedImage = true
            } else if (p.has("parameter_default") && !p.isNull("parameter_default")) {
                data.put(p.get("parameter_default"))
            } else {
                val typeStr = p.optJSONObject("python_type")?.optString("type", "").orEmpty().lowercase()
                when {
                    typeStr.contains("bool") -> data.put(true)
                    typeStr.contains("int") -> data.put(42)
                    typeStr.contains("float") -> data.put(5.5)
                    typeStr.contains("str") -> data.put("")
                    else -> data.put(JSONObject.NULL)
                }
            }
        }
        return data
    }

    private fun buildFallbackGradioDataArray(engineId: String, fileObj: JSONObject): JSONArray {
        return JSONArray().apply {
            when (engineId) {
                "hunyuan3d_hf" -> {
                    put("")       // caption
                    put(fileObj)  // image
                    put(30)       // steps
                    put(5.5)      // guidance_scale
                    put(1234)     // seed
                    put("256")    // octree_resolution
                    put(true)     // check_box_rembg
                }
                "triposr_hf" -> {
                    put(fileObj)
                    put(true)  // do_remove_background
                    put(0.85)  // foreground_ratio
                    put(256)   // mc_resolution
                }
                "instantmesh_hf" -> {
                    put(fileObj)
                    put(true)
                }
                else -> put(fileObj)
            }
        }
    }

    private fun invokeAndStreamSse(
        baseUrl: String,
        spec: GradioCallSpec,
        hfToken: String
    ): SpaceAttemptResult {
        val callPaths = listOf("/gradio_api/call/${spec.endpointName}", "/call/${spec.endpointName}")
        var eventId: String? = null
        var activePrefix = "/gradio_api/call/${spec.endpointName}"

        for (p in callPaths) {
            val reqBuilder = Request.Builder()
                .url("$baseUrl$p")
                .post(spec.payloadJson.toRequestBody("application/json".toMediaType()))
            if (hfToken.isNotBlank()) reqBuilder.header("Authorization", "Bearer $hfToken")
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val str = resp.body?.string()?.trim().orEmpty()
                    if (str.startsWith("{")) {
                        val obj = JSONObject(str)
                        val eid = obj.optString("event_id", "")
                        if (eid.isNotBlank()) {
                            eventId = eid
                            activePrefix = p
                        }
                    }
                }
            }
            if (eventId != null) break
        }

        val eid = eventId ?: return SpaceAttemptResult(null, "Endpoint '${spec.endpointName}' rejected request")

        val streamUrl = "$baseUrl$activePrefix/$eid"
        val reqBuilder = Request.Builder().url(streamUrl).get()
        if (hfToken.isNotBlank()) reqBuilder.header("Authorization", "Bearer $hfToken")

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                return SpaceAttemptResult(null, "Cloud queue HTTP ${resp.code}")
            }
            val body = resp.body ?: return SpaceAttemptResult(null, "Empty SSE stream")
            BufferedReader(InputStreamReader(body.byteStream())).use { reader ->
                var currentEvent = ""
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.startsWith("event:")) {
                        currentEvent = line.removePrefix("event:").trim()
                    } else if (line.startsWith("data:")) {
                        val payload = line.removePrefix("data:").trim()
                        if (currentEvent == "error") {
                            val errMsg = payload.take(80).ifBlank { "ZeroGPU or Space error" }
                            return SpaceAttemptResult(null, "Cloud Space busy: $errMsg")
                        }
                        if (currentEvent == "complete" || payload.contains(".glb", true) || payload.contains(".obj", true)) {
                            extractMeshUrl(payload, baseUrl)?.let { found ->
                                return SpaceAttemptResult(found, null)
                            }
                            if (currentEvent == "complete") {
                                return SpaceAttemptResult(null, "Space completed without GLB/OBJ output")
                            }
                        }
                    }
                }
            }
        }
        return SpaceAttemptResult(null, "Cloud Space queue timed out")
    }

    private fun extractMeshUrl(payload: String, baseUrl: String): String? {
        Regex("https?://[^\\s\"']+\\.glb(?:\\?[^\\s\"']*)?", RegexOption.IGNORE_CASE).find(payload)?.let { return it.value }
        Regex("https?://[^\\s\"']+\\.obj(?:\\?[^\\s\"']*)?", RegexOption.IGNORE_CASE).find(payload)?.let { return it.value }
        Regex("\"url\"\\s*:\\s*\"([^\"]+\\.(?:glb|obj)[^\"]*)\"", RegexOption.IGNORE_CASE).find(payload)?.let { m ->
            val raw = m.groupValues[1]
            return if (raw.startsWith("http")) raw else "$baseUrl$raw"
        }
        Regex("\"path\"\\s*:\\s*\"([^\"]+\\.(?:glb|obj))\"", RegexOption.IGNORE_CASE).find(payload)?.let { m ->
            val raw = m.groupValues[1].trimStart('/')
            return "$baseUrl/gradio_api/file=$raw"
        }
        return null
    }

    private fun fallback(
        engine: ImageTo3DEngine,
        characterName: String,
        multiViewSet: MultiViewAnalyzedSet,
        bodyStyle: BodyStyle,
        depthScale: Float,
        reason: String
    ): Cloud3DResult.FallbackToLocal {
        val localChar = Universal3DReconstructor.generateUniversal(
            engineId = "autorig_humanoid",
            engineName = "${engine.name} → Universal 3D",
            characterName = characterName,
            multiViewSet = multiViewSet,
            style = bodyStyle,
            depthScale = depthScale,
            sourceNoteOverride = reason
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
                    val str = resp.body?.string()?.trim().orEmpty()
                    if (str.startsWith("[")) {
                        val arr = JSONArray(str)
                        if (arr.length() > 0) return arr.getString(0)
                    }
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
