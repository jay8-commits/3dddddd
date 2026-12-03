package com.example.engine

import com.example.model.BodyStyle
import com.example.model.MeshData
import com.example.model.RigPartId
import com.example.model.RiggedCharacter
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

object OnDevice3DGenerator {

    fun generate(
        engineId: String,
        engineName: String,
        characterName: String,
        analysis: AnalyzedImage,
        style: BodyStyle,
        depthScale: Float,
        sourceNote: String = "Reconstructed from photo on-device"
    ): RiggedCharacter {
        val start = System.currentTimeMillis()
        val parts = when (engineId) {
            "depth_relief_3d" -> buildPhotoMeshUnified(analysis, style, depthScale)
            "voxel_craft_3d" -> buildPhotoVoxelRig(analysis, style, depthScale)
            "facet_lowpoly_3d" -> buildPhotoSurfaceRig(analysis, style, depthScale, gridStep = 3)
            else -> buildPhotoSurfaceRig(analysis, style, depthScale, gridStep = 1)
        }
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(12L)
        return RiggedCharacter(
            id = UUID.randomUUID().toString(),
            name = characterName,
            engineId = engineId,
            engineName = engineName,
            sourceNote = sourceNote,
            isArticulatedRig = engineId != "depth_relief_3d",
            parts = parts,
            palette = analysis.palette,
            bodyStyle = style,
            generationMs = elapsed
        )
    }

    private data class PhotoSpace(
        val minX: Float,
        val maxX: Float,
        val minY: Float,
        val maxY: Float,
        val centerX: Float,
        val spanX: Float,
        val spanY: Float,
        val scale: Float,
        val zAmp: Float,
        val style: BodyStyle
    ) {
        fun vNorm(y: Int): Float = ((y - minY) / spanY).coerceIn(0f, 1f)

        fun worldX(x: Int, y: Int): Float {
            val v = vNorm(y)
            val widthMult = when {
                v < 0.27f -> style.headScale * 0.96f
                v < 0.52f -> style.shoulderScale * 0.96f
                else -> style.limbThickness * 0.96f
            }
            return (x - centerX) * scale * widthMult
        }

        fun worldY(y: Int): Float = ((maxY - y) * scale).coerceAtLeast(0f)

        fun worldZ(depthVal: Float): Float {
            val styleDepth = (0.85f + 0.15f * style.limbThickness)
            return depthVal * zAmp * styleDepth
        }
    }

    private fun createPhotoSpace(analysis: AnalyzedImage, style: BodyStyle, depthScale: Float): PhotoSpace {
        val w = analysis.width
        val h = analysis.height
        val minX = analysis.fgBoundingBox[0] * w
        val minY = analysis.fgBoundingBox[1] * h
        val maxX = analysis.fgBoundingBox[2] * w
        val maxY = analysis.fgBoundingBox[3] * h
        val spanY = max(2f, maxY - minY)
        val spanX = max(2f, maxX - minX)
        val centerX = (minX + maxX) * 0.5f

        // Normalize standing height to 1.72m while preventing extreme horizontal stretch on wide photos
        val rawScale = 1.72f / spanY
        val maxScaleForWidth = 1.65f / spanX
        val scale = min(rawScale, maxScaleForWidth * 1.35f)
        val zAmp = 0.28f * depthScale.coerceIn(0.45f, 2.0f)

        return PhotoSpace(minX, maxX, minY, maxY, centerX, spanX, spanY, scale, zAmp, style)
    }

    private fun jointOrigin(partId: RigPartId, style: BodyStyle): FloatArray {
        val ss = style.shoulderScale
        val lt = style.limbThickness
        val hipX = 0.115f * lt
        val shoulderX = 0.235f * ss
        return when (partId) {
            RigPartId.PELVIS -> floatArrayOf(0f, 0.77f, 0f)
            RigPartId.TORSO -> floatArrayOf(0f, 0.85f, 0f)
            RigPartId.CHEST -> floatArrayOf(0f, 1.05f, 0f)
            RigPartId.ACCESSORY_BACK -> floatArrayOf(0f, 1.05f, 0f)
            RigPartId.HEAD -> floatArrayOf(0f, 1.32f, 0f)
            RigPartId.UPPER_ARM_L -> floatArrayOf(shoulderX, 1.26f, 0f)
            RigPartId.FOREARM_L -> floatArrayOf(shoulderX, 1.01f, 0f)
            RigPartId.HAND_L -> floatArrayOf(shoulderX, 0.77f, 0f)
            RigPartId.UPPER_ARM_R -> floatArrayOf(-shoulderX, 1.26f, 0f)
            RigPartId.FOREARM_R -> floatArrayOf(-shoulderX, 1.01f, 0f)
            RigPartId.HAND_R -> floatArrayOf(-shoulderX, 0.77f, 0f)
            RigPartId.THIGH_L -> floatArrayOf(hipX, 0.73f, 0f)
            RigPartId.SHIN_L -> floatArrayOf(hipX, 0.39f, 0f)
            RigPartId.FOOT_L -> floatArrayOf(hipX, 0.05f, 0f)
            RigPartId.THIGH_R -> floatArrayOf(-hipX, 0.73f, 0f)
            RigPartId.SHIN_R -> floatArrayOf(-hipX, 0.39f, 0f)
            RigPartId.FOOT_R -> floatArrayOf(-hipX, 0.05f, 0f)
            RigPartId.FULL_MESH_BODY -> floatArrayOf(0f, 0f, 0f)
        }
    }

    /**
     * Maps a foreground silhouette coordinate into an articulated skeletal bone
     * based on its height fraction and horizontal distance from center torso.
     */
    private fun assignPartForCell(wx: Float, vNorm: Float, spanXWorld: Float): RigPartId {
        val armThreshold = (spanXWorld * 0.25f).coerceIn(0.14f, 0.34f)
        return when {
            vNorm < 0.27f -> RigPartId.HEAD
            vNorm < 0.56f -> {
                if (wx > armThreshold) {
                    when {
                        vNorm < 0.38f -> RigPartId.UPPER_ARM_L
                        vNorm < 0.49f -> RigPartId.FOREARM_L
                        else -> RigPartId.HAND_L
                    }
                } else if (wx < -armThreshold) {
                    when {
                        vNorm < 0.38f -> RigPartId.UPPER_ARM_R
                        vNorm < 0.49f -> RigPartId.FOREARM_R
                        else -> RigPartId.HAND_R
                    }
                } else {
                    when {
                        vNorm < 0.42f -> RigPartId.CHEST
                        vNorm < 0.51f -> RigPartId.TORSO
                        else -> RigPartId.PELVIS
                    }
                }
            }
            vNorm < 0.61f -> RigPartId.PELVIS
            else -> {
                val isLeft = wx >= 0f
                when {
                    vNorm < 0.77f -> if (isLeft) RigPartId.THIGH_L else RigPartId.THIGH_R
                    vNorm < 0.93f -> if (isLeft) RigPartId.SHIN_L else RigPartId.SHIN_R
                    else -> if (isLeft) RigPartId.FOOT_L else RigPartId.FOOT_R
                }
            }
        }
    }

    /**
     * Reconstructs the uploaded photo into a 3D volumetric sculpted character split across
     * the 17 articulated skeleton parts so all 36+ animations deform the real character.
     */
    private fun buildPhotoSurfaceRig(
        analysis: AnalyzedImage,
        style: BodyStyle,
        depthScale: Float,
        gridStep: Int
    ): Map<RigPartId, MeshData> {
        val w = analysis.width
        val h = analysis.height
        val mask = analysis.foregroundMask
        val depth = analysis.depthMap
        val pixels = analysis.pixels
        val space = createPhotoSpace(analysis, style, depthScale)
        val spanXWorld = space.spanX * space.scale

        val builders = mutableMapOf<RigPartId, MeshBuilder>()
        fun builderFor(part: RigPartId): MeshBuilder = builders.getOrPut(part) { MeshBuilder() }

        fun addTriToPart(
            part: RigPartId,
            x1: Float, y1: Float, z1: Float,
            x2: Float, y2: Float, z2: Float,
            x3: Float, y3: Float, z3: Float,
            c1: Int, c2: Int, c3: Int
        ) {
            val o = jointOrigin(part, style)
            builderFor(part).addColoredTri(
                x1 - o[0], y1 - o[1], z1 - o[2],
                x2 - o[0], y2 - o[1], z2 - o[2],
                x3 - o[0], y3 - o[1], z3 - o[2],
                c1, c2, c3
            )
        }

        fun addQuadToPart(
            part: RigPartId,
            x1: Float, y1: Float, z1: Float,
            x2: Float, y2: Float, z2: Float,
            x3: Float, y3: Float, z3: Float,
            x4: Float, y4: Float, z4: Float,
            color: Int
        ) {
            val o = jointOrigin(part, style)
            builderFor(part).addColoredQuad(
                x1 - o[0], y1 - o[1], z1 - o[2],
                x2 - o[0], y2 - o[1], z2 - o[2],
                x3 - o[0], y3 - o[1], z3 - o[2],
                x4 - o[0], y4 - o[1], z4 - o[2],
                color
            )
        }

        val yStart = max(0, space.minY.toInt() - gridStep)
        val yEnd = min(h - 1 - gridStep, space.maxY.toInt() + gridStep)
        val xStart = max(0, space.minX.toInt() - gridStep)
        val xEnd = min(w - 1 - gridStep, space.maxX.toInt() + gridStep)

        var y = yStart
        while (y < yEnd) {
            val yNext = min(h - 1, y + gridStep)
            var x = xStart
            while (x < xEnd) {
                val xNext = min(w - 1, x + gridStep)
                val i00 = y * w + x
                val i10 = y * w + xNext
                val i01 = yNext * w + x
                val i11 = yNext * w + xNext

                val m00 = mask[i00]
                val m10 = mask[i10]
                val m01 = mask[i01]
                val m11 = mask[i11]

                if (m00 || m10 || m01 || m11) {
                    val x0 = space.worldX(x, y); val x1 = space.worldX(xNext, y)
                    val y0 = space.worldY(y); val y1 = space.worldY(yNext)
                    val z00 = if (m00) space.worldZ(depth[i00]) else 0f
                    val z10 = if (m10) space.worldZ(depth[i10]) else 0f
                    val z01 = if (m01) space.worldZ(depth[i01]) else 0f
                    val z11 = if (m11) space.worldZ(depth[i11]) else 0f

                    val c00 = pixels[i00]
                    val c10 = pixels[i10]
                    val c01 = pixels[i01]
                    val c11 = pixels[i11]

                    val midX = (x0 + x1) * 0.5f
                    val midV = space.vNorm((y + yNext) / 2)
                    val part = assignPartForCell(midX, midV, spanXWorld)

                    // Smooth front & volumetric rounded back surface
                    if (m00 && m01 && m11) {
                        addTriToPart(part, x0, y0, z00, x0, y1, z01, x1, y1, z11, c00, c01, c11)
                        addTriToPart(part, x0, y0, -z00, x1, y1, -z11, x0, y1, -z01, darken(c00, 0.82f), darken(c11, 0.82f), darken(c01, 0.82f))
                    }
                    if (m00 && m11 && m10) {
                        addTriToPart(part, x0, y0, z00, x1, y1, z11, x1, y0, z10, c00, c11, c10)
                        addTriToPart(part, x0, y0, -z00, x1, y0, -z10, x1, y1, -z11, darken(c00, 0.82f), darken(c10, 0.82f), darken(c11, 0.82f))
                    }

                    // Watertight 4-direction perimeter side walls (left/right & top/bottom edges)
                    if (m00 && m01 && !m10 && !m11) {
                        addQuadToPart(part, x0, y0, z00, x0, y0, -z00, x0, y1, -z01, x0, y1, z01, darken(c00, 0.90f))
                    } else if (!m00 && !m01 && m10 && m11) {
                        addQuadToPart(part, x1, y0, -z10, x1, y0, z10, x1, y1, z11, x1, y1, -z11, darken(c10, 0.90f))
                    }
                    if (m00 && m10 && !m01 && !m11) {
                        addQuadToPart(part, x0, y0, -z00, x0, y0, z00, x1, y0, z10, x1, y0, -z10, darken(c00, 0.90f))
                    } else if (!m00 && !m10 && m01 && m11) {
                        addQuadToPart(part, x0, y1, z01, x0, y1, -z01, x1, y1, -z11, x1, y1, z11, darken(c01, 0.90f))
                    }

                    // Close cross-part seams subtly so limbs stay solid when rotated individually
                    val leftNeighborFg = x - gridStep >= 0 && mask[y * w + (x - gridStep)]
                    val rightNeighborFg = xNext + gridStep < w && mask[y * w + (xNext + gridStep)]
                    val topNeighborFg = y - gridStep >= 0 && mask[(y - gridStep) * w + x]
                    val botNeighborFg = yNext + gridStep < h && mask[(yNext + gridStep) * w + x]
                    if (m00 && !leftNeighborFg) {
                        addQuadToPart(part, x0, y0, -z00, x0, y0, z00, x0, y1, z01, x0, y1, -z01, darken(c00, 0.90f))
                    }
                    if (m10 && !rightNeighborFg) {
                        addQuadToPart(part, x1, y0, z10, x1, y0, -z10, x1, y1, -z11, x1, y1, z11, darken(c10, 0.90f))
                    }
                    if (m00 && !topNeighborFg) {
                        addQuadToPart(part, x0, y0, z00, x0, y0, -z00, x1, y0, -z10, x1, y0, z10, darken(c00, 0.92f))
                    }
                    if (m01 && !botNeighborFg) {
                        addQuadToPart(part, x0, y1, -z01, x0, y1, z01, x1, y1, z11, x1, y1, -z11, darken(c01, 0.88f))
                    }
                }
                x += gridStep
            }
            y += gridStep
        }

        // Ensure valid parts map (if an edge photo had empty center, build unified fallback)
        val built = builders.mapValues { it.value.build() }.filterValues { it.vertexCount > 0 }
        if (built.isEmpty()) {
            return buildPhotoMeshUnified(analysis, style, depthScale)
        }
        return built
    }

    /**
     * Converts the uploaded photo into a volumetric colored 3D voxel figurine split into
     * articulated skeleton parts.
     */
    private fun buildPhotoVoxelRig(
        analysis: AnalyzedImage,
        style: BodyStyle,
        depthScale: Float
    ): Map<RigPartId, MeshData> {
        val w = analysis.width
        val h = analysis.height
        val mask = analysis.foregroundMask
        val depth = analysis.depthMap
        val pixels = analysis.pixels
        val space = createPhotoSpace(analysis, style, depthScale)
        val spanXWorld = space.spanX * space.scale

        val builders = mutableMapOf<RigPartId, MeshBuilder>()
        fun builderFor(part: RigPartId): MeshBuilder = builders.getOrPut(part) { MeshBuilder() }

        val step = 2
        val voxelW = space.scale * step * 1.04f
        val voxelH = space.scale * step * 1.04f

        val yStart = max(0, space.minY.toInt())
        val yEnd = min(h - 1, space.maxY.toInt())
        val xStart = max(0, space.minX.toInt())
        val xEnd = min(w - 1, space.maxX.toInt())

        var y = yStart
        while (y <= yEnd) {
            var x = xStart
            while (x <= xEnd) {
                val idx = y * w + x
                if (mask[idx]) {
                    val wx = space.worldX(x, y)
                    val wy = space.worldY(y)
                    val wzThick = (space.worldZ(depth[idx]) * 2f).coerceAtLeast(voxelW * 1.2f)
                    val vNorm = space.vNorm(y)
                    val part = assignPartForCell(wx, vNorm, spanXWorld)
                    val origin = jointOrigin(part, style)

                    builderFor(part).addBox(
                        cx = wx - origin[0],
                        cy = wy - origin[1],
                        cz = 0f - origin[2],
                        sx = voxelW,
                        sy = voxelH,
                        sz = wzThick,
                        color = pixels[idx]
                    )
                }
                x += step
            }
            y += step
        }

        val built = builders.mapValues { it.value.build() }.filterValues { it.vertexCount > 0 }
        return if (built.isEmpty()) buildPhotoMeshUnified(analysis, style, depthScale) else built
    }

    /**
     * Full-body watertight 3D organic sculpture reconstructed directly from the uploaded photo
     * (zero bone seams, animated seamlessly as a single volumetric 3D mesh).
     */
    private fun buildPhotoMeshUnified(
        analysis: AnalyzedImage,
        style: BodyStyle,
        depthScale: Float
    ): Map<RigPartId, MeshData> {
        val w = analysis.width
        val h = analysis.height
        val mask = analysis.foregroundMask
        val depth = analysis.depthMap
        val pixels = analysis.pixels
        val space = createPhotoSpace(analysis, style, depthScale)

        val mb = MeshBuilder()

        for (y in 0 until h - 1) {
            for (x in 0 until w - 1) {
                val i00 = y * w + x
                val i10 = y * w + (x + 1)
                val i01 = (y + 1) * w + x
                val i11 = (y + 1) * w + (x + 1)

                val m00 = mask[i00]
                val m10 = mask[i10]
                val m01 = mask[i01]
                val m11 = mask[i11]
                if (!m00 && !m10 && !m01 && !m11) continue

                val x0 = space.worldX(x, y); val x1 = space.worldX(x + 1, y)
                val y0 = space.worldY(y); val y1 = space.worldY(y + 1)
                val z00 = if (m00) space.worldZ(depth[i00]) else 0f
                val z10 = if (m10) space.worldZ(depth[i10]) else 0f
                val z01 = if (m01) space.worldZ(depth[i01]) else 0f
                val z11 = if (m11) space.worldZ(depth[i11]) else 0f

                val c00 = pixels[i00]
                val c10 = pixels[i10]
                val c01 = pixels[i01]
                val c11 = pixels[i11]

                if (m00 && m01 && m11) {
                    mb.addColoredTri(x0, y0, z00, x0, y1, z01, x1, y1, z11, c00, c01, c11)
                    mb.addColoredTri(x0, y0, -z00, x1, y1, -z11, x0, y1, -z01, darken(c00, 0.82f), darken(c11, 0.82f), darken(c01, 0.82f))
                }
                if (m00 && m11 && m10) {
                    mb.addColoredTri(x0, y0, z00, x1, y1, z11, x1, y0, z10, c00, c11, c10)
                    mb.addColoredTri(x0, y0, -z00, x1, y0, -z10, x1, y1, -z11, darken(c00, 0.82f), darken(c10, 0.82f), darken(c11, 0.82f))
                }

                // Watertight 4-direction boundary walls (X and Y silhouette edges)
                if (m00 && m01 && !m10 && !m11) {
                    mb.addColoredQuad(x0, y0, z00, x0, y0, -z00, x0, y1, -z01, x0, y1, z01, darken(c00, 0.90f))
                } else if (!m00 && !m01 && m10 && m11) {
                    mb.addColoredQuad(x1, y0, -z10, x1, y0, z10, x1, y1, z11, x1, y1, -z11, darken(c10, 0.90f))
                }
                if (m00 && m10 && !m01 && !m11) {
                    mb.addColoredQuad(x0, y0, -z00, x0, y0, z00, x1, y0, z10, x1, y0, -z10, darken(c00, 0.90f))
                } else if (!m00 && !m10 && m01 && m11) {
                    mb.addColoredQuad(x0, y1, z01, x0, y1, -z01, x1, y1, -z11, x1, y1, z11, darken(c01, 0.90f))
                }
            }
        }

        return mapOf(RigPartId.FULL_MESH_BODY to mb.build())
    }

    private fun darken(color: Int, factor: Float): Int {
        val r = (((color ushr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = (((color ushr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((color and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

class MeshBuilder {
    private val posList = ArrayList<Float>(1024)
    private val normList = ArrayList<Float>(1024)
    private val colList = ArrayList<Float>(1024)

    fun addColoredTri(
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        c1: Int, c2: Int, c3: Int
    ) {
        val ux = x2 - x1; val uy = y2 - y1; val uz = z2 - z1
        val vx = x3 - x1; val vy = y3 - y1; val vz = z3 - z1
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        nx /= len; ny /= len; nz /= len

        pushVertex(x1, y1, z1, nx, ny, nz, c1)
        pushVertex(x2, y2, z2, nx, ny, nz, c2)
        pushVertex(x3, y3, z3, nx, ny, nz, c3)
    }

    fun addColoredQuad(
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        x4: Float, y4: Float, z4: Float,
        color: Int
    ) {
        addColoredTri(x1, y1, z1, x2, y2, z2, x3, y3, z3, color, color, color)
        addColoredTri(x1, y1, z1, x3, y3, z3, x4, y4, z4, color, color, color)
    }

    fun addBox(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, color: Int) {
        val hx = sx * 0.5f; val hy = sy * 0.5f; val hz = sz * 0.5f
        val x0 = cx - hx; val x1 = cx + hx
        val y0 = cy - hy; val y1 = cy + hy
        val z0 = cz - hz; val z1 = cz + hz
        // Front (+Z)
        addColoredQuad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, color)
        // Back (-Z)
        addColoredQuad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, color)
        // Left (-X)
        addColoredQuad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, color)
        // Right (+X)
        addColoredQuad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, color)
        // Top (+Y)
        addColoredQuad(x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, color)
        // Bottom (-Y)
        addColoredQuad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, color)
    }

    fun addSphere(cx: Float, cy: Float, cz: Float, r: Float, segs: Int, color: Int) {
        val rings = max(4, segs / 2)
        for (i in 0 until rings) {
            val t0 = PI.toFloat() * i / rings
            val t1 = PI.toFloat() * (i + 1) / rings
            for (j in 0 until segs) {
                val p0 = (2.0 * PI * j / segs).toFloat()
                val p1 = (2.0 * PI * (j + 1) / segs).toFloat()

                val x00 = cx + r * sin(t0) * cos(p0); val y00 = cy + r * cos(t0); val z00 = cz + r * sin(t0) * sin(p0)
                val x10 = cx + r * sin(t0) * cos(p1); val y10 = cy + r * cos(t0); val z10 = cz + r * sin(t0) * sin(p1)
                val x01 = cx + r * sin(t1) * cos(p0); val y01 = cy + r * cos(t1); val z01 = cz + r * sin(t1) * sin(p0)
                val x11 = cx + r * sin(t1) * cos(p1); val y11 = cy + r * cos(t1); val z11 = cz + r * sin(t1) * sin(p1)

                if (i != 0) {
                    addColoredTri(x00, y00, z00, x10, y10, z10, x11, y11, z11, color, color, color)
                }
                if (i != rings - 1) {
                    addColoredTri(x00, y00, z00, x11, y11, z11, x01, y01, z01, color, color, color)
                }
            }
        }
    }

    fun addTaperedCapsule(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        rA: Float, rB: Float,
        segs: Int, rings: Int,
        colA: Int, colB: Int
    ) {
        val dx = bx - ax; val dy = by - ay; val dz = bz - az
        val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
        val ux = dx / len; val uy = dy / len; val uz = dz / len

        val tx = if (abs(uy) < 0.9f) 0f else 1f
        val ty = if (abs(uy) < 0.9f) 1f else 0f
        val tz = 0f
        var vx = uy * tz - uz * ty; var vy = uz * tx - ux * tz; var vz = ux * ty - uy * tx
        val vLen = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1e-5f)
        vx /= vLen; vy /= vLen; vz /= vLen
        val wx = uy * vz - uz * vy; val wy = uz * vx - ux * vz; val wz = ux * vy - uy * vx

        for (i in 0 until rings) {
            val f0 = i.toFloat() / rings
            val f1 = (i + 1).toFloat() / rings
            val r0 = rA + (rB - rA) * f0
            val r1 = rA + (rB - rA) * f1
            val c0 = lerpColor(colA, colB, f0)
            val c1 = lerpColor(colA, colB, f1)

            val cx0 = ax + dx * f0; val cy0 = ay + dy * f0; val cz0 = az + dz * f0
            val cx1 = ax + dx * f1; val cy1 = ay + dy * f1; val cz1 = az + dz * f1

            for (j in 0 until segs) {
                val a0 = (2.0 * PI * j / segs).toFloat()
                val a1 = (2.0 * PI * (j + 1) / segs).toFloat()
                val ca0 = cos(a0); val sa0 = sin(a0)
                val ca1 = cos(a1); val sa1 = sin(a1)

                val p00x = cx0 + (vx * ca0 + wx * sa0) * r0
                val p00y = cy0 + (vy * ca0 + wy * sa0) * r0
                val p00z = cz0 + (vz * ca0 + wz * sa0) * r0

                val p10x = cx0 + (vx * ca1 + wx * sa1) * r0
                val p10y = cy0 + (vy * ca1 + wy * sa1) * r0
                val p10z = cz0 + (vz * ca1 + wz * sa1) * r0

                val p01x = cx1 + (vx * ca0 + wx * sa0) * r1
                val p01y = cy1 + (vy * ca0 + wy * sa0) * r1
                val p01z = cz1 + (vz * ca0 + wz * sa0) * r1

                val p11x = cx1 + (vx * ca1 + wx * sa1) * r1
                val p11y = cy1 + (vy * ca1 + wy * sa1) * r1
                val p11z = cz1 + (vz * ca1 + wz * sa1) * r1

                addColoredTri(p00x, p00y, p00z, p01x, p01y, p01z, p11x, p11y, p11z, c0, c1, c1)
                addColoredTri(p00x, p00y, p00z, p11x, p11y, p11z, p10x, p10y, p10z, c0, c1, c0)
            }
        }
        addSphere(ax, ay, az, rA * 0.98f, segs, colA)
        addSphere(bx, by, bz, rB * 0.98f, segs, colB)
    }

    private fun pushVertex(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, color: Int) {
        posList.add(x); posList.add(y); posList.add(z)
        normList.add(nx); normList.add(ny); normList.add(nz)
        colList.add(((color ushr 16) and 0xFF) / 255f)
        colList.add(((color ushr 8) and 0xFF) / 255f)
        colList.add((color and 0xFF) / 255f)
    }

    private fun lerpColor(c0: Int, c1: Int, t: Float): Int {
        val r0 = (c0 ushr 16) and 0xFF; val g0 = (c0 ushr 8) and 0xFF; val b0 = c0 and 0xFF
        val r1 = (c1 ushr 16) and 0xFF; val g1 = (c1 ushr 8) and 0xFF; val b1 = c1 and 0xFF
        val r = (r0 + (r1 - r0) * t).toInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * t).toInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun build(): MeshData {
        return MeshData(
            positions = posList.toFloatArray(),
            normals = normList.toFloatArray(),
            colors = colList.toFloatArray()
        )
    }
}
