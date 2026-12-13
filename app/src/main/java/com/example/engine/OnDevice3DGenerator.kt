package com.example.engine

import com.example.model.BodyStyle
import com.example.model.CharacterPalette
import com.example.model.MeshData
import com.example.model.RigPartId
import com.example.model.RiggedCharacter
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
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
        sourceNote: String = "Volumetric 3D reconstructed from photo on-device",
        aiProfile: com.example.model.AiShapeProfile? = null
    ): RiggedCharacter {
        val start = System.currentTimeMillis()
        val space = createPhotoSpace(analysis, style, depthScale)
        val seg = segmentPhotoAnatomy(analysis, space)

        val parts = when (engineId) {
            "depth_relief_3d" -> buildSilhouetteSurfaceRig(
                analysis = analysis,
                space = space,
                seg = seg,
                nx = 54,
                ny = 68,
                nz = 26,
                smoothPasses = 3,
                flatShading = false,
                unifiedBody = true
            )
            "voxel_craft_3d" -> buildPhotoVoxelRig(analysis, space, seg)
            "facet_lowpoly_3d" -> buildSilhouetteSurfaceRig(
                analysis = analysis,
                space = space,
                seg = seg,
                nx = 32,
                ny = 40,
                nz = 18,
                smoothPasses = 0,
                flatShading = true,
                unifiedBody = false
            )
            else -> buildSilhouetteSurfaceRig(
                analysis = analysis,
                space = space,
                seg = seg,
                nx = 54,
                ny = 68,
                nz = 26,
                smoothPasses = 3,
                flatShading = false,
                unifiedBody = false
            )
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
            generationMs = elapsed,
            partPivots = if (engineId == "depth_relief_3d") emptyMap() else seg.pivots,
            armRestOutwardDeg = if (engineId == "depth_relief_3d") 0f else seg.armRestOutwardDeg,
            subjectType = aiProfile?.subjectType ?: com.example.model.SubjectType.HUMANOID,
            reconstructionSource = com.example.model.ReconstructionSource.SINGLE_VIEW_SCULPT,
            viewAngleCount = 1,
            aiSummaryNote = aiProfile?.summaryNote.orEmpty()
        )
    }

    /**
     * Auto-rigs an external unified cloud mesh (GLB/OBJ normalized Y=0..1.70) into articulated limbs
     * when it matches an upright humanoid/biped silhouette, so cloud meshes perform all 36+ moves.
     */
    fun autoRigCloudMeshIfHumanoid(
        mesh: MeshData,
        palette: CharacterPalette
    ): Pair<Map<RigPartId, MeshData>, Pair<Map<RigPartId, FloatArray>, Float>>? {
        val pos = mesh.positions
        val norm = mesh.normals
        val col = mesh.colors
        val triCount = pos.size / 9
        if (triCount < 24) return null

        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var leftLegPts = 0; var rightLegPts = 0
        var leftArmPts = 0; var rightArmPts = 0

        var vIdx = 0
        while (vIdx + 2 < pos.size) {
            val x = pos[vIdx]
            val y = pos[vIdx + 1]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (y in 0.12f..0.72f) {
                if (x < -0.04f && x > -0.26f) rightLegPts++
                if (x > 0.04f && x < 0.26f) leftLegPts++
            }
            if (y in 0.72f..1.38f) {
                if (x > 0.25f) leftArmPts++
                if (x < -0.25f) rightArmPts++
            }
            vIdx += 3
        }

        val spanY = maxY - minY
        if (spanY < 0.8f || leftLegPts < 10 || rightLegPts < 10) return null

        // Estimate torso width near chest center
        val torsoLimit = ((maxX - minX) * 0.20f).coerceIn(0.16f, 0.28f)
        val hasSeparatedArms = leftArmPts >= 8 && rightArmPts >= 8
        val headY = minY + spanY * 0.79f
        val chestY = minY + spanY * 0.62f
        val pelvisTopY = minY + spanY * 0.50f
        val crotchY = minY + spanY * 0.45f
        val kneeY = minY + spanY * 0.25f
        val ankleY = minY + spanY * 0.08f

        val pivots = mapOf(
            RigPartId.PELVIS to floatArrayOf(0f, minY + spanY * 0.46f, 0f),
            RigPartId.TORSO to floatArrayOf(0f, pelvisTopY, 0f),
            RigPartId.CHEST to floatArrayOf(0f, chestY, 0f),
            RigPartId.ACCESSORY_BACK to floatArrayOf(0f, chestY, 0f),
            RigPartId.HEAD to floatArrayOf(0f, headY, 0f),
            RigPartId.UPPER_ARM_L to floatArrayOf(torsoLimit, minY + spanY * 0.75f, 0f),
            RigPartId.FOREARM_L to floatArrayOf(torsoLimit + 0.14f, minY + spanY * 0.58f, 0f),
            RigPartId.HAND_L to floatArrayOf(torsoLimit + 0.24f, minY + spanY * 0.45f, 0f),
            RigPartId.UPPER_ARM_R to floatArrayOf(-torsoLimit, minY + spanY * 0.75f, 0f),
            RigPartId.FOREARM_R to floatArrayOf(-torsoLimit - 0.14f, minY + spanY * 0.58f, 0f),
            RigPartId.HAND_R to floatArrayOf(-torsoLimit - 0.24f, minY + spanY * 0.45f, 0f),
            RigPartId.THIGH_L to floatArrayOf(0.11f, crotchY, 0f),
            RigPartId.SHIN_L to floatArrayOf(0.11f, kneeY, 0f),
            RigPartId.FOOT_L to floatArrayOf(0.11f, ankleY, 0f),
            RigPartId.THIGH_R to floatArrayOf(-0.11f, crotchY, 0f),
            RigPartId.SHIN_R to floatArrayOf(-0.11f, kneeY, 0f),
            RigPartId.FOOT_R to floatArrayOf(-0.11f, ankleY, 0f)
        )

        val buckets = mutableMapOf<RigPartId, ArrayList<Float>>()
        val normBuckets = mutableMapOf<RigPartId, ArrayList<Float>>()
        val colBuckets = mutableMapOf<RigPartId, ArrayList<Float>>()
        fun ensureBucket(id: RigPartId) {
            buckets.getOrPut(id) { ArrayList() }
            normBuckets.getOrPut(id) { ArrayList() }
            colBuckets.getOrPut(id) { ArrayList() }
        }

        val armLOutX = ArrayList<Float>()
        val armLOutY = ArrayList<Float>()

        for (t in 0 until triCount) {
            val base = t * 9
            val cx = (pos[base] + pos[base + 3] + pos[base + 6]) / 3f
            val cy = (pos[base + 1] + pos[base + 4] + pos[base + 7]) / 3f

            val part = when {
                cy >= headY -> RigPartId.HEAD
                cy < crotchY -> {
                    val left = cx >= 0f
                    when {
                        cy >= kneeY -> if (left) RigPartId.THIGH_L else RigPartId.THIGH_R
                        cy >= ankleY -> if (left) RigPartId.SHIN_L else RigPartId.SHIN_R
                        else -> if (left) RigPartId.FOOT_L else RigPartId.FOOT_R
                    }
                }
                hasSeparatedArms && abs(cx) > torsoLimit && cy in crotchY..headY -> {
                    val left = cx > 0f
                    if (left) { armLOutX.add(cx); armLOutY.add(cy) }
                    val shoulderP = pivots[if (left) RigPartId.UPPER_ARM_L else RigPartId.UPPER_ARM_R]!!
                    val dist = sqrt((cx - shoulderP[0]) * (cx - shoulderP[0]) + (cy - shoulderP[1]) * (cy - shoulderP[1]))
                    when {
                        dist < 0.24f -> if (left) RigPartId.UPPER_ARM_L else RigPartId.UPPER_ARM_R
                        dist < 0.45f -> if (left) RigPartId.FOREARM_L else RigPartId.FOREARM_R
                        else -> if (left) RigPartId.HAND_L else RigPartId.HAND_R
                    }
                }
                cy >= chestY -> RigPartId.CHEST
                cy >= pelvisTopY -> RigPartId.TORSO
                else -> RigPartId.PELVIS
            }

            ensureBucket(part)
            val origin = pivots[part] ?: floatArrayOf(0f, 0f, 0f)
            val pb = buckets[part]!!
            val nb = normBuckets[part]!!
            val cb = colBuckets[part]!!
            for (k in 0..2) {
                val vi = base + k * 3
                pb.add(pos[vi] - origin[0])
                pb.add(pos[vi + 1] - origin[1])
                pb.add(pos[vi + 2] - origin[2])
                nb.add(norm[vi]); nb.add(norm[vi + 1]); nb.add(norm[vi + 2])
                cb.add(col[vi]); cb.add(col[vi + 1]); cb.add(col[vi + 2])
            }
        }

        val partsMap = buckets.mapValues { (id, pList) ->
            MeshData(
                positions = pList.toFloatArray(),
                normals = normBuckets[id]!!.toFloatArray(),
                colors = colBuckets[id]!!.toFloatArray()
            )
        }.filterValues { it.vertexCount > 0 }

        if (partsMap.size < 4) return null

        val armOutDeg = if (armLOutX.isNotEmpty()) {
            val s = pivots[RigPartId.UPPER_ARM_L]!!
            val avgX = armLOutX.average().toFloat()
            val avgY = armLOutY.average().toFloat()
            (atan2(abs(avgX - s[0]), max(0.05f, s[1] - avgY)) * 180f / PI.toFloat()).coerceIn(0f, 75f)
        } else 0f

        return partsMap to (pivots to armOutDeg)
    }

    private data class PhotoSpace(
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val centerX: Float,
        val spanX: Float,
        val spanY: Float,
        val scale: Float,
        val zAmp: Float,
        val style: BodyStyle
    ) {
        fun vNorm(y: Int): Float = ((y - minY) / spanY).coerceIn(0f, 1f)

        fun worldX(x: Float, y: Float): Float {
            val v = ((y - minY) / spanY).coerceIn(0f, 1f)
            val widthMult = when {
                v < 0.24f -> style.headScale * 0.96f
                v < 0.54f -> style.shoulderScale * 0.96f
                else -> style.limbThickness * 0.96f
            }
            return (x - centerX) * scale * widthMult
        }

        fun worldX(x: Int, y: Int): Float = worldX(x.toFloat(), y.toFloat())
        fun worldY(y: Float): Float = ((maxY - y) * scale).coerceAtLeast(0f)
        fun worldY(y: Int): Float = worldY(y.toFloat())

        fun worldDepthScale(): Float = (0.88f + 0.14f * style.limbThickness) * zAmp
    }

    private data class RowRun(val startX: Int, val endX: Int) {
        val width: Int get() = endX - startX + 1
        val midX: Float get() = (startX + endX) * 0.5f
    }

    private data class PhotoSegmentation(
        val partGrid: Array<RigPartId>,
        val pivots: Map<RigPartId, FloatArray>,
        val armRestOutwardDeg: Float,
        val armLAxis: FloatArray, // [sx, sy, dx, dy] in world space
        val armRAxis: FloatArray
    )

    private fun createPhotoSpace(analysis: AnalyzedImage, style: BodyStyle, depthScale: Float): PhotoSpace {
        val w = analysis.width
        val h = analysis.height
        val minX = (analysis.fgBoundingBox[0] * w).toInt().coerceIn(0, w - 1)
        val minY = (analysis.fgBoundingBox[1] * h).toInt().coerceIn(0, h - 1)
        val maxX = (analysis.fgBoundingBox[2] * w).toInt().coerceIn(minX + 1, w - 1)
        val maxY = (analysis.fgBoundingBox[3] * h).toInt().coerceIn(minY + 1, h - 1)
        val spanY = max(2f, (maxY - minY).toFloat())
        val spanX = max(2f, (maxX - minX).toFloat())
        val centerX = (minX + maxX) * 0.5f

        val rawScale = 1.72f / spanY
        val maxScaleForWidth = 1.65f / spanX
        val scale = min(rawScale, maxScaleForWidth * 1.42f)
        val zAmp = depthScale.coerceIn(0.45f, 2.0f)

        return PhotoSpace(
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY,
            centerX = centerX,
            spanX = spanX,
            spanY = spanY,
            scale = scale,
            zAmp = zAmp,
            style = style
        )
    }

    /**
     * Cleanly separates head, neck, diagonal anatomical shoulders, torso, pelvis, legs,
     * and A-pose/T-pose/neutral arms subdivided along their true 2D bone axis.
     */
    private fun segmentPhotoAnatomy(analysis: AnalyzedImage, space: PhotoSpace): PhotoSegmentation {
        val w = analysis.width
        val h = analysis.height
        val mask = analysis.foregroundMask
        val minY = space.minY
        val maxY = space.maxY
        val spanY = space.spanY

        val rowRuns = Array(h) { y ->
            val list = ArrayList<RowRun>(4)
            var x = space.minX
            while (x <= space.maxX) {
                if (!mask[y * w + x]) {
                    x++
                    continue
                }
                val start = x
                while (x <= space.maxX && mask[y * w + x]) x++
                list.add(RowRun(start, x - 1))
            }
            list
        }

        // Spine center X from median of upper-body central runs
        val centerSamples = ArrayList<Float>()
        for (y in minY..maxY) {
            val v = (y - minY) / spanY
            if (v in 0.04f..0.46f && rowRuns[y].isNotEmpty()) {
                val mainRun = rowRuns[y].minByOrNull { abs(it.midX - space.centerX) }
                if (mainRun != null) centerSamples.add(mainRun.midX)
            }
        }
        val spineCenterX = if (centerSamples.isNotEmpty()) {
            centerSamples.sorted()[centerSamples.size / 2]
        } else {
            space.centerX
        }

        // Auto-detect neck Y (narrowest central run in vNorm 0.11..0.28)
        var neckY = minY + (spanY * 0.21f).toInt()
        var bestNeckWidth = Int.MAX_VALUE
        for (y in (minY + (spanY * 0.11f).toInt())..(minY + (spanY * 0.28f).toInt())) {
            val r = rowRuns.getOrNull(y)?.minByOrNull { abs(it.midX - spineCenterX) } ?: continue
            if (r.width in 2 until bestNeckWidth) {
                bestNeckWidth = r.width
                neckY = y
            }
        }
        val neckHalfW = (if (bestNeckWidth < Int.MAX_VALUE) bestNeckWidth * 0.5f else space.spanX * 0.07f)
            .coerceAtLeast(2f)

        // Find first armpit separation row and typical torso half-width
        var armpitY = -1
        val separatedTorsoWidths = ArrayList<Float>()
        for (y in (neckY + 2)..(minY + (spanY * 0.56f).toInt())) {
            val runs = rowRuns.getOrNull(y) ?: continue
            if (runs.size >= 3) {
                if (armpitY < 0) armpitY = y
                val centerRun = runs.minByOrNull { abs(it.midX - spineCenterX) }
                if (centerRun != null) separatedTorsoWidths.add(centerRun.width * 0.5f)
            }
        }
        val torsoHalfW = if (separatedTorsoWidths.isNotEmpty()) {
            separatedTorsoWidths.sorted()[separatedTorsoWidths.size / 2]
        } else {
            min(space.spanX * 0.28f, neckHalfW * 2.4f)
        }
        if (armpitY < 0) armpitY = minY + (spanY * 0.34f).toInt()

        // True narrow-neck humanoids vs boxy/compact mascots (e.g. SpongeBob, Chibi, Kirby)
        val hasClearNeck = bestNeckWidth < Int.MAX_VALUE &&
            neckHalfW < torsoHalfW * 0.68f &&
            spanY > space.spanX * 0.85f

        // Auto-detect crotch Y (first row in vNorm 0.43..0.78 with two symmetric inner leg runs)
        var crotchY = minY + (spanY * 0.52f).toInt()
        for (y in (minY + (spanY * 0.43f).toInt())..(minY + (spanY * 0.78f).toInt())) {
            val runs = rowRuns.getOrNull(y) ?: continue
            val hasLeftLeg = runs.any { it.endX < spineCenterX - 1f && it.width >= 2 }
            val hasRightLeg = runs.any { it.startX > spineCenterX + 1f && it.width >= 2 }
            if (hasLeftLeg && hasRightLeg) {
                val innerRuns = runs.filter { abs(it.midX - spineCenterX) < torsoHalfW * 1.55f }
                if (innerRuns.size >= 2) {
                    crotchY = y
                    break
                }
            }
        }

        val partGrid = Array(w * h) { RigPartId.TORSO }
        val armLCoords = ArrayList<Pair<Int, Int>>()
        val armRCoords = ArrayList<Pair<Int, Int>>()

        val shoulderTopY = neckY + ((armpitY - neckY) * 0.36f).toInt()
        for (y in 0 until h) {
            val runs = rowRuns[y]
            val centralRun = if (runs.isNotEmpty()) runs.minByOrNull { abs(it.midX - spineCenterX) } else null

            // Keep trapezius/clavicle on CHEST above shoulderTopY, then slice cleanly at deltoid-chest socket
            val shoulderT = ((y - shoulderTopY).toFloat() / max(1, armpitY - shoulderTopY)).coerceIn(0f, 1f)
            val shoulderCutHalfW = torsoHalfW * (1.06f - 0.12f * shoulderT)

            for (run in runs) {
                for (x in run.startX..run.endX) {
                    val idx = y * w + x
                    val part = when {
                        hasClearNeck && y <= neckY -> RigPartId.HEAD
                        y >= crotchY -> {
                            val isLeftLeg = if (runs.size >= 2) run.midX >= spineCenterX else x >= spineCenterX
                            val legFrac = ((y - crotchY).toFloat() / max(1, maxY - crotchY)).coerceIn(0f, 1f)
                            when {
                                legFrac < 0.46f -> if (isLeftLeg) RigPartId.THIGH_L else RigPartId.THIGH_R
                                legFrac < 0.84f -> if (isLeftLeg) RigPartId.SHIN_L else RigPartId.SHIN_R
                                else -> if (isLeftLeg) RigPartId.FOOT_L else RigPartId.FOOT_R
                            }
                        }
                        centralRun != null && run !== centralRun -> {
                            if (run.midX > spineCenterX) {
                                armLCoords.add(x to y)
                                RigPartId.UPPER_ARM_L
                            } else {
                                armRCoords.add(x to y)
                                RigPartId.UPPER_ARM_R
                            }
                        }
                        else -> {
                            val dxFromSpine = x - spineCenterX
                            val inShoulderBridge = hasClearNeck && y in shoulderTopY..(armpitY + 4) && abs(dxFromSpine) > shoulderCutHalfW
                            val inAttachedArm = runs.size == 1 && y > shoulderTopY && y < crotchY && abs(dxFromSpine) > torsoHalfW * 1.16f
                            if (inShoulderBridge || inAttachedArm) {
                                if (dxFromSpine > 0f) {
                                    armLCoords.add(x to y)
                                    RigPartId.UPPER_ARM_L
                                } else {
                                    armRCoords.add(x to y)
                                    RigPartId.UPPER_ARM_R
                                }
                            } else if (!hasClearNeck) {
                                // Keep mascot/boxy body unified in TORSO so it never splits into spinning pancakes
                                RigPartId.TORSO
                            } else {
                                val torsoFrac = ((y - neckY).toFloat() / max(1, crotchY - neckY)).coerceIn(0f, 1f)
                                when {
                                    torsoFrac < 0.44f -> RigPartId.CHEST
                                    torsoFrac < 0.78f -> RigPartId.TORSO
                                    else -> RigPartId.PELVIS
                                }
                            }
                        }
                    }
                    partGrid[idx] = part
                }
            }
        }

        // Subdivide arms along their true 2D vector (handles A-pose, T-pose, and arms-down!)
        fun subdivideArmAlongAxis(
            coords: List<Pair<Int, Int>>,
            isLeft: Boolean,
            upper: RigPartId,
            fore: RigPartId,
            hand: RigPartId
        ): FloatArray {
            val defaultSx = if (isLeft) space.worldX(spineCenterX + torsoHalfW, armpitY.toFloat())
            else space.worldX(spineCenterX - torsoHalfW, armpitY.toFloat())
            val defaultSy = space.worldY(neckY + (armpitY - neckY) * 0.45f)
            if (coords.isEmpty()) {
                return floatArrayOf(defaultSx, defaultSy, 0f, -1f)
            }

            // Shoulder anchor: innermost top pixels of this arm near neck/armpit
            val shCandidates = coords.sortedBy { (x, y) ->
                val distSpine = abs(x - spineCenterX)
                distSpine * 1.2f + (y - neckY) * 1.0f
            }.take(max(4, coords.size / 14))
            val shPxX = shCandidates.map { it.first }.average().toFloat()
            val shPxY = shCandidates.map { it.second }.average().toFloat()

            // Fingertip anchor: farthest pixels from shoulder
            var maxDist2 = 1f
            val distList = FloatArray(coords.size)
            for (i in coords.indices) {
                val (px, py) = coords[i]
                val dx = px - shPxX
                val dy = py - shPxY
                val d = sqrt(dx * dx + dy * dy)
                distList[i] = d
                if (d > maxDist2) maxDist2 = d
            }
            val tipCandidates = coords.indices.sortedByDescending { distList[it] }.take(max(3, coords.size / 18))
            val tipPxX = tipCandidates.map { coords[it].first }.average().toFloat()
            val tipPxY = tipCandidates.map { coords[it].second }.average().toFloat()

            val sx = space.worldX(shPxX, shPxY)
            val sy = space.worldY(shPxY)
            val tx = space.worldX(tipPxX, tipPxY)
            val ty = space.worldY(tipPxY)
            val vx = tx - sx
            val vy = ty - sy
            val vLen = sqrt(vx * vx + vy * vy).coerceAtLeast(0.05f)
            val ux = vx / vLen
            val uy = vy / vLen

            for (i in coords.indices) {
                val (px, py) = coords[i]
                val wx = space.worldX(px, py)
                val wy = space.worldY(py)
                val proj = ((wx - sx) * ux + (wy - sy) * uy) / vLen
                partGrid[py * w + px] = when {
                    proj < 0.42f -> upper
                    proj < 0.78f -> fore
                    else -> hand
                }
            }

            return floatArrayOf(sx, sy, ux, uy)
        }

        val armLAxis = subdivideArmAlongAxis(armLCoords, true, RigPartId.UPPER_ARM_L, RigPartId.FOREARM_L, RigPartId.HAND_L)
        val armRAxis = subdivideArmAlongAxis(armRCoords, false, RigPartId.UPPER_ARM_R, RigPartId.FOREARM_R, RigPartId.HAND_R)

        // Compute world-space bounding centroids for pivots
        val minWx = HashMap<RigPartId, Float>()
        val maxWx = HashMap<RigPartId, Float>()
        val minWy = HashMap<RigPartId, Float>()
        val maxWy = HashMap<RigPartId, Float>()
        val sumWx = HashMap<RigPartId, Float>()
        val countMap = HashMap<RigPartId, Int>()

        for (y in space.minY..space.maxY) {
            for (x in space.minX..space.maxX) {
                val idx = y * w + x
                if (!mask[idx]) continue
                val part = partGrid[idx]
                val wx = space.worldX(x, y)
                val wy = space.worldY(y)
                minWx[part] = min(minWx[part] ?: Float.MAX_VALUE, wx)
                maxWx[part] = max(maxWx[part] ?: -Float.MAX_VALUE, wx)
                minWy[part] = min(minWy[part] ?: Float.MAX_VALUE, wy)
                maxWy[part] = max(maxWy[part] ?: -Float.MAX_VALUE, wy)
                sumWx[part] = (sumWx[part] ?: 0f) + wx
                countMap[part] = (countMap[part] ?: 0) + 1
            }
        }

        fun cx(p: RigPartId, fb: Float): Float {
            val c = countMap[p] ?: 0
            return if (c > 0) (sumWx[p] ?: 0f) / c else fb
        }
        fun topY(p: RigPartId, fb: Float): Float = maxWy[p] ?: fb
        fun botY(p: RigPartId, fb: Float): Float = minWy[p] ?: fb

        val ss = space.style.shoulderScale
        val lt = space.style.limbThickness
        val pivots = HashMap<RigPartId, FloatArray>()

        val torsoCx = cx(RigPartId.TORSO, 0f)
        val torsoBotY = botY(RigPartId.TORSO, 0.85f)
        val torsoTopY = topY(RigPartId.TORSO, 1.45f)
        val armMidY = when {
            armLCoords.isNotEmpty() && armRCoords.isNotEmpty() -> (armLAxis[1] + armRAxis[1]) * 0.5f
            armLCoords.isNotEmpty() -> armLAxis[1]
            armRCoords.isNotEmpty() -> armRAxis[1]
            else -> torsoBotY + (torsoTopY - torsoBotY) * 0.52f
        }

        val pelvisX = cx(RigPartId.PELVIS, torsoCx)
        val pelvisY = if (minWy.containsKey(RigPartId.PELVIS)) {
            ((minWy[RigPartId.PELVIS] ?: torsoBotY) + (maxWy[RigPartId.PELVIS] ?: torsoBotY)) * 0.5f
        } else {
            torsoBotY
        }
        pivots[RigPartId.PELVIS] = floatArrayOf(pelvisX, pelvisY, 0f)
        pivots[RigPartId.TORSO] = floatArrayOf(torsoCx, torsoBotY, 0f)
        pivots[RigPartId.CHEST] = floatArrayOf(cx(RigPartId.CHEST, torsoCx), botY(RigPartId.CHEST, armMidY), 0f)
        pivots[RigPartId.ACCESSORY_BACK] = pivots[RigPartId.CHEST]!!
        pivots[RigPartId.HEAD] = floatArrayOf(cx(RigPartId.HEAD, torsoCx), botY(RigPartId.HEAD, torsoTopY), 0f)

        // Proximal shoulder / elbow / wrist pivots aligned with arm axis
        val shLX = if (armLCoords.isNotEmpty()) armLAxis[0] else (0.22f * ss)
        val shLY = if (armLCoords.isNotEmpty()) armLAxis[1] else 1.28f
        pivots[RigPartId.UPPER_ARM_L] = floatArrayOf(shLX, shLY, 0f)
        pivots[RigPartId.FOREARM_L] = floatArrayOf(
            minWx[RigPartId.FOREARM_L]?.let { (it + (maxWx[RigPartId.FOREARM_L] ?: it)) * 0.5f } ?: (shLX + armLAxis[2] * 0.24f),
            topY(RigPartId.FOREARM_L, shLY + armLAxis[3] * 0.24f),
            0f
        )
        pivots[RigPartId.HAND_L] = floatArrayOf(
            cx(RigPartId.HAND_L, shLX + armLAxis[2] * 0.46f),
            topY(RigPartId.HAND_L, shLY + armLAxis[3] * 0.46f),
            0f
        )

        val shRX = if (armRCoords.isNotEmpty()) armRAxis[0] else (-0.22f * ss)
        val shRY = if (armRCoords.isNotEmpty()) armRAxis[1] else 1.28f
        pivots[RigPartId.UPPER_ARM_R] = floatArrayOf(shRX, shRY, 0f)
        pivots[RigPartId.FOREARM_R] = floatArrayOf(
            maxWx[RigPartId.FOREARM_R]?.let { ((minWx[RigPartId.FOREARM_R] ?: it) + it) * 0.5f } ?: (shRX + armRAxis[2] * 0.24f),
            topY(RigPartId.FOREARM_R, shRY + armRAxis[3] * 0.24f),
            0f
        )
        pivots[RigPartId.HAND_R] = floatArrayOf(
            cx(RigPartId.HAND_R, shRX + armRAxis[2] * 0.46f),
            topY(RigPartId.HAND_R, shRY + armRAxis[3] * 0.46f),
            0f
        )

        pivots[RigPartId.THIGH_L] = floatArrayOf(cx(RigPartId.THIGH_L, 0.11f * lt), topY(RigPartId.THIGH_L, 0.78f), 0f)
        pivots[RigPartId.SHIN_L] = floatArrayOf(cx(RigPartId.SHIN_L, 0.11f * lt), topY(RigPartId.SHIN_L, 0.42f), 0f)
        pivots[RigPartId.FOOT_L] = floatArrayOf(cx(RigPartId.FOOT_L, 0.11f * lt), topY(RigPartId.FOOT_L, 0.10f), 0f)

        pivots[RigPartId.THIGH_R] = floatArrayOf(cx(RigPartId.THIGH_R, -0.11f * lt), topY(RigPartId.THIGH_R, 0.78f), 0f)
        pivots[RigPartId.SHIN_R] = floatArrayOf(cx(RigPartId.SHIN_R, -0.11f * lt), topY(RigPartId.SHIN_R, 0.42f), 0f)
        pivots[RigPartId.FOOT_R] = floatArrayOf(cx(RigPartId.FOOT_R, -0.11f * lt), topY(RigPartId.FOOT_R, 0.10f), 0f)

        // Arm outward angle relative to straight-down -Y vector
        val detectedArmDeg = if (armLCoords.isNotEmpty() || armRCoords.isNotEmpty()) {
            val degL = if (armLCoords.isNotEmpty()) atan2(max(0f, armLAxis[2]), max(0.05f, -armLAxis[3])) * 180f / PI.toFloat() else 0f
            val degR = if (armRCoords.isNotEmpty()) atan2(max(0f, -armRAxis[2]), max(0.05f, -armRAxis[3])) * 180f / PI.toFloat() else 0f
            val avg = when {
                armLCoords.isNotEmpty() && armRCoords.isNotEmpty() -> (degL + degR) * 0.5f
                armLCoords.isNotEmpty() -> degL
                else -> degR
            }
            avg.coerceIn(0f, 88f)
        } else 0f

        return PhotoSegmentation(
            partGrid = partGrid,
            pivots = pivots,
            armRestOutwardDeg = detectedArmDeg,
            armLAxis = armLAxis,
            armRAxis = armRAxis
        )
    }

    private data class Slice2D(
        val cx: Float,
        val cy: Float,
        val cz: Float,
        val rx: Float,
        val rz: Float,
        val pxMinX: Int,
        val pxMaxX: Int,
        val pxY: Int
    )

    /**
     * Silhouette-True 3D Volumetric Surface-Net Rig Builder:
     * Preserves 100% of the uploaded character/mascot silhouette (head, eyes, boxy body, spiky hair, thin legs/shoes)
     * using distance-field Z inflation + Taubin-smoothed Surface Net + clean anatomy bone partitioning,
     * completely avoiding the "stacked cylindrical pancakes" artifacts of horizontal slice lofting.
     */
    private fun buildSilhouetteSurfaceRig(
        analysis: AnalyzedImage,
        space: PhotoSpace,
        seg: PhotoSegmentation,
        nx: Int,
        ny: Int,
        nz: Int,
        smoothPasses: Int,
        flatShading: Boolean,
        unifiedBody: Boolean
    ): Map<RigPartId, MeshData> {
        val w = analysis.width
        val h = analysis.height
        val mask = analysis.foregroundMask

        val worldW = space.spanX * space.scale
        val worldH = space.spanY * space.scale
        val maxHalfZ = 0.25f * space.zAmp
        val worldD = maxHalfZ * 2f

        val solid = BooleanArray(nx * ny * nz)
        fun vIdx(x: Int, y: Int, z: Int): Int = (y * nz + z) * nx + x

        val radX = max(1, ((space.spanX / max(1f, (nx - 2).toFloat())) * 0.55f).toInt())
        val radY = max(1, ((space.spanY / max(1f, (ny - 2).toFloat())) * 0.55f).toInt())
        val zStepWorld = worldD / max(1f, (nz - 2).toFloat())

        // Populate 3D voxel grid with footprint-aware foreground coverage (keeps thin arms/legs intact!)
        for (iy in 1 until ny - 1) {
            val vFromTop = 1f - (iy - 1f) / max(1f, (ny - 3).toFloat())
            val pyCenter = (space.minY + vFromTop * space.spanY).toInt().coerceIn(space.minY, space.maxY)
            for (ix in 1 until nx - 1) {
                val uX = (ix - 1f) / max(1f, (nx - 3).toFloat())
                val pxCenter = (space.minX + uX * space.spanX).toInt().coerceIn(space.minX, space.maxX)

                var hit = false
                var bestDist = 0f
                var bestPart = RigPartId.TORSO

                if (mask[pyCenter * w + pxCenter]) {
                    hit = true
                    bestDist = analysis.depthMap[pyCenter * w + pxCenter]
                    bestPart = seg.partGrid[pyCenter * w + pxCenter]
                } else {
                    for (dy in -radY..radY) {
                        val yy = (pyCenter + dy).coerceIn(space.minY, space.maxY)
                        for (dx in -radX..radX) {
                            val xx = (pxCenter + dx).coerceIn(space.minX, space.maxX)
                            val idx = yy * w + xx
                            if (mask[idx]) {
                                hit = true
                                val d = analysis.depthMap[idx]
                                if (d >= bestDist) {
                                    bestDist = d
                                    bestPart = seg.partGrid[idx]
                                }
                            }
                        }
                    }
                }
                if (!hit) continue

                val rawZ = if (analysis.depthUnitIsPixelRadius) {
                    bestDist * space.scale * space.worldDepthScale()
                } else {
                    bestDist * 0.35f * space.worldDepthScale()
                }
                val partCapZ = when (bestPart) {
                    RigPartId.FOOT_L, RigPartId.FOOT_R -> 0.14f * space.zAmp
                    RigPartId.HEAD -> 0.25f * space.zAmp
                    else -> 0.23f * space.zAmp
                }
                val halfZ = max(zStepWorld * 0.90f, partCapZ * (rawZ / (rawZ + partCapZ * 0.50f)))

                for (iz in 1 until nz - 1) {
                    val zCenter = ((iz - 1f) / max(1f, (nz - 3).toFloat()) - 0.5f) * worldD
                    if (abs(zCenter) <= halfZ) {
                        solid[vIdx(ix, iy, iz)] = true
                    }
                }
            }
        }

        // Extract dual Surface-Net quads with verified right-hand-rule outward winding
        val cellVertIdx = IntArray(nx * ny * nz) { -1 }
        val vertX = ArrayList<Float>(4096)
        val vertY = ArrayList<Float>(4096)
        val vertZ = ArrayList<Float>(4096)
        val neighbors = ArrayList<MutableSet<Int>>(4096)

        fun getOrCreateCellVert(ix: Int, iy: Int, iz: Int): Int {
            val id = vIdx(ix, iy, iz)
            val existing = cellVertIdx[id]
            if (existing >= 0) return existing
            val uX = ix.toFloat() / max(1f, (nx - 2).toFloat())
            val vBottom = iy.toFloat() / max(1f, (ny - 2).toFloat())
            val px = space.minX + uX * space.spanX
            val py = space.maxY - vBottom * space.spanY
            val wx = space.worldX(px, py)
            val wy = vBottom * worldH
            val wz = ((iz.toFloat() / max(1f, (nz - 2).toFloat())) - 0.5f) * worldD
            val newIdx = vertX.size
            vertX.add(wx); vertY.add(wy); vertZ.add(wz)
            neighbors.add(HashSet(6))
            cellVertIdx[id] = newIdx
            return newIdx
        }

        val quads = ArrayList<IntArray>(6144)
        fun linkQuad(v0: Int, v1: Int, v2: Int, v3: Int) {
            quads.add(intArrayOf(v0, v1, v2, v3))
            neighbors[v0].add(v1); neighbors[v0].add(v3)
            neighbors[v1].add(v0); neighbors[v1].add(v2)
            neighbors[v2].add(v1); neighbors[v2].add(v3)
            neighbors[v3].add(v2); neighbors[v3].add(v0)
        }

        for (iy in 0 until ny - 1) {
            for (iz in 0 until nz - 1) {
                for (ix in 0 until nx - 1) {
                    val s000 = solid[vIdx(ix, iy, iz)]
                    if (iy in 1 until ny - 1 && iz in 1 until nz - 1) {
                        val s100 = solid[vIdx(ix + 1, iy, iz)]
                        if (s000 != s100) {
                            val a = getOrCreateCellVert(ix, iy - 1, iz - 1)
                            val b = getOrCreateCellVert(ix, iy, iz - 1)
                            val c = getOrCreateCellVert(ix, iy, iz)
                            val d = getOrCreateCellVert(ix, iy - 1, iz)
                            if (s000) linkQuad(a, b, c, d) else linkQuad(a, d, c, b)
                        }
                    }
                    if (ix in 1 until nx - 1 && iz in 1 until nz - 1) {
                        val s010 = solid[vIdx(ix, iy + 1, iz)]
                        if (s000 != s010) {
                            val a = getOrCreateCellVert(ix - 1, iy, iz - 1)
                            val b = getOrCreateCellVert(ix, iy, iz - 1)
                            val c = getOrCreateCellVert(ix, iy, iz)
                            val d = getOrCreateCellVert(ix - 1, iy, iz)
                            if (s000) linkQuad(a, d, c, b) else linkQuad(a, b, c, d)
                        }
                    }
                    if (ix in 1 until nx - 1 && iy in 1 until ny - 1) {
                        val s001 = solid[vIdx(ix, iy, iz + 1)]
                        if (s000 != s001) {
                            val a = getOrCreateCellVert(ix - 1, iy - 1, iz)
                            val b = getOrCreateCellVert(ix, iy - 1, iz)
                            val c = getOrCreateCellVert(ix, iy, iz)
                            val d = getOrCreateCellVert(ix - 1, iy, iz)
                            if (s000) linkQuad(a, b, c, d) else linkQuad(a, d, c, b)
                        }
                    }
                }
            }
        }

        if (quads.isEmpty()) {
            return buildVolumetricLoftedRigFallback(analysis, space, seg)
        }

        val vCount = vertX.size
        val vx = vertX.toFloatArray()
        val vy = vertY.toFloatArray()
        val vz = vertZ.toFloatArray()
        val tmpX = FloatArray(vCount)
        val tmpY = FloatArray(vCount)
        val tmpZ = FloatArray(vCount)

        repeat(smoothPasses) { pass ->
            val lambda = if (pass % 2 == 0) 0.45f else -0.22f
            for (i in 0 until vCount) {
                val nbs = neighbors[i]
                if (nbs.isEmpty()) {
                    tmpX[i] = vx[i]; tmpY[i] = vy[i]; tmpZ[i] = vz[i]
                    continue
                }
                var sx = 0f; var sy = 0f; var sz = 0f
                for (nb in nbs) {
                    sx += vx[nb]; sy += vy[nb]; sz += vz[nb]
                }
                val inv = 1f / nbs.size
                tmpX[i] = vx[i] + lambda * (sx * inv - vx[i])
                tmpY[i] = vy[i] + lambda * (sy * inv - vy[i])
                tmpZ[i] = vz[i] + lambda * (sz * inv - vz[i])
            }
            tmpX.copyInto(vx); tmpY.copyInto(vy); tmpZ.copyInto(vz)
        }

        var minY = Float.MAX_VALUE
        for (i in 0 until vCount) if (vy[i] < minY) minY = vy[i]
        if (minY.isFinite()) for (i in 0 until vCount) vy[i] -= minY

        val nrmX = FloatArray(vCount)
        val nrmY = FloatArray(vCount)
        val nrmZ = FloatArray(vCount)
        fun accumTriNormal(i0: Int, i1: Int, i2: Int) {
            val ux = vx[i1] - vx[i0]; val uy = vy[i1] - vy[i0]; val uz = vz[i1] - vz[i0]
            val vx2 = vx[i2] - vx[i0]; val vy2 = vy[i2] - vy[i0]; val vz2 = vz[i2] - vz[i0]
            val cx = uy * vz2 - uz * vy2
            val cy = uz * vx2 - ux * vz2
            val cz = ux * vy2 - uy * vx2
            nrmX[i0] += cx; nrmY[i0] += cy; nrmZ[i0] += cz
            nrmX[i1] += cx; nrmY[i1] += cy; nrmZ[i1] += cz
            nrmX[i2] += cx; nrmY[i2] += cy; nrmZ[i2] += cz
        }
        for (q in quads) {
            accumTriNormal(q[0], q[1], q[2])
            accumTriNormal(q[0], q[2], q[3])
        }
        for (i in 0 until vCount) {
            val len = sqrt(nrmX[i] * nrmX[i] + nrmY[i] * nrmY[i] + nrmZ[i] * nrmZ[i]).coerceAtLeast(1e-6f)
            nrmX[i] /= len; nrmY[i] /= len; nrmZ[i] /= len
        }

        fun resolvePixelCoord(wx: Float, wy: Float): Pair<Int, Int> {
            val py = (space.maxY - wy / space.scale).toInt().coerceIn(space.minY, space.maxY)
            val v = space.vNorm(py)
            val widthMult = when {
                v < 0.24f -> space.style.headScale * 0.96f
                v < 0.54f -> space.style.shoulderScale * 0.96f
                else -> space.style.limbThickness * 0.96f
            }.coerceAtLeast(0.4f)
            val px = (space.centerX + wx / (space.scale * widthMult)).toInt().coerceIn(space.minX, space.maxX)
            if (mask[py * w + px]) return px to py
            for (r in 1..4) {
                for (dy in -r..r) {
                    val yy = (py + dy).coerceIn(space.minY, space.maxY)
                    for (dx in -r..r) {
                        val xx = (px + dx).coerceIn(space.minX, space.maxX)
                        if (mask[yy * w + xx]) return xx to yy
                    }
                }
            }
            return px to py
        }

        val vColors = IntArray(vCount)
        for (i in 0 until vCount) {
            val (px, py) = resolvePixelCoord(vx[i], vy[i])
            val idx = py * w + px
            val rawCol = if (mask[idx]) analysis.pixels[idx] else sampleRowMaskedColor(py, px, space.minX, space.maxX, analysis)
            val part = seg.partGrid[idx]
            vColors[i] = if (nrmZ[i] >= -0.06f) rawCol else backFaceColor(rawCol, part, analysis)
        }

        val builders = mutableMapOf<RigPartId, MeshBuilder>()
        fun builderFor(id: RigPartId): MeshBuilder = builders.getOrPut(id) { MeshBuilder() }

        for (q in quads) {
            val part = if (unifiedBody) {
                RigPartId.FULL_MESH_BODY
            } else {
                val qx = (vx[q[0]] + vx[q[1]] + vx[q[2]] + vx[q[3]]) * 0.25f
                val qy = (vy[q[0]] + vy[q[1]] + vy[q[2]] + vy[q[3]]) * 0.25f
                val (px, py) = resolvePixelCoord(qx, qy)
                seg.partGrid[py * w + px]
            }
            val pivot = if (unifiedBody) floatArrayOf(0f, 0f, 0f) else (seg.pivots[part] ?: floatArrayOf(0f, 0f, 0f))
            val mb = builderFor(part)
            val ox = pivot[0]; val oy = pivot[1]; val oz = pivot[2]
            if (flatShading) {
                mb.addColoredTri(
                    vx[q[0]] - ox, vy[q[0]] - oy, vz[q[0]] - oz,
                    vx[q[1]] - ox, vy[q[1]] - oy, vz[q[1]] - oz,
                    vx[q[2]] - ox, vy[q[2]] - oy, vz[q[2]] - oz,
                    vColors[q[0]], vColors[q[1]], vColors[q[2]]
                )
                mb.addColoredTri(
                    vx[q[0]] - ox, vy[q[0]] - oy, vz[q[0]] - oz,
                    vx[q[2]] - ox, vy[q[2]] - oy, vz[q[2]] - oz,
                    vx[q[3]] - ox, vy[q[3]] - oy, vz[q[3]] - oz,
                    vColors[q[0]], vColors[q[2]], vColors[q[3]]
                )
            } else {
                mb.addSmoothColoredTri(
                    vx[q[0]] - ox, vy[q[0]] - oy, vz[q[0]] - oz, nrmX[q[0]], nrmY[q[0]], nrmZ[q[0]], vColors[q[0]],
                    vx[q[1]] - ox, vy[q[1]] - oy, vz[q[1]] - oz, nrmX[q[1]], nrmY[q[1]], nrmZ[q[1]], vColors[q[1]],
                    vx[q[2]] - ox, vy[q[2]] - oy, vz[q[2]] - oz, nrmX[q[2]], nrmY[q[2]], nrmZ[q[2]], vColors[q[2]]
                )
                mb.addSmoothColoredTri(
                    vx[q[0]] - ox, vy[q[0]] - oy, vz[q[0]] - oz, nrmX[q[0]], nrmY[q[0]], nrmZ[q[0]], vColors[q[0]],
                    vx[q[2]] - ox, vy[q[2]] - oy, vz[q[2]] - oz, nrmX[q[2]], nrmY[q[2]], nrmZ[q[2]], vColors[q[2]],
                    vx[q[3]] - ox, vy[q[3]] - oy, vz[q[3]] - oz, nrmX[q[3]], nrmY[q[3]], nrmZ[q[3]], vColors[q[3]]
                )
            }
        }

        val built = builders.mapValues { it.value.build() }.filterValues { it.vertexCount > 0 }
        return if (built.isEmpty()) buildVolumetricLoftedRigFallback(analysis, space, seg) else built
    }

    private fun buildVolumetricLoftedRigFallback(
        analysis: AnalyzedImage,
        space: PhotoSpace,
        seg: PhotoSegmentation
    ): Map<RigPartId, MeshData> {
        val builders = mutableMapOf<RigPartId, MeshBuilder>()
        fun builderFor(id: RigPartId): MeshBuilder = builders.getOrPut(id) { MeshBuilder() }

        val verticalParts = listOf(
            RigPartId.HEAD,
            RigPartId.CHEST,
            RigPartId.TORSO,
            RigPartId.PELVIS,
            RigPartId.THIGH_L,
            RigPartId.SHIN_L,
            RigPartId.FOOT_L,
            RigPartId.THIGH_R,
            RigPartId.SHIN_R,
            RigPartId.FOOT_R
        )

        for (part in verticalParts) {
            val pivot = seg.pivots[part] ?: floatArrayOf(0f, 0f, 0f)
            loftVerticalPart(
                part = part,
                pivot = pivot,
                analysis = analysis,
                space = space,
                seg = seg,
                radialSegs = 16,
                rowStep = 2,
                smoothShading = true,
                mb = builderFor(part)
            )
        }

        val leftArms = listOf(RigPartId.UPPER_ARM_L, RigPartId.FOREARM_L, RigPartId.HAND_L)
        val rightArms = listOf(RigPartId.UPPER_ARM_R, RigPartId.FOREARM_R, RigPartId.HAND_R)

        for (part in leftArms) {
            loftOrientedLimbPart(
                part = part,
                pivot = seg.pivots[part] ?: floatArrayOf(0f, 0f, 0f),
                axis = seg.armLAxis,
                analysis = analysis,
                space = space,
                seg = seg,
                radialSegs = 12,
                sliceStep = 2,
                smoothShading = true,
                mb = builderFor(part)
            )
        }
        for (part in rightArms) {
            loftOrientedLimbPart(
                part = part,
                pivot = seg.pivots[part] ?: floatArrayOf(0f, 0f, 0f),
                axis = seg.armRAxis,
                analysis = analysis,
                space = space,
                seg = seg,
                radialSegs = 12,
                sliceStep = 2,
                smoothShading = true,
                mb = builderFor(part)
            )
        }

        val built = builders.mapValues { it.value.build() }.filterValues { it.vertexCount > 0 }
        return if (built.isEmpty()) buildPhotoMeshUnified(analysis, space, seg) else built
    }

    private fun loftVerticalPart(
        part: RigPartId,
        pivot: FloatArray,
        analysis: AnalyzedImage,
        space: PhotoSpace,
        seg: PhotoSegmentation,
        radialSegs: Int,
        rowStep: Int,
        smoothShading: Boolean,
        mb: MeshBuilder
    ) {
        val w = analysis.width
        val mask = analysis.foregroundMask
        val depthScale = space.worldDepthScale()

        val rawSlices = ArrayList<Slice2D>()
        var y = space.minY
        while (y <= space.maxY) {
            var xMin = w
            var xMax = -1
            for (x in space.minX..space.maxX) {
                val idx = y * w + x
                if (mask[idx] && seg.partGrid[idx] == part) {
                    if (x < xMin) xMin = x
                    if (x > xMax) xMax = x
                }
            }
            if (xMax >= xMin) {
                val wx0 = space.worldX(xMin, y)
                val wx1 = space.worldX(xMax, y)
                val cx = (wx0 + wx1) * 0.5f
                val wy = space.worldY(y)
                val rx = max(0.016f, (wx1 - wx0) * 0.5f)
                val (depthRatio, zOffset) = when (part) {
                    RigPartId.HEAD -> 1.06f to rx * 0.06f
                    RigPartId.CHEST -> 0.62f to rx * 0.04f
                    RigPartId.TORSO, RigPartId.PELVIS -> 0.68f to 0f
                    RigPartId.THIGH_L, RigPartId.THIGH_R -> 0.96f to 0f
                    RigPartId.SHIN_L, RigPartId.SHIN_R -> 0.95f to -rx * 0.04f
                    RigPartId.FOOT_L, RigPartId.FOOT_R -> 1.45f to rx * 0.45f
                    else -> 0.90f to 0f
                }
                val rz = max(0.016f, rx * depthRatio * depthScale)
                rawSlices.add(Slice2D(cx, wy, zOffset, rx, rz, xMin, xMax, y))
            }
            y += rowStep
        }
        if (rawSlices.isEmpty()) return

        // Ensure bottom-most row is captured if step skipped it
        if (rawSlices.size == 1) {
            val s = rawSlices[0]
            rawSlices.add(s.copy(cy = s.cy - space.scale * 1.5f, rx = s.rx * 0.85f, rz = s.rz * 0.85f))
        }

        // Smooth rx/rz/cx across 3-slice window to eliminate 1px stair-stepping
        val slices = List(rawSlices.size) { i ->
            val prev = rawSlices[max(0, i - 1)]
            val cur = rawSlices[i]
            val next = rawSlices[min(rawSlices.lastIndex, i + 1)]
            cur.copy(
                cx = (prev.cx + cur.cx * 2f + next.cx) * 0.25f,
                rx = (prev.rx + cur.rx * 2f + next.rx) * 0.25f,
                rz = (prev.rz + cur.rz * 2f + next.rz) * 0.25f
            )
        }

        // Add subtle joint overlap + hemispherical end caps so bending joints never show holes
        val overlap = when (part) {
            RigPartId.HEAD, RigPartId.FOOT_L, RigPartId.FOOT_R -> 0.010f
            else -> 0.022f
        }
        val top = slices.first()
        val bot = slices.last()
        val capped = ArrayList<Slice2D>(slices.size + 4)
        capped.add(top.copy(cy = top.cy + overlap, rx = top.rx * 0.42f, rz = top.rz * 0.42f))
        capped.add(top.copy(cy = top.cy + overlap * 0.45f, rx = top.rx * 0.82f, rz = top.rz * 0.82f))
        capped.addAll(slices)
        capped.add(bot.copy(cy = bot.cy - overlap * 0.45f, rx = bot.rx * 0.82f, rz = bot.rz * 0.82f))
        capped.add(bot.copy(cy = bot.cy - overlap, rx = bot.rx * 0.42f, rz = bot.rz * 0.42f))

        emitLoftedRings(
            slices = capped,
            pivot = pivot,
            part = part,
            analysis = analysis,
            radialSegs = radialSegs,
            smoothShading = smoothShading,
            mb = mb
        )
    }

    private fun loftOrientedLimbPart(
        part: RigPartId,
        pivot: FloatArray,
        axis: FloatArray, // [sx, sy, ux, uy]
        analysis: AnalyzedImage,
        space: PhotoSpace,
        seg: PhotoSegmentation,
        radialSegs: Int,
        sliceStep: Int,
        smoothShading: Boolean,
        mb: MeshBuilder
    ) {
        val w = analysis.width
        val mask = analysis.foregroundMask
        val sx = axis[0]; val sy = axis[1]
        val ux = axis[2]; val uy = axis[3]
        // Perpendicular unit vector pointing rightward relative to arm vector
        val px = -uy; val py = ux

        data class Pt(val s: Float, val d: Float, val pixX: Int, val pixY: Int)
        val pts = ArrayList<Pt>()
        for (y in space.minY..space.maxY) {
            for (x in space.minX..space.maxX) {
                val idx = y * w + x
                if (mask[idx] && seg.partGrid[idx] == part) {
                    val wx = space.worldX(x, y)
                    val wy = space.worldY(y)
                    val dx = wx - sx
                    val dy = wy - sy
                    pts.add(Pt(dx * ux + dy * uy, dx * px + dy * py, x, y))
                }
            }
        }
        if (pts.size < 3) return

        var minS = Float.MAX_VALUE; var maxS = -Float.MAX_VALUE
        pts.forEach { if (it.s < minS) minS = it.s; if (it.s > maxS) maxS = it.s }
        val spanS = max(0.03f, maxS - minS)
        val numBins = max(4, (spanS / (space.scale * sliceStep * 1.15f)).toInt().coerceIn(4, 24))

        data class LimbSlice(val s: Float, val dMid: Float, val r: Float, val pixX: Int, val pixY: Int)
        val raw = ArrayList<LimbSlice>()
        for (b in 0 until numBins) {
            val s0 = minS + spanS * b / numBins
            val s1 = minS + spanS * (b + 1) / numBins
            var dMin = Float.MAX_VALUE; var dMax = -Float.MAX_VALUE
            var sumX = 0; var sumY = 0; var cnt = 0
            for (p in pts) {
                if (p.s >= s0 && p.s <= s1 + 1e-4f) {
                    if (p.d < dMin) dMin = p.d
                    if (p.d > dMax) dMax = p.d
                    sumX += p.pixX; sumY += p.pixY; cnt++
                }
            }
            if (cnt > 0) {
                val r = max(0.016f, (dMax - dMin) * 0.5f)
                raw.add(LimbSlice((s0 + s1) * 0.5f, (dMin + dMax) * 0.5f, r, sumX / cnt, sumY / cnt))
            }
        }
        if (raw.isEmpty()) return
        if (raw.size == 1) {
            val only = raw[0]
            raw.add(only.copy(s = only.s + 0.02f, r = only.r * 0.85f))
        }

        val depthScale = space.worldDepthScale()
        val smoothed = List(raw.size) { i ->
            val p = raw[max(0, i - 1)]
            val c = raw[i]
            val n = raw[min(raw.lastIndex, i + 1)]
            c.copy(
                dMid = (p.dMid + c.dMid * 2f + n.dMid) * 0.25f,
                r = (p.r + c.r * 2f + n.r) * 0.25f
            )
        }

        val overlap = 0.024f
        val first = smoothed.first()
        val last = smoothed.last()
        val ext = ArrayList<LimbSlice>(smoothed.size + 4).apply {
            add(first.copy(s = first.s - overlap, r = first.r * 0.40f))
            add(first.copy(s = first.s - overlap * 0.4f, r = first.r * 0.82f))
            addAll(smoothed)
            add(last.copy(s = last.s + overlap * 0.4f, r = last.r * 0.82f))
            add(last.copy(s = last.s + overlap, r = last.r * 0.40f))
        }

        // Build ring vertices for each limb slice
        val ringCount = ext.size
        val ringPosX = Array(ringCount) { FloatArray(radialSegs) }
        val ringPosY = Array(ringCount) { FloatArray(radialSegs) }
        val ringPosZ = Array(ringCount) { FloatArray(radialSegs) }
        val ringNormX = Array(ringCount) { FloatArray(radialSegs) }
        val ringNormY = Array(ringCount) { FloatArray(radialSegs) }
        val ringNormZ = Array(ringCount) { FloatArray(radialSegs) }
        val ringCol = Array(ringCount) { IntArray(radialSegs) }

        val armZScale = if (part == RigPartId.HAND_L || part == RigPartId.HAND_R) 0.72f else 0.96f
        for (si in 0 until ringCount) {
            val sl = ext[si]
            val cx = sx + ux * sl.s + px * sl.dMid - pivot[0]
            val cy = sy + uy * sl.s + py * sl.dMid - pivot[1]
            val cz = -pivot[2]
            val rX = sl.r
            val rZ = max(0.015f, sl.r * armZScale * depthScale)

            for (ri in 0 until radialSegs) {
                val theta = (2.0 * PI * ri / radialSegs).toFloat()
                val ct = cos(theta)
                val st = sin(theta)

                val vx = cx + px * (ct * rX)
                val vy = cy + py * (ct * rX)
                val vz = cz + st * rZ
                ringPosX[si][ri] = vx
                ringPosY[si][ri] = vy
                ringPosZ[si][ri] = vz

                val nx = px * ct
                val ny = py * ct
                val nz = st
                val nLen = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                ringNormX[si][ri] = nx / nLen
                ringNormY[si][ri] = ny / nLen
                ringNormZ[si][ri] = nz / nLen

                // Sample pixel around arm cross-section
                val sampleWx = sx + ux * sl.s + px * (sl.dMid + ct * rX * 0.82f)
                val sampleWy = sy + uy * sl.s + py * (sl.dMid + ct * rX * 0.82f)
                val pixColor = sampleNearestMaskColor(sampleWx, sampleWy, sl.pixX, sl.pixY, analysis, space)
                ringCol[si][ri] = if (st >= -0.10f) {
                    pixColor
                } else {
                    darken(pixColor, 0.86f)
                }
            }
        }

        connectLoftedRings(
            ringCount = ringCount,
            radialSegs = radialSegs,
            ringPosX = ringPosX,
            ringPosY = ringPosY,
            ringPosZ = ringPosZ,
            ringNormX = ringNormX,
            ringNormY = ringNormY,
            ringNormZ = ringNormZ,
            ringCol = ringCol,
            flipWinding = true, // s advances downward-outward, opposite Y-downward vertical order
            smoothShading = smoothShading,
            mb = mb
        )
    }

    private fun emitLoftedRings(
        slices: List<Slice2D>,
        pivot: FloatArray,
        part: RigPartId,
        analysis: AnalyzedImage,
        radialSegs: Int,
        smoothShading: Boolean,
        mb: MeshBuilder
    ) {
        val ringCount = slices.size
        val ringPosX = Array(ringCount) { FloatArray(radialSegs) }
        val ringPosY = Array(ringCount) { FloatArray(radialSegs) }
        val ringPosZ = Array(ringCount) { FloatArray(radialSegs) }
        val ringNormX = Array(ringCount) { FloatArray(radialSegs) }
        val ringNormY = Array(ringCount) { FloatArray(radialSegs) }
        val ringNormZ = Array(ringCount) { FloatArray(radialSegs) }
        val ringCol = Array(ringCount) { IntArray(radialSegs) }

        val w = analysis.width
        val pixels = analysis.pixels
        val mask = analysis.foregroundMask

        for (si in 0 until ringCount) {
            val sl = slices[si]
            val prev = slices[max(0, si - 1)]
            val next = slices[min(ringCount - 1, si + 1)]
            val dySpan = max(1e-4f, prev.cy - next.cy)
            val slopeX = (next.rx - prev.rx) / dySpan
            val slopeZ = (next.rz - prev.rz) / dySpan

            val cx = sl.cx - pivot[0]
            val cy = sl.cy - pivot[1]
            val cz = sl.cz - pivot[2]
            val spanPx = max(0, sl.pxMaxX - sl.pxMinX)

            for (ri in 0 until radialSegs) {
                val theta = (2.0 * PI * ri / radialSegs).toFloat()
                val ct = cos(theta)
                val st = sin(theta)

                ringPosX[si][ri] = cx + ct * sl.rx
                ringPosY[si][ri] = cy
                ringPosZ[si][ri] = cz + st * sl.rz

                val nx = ct / sl.rx
                val nz = st / sl.rz
                val ny = ct * ct * (slopeX / sl.rx) + st * st * (slopeZ / sl.rz)
                val nLen = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                ringNormX[si][ri] = nx / nLen
                ringNormY[si][ri] = ny / nLen
                ringNormZ[si][ri] = nz / nLen

                // Inset sampling slightly from silhouette edge (0.06..0.94) so halo pixels aren't picked
                val u = (0.5f + ct * 0.44f).coerceIn(0.05f, 0.95f)
                val px = (sl.pxMinX + u * spanPx).toInt().coerceIn(0, w - 1)
                val py = sl.pxY.coerceIn(0, analysis.height - 1)
                val idx = py * w + px
                val rawCol = if (mask[idx]) pixels[idx] else sampleRowMaskedColor(py, px, sl.pxMinX, sl.pxMaxX, analysis)

                ringCol[si][ri] = if (st >= -0.08f) {
                    rawCol
                } else {
                    backFaceColor(rawCol, part, analysis)
                }
            }
        }

        connectLoftedRings(
            ringCount = ringCount,
            radialSegs = radialSegs,
            ringPosX = ringPosX,
            ringPosY = ringPosY,
            ringPosZ = ringPosZ,
            ringNormX = ringNormX,
            ringNormY = ringNormY,
            ringNormZ = ringNormZ,
            ringCol = ringCol,
            flipWinding = true,
            smoothShading = smoothShading,
            mb = mb
        )
    }

    private fun connectLoftedRings(
        ringCount: Int,
        radialSegs: Int,
        ringPosX: Array<FloatArray>,
        ringPosY: Array<FloatArray>,
        ringPosZ: Array<FloatArray>,
        ringNormX: Array<FloatArray>,
        ringNormY: Array<FloatArray>,
        ringNormZ: Array<FloatArray>,
        ringCol: Array<IntArray>,
        flipWinding: Boolean,
        smoothShading: Boolean,
        mb: MeshBuilder
    ) {
        fun emitTri(
            s0: Int, r0: Int,
            s1: Int, r1: Int,
            s2: Int, r2: Int
        ) {
            val aS = s0; val aR = r0
            val bS = if (flipWinding) s2 else s1; val bR = if (flipWinding) r2 else r1
            val cS = if (flipWinding) s1 else s2; val cR = if (flipWinding) r1 else r2

            if (smoothShading) {
                mb.addSmoothColoredTri(
                    ringPosX[aS][aR], ringPosY[aS][aR], ringPosZ[aS][aR],
                    ringNormX[aS][aR], ringNormY[aS][aR], ringNormZ[aS][aR],
                    ringCol[aS][aR],
                    ringPosX[bS][bR], ringPosY[bS][bR], ringPosZ[bS][bR],
                    ringNormX[bS][bR], ringNormY[bS][bR], ringNormZ[bS][bR],
                    ringCol[bS][bR],
                    ringPosX[cS][cR], ringPosY[cS][cR], ringPosZ[cS][cR],
                    ringNormX[cS][cR], ringNormY[cS][cR], ringNormZ[cS][cR],
                    ringCol[cS][cR]
                )
            } else {
                mb.addColoredTri(
                    ringPosX[aS][aR], ringPosY[aS][aR], ringPosZ[aS][aR],
                    ringPosX[bS][bR], ringPosY[bS][bR], ringPosZ[bS][bR],
                    ringPosX[cS][cR], ringPosY[cS][cR], ringPosZ[cS][cR],
                    ringCol[aS][aR], ringCol[bS][bR], ringCol[cS][cR]
                )
            }
        }

        // Top dome cap fan closing ring 0
        var topCx = 0f; var topCy = 0f; var topCz = 0f
        for (ri in 0 until radialSegs) {
            topCx += ringPosX[0][ri]; topCy += ringPosY[0][ri]; topCz += ringPosZ[0][ri]
        }
        topCx /= radialSegs; topCy /= radialSegs; topCz /= radialSegs
        val topNy = if (flipWinding) -1f else 1f
        for (ri in 0 until radialSegs) {
            val rNext = (ri + 1) % radialSegs
            val cAvg = ringCol[0][ri]
            if (flipWinding) {
                mb.addSmoothColoredTri(
                    topCx, topCy, topCz, 0f, topNy, 0f, cAvg,
                    ringPosX[0][ri], ringPosY[0][ri], ringPosZ[0][ri], ringNormX[0][ri], ringNormY[0][ri], ringNormZ[0][ri], ringCol[0][ri],
                    ringPosX[0][rNext], ringPosY[0][rNext], ringPosZ[0][rNext], ringNormX[0][rNext], ringNormY[0][rNext], ringNormZ[0][rNext], ringCol[0][rNext]
                )
            } else {
                mb.addSmoothColoredTri(
                    topCx, topCy, topCz, 0f, topNy, 0f, cAvg,
                    ringPosX[0][rNext], ringPosY[0][rNext], ringPosZ[0][rNext], ringNormX[0][rNext], ringNormY[0][rNext], ringNormZ[0][rNext], ringCol[0][rNext],
                    ringPosX[0][ri], ringPosY[0][ri], ringPosZ[0][ri], ringNormX[0][ri], ringNormY[0][ri], ringNormZ[0][ri], ringCol[0][ri]
                )
            }
        }

        // Side lofted quads split into 2 triangles
        for (si in 0 until ringCount - 1) {
            for (ri in 0 until radialSegs) {
                val rNext = (ri + 1) % radialSegs
                emitTri(si, ri, si + 1, ri, si + 1, rNext)
                emitTri(si, ri, si + 1, rNext, si, rNext)
            }
        }

        // Bottom dome cap fan closing last ring
        val last = ringCount - 1
        var botCx = 0f; var botCy = 0f; var botCz = 0f
        for (ri in 0 until radialSegs) {
            botCx += ringPosX[last][ri]; botCy += ringPosY[last][ri]; botCz += ringPosZ[last][ri]
        }
        botCx /= radialSegs; botCy /= radialSegs; botCz /= radialSegs
        val botNy = -topNy
        for (ri in 0 until radialSegs) {
            val rNext = (ri + 1) % radialSegs
            val cAvg = ringCol[last][ri]
            if (flipWinding) {
                mb.addSmoothColoredTri(
                    botCx, botCy, botCz, 0f, botNy, 0f, cAvg,
                    ringPosX[last][rNext], ringPosY[last][rNext], ringPosZ[last][rNext], ringNormX[last][rNext], ringNormY[last][rNext], ringNormZ[last][rNext], ringCol[last][rNext],
                    ringPosX[last][ri], ringPosY[last][ri], ringPosZ[last][ri], ringNormX[last][ri], ringNormY[last][ri], ringNormZ[last][ri], ringCol[last][ri]
                )
            } else {
                mb.addSmoothColoredTri(
                    botCx, botCy, botCz, 0f, botNy, 0f, cAvg,
                    ringPosX[last][ri], ringPosY[last][ri], ringPosZ[last][ri], ringNormX[last][ri], ringNormY[last][ri], ringNormZ[last][ri], ringCol[last][ri],
                    ringPosX[last][rNext], ringPosY[last][rNext], ringPosZ[last][rNext], ringNormX[last][rNext], ringNormY[last][rNext], ringNormZ[last][rNext], ringCol[last][rNext]
                )
            }
        }
    }

    private fun sampleRowMaskedColor(y: Int, nearX: Int, minX: Int, maxX: Int, analysis: AnalyzedImage): Int {
        val w = analysis.width
        val mask = analysis.foregroundMask
        for (d in 0..8) {
            val x1 = (nearX + d).coerceIn(minX, maxX)
            if (mask[y * w + x1]) return analysis.pixels[y * w + x1]
            val x2 = (nearX - d).coerceIn(minX, maxX)
            if (mask[y * w + x2]) return analysis.pixels[y * w + x2]
        }
        return analysis.palette.torsoPrimary
    }

    private fun sampleNearestMaskColor(
        wx: Float,
        wy: Float,
        fbX: Int,
        fbY: Int,
        analysis: AnalyzedImage,
        space: PhotoSpace
    ): Int {
        val w = analysis.width
        val h = analysis.height
        val py = (space.maxY - wy / space.scale).toInt().coerceIn(0, h - 1)
        val v = space.vNorm(py)
        val widthMult = when {
            v < 0.24f -> space.style.headScale * 0.96f
            v < 0.54f -> space.style.shoulderScale * 0.96f
            else -> space.style.limbThickness * 0.96f
        }.coerceAtLeast(0.4f)
        val px = (space.centerX + wx / (space.scale * widthMult)).toInt().coerceIn(0, w - 1)
        if (analysis.foregroundMask[py * w + px]) return analysis.pixels[py * w + px]
        if (analysis.foregroundMask[fbY * w + fbX]) return analysis.pixels[fbY * w + fbX]
        return analysis.palette.armColor
    }

    private fun backFaceColor(color: Int, part: RigPartId, analysis: AnalyzedImage): Int {
        val base = when (part) {
            RigPartId.HEAD -> analysis.palette.headPrimary
            RigPartId.CHEST, RigPartId.TORSO -> analysis.palette.torsoPrimary
            RigPartId.PELVIS, RigPartId.THIGH_L, RigPartId.THIGH_R, RigPartId.SHIN_L, RigPartId.SHIN_R -> analysis.palette.legColor
            else -> color
        }
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        val br = (base ushr 16) and 0xFF
        val bg = (base ushr 8) and 0xFF
        val bb = base and 0xFF
        val diff = abs(r - br) + abs(g - bg) + abs(b - bb)

        val adjusted = if ((part == RigPartId.HEAD || part == RigPartId.CHEST) && diff > 85) {
            lerpRgb(color, base, 0.86f)
        } else {
            color
        }
        return darken(adjusted, 0.86f)
    }

    private fun buildPhotoVoxelRig(
        analysis: AnalyzedImage,
        space: PhotoSpace,
        seg: PhotoSegmentation
    ): Map<RigPartId, MeshData> {
        val w = analysis.width
        val mask = analysis.foregroundMask
        val depth = analysis.depthMap
        val pixels = analysis.pixels

        val builders = mutableMapOf<RigPartId, MeshBuilder>()
        fun builderFor(part: RigPartId): MeshBuilder = builders.getOrPut(part) { MeshBuilder() }

        val step = 3
        val voxelSize = space.scale * step * 1.05f
        val depthScale = space.worldDepthScale()

        var y = space.minY
        while (y <= space.maxY) {
            var x = space.minX
            while (x <= space.maxX) {
                val idx = y * w + x
                if (mask[idx]) {
                    val wx = space.worldX(x, y)
                    val wy = space.worldY(y)
                    val halfZ = (depth[idx] * space.scale * depthScale).coerceAtLeast(voxelSize * 0.6f)
                    val part = seg.partGrid[idx]
                    val origin = seg.pivots[part] ?: floatArrayOf(0f, 0f, 0f)
                    val mb = builderFor(part)

                    // Stack true cubic 3D voxels through Z depth for authentic voxel volume from 360 deg
                    val layers = ((halfZ * 2f) / voxelSize).toInt().coerceIn(1, 5)
                    for (lz in 0 until layers) {
                        val frac = if (layers == 1) 0f else (lz.toFloat() / (layers - 1)) * 2f - 1f
                        val cz = frac * max(0f, halfZ - voxelSize * 0.45f)
                        val vCol = if (cz >= 0f) pixels[idx] else backFaceColor(pixels[idx], part, analysis)
                        mb.addBox(
                            cx = wx - origin[0],
                            cy = wy - origin[1],
                            cz = cz - origin[2],
                            sx = voxelSize,
                            sy = voxelSize,
                            sz = voxelSize * 1.05f,
                            color = vCol
                        )
                    }
                }
                x += step
            }
            y += step
        }

        val built = builders.mapValues { it.value.build() }.filterValues { it.vertexCount > 0 }
        return if (built.isEmpty()) buildPhotoMeshUnified(analysis, space, seg) else built
    }

    /**
     * Seamless full-body lofted sculpture (single unified mesh without joint splits).
     */
    private fun buildPhotoMeshUnified(
        analysis: AnalyzedImage,
        space: PhotoSpace,
        seg: PhotoSegmentation
    ): Map<RigPartId, MeshData> {
        val rigParts = buildVolumetricLoftedRigFallback(
            analysis = analysis,
            space = space,
            seg = seg
        )
        val mb = MeshBuilder()
        rigParts.forEach { (partId, mesh) ->
            val o = seg.pivots[partId] ?: floatArrayOf(0f, 0f, 0f)
            mb.appendTransformed(mesh, o[0], o[1], o[2])
        }
        return mapOf(RigPartId.FULL_MESH_BODY to mb.build())
    }

    private fun darken(color: Int, factor: Float): Int {
        val r = (((color ushr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = (((color ushr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((color and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun lerpRgb(c0: Int, c1: Int, t: Float): Int {
        val r0 = (c0 ushr 16) and 0xFF; val g0 = (c0 ushr 8) and 0xFF; val b0 = c0 and 0xFF
        val r1 = (c1 ushr 16) and 0xFF; val g1 = (c1 ushr 8) and 0xFF; val b1 = c1 and 0xFF
        val r = (r0 + (r1 - r0) * t).toInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * t).toInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * t).toInt().coerceIn(0, 255)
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

    fun addSmoothColoredTri(
        x1: Float, y1: Float, z1: Float, nx1: Float, ny1: Float, nz1: Float, c1: Int,
        x2: Float, y2: Float, z2: Float, nx2: Float, ny2: Float, nz2: Float, c2: Int,
        x3: Float, y3: Float, z3: Float, nx3: Float, ny3: Float, nz3: Float, c3: Int
    ) {
        pushVertex(x1, y1, z1, nx1, ny1, nz1, c1)
        pushVertex(x2, y2, z2, nx2, ny2, nz2, c2)
        pushVertex(x3, y3, z3, nx3, ny3, nz3, c3)
    }

    fun appendTransformed(mesh: MeshData, ox: Float, oy: Float, oz: Float) {
        val vCount = mesh.vertexCount
        for (i in 0 until vCount) {
            val base = i * 3
            posList.add(mesh.positions[base] + ox)
            posList.add(mesh.positions[base + 1] + oy)
            posList.add(mesh.positions[base + 2] + oz)
            normList.add(mesh.normals[base])
            normList.add(mesh.normals[base + 1])
            normList.add(mesh.normals[base + 2])
            colList.add(mesh.colors[base])
            colList.add(mesh.colors[base + 1])
            colList.add(mesh.colors[base + 2])
        }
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
        addColoredQuad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, color)
        addColoredQuad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, color)
        addColoredQuad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, color)
        addColoredQuad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, color)
        addColoredQuad(x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, color)
        addColoredQuad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, color)
    }

    private fun pushVertex(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, color: Int) {
        posList.add(x); posList.add(y); posList.add(z)
        normList.add(nx); normList.add(ny); normList.add(nz)
        colList.add(((color ushr 16) and 0xFF) / 255f)
        colList.add(((color ushr 8) and 0xFF) / 255f)
        colList.add((color and 0xFF) / 255f)
    }

    fun build(): MeshData {
        return MeshData(
            positions = posList.toFloatArray(),
            normals = normList.toFloatArray(),
            colors = colList.toFloatArray()
        )
    }
}
