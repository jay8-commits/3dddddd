package com.example.model

enum class RigPartId {
    PELVIS,
    TORSO,
    CHEST,
    HEAD,
    UPPER_ARM_L,
    FOREARM_L,
    HAND_L,
    UPPER_ARM_R,
    FOREARM_R,
    HAND_R,
    THIGH_L,
    SHIN_L,
    FOOT_L,
    THIGH_R,
    SHIN_R,
    FOOT_R,
    ACCESSORY_BACK,
    FULL_MESH_BODY
}

class MeshData(
    val positions: FloatArray,
    val normals: FloatArray,
    val colors: FloatArray
) {
    val vertexCount: Int = positions.size / 3
    val triangleCount: Int = vertexCount / 3
}

data class CharacterPalette(
    val headPrimary: Int,
    val headAccent: Int,
    val visorColor: Int,
    val torsoPrimary: Int,
    val torsoAccent: Int,
    val armColor: Int,
    val gloveColor: Int,
    val legColor: Int,
    val bootColor: Int,
    val skinTone: Int
)

enum class BodyStyle(val label: String, val headScale: Float, val shoulderScale: Float, val limbThickness: Float) {
    HEROIC("Heroic", 1.0f, 1.15f, 1.02f),
    CHIBI("Chibi", 1.48f, 0.92f, 1.12f),
    ATHLETIC("Athletic", 0.96f, 1.06f, 0.96f),
    MECHA("Mecha", 1.08f, 1.28f, 1.18f),
    SLENDER("Stylized", 1.04f, 0.88f, 0.84f)
}

enum class StageBackdrop(
    val label: String,
    val bgTopRgb: FloatArray,
    val bgBottomRgb: FloatArray,
    val gridColorRgb: FloatArray,
    val showGrid: Boolean
) {
    OBSIDIAN_GRID(
        label = "Obsidian Studio",
        bgTopRgb = floatArrayOf(0.055f, 0.075f, 0.115f),
        bgBottomRgb = floatArrayOf(0.025f, 0.032f, 0.052f),
        gridColorRgb = floatArrayOf(0.0f, 0.85f, 1.0f),
        showGrid = true
    ),
    NEON_CYBER(
        label = "Neon Cyber",
        bgTopRgb = floatArrayOf(0.11f, 0.04f, 0.18f),
        bgBottomRgb = floatArrayOf(0.03f, 0.08f, 0.15f),
        gridColorRgb = floatArrayOf(1.0f, 0.35f, 0.65f),
        showGrid = true
    ),
    STUDIO_WHITE(
        label = "Clean White",
        bgTopRgb = floatArrayOf(0.94f, 0.96f, 0.98f),
        bgBottomRgb = floatArrayOf(0.82f, 0.85f, 0.90f),
        gridColorRgb = floatArrayOf(0.55f, 0.60f, 0.68f),
        showGrid = true
    ),
    CHROMA_GREEN(
        label = "Green Screen",
        bgTopRgb = floatArrayOf(0.0f, 0.88f, 0.22f),
        bgBottomRgb = floatArrayOf(0.0f, 0.88f, 0.22f),
        gridColorRgb = floatArrayOf(0.0f, 0.88f, 0.22f),
        showGrid = false
    ),
    SUNSET_CYCLORAMA(
        label = "Sunset Gold",
        bgTopRgb = floatArrayOf(0.24f, 0.10f, 0.12f),
        bgBottomRgb = floatArrayOf(0.07f, 0.05f, 0.09f),
        gridColorRgb = floatArrayOf(1.0f, 0.55f, 0.22f),
        showGrid = true
    )
}

enum class CameraPreset(val label: String, val yawDeg: Float, val pitchDeg: Float, val distance: Float) {
    THREE_QUARTER("3/4 Hero", 28f, 14f, 3.35f),
    FRONT_PORTRAIT("Front", 0f, 10f, 3.15f),
    SIDE_PROFILE("Side", 78f, 12f, 3.25f),
    LOW_ANGLE_HERO("Low Angle", -22f, -6f, 2.95f),
    TURNTABLE_AUTO("Auto 360°", 0f, 16f, 3.45f)
}

data class RiggedCharacter(
    val id: String,
    val name: String,
    val engineId: String,
    val engineName: String,
    val sourceNote: String,
    val isArticulatedRig: Boolean,
    val parts: Map<RigPartId, MeshData>,
    val palette: CharacterPalette,
    val bodyStyle: BodyStyle,
    val generationMs: Long,
    val partPivots: Map<RigPartId, FloatArray> = emptyMap(),
    val armRestOutwardDeg: Float = 0f
) {
    val totalVertices: Int
        get() = parts.values.sumOf { it.vertexCount }

    val totalTriangles: Int
        get() = parts.values.sumOf { it.triangleCount }
}
