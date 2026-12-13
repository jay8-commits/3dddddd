package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.core.graphics.scale
import com.example.model.AiShapeProfile
import com.example.model.CrossSectionStyle
import com.example.model.DetectedSheetPanel
import com.example.model.SubjectType
import com.example.model.ViewAngleSlot
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.max

sealed interface AiAnalysisOutcome {
    data class Success(val profile: AiShapeProfile) : AiAnalysisOutcome
    data class Unavailable(val fallbackProfile: AiShapeProfile, val errorNotice: String) : AiAnalysisOutcome
}

object AiShapeAnalyzer {
    private const val TAG = "AiShapeAnalyzer"
    private const val PRIMARY_TIMEOUT_MS = 25_000L
    private const val FALLBACK_TIMEOUT_MS = 35_000L

    private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
    private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
    private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
        "unavailable",
        "overloaded",
        "high demand",
        "resource exhausted",
        "resource_exhausted",
        "quota",
        "rate limit",
        "too many requests",
        "deadline exceeded"
    )

    private val shapeSchema = Schema.obj(
        properties = mapOf(
            "subjectCategory" to Schema.enumeration(
                values = listOf("HUMANOID", "VEHICLE", "WEAPON_TOOL", "CREATURE", "OBJECT_PROP"),
                description = "Primary 3D object category shown in the reference image(s)."
            ),
            "crossSectionStyle" to Schema.enumeration(
                values = listOf("ORGANIC_ROUNDED", "BOX_CHAMFERED", "BLADE_TAPERED", "CYLINDRICAL"),
                description = "Best 3D volumetric cross-section shape for reconstruction."
            ),
            "depthToWidthRatio" to Schema.double(
                description = "Estimated front-to-back Z depth divided by visible horizontal X width (0.25 to 2.5)."
            ),
            "isTurnaroundSheet" to Schema.boolean(
                description = "True if the single image contains 2 or more separate angle views of the same subject (e.g. Front/Side/Back character sheet)."
            ),
            "suggestedName" to Schema.string(
                description = "Short 1-3 word title for this 3D subject (e.g. Sports Car, Lava Knight, Plasma Sword)."
            ),
            "summaryNote" to Schema.string(
                description = "Concise 1-sentence geometry summary including back/side details."
            ),
            "backColorHex" to Schema.string(
                description = "Estimated dominant hex color (#RRGGBB) for the back side."
            ),
            "panels" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "angle" to Schema.enumeration(
                            values = listOf("FRONT", "RIGHT_SIDE", "BACK", "LEFT_SIDE"),
                            description = "Camera orientation of this turnaround panel."
                        ),
                        "x0" to Schema.double(description = "Normalized left bound 0.0..1.0"),
                        "y0" to Schema.double(description = "Normalized top bound 0.0..1.0"),
                        "x1" to Schema.double(description = "Normalized right bound 0.0..1.0"),
                        "y1" to Schema.double(description = "Normalized bottom bound 0.0..1.0")
                    )
                ),
                description = "If isTurnaroundSheet is true, normalized bounding boxes for each angle panel in the sheet; otherwise empty list."
            )
        ),
        optionalProperties = listOf("backColorHex", "panels")
    )

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = shapeSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL)
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary Gemini model timed out; falling back to flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary Gemini model transient failure; falling back to flash-lite", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun analyzeImages(
        angleBitmaps: Map<ViewAngleSlot, Bitmap>,
        preferSheetDetection: Boolean,
        fallbackProfile: AiShapeProfile,
        context: Context? = null
    ): AiAnalysisOutcome {
        if (angleBitmaps.isEmpty()) {
            return AiAnalysisOutcome.Unavailable(fallbackProfile, "No image provided for AI analysis")
        }
        if (context != null && !ensureFirebaseInitialized(context)) {
            return AiAnalysisOutcome.Unavailable(
                fallbackProfile,
                "AI Vision unavailable (Firebase not configured in this APK build — using local 3D geometry)"
            )
        }

        val scaledCopies = ArrayList<Pair<ViewAngleSlot, Bitmap>>()
        try {
            angleBitmaps.entries.take(4).forEach { (slot, bmp) ->
                scaledCopies.add(slot to scaleDownForAi(bmp, 768))
            }

            val promptContent = content {
                text(
                    buildString {
                        append("Analyze these reference image(s) for 3D reconstruction. ")
                        append("Classify whether the subject is a HUMANOID character (two-legged standing character), ")
                        append("VEHICLE (car, truck, bike, mecha ship, tank), WEAPON_TOOL (sword, gun, shield, tool), ")
                        append("CREATURE (four-legged animal, dragon, monster), or OBJECT_PROP (furniture, building, gadget, shoe, prop). ")
                        append("Choose crossSectionStyle: BOX_CHAMFERED for cars/vehicles/hard-surface blocks, ")
                        append("BLADE_TAPERED for flat/thin blades/wings, CYLINDRICAL for pipes/bottles/barrels, or ORGANIC_ROUNDED for characters/animals. ")
                        append("Estimate realistic depthToWidthRatio (Z depth relative to horizontal width in the Front view; for example a side-view car may be 0.48 while a front-view car is 1.9, a humanoid is ~0.65). ")
                        if (scaledCopies.size == 1) {
                            if (preferSheetDetection) {
                                append("The user indicates this single image may be a Character Sheet / Turnaround Sheet. ")
                            }
                            append("Inspect carefully if the image contains 2, 3, or 4 side-by-side or grid turnaround views (e.g. Front, Side, Back). ")
                            append("If so, set isTurnaroundSheet=true and return exact tight normalized bounding boxes [x0,y0,x1,y1] in 0..1 coordinates for each view in panels.")
                        } else {
                            append("Multiple angle views are provided; set isTurnaroundSheet=false and leave panels empty.")
                        }
                    }
                )
                scaledCopies.forEach { (slot, bmp) ->
                    text("View slot: ${slot.label}")
                    image(bmp)
                }
            }

            val jsonText = runWithFallback { model ->
                val buffer = StringBuilder()
                model.generateContentStream(promptContent).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }

            if (jsonText.isBlank()) {
                return AiAnalysisOutcome.Unavailable(fallbackProfile, "Gemini AI returned an empty response")
            }

            val parsed = parseAiResponse(jsonText, fallbackProfile)
            return AiAnalysisOutcome.Success(parsed)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini vision analysis timed out", e)
            return AiAnalysisOutcome.Unavailable(fallbackProfile, "AI shape analysis timed out — using local geometry analyzer")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini vision analysis failed", e)
            val msg = e.localizedMessage?.take(96) ?: "AI vision unavailable"
            return AiAnalysisOutcome.Unavailable(fallbackProfile, "AI Vision: $msg (using local 3D geometry)")
        } finally {
            scaledCopies.forEach { (slot, copy) ->
                val orig = angleBitmaps[slot]
                if (copy !== orig && !copy.isRecycled) {
                    try { copy.recycle() } catch (_: Exception) { }
                }
            }
        }
    }

    private fun parseAiResponse(jsonStr: String, fallback: AiShapeProfile): AiShapeProfile {
        val obj = JSONObject(jsonStr)
        val cat = when (obj.optString("subjectCategory", "").uppercase()) {
            "HUMANOID" -> SubjectType.HUMANOID
            "VEHICLE" -> SubjectType.VEHICLE
            "WEAPON_TOOL" -> SubjectType.WEAPON_TOOL
            "CREATURE" -> SubjectType.CREATURE
            "OBJECT_PROP" -> SubjectType.OBJECT_PROP
            else -> fallback.subjectType
        }
        val style = when (obj.optString("crossSectionStyle", "").uppercase()) {
            "BOX_CHAMFERED" -> CrossSectionStyle.BOX_CHAMFERED
            "BLADE_TAPERED" -> CrossSectionStyle.BLADE_TAPERED
            "CYLINDRICAL" -> CrossSectionStyle.CYLINDRICAL
            "ORGANIC_ROUNDED" -> CrossSectionStyle.ORGANIC_ROUNDED
            else -> fallback.crossSectionStyle
        }
        val ratio = obj.optDouble("depthToWidthRatio", fallback.depthToWidthRatio.toDouble())
            .toFloat()
            .let { if (it.isFinite()) it.coerceIn(0.25f, 2.5f) else fallback.depthToWidthRatio }
        val isSheet = obj.optBoolean("isTurnaroundSheet", false)
        val name = obj.optString("suggestedName", fallback.suggestedName).trim().ifBlank { fallback.suggestedName }
        val summary = obj.optString("summaryNote", "").trim()
        val backColor = parseHexColor(obj.optString("backColorHex", ""))

        val panels = ArrayList<DetectedSheetPanel>()
        val arr = obj.optJSONArray("panels")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val angle = when (p.optString("angle", "").uppercase()) {
                    "FRONT" -> ViewAngleSlot.FRONT
                    "RIGHT_SIDE", "SIDE" -> ViewAngleSlot.RIGHT_SIDE
                    "BACK" -> ViewAngleSlot.BACK
                    "LEFT_SIDE", "LEFT" -> ViewAngleSlot.LEFT_SIDE
                    else -> continue
                }
                val x0 = p.optDouble("x0", 0.0).toFloat().coerceIn(0f, 0.98f)
                val y0 = p.optDouble("y0", 0.0).toFloat().coerceIn(0f, 0.98f)
                val x1 = p.optDouble("x1", 1.0).toFloat().coerceIn(x0 + 0.04f, 1.0f)
                val y1 = p.optDouble("y1", 1.0).toFloat().coerceIn(y0 + 0.04f, 1.0f)
                panels.add(DetectedSheetPanel(angle, x0, y0, x1, y1))
            }
        }

        return AiShapeProfile(
            subjectType = cat,
            crossSectionStyle = style,
            depthToWidthRatio = ratio,
            isTurnaroundSheet = isSheet && panels.size >= 2,
            suggestedName = name,
            summaryNote = summary,
            estimatedBackColorRgb = backColor,
            detectedPanels = panels,
            fromGeminiAi = true
        )
    }

    private fun parseHexColor(raw: String): Int? {
        val hex = raw.trim().removePrefix("#")
        if (hex.length != 6) return null
        return try {
            val rgb = hex.toInt(16)
            Color.rgb((rgb ushr 16) and 0xFF, (rgb ushr 8) and 0xFF, rgb and 0xFF)
        } catch (_: Exception) {
            null
        }
    }

    private fun scaleDownForAi(src: Bitmap, maxDimPx: Int): Bitmap {
        val maxDim = max(src.width, src.height).coerceAtLeast(1)
        if (maxDim <= maxDimPx) return src
        val scale = maxDimPx.toFloat() / maxDim
        return src.scale(
            (src.width * scale).toInt().coerceAtLeast(32),
            (src.height * scale).toInt().coerceAtLeast(32)
        )
    }
}
