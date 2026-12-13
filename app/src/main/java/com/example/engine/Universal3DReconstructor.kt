package com.example.engine

import com.example.model.AiShapeProfile
import com.example.model.BodyStyle
import com.example.model.CrossSectionStyle
import com.example.model.MeshData
import com.example.model.ReconstructionSource
import com.example.model.RigPartId
import com.example.model.RiggedCharacter
import com.example.model.SubjectType
import com.example.model.ViewAngleSlot
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Universal 3D mesh reconstructor supporting:
 * 1) Multi-view 3D visual-hull carving + Taubin/Laplacian Surface Nets + 360° camera-ray color projection
 *    for Character Sheets and 2–4 Angle Photo Sets (Front, Right Side, Back, Left Side).
 * 2) Single-view arbitrary object reconstruction (Cars/Vehicles, Weapons, Props, Creatures) using
 *    cross-section profiles (BOX_CHAMFERED, BLADE_TAPERED, CYLINDRICAL, ORGANIC_ROUNDED) without
 *    distorting non-humanoids into human limbs.
 */
object Universal3DReconstructor {

    fun generateUniversal(
        engineId: String,
        engineName: String,
        characterName: String,
        multiViewSet: MultiViewAnalyzedSet,
        style: BodyStyle,
        depthScale: Float,
        sourceNoteOverride: String? = null
    ): RiggedCharacter {
        val start = System.currentTimeMillis()
        val profile = multiViewSet.aiProfile
        val views = multiViewSet.views
        val front = multiViewSet.primaryFront

        // 1. Humanoid with single photo -> dedicated articulated 17-bone volumetric lofting
        if (profile.subjectType == SubjectType.HUMANOID && views.size <= 1) {
            return OnDevice3DGenerator.generate(
                engineId = engineId,
                engineName = engineName,
                characterName = characterName,
                analysis = front,
                style = style,
                depthScale = depthScale,
                sourceNote = sourceNoteOverride ?: "Volumetric humanoid rig sculpted from photo on-device",
                aiProfile = profile
            )
        }

        // 2. Multi-View Visual Hull (2–4 views from Character Sheet or Multi-Angle Upload)
        if (views.size >= 2) {
            val voxelRes = when (engineId) {
                "facet_lowpoly_3d" -> 28
                "voxel_craft_3d" -> 30
                else -> 48
            }
            val smoothPasses = if (engineId == "facet_lowpoly_3d" || engineId == "voxel_craft_3d") 0 else 4
            val rawHullMesh = buildMultiViewSurfaceMesh(
                views = views,
                profile = profile,
                depthScale = depthScale,
                gridRes = voxelRes,
                smoothPasses = smoothPasses,
                voxelMode = (engineId == "voxel_craft_3d"),
                flatShading = (engineId == "facet_lowpoly_3d")
            )

            val autoRigged = if (profile.subjectType == SubjectType.HUMANOID && engineId != "depth_relief_3d") {
                OnDevice3DGenerator.autoRigCloudMeshIfHumanoid(rawHullMesh, front.palette)
            } else null

            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(15L)
            return if (autoRigged != null) {
                RiggedCharacter(
                    id = UUID.randomUUID().toString(),
                    name = characterName,
                    engineId = engineId,
                    engineName = engineName,
                    sourceNote = sourceNoteOverride ?: "${views.size}-Angle Visual Hull + Auto-Rig (${profile.subjectType.label})",
                    isArticulatedRig = true,
                    parts = autoRigged.first,
                    palette = front.palette,
                    bodyStyle = style,
                    generationMs = elapsed,
                    partPivots = autoRigged.second.first,
                    armRestOutwardDeg = autoRigged.second.second,
                    subjectType = profile.subjectType,
                    reconstructionSource = ReconstructionSource.MULTI_VIEW_HULL,
                    viewAngleCount = views.size,
                    aiSummaryNote = profile.summaryNote
                )
            } else {
                RiggedCharacter(
                    id = UUID.randomUUID().toString(),
                    name = characterName,
                    engineId = engineId,
                    engineName = engineName,
                    sourceNote = sourceNoteOverride ?: "${views.size}-Angle 3D Visual Hull (${profile.subjectType.label})",
                    isArticulatedRig = false,
                    parts = mapOf(RigPartId.FULL_MESH_BODY to rawHullMesh),
                    palette = front.palette,
                    bodyStyle = style,
                    generationMs = elapsed,
                    subjectType = profile.subjectType,
                    reconstructionSource = ReconstructionSource.MULTI_VIEW_HULL,
                    viewAngleCount = views.size,
                    aiSummaryNote = profile.summaryNote
                )
            }
        }

        // 3. Single-View Universal Non-Humanoid Object (Car, Weapon, Prop, Creature)
        val objMesh = buildSingleViewUniversalObject(
            analysis = front,
            profile = profile,
            engineId = engineId,
            depthScale = depthScale
        )
        val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(12L)
        return RiggedCharacter(
            id = UUID.randomUUID().toString(),
            name = characterName,
            engineId = engineId,
            engineName = engineName,
            sourceNote = sourceNoteOverride ?: "Universal 3D Sculpt (${profile.subjectType.label})",
            isArticulatedRig = false,
            parts = mapOf(RigPartId.FULL_MESH_BODY to objMesh),
            palette = front.palette,
            bodyStyle = style,
            generationMs = elapsed,
            subjectType = profile.subjectType,
            reconstructionSource = ReconstructionSource.SINGLE_VIEW_SCULPT,
            viewAngleCount = 1,
            aiSummaryNote = profile.summaryNote
        )
    }

    /**
     * Builds a smooth, watertight 3D mesh from 2–4 views (Front, Right Side, Back, Left Side)
     * by carving a 3D voxel visual hull and extracting a smoothed Surface Net with directional
     * multi-view color projection so Front, Side, and Back retain their real uploaded textures.
     */
    fun buildMultiViewSurfaceMesh(
        views: Map<ViewAngleSlot, AnalyzedImage>,
        profile: AiShapeProfile,
        depthScale: Float,
        gridRes: Int = 46,
        smoothPasses: Int = 4,
        voxelMode: Boolean = false,
        flatShading: Boolean = false
    ): MeshData {
        val front = views[ViewAngleSlot.FRONT] ?: views.values.first()
        val back = views[ViewAngleSlot.BACK]
        val right = views[ViewAngleSlot.RIGHT_SIDE]
        val left = views[ViewAngleSlot.LEFT_SIDE]

        val fBox = normalizedBounds(front)
        val frontAspect = fBox.spanW / max(1f, fBox.spanH)
        val sideView = right ?: left
        val sideAspect = if (sideView != null) {
            val sBox = normalizedBounds(sideView)
            (sBox.spanW / max(1f, sBox.spanH)).coerceIn(0.25f, 2.5f)
        } else {
            (frontAspect * profile.depthToWidthRatio).coerceIn(0.28f, 2.2f)
        }

        // Fit longest dimension to ~1.68f so wide cars and tall characters both frame cleanly
        val rawW = frontAspect
        val rawH = 1.0f
        val rawD = (sideAspect * depthScale.coerceIn(0.55f, 1.85f)).coerceIn(0.24f, 2.5f)
        val maxDim = max(rawW, max(rawH, rawD)).coerceAtLeast(0.1f)
        val worldScale = 1.68f / maxDim
        val worldW = rawW * worldScale
        val worldH = rawH * worldScale
        val worldD = rawD * worldScale

        val nx = gridRes
        val ny = gridRes
        val nz = gridRes
        val solid = BooleanArray(nx * ny * nz)

        fun vIdx(x: Int, y: Int, z: Int): Int = (y * nz + z) * nx + x

        // Helper: sample tight-normalized view mask with optional horizontal flip & 1px tolerance
        fun insideView(img: AnalyzedImage, u: Float, vFromTop: Float, flipX: Boolean): Boolean {
            val b = normalizedBounds(img)
            val ux = if (flipX) 1f - u else u
            val px = (b.minX + ux * b.spanW).toInt().coerceIn(b.minX, b.maxX)
            val py = (b.minY + vFromTop * b.spanH).toInt().coerceIn(b.minY, b.maxY)
            if (img.foregroundMask[py * img.width + px]) return true
            for (dy in -1..1) {
                val yy = (py + dy).coerceIn(b.minY, b.maxY)
                for (dx in -1..1) {
                    val xx = (px + dx).coerceIn(b.minX, b.maxX)
                    if (img.foregroundMask[yy * img.width + xx]) return true
                }
            }
            return false
        }

        val hasSide = right != null || left != null
        var solidCount = 0

        for (iy in 1 until ny - 1) {
            val vFrac = iy.toFloat() / (ny - 1) // 0=bottom, 1=top
            val vFromTop = (1f - vFrac).coerceIn(0f, 1f)
            for (ix in 1 until nx - 1) {
                val uX = ix.toFloat() / (nx - 1) // 0=-X(left), 1=+X(right)
                val xSigned = uX * 2f - 1f

                val inFront = insideView(front, uX, vFromTop, flipX = false)
                val inBack = if (back != null) insideView(back, uX, vFromTop, flipX = true) else inFront
                val passXY = if (back != null) (inFront && inBack) else inFront
                if (!passXY) continue

                for (iz in 1 until nz - 1) {
                    val uZ = iz.toFloat() / (nz - 1) // 0=-Z(back), 1=+Z(front)
                    val zSigned = uZ * 2f - 1f

                    val passZ = if (hasSide) {
                        // Right side view (+X looking toward -X): +Z is on left (u=0), -Z is on right (u=1) -> u_right = 1 - uZ
                        // Left side view (-X looking toward +X): +Z is on right (u=1), -Z is on left (u=0) -> u_left = uZ
                        val inR = right?.let { insideView(it, 1f - uZ, vFromTop, flipX = false) }
                        val inL = left?.let { insideView(it, uZ, vFromTop, flipX = false) }
                        when {
                            inR != null && inL != null -> inR || inL
                            inR != null -> inR
                            inL != null -> inL
                            else -> true
                        }
                    } else {
                        // Only Front/Back provided: carve smooth cross-section using front depth map
                        val fBoxLocal = normalizedBounds(front)
                        val px = (fBoxLocal.minX + uX * fBoxLocal.spanW).toInt().coerceIn(fBoxLocal.minX, fBoxLocal.maxX)
                        val py = (fBoxLocal.minY + vFromTop * fBoxLocal.spanH).toInt().coerceIn(fBoxLocal.minY, fBoxLocal.maxY)
                        val dPx = front.depthMap[py * front.width + px]
                        val maxR = max(1f, fBoxLocal.spanW * 0.45f)
                        val normHalfZ = (dPx / maxR).coerceIn(0.22f, 0.96f)
                        val edgeFactor = when (profile.crossSectionStyle) {
                            CrossSectionStyle.BOX_CHAMFERED -> abs(zSigned).pow(3.2f)
                            CrossSectionStyle.BLADE_TAPERED -> abs(zSigned).pow(1.2f)
                            else -> zSigned * zSigned
                        }
                        edgeFactor <= normHalfZ * normHalfZ
                    }

                    if (passZ) {
                        solid[vIdx(ix, iy, iz)] = true
                        solidCount++
                    }
                }
            }
        }

        // Safety fallback if strict multi-view intersection is too sparse (e.g. misaligned sheet photos)
        if (solidCount < 80) {
            solid.fill(false)
            solidCount = 0
            for (iy in 1 until ny - 1) {
                val vFromTop = 1f - iy.toFloat() / (ny - 1)
                for (ix in 1 until nx - 1) {
                    val uX = ix.toFloat() / (nx - 1)
                    val hitFB = insideView(front, uX, vFromTop, false) ||
                        (back?.let { insideView(it, uX, vFromTop, true) } ?: false)
                    if (!hitFB) continue
                    for (iz in 1 until nz - 1) {
                        val uZ = iz.toFloat() / (nz - 1)
                        val zSigned = uZ * 2f - 1f
                        val hitSide = right?.let { insideView(it, 1f - uZ, vFromTop, false) }
                            ?: left?.let { insideView(it, uZ, vFromTop, false) }
                            ?: (abs(zSigned) <= 0.68f)
                        if (hitSide) {
                            solid[vIdx(ix, iy, iz)] = true
                            solidCount++
                        }
                    }
                }
            }
        }

        if (voxelMode) {
            return buildVoxelGridMesh(solid, nx, ny, nz, worldW, worldH, worldD, views, profile)
        }

        // Extract dual Surface-Net vertices on voxel corners/centers and stitch quads across active edges
        val cellVertIdx = IntArray(nx * ny * nz) { -1 }
        val vertX = ArrayList<Float>(4096)
        val vertY = ArrayList<Float>(4096)
        val vertZ = ArrayList<Float>(4096)
        val neighbors = ArrayList<MutableSet<Int>>(4096)

        fun getOrCreateCellVert(ix: Int, iy: Int, iz: Int): Int {
            val id = vIdx(ix, iy, iz)
            val existing = cellVertIdx[id]
            if (existing >= 0) return existing
            val denomX = max(1f, (nx - 2).toFloat())
            val denomY = max(1f, (ny - 2).toFloat())
            val denomZ = max(1f, (nz - 2).toFloat())
            val wx = ((ix.toFloat() / denomX) - 0.5f) * worldW
            val wy = (iy.toFloat() / denomY) * worldH
            val wz = ((iz.toFloat() / denomZ) - 0.5f) * worldD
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

        // Iterate ALL dual-cell surface transitions including outer boundaries (0 <-> 1 and n-2 <-> n-1)
        for (iy in 0 until ny - 1) {
            for (iz in 0 until nz - 1) {
                for (ix in 0 until nx - 1) {
                    val s000 = solid[vIdx(ix, iy, iz)]
                    // Edge along +X between (ix, iy, iz) and (ix+1, iy, iz)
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
                    // Edge along +Y between (ix, iy, iz) and (ix, iy+1, iz)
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
                    // Edge along +Z between (ix, iy, iz) and (ix, iy, iz+1)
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
            return buildSingleViewUniversalObject(front, profile, "depth_relief_3d", depthScale)
        }

        // Laplacian / Taubin smoothing to convert stepped grid into smooth organic/hard-surface 3D
        val vCount = vertX.size
        val vx = vertX.toFloatArray()
        val vy = vertY.toFloatArray()
        val vz = vertZ.toFloatArray()
        val tmpX = FloatArray(vCount)
        val tmpY = FloatArray(vCount)
        val tmpZ = FloatArray(vCount)

        repeat(smoothPasses) { pass ->
            val lambda = if (pass % 2 == 0) 0.48f else -0.24f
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

        // Ground mesh cleanly on Y = 0
        var minY = Float.MAX_VALUE
        for (i in 0 until vCount) if (vy[i] < minY) minY = vy[i]
        if (minY.isFinite()) {
            for (i in 0 until vCount) vy[i] -= minY
        }

        // Compute smooth area-weighted vertex normals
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

        // Project each vertex's color from the best-aligned uploaded camera angle!
        val vColors = IntArray(vCount)
        for (i in 0 until vCount) {
            vColors[i] = sampleMultiViewColor(
                wx = vx[i], wy = vy[i], wz = vz[i],
                nx = nrmX[i], ny = nrmY[i], nz = nrmZ[i],
                worldW = worldW, worldH = worldH, worldD = worldD,
                views = views,
                profile = profile
            )
        }

        val mb = MeshBuilder()
        for (q in quads) {
            if (flatShading) {
                mb.addColoredTri(
                    vx[q[0]], vy[q[0]], vz[q[0]],
                    vx[q[1]], vy[q[1]], vz[q[1]],
                    vx[q[2]], vy[q[2]], vz[q[2]],
                    vColors[q[0]], vColors[q[1]], vColors[q[2]]
                )
                mb.addColoredTri(
                    vx[q[0]], vy[q[0]], vz[q[0]],
                    vx[q[2]], vy[q[2]], vz[q[2]],
                    vx[q[3]], vy[q[3]], vz[q[3]],
                    vColors[q[0]], vColors[q[2]], vColors[q[3]]
                )
            } else {
                mb.addSmoothColoredTri(
                    vx[q[0]], vy[q[0]], vz[q[0]], nrmX[q[0]], nrmY[q[0]], nrmZ[q[0]], vColors[q[0]],
                    vx[q[1]], vy[q[1]], vz[q[1]], nrmX[q[1]], nrmY[q[1]], nrmZ[q[1]], vColors[q[1]],
                    vx[q[2]], vy[q[2]], vz[q[2]], nrmX[q[2]], nrmY[q[2]], nrmZ[q[2]], vColors[q[2]]
                )
                mb.addSmoothColoredTri(
                    vx[q[0]], vy[q[0]], vz[q[0]], nrmX[q[0]], nrmY[q[0]], nrmZ[q[0]], vColors[q[0]],
                    vx[q[2]], vy[q[2]], vz[q[2]], nrmX[q[2]], nrmY[q[2]], nrmZ[q[2]], vColors[q[2]],
                    vx[q[3]], vy[q[3]], vz[q[3]], nrmX[q[3]], nrmY[q[3]], nrmZ[q[3]], vColors[q[3]]
                )
            }
        }
        return mb.build()
    }

    /**
     * Single-view universal 3D builder for cars, props, weapons, buildings, and non-humanoid subjects.
     * Preserves aspect ratio & adapts cross-section exponent (box/chamfered vs blade vs cylinder vs rounded).
     */
    fun buildSingleViewUniversalObject(
        analysis: AnalyzedImage,
        profile: AiShapeProfile,
        engineId: String,
        depthScale: Float
    ): MeshData {
        val box = normalizedBounds(analysis)
        val aspect = box.spanW / max(1f, box.spanH)
        val rawW = aspect
        val rawH = 1.0f
        val maxSpan = max(rawW, rawH).coerceAtLeast(0.1f)
        val scale = 1.70f / maxSpan
        val worldW = rawW * scale
        val worldH = rawH * scale

        val w = analysis.width
        val mask = analysis.foregroundMask
        val rowStep = if (engineId == "facet_lowpoly_3d") 3 else 2
        val radialSegs = if (engineId == "facet_lowpoly_3d") 10 else 24
        val flatShading = (engineId == "facet_lowpoly_3d")

        if (engineId == "voxel_craft_3d") {
            val mb = MeshBuilder()
            val vStep = 3
            val vox = (worldW / max(1f, box.spanW)) * vStep * 1.06f
            val baseZHalf = max(0.08f, worldW * profile.depthToWidthRatio * 0.5f * depthScale.coerceIn(0.55f, 1.85f))
            var y = box.minY
            while (y <= box.maxY) {
                val wy = ((box.maxY - y) / max(1f, box.spanH)) * worldH
                var x = box.minX
                while (x <= box.maxX) {
                    val idx = y * w + x
                    if (mask[idx]) {
                        val wx = (((x - box.minX) / max(1f, box.spanW)) - 0.5f) * worldW
                        val depthFrac = (analysis.depthMap[idx] / max(1f, box.spanW * 0.42f)).coerceIn(0.28f, 1f)
                        val halfZ = max(vox * 0.6f, baseZHalf * depthFrac)
                        val layers = ((halfZ * 2f) / vox).toInt().coerceIn(2, 6)
                        for (lz in 0 until layers) {
                            val t = (lz.toFloat() / (layers - 1)) * 2f - 1f
                            val cz = t * max(0f, halfZ - vox * 0.45f)
                            val col = if (cz >= 0f) analysis.pixels[idx] else (profile.estimatedBackColorRgb ?: darkenRgb(analysis.pixels[idx], 0.85f))
                            mb.addBox(wx, wy, cz, vox, vox, vox * 1.05f, col)
                        }
                    }
                    x += vStep
                }
                y += vStep
            }
            return mb.build()
        }

        // Cross-section superellipse exponent p:
        // p=3.8 -> boxy/chamfered (Cars, Mechs, Buildings), p=1.25 -> sharp diamond (Blades/Wings), p=2.0 -> smooth round
        val crossExp = when (profile.crossSectionStyle) {
            CrossSectionStyle.BOX_CHAMFERED -> 3.8f
            CrossSectionStyle.BLADE_TAPERED -> 1.25f
            CrossSectionStyle.CYLINDRICAL -> 2.0f
            CrossSectionStyle.ORGANIC_ROUNDED -> 2.15f
        }
        val depthRatio = profile.depthToWidthRatio.coerceIn(0.28f, 2.2f) * depthScale.coerceIn(0.55f, 1.85f)

        // Collect per-row horizontal spans across the full object without breaking it into humanoid limbs
        data class ObjSlice(val cx: Float, val cy: Float, val rx: Float, val rz: Float, val minPx: Int, val maxPx: Int, val py: Int)
        val rawSlices = ArrayList<ObjSlice>()

        var y = box.minY
        while (y <= box.maxY) {
            var xMin = w
            var xMax = -1
            for (x in box.minX..box.maxX) {
                if (mask[y * w + x]) {
                    if (x < xMin) xMin = x
                    if (x > xMax) xMax = x
                }
            }
            if (xMax >= xMin) {
                val u0 = (xMin - box.minX) / max(1f, box.spanW) - 0.5f
                val u1 = (xMax - box.minX) / max(1f, box.spanW) - 0.5f
                val cx = (u0 + u1) * 0.5f * worldW
                val rx = max(0.02f, (u1 - u0) * 0.5f * worldW)
                val cy = ((box.maxY - y) / max(1f, box.spanH)) * worldH
                val rz = when (profile.crossSectionStyle) {
                    CrossSectionStyle.BOX_CHAMFERED -> max(0.04f, worldW * depthRatio * 0.48f * min(1.08f, 0.72f + rx / max(0.05f, worldW)))
                    CrossSectionStyle.CYLINDRICAL -> max(0.02f, rx * depthRatio)
                    CrossSectionStyle.BLADE_TAPERED -> max(0.018f, rx * min(0.45f, depthRatio))
                    CrossSectionStyle.ORGANIC_ROUNDED -> max(0.02f, rx * depthRatio)
                }
                rawSlices.add(ObjSlice(cx, cy, rx, rz, xMin, xMax, y))
            }
            y += rowStep
        }
        if (rawSlices.isEmpty()) {
            return MeshBuilder().apply { addBox(0f, 0.5f, 0f, 0.8f, 0.6f, 0.8f, analysis.palette.torsoPrimary) }.build()
        }
        if (rawSlices.size == 1) {
            val s = rawSlices[0]
            rawSlices.add(s.copy(cy = max(0f, s.cy - 0.05f), rx = s.rx * 0.9f, rz = s.rz * 0.9f))
        }

        // Smooth silhouette + add clean top/bottom chamfer bevel caps
        val smoothed = List(rawSlices.size) { i ->
            val p = rawSlices[max(0, i - 1)]
            val c = rawSlices[i]
            val n = rawSlices[min(rawSlices.lastIndex, i + 1)]
            c.copy(
                cx = (p.cx + c.cx * 2f + n.cx) * 0.25f,
                rx = (p.rx + c.rx * 2f + n.rx) * 0.25f,
                rz = (p.rz + c.rz * 2f + n.rz) * 0.25f
            )
        }
        val first = smoothed.first()
        val last = smoothed.last()
        val slices = ArrayList<ObjSlice>(smoothed.size + 4).apply {
            add(first.copy(cy = first.cy + 0.015f, rx = first.rx * 0.68f, rz = first.rz * 0.68f))
            addAll(smoothed)
            add(last.copy(cy = max(0f, last.cy - 0.015f), rx = last.rx * 0.72f, rz = last.rz * 0.72f))
        }

        val ringCount = slices.size
        val ringPosX = Array(ringCount) { FloatArray(radialSegs) }
        val ringPosY = Array(ringCount) { FloatArray(radialSegs) }
        val ringPosZ = Array(ringCount) { FloatArray(radialSegs) }
        val ringNormX = Array(ringCount) { FloatArray(radialSegs) }
        val ringNormY = Array(ringCount) { FloatArray(radialSegs) }
        val ringNormZ = Array(ringCount) { FloatArray(radialSegs) }
        val ringCol = Array(ringCount) { IntArray(radialSegs) }

        val invExp = 2f / crossExp
        for (si in 0 until ringCount) {
            val sl = slices[si]
            val prev = slices[max(0, si - 1)]
            val next = slices[min(ringCount - 1, si + 1)]
            val dy = max(1e-4f, prev.cy - next.cy)
            val slopeX = (next.rx - prev.rx) / dy
            val slopeZ = (next.rz - prev.rz) / dy
            val spanPx = max(0, sl.maxPx - sl.minPx)

            for (ri in 0 until radialSegs) {
                val theta = (2.0 * PI * ri / radialSegs).toFloat()
                val ct = cos(theta)
                val st = sin(theta)
                val sx = if (ct >= 0f) 1f else -1f
                val sz = if (st >= 0f) 1f else -1f
                val mx = sx * abs(ct).pow(invExp)
                val mz = sz * abs(st).pow(invExp)

                ringPosX[si][ri] = sl.cx + mx * sl.rx
                ringPosY[si][ri] = sl.cy
                ringPosZ[si][ri] = mz * sl.rz

                val nx = ct / sl.rx
                val nz = st / sl.rz
                val ny = ct * ct * (slopeX / sl.rx) + st * st * (slopeZ / sl.rz)
                val nLen = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                ringNormX[si][ri] = nx / nLen
                ringNormY[si][ri] = ny / nLen
                ringNormZ[si][ri] = nz / nLen

                val u = (0.5f + mx * 0.45f).coerceIn(0.04f, 0.96f)
                val px = (sl.minPx + u * spanPx).toInt().coerceIn(0, w - 1)
                val py = sl.py.coerceIn(0, analysis.height - 1)
                val rawC = if (mask[py * w + px]) analysis.pixels[py * w + px] else findNearestRowColor(py, px, sl.minPx, sl.maxPx, analysis)
                ringCol[si][ri] = if (mz >= -0.05f) {
                    rawC
                } else {
                    profile.estimatedBackColorRgb?.let { backCue ->
                        lerpColor(rawC, backCue, 0.45f)
                    } ?: darkenRgb(rawC, 0.88f)
                }
            }
        }

        val mb = MeshBuilder()
        // Close top cap
        var topCx = 0f; var topCy = 0f; var topCz = 0f
        for (ri in 0 until radialSegs) { topCx += ringPosX[0][ri]; topCy += ringPosY[0][ri]; topCz += ringPosZ[0][ri] }
        topCx /= radialSegs; topCy /= radialSegs; topCz /= radialSegs
        for (ri in 0 until radialSegs) {
            val rNext = (ri + 1) % radialSegs
            mb.addSmoothColoredTri(
                topCx, topCy, topCz, 0f, 1f, 0f, ringCol[0][ri],
                ringPosX[0][ri], ringPosY[0][ri], ringPosZ[0][ri], ringNormX[0][ri], ringNormY[0][ri], ringNormZ[0][ri], ringCol[0][ri],
                ringPosX[0][rNext], ringPosY[0][rNext], ringPosZ[0][rNext], ringNormX[0][rNext], ringNormY[0][rNext], ringNormZ[0][rNext], ringCol[0][rNext]
            )
        }

        // Side lofted triangles (flipped winding so front +Z has outward normals)
        for (si in 0 until ringCount - 1) {
            for (ri in 0 until radialSegs) {
                val rNext = (ri + 1) % radialSegs
                if (flatShading) {
                    mb.addColoredTri(
                        ringPosX[si][ri], ringPosY[si][ri], ringPosZ[si][ri],
                        ringPosX[si + 1][rNext], ringPosY[si + 1][rNext], ringPosZ[si + 1][rNext],
                        ringPosX[si + 1][ri], ringPosY[si + 1][ri], ringPosZ[si + 1][ri],
                        ringCol[si][ri], ringCol[si + 1][rNext], ringCol[si + 1][ri]
                    )
                    mb.addColoredTri(
                        ringPosX[si][ri], ringPosY[si][ri], ringPosZ[si][ri],
                        ringPosX[si][rNext], ringPosY[si][rNext], ringPosZ[si][rNext],
                        ringPosX[si + 1][rNext], ringPosY[si + 1][rNext], ringPosZ[si + 1][rNext],
                        ringCol[si][ri], ringCol[si][rNext], ringCol[si + 1][rNext]
                    )
                } else {
                    mb.addSmoothColoredTri(
                        ringPosX[si][ri], ringPosY[si][ri], ringPosZ[si][ri], ringNormX[si][ri], ringNormY[si][ri], ringNormZ[si][ri], ringCol[si][ri],
                        ringPosX[si + 1][rNext], ringPosY[si + 1][rNext], ringPosZ[si + 1][rNext], ringNormX[si + 1][rNext], ringNormY[si + 1][rNext], ringNormZ[si + 1][rNext], ringCol[si + 1][rNext],
                        ringPosX[si + 1][ri], ringPosY[si + 1][ri], ringPosZ[si + 1][ri], ringNormX[si + 1][ri], ringNormY[si + 1][ri], ringNormZ[si + 1][ri], ringCol[si + 1][ri]
                    )
                    mb.addSmoothColoredTri(
                        ringPosX[si][ri], ringPosY[si][ri], ringPosZ[si][ri], ringNormX[si][ri], ringNormY[si][ri], ringNormZ[si][ri], ringCol[si][ri],
                        ringPosX[si][rNext], ringPosY[si][rNext], ringPosZ[si][rNext], ringNormX[si][rNext], ringNormY[si][rNext], ringNormZ[si][rNext], ringCol[si][rNext],
                        ringPosX[si + 1][rNext], ringPosY[si + 1][rNext], ringPosZ[si + 1][rNext], ringNormX[si + 1][rNext], ringNormY[si + 1][rNext], ringNormZ[si + 1][rNext], ringCol[si + 1][rNext]
                    )
                }
            }
        }

        // Bottom cap
        val lastIdx = ringCount - 1
        var botCx = 0f; var botCy = 0f; var botCz = 0f
        for (ri in 0 until radialSegs) { botCx += ringPosX[lastIdx][ri]; botCy += ringPosY[lastIdx][ri]; botCz += ringPosZ[lastIdx][ri] }
        botCx /= radialSegs; botCy /= radialSegs; botCz /= radialSegs
        for (ri in 0 until radialSegs) {
            val rNext = (ri + 1) % radialSegs
            mb.addSmoothColoredTri(
                botCx, botCy, botCz, 0f, -1f, 0f, ringCol[lastIdx][ri],
                ringPosX[lastIdx][rNext], ringPosY[lastIdx][rNext], ringPosZ[lastIdx][rNext], ringNormX[lastIdx][rNext], ringNormY[lastIdx][rNext], ringNormZ[lastIdx][rNext], ringCol[lastIdx][rNext],
                ringPosX[lastIdx][ri], ringPosY[lastIdx][ri], ringPosZ[lastIdx][ri], ringNormX[lastIdx][ri], ringNormY[lastIdx][ri], ringNormZ[lastIdx][ri], ringCol[lastIdx][ri]
            )
        }
        return mb.build()
    }

    private fun buildVoxelGridMesh(
        solid: BooleanArray,
        nx: Int,
        ny: Int,
        nz: Int,
        worldW: Float,
        worldH: Float,
        worldD: Float,
        views: Map<ViewAngleSlot, AnalyzedImage>,
        profile: AiShapeProfile
    ): MeshData {
        val mb = MeshBuilder()
        val sx = worldW / (nx - 1)
        val sy = worldH / (ny - 1)
        val sz = worldD / (nz - 1)
        fun isSolid(x: Int, y: Int, z: Int): Boolean {
            if (x !in 0 until nx || y !in 0 until ny || z !in 0 until nz) return false
            return solid[(y * nz + z) * nx + x]
        }

        for (iy in 1 until ny - 1) {
            for (iz in 1 until nz - 1) {
                for (ix in 1 until nx - 1) {
                    if (!isSolid(ix, iy, iz)) continue
                    val exposed = !isSolid(ix + 1, iy, iz) || !isSolid(ix - 1, iy, iz) ||
                        !isSolid(ix, iy + 1, iz) || !isSolid(ix, iy - 1, iz) ||
                        !isSolid(ix, iy, iz + 1) || !isSolid(ix, iy, iz - 1)
                    if (!exposed) continue
                    val wx = ((ix.toFloat() / (nx - 1)) - 0.5f) * worldW
                    val wy = (iy.toFloat() / (ny - 1)) * worldH
                    val wz = ((iz.toFloat() / (nz - 1)) - 0.5f) * worldD
                    val col = sampleMultiViewColor(
                        wx = wx, wy = wy, wz = wz,
                        nx = if (!isSolid(ix + 1, iy, iz)) 1f else if (!isSolid(ix - 1, iy, iz)) -1f else 0f,
                        ny = 0f,
                        nz = if (!isSolid(ix, iy, iz + 1)) 1f else if (!isSolid(ix, iy, iz - 1)) -1f else 0.5f,
                        worldW = worldW, worldH = worldH, worldD = worldD,
                        views = views,
                        profile = profile
                    )
                    mb.addBox(wx, wy, wz, sx * 1.03f, sy * 1.03f, sz * 1.03f, col)
                }
            }
        }
        return mb.build()
    }

    private fun sampleMultiViewColor(
        wx: Float,
        wy: Float,
        wz: Float,
        nx: Float,
        ny: Float,
        nz: Float,
        worldW: Float,
        worldH: Float,
        worldD: Float,
        views: Map<ViewAngleSlot, AnalyzedImage>,
        profile: AiShapeProfile
    ): Int {
        val uX = (wx / max(1e-4f, worldW) + 0.5f).coerceIn(0f, 1f)
        val uZ = (wz / max(1e-4f, worldD) + 0.5f).coerceIn(0f, 1f)
        val vFromTop = (1f - wy / max(1e-4f, worldH)).coerceIn(0f, 1f)

        val front = views[ViewAngleSlot.FRONT]
        val back = views[ViewAngleSlot.BACK]
        val right = views[ViewAngleSlot.RIGHT_SIDE]
        val left = views[ViewAngleSlot.LEFT_SIDE]

        var rAcc = 0f; var gAcc = 0f; var bAcc = 0f; var wAcc = 0f

        fun accumulate(img: AnalyzedImage, u: Float, weight: Float) {
            if (weight <= 0.01f) return
            val c = sampleMaskedPixel(img, u, vFromTop)
            val w2 = weight * weight
            rAcc += ((c ushr 16) and 0xFF) * w2
            gAcc += ((c ushr 8) and 0xFF) * w2
            bAcc += (c and 0xFF) * w2
            wAcc += w2
        }

        if (front != null && nz > 0f) accumulate(front, uX, nz)
        if (back != null && nz < 0f) accumulate(back, 1f - uX, -nz)
        if (right != null && nx > 0f) accumulate(right, 1f - uZ, nx)
        if (left != null && nx < 0f) accumulate(left, uZ, -nx)

        // If right side exists without left side, mirror right side cleanly for left faces
        if (left == null && right != null && nx < 0f) accumulate(right, 1f - uZ, -nx * 0.85f)
        if (right == null && left != null && nx > 0f) accumulate(left, uZ, nx * 0.85f)

        // Top/bottom or unmapped back side fallback
        if (wAcc < 0.05f) {
            val fb = front ?: views.values.first()
            val c = sampleMaskedPixel(fb, uX, vFromTop)
            return if (nz < -0.15f && back == null) {
                profile.estimatedBackColorRgb?.let { lerpColor(c, it, 0.4f) } ?: darkenRgb(c, 0.86f)
            } else c
        }

        val r = (rAcc / wAcc).toInt().coerceIn(0, 255)
        val g = (gAcc / wAcc).toInt().coerceIn(0, 255)
        val b = (bAcc / wAcc).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun sampleMaskedPixel(img: AnalyzedImage, u: Float, vFromTop: Float): Int {
        val box = normalizedBounds(img)
        val px = (box.minX + u * box.spanW).toInt().coerceIn(box.minX, box.maxX)
        val py = (box.minY + vFromTop * box.spanH).toInt().coerceIn(box.minY, box.maxY)
        val w = img.width
        if (img.foregroundMask[py * w + px]) return img.pixels[py * w + px]
        // Search nearest foreground pixel inside 6px radius so surface never picks background bleed
        for (rad in 1..6) {
            for (dy in -rad..rad step rad) {
                val yy = (py + dy).coerceIn(box.minY, box.maxY)
                for (dx in -rad..rad step rad) {
                    val xx = (px + dx).coerceIn(box.minX, box.maxX)
                    if (img.foregroundMask[yy * w + xx]) return img.pixels[yy * w + xx]
                }
            }
        }
        return findNearestRowColor(py, px, box.minX, box.maxX, img)
    }

    private fun findNearestRowColor(y: Int, nearX: Int, minX: Int, maxX: Int, img: AnalyzedImage): Int {
        val w = img.width
        for (d in 0..16) {
            val x1 = (nearX + d).coerceIn(minX, maxX)
            if (img.foregroundMask[y * w + x1]) return img.pixels[y * w + x1]
            val x2 = (nearX - d).coerceIn(minX, maxX)
            if (img.foregroundMask[y * w + x2]) return img.pixels[y * w + x2]
        }
        return img.palette.torsoPrimary
    }

    private data class PixelBox(val minX: Int, val minY: Int, val maxX: Int, val maxY: Int) {
        val spanW: Float get() = max(1f, (maxX - minX).toFloat())
        val spanH: Float get() = max(1f, (maxY - minY).toFloat())
    }

    private fun normalizedBounds(img: AnalyzedImage): PixelBox {
        val minX = (img.fgBoundingBox[0] * img.width).toInt().coerceIn(0, img.width - 1)
        val minY = (img.fgBoundingBox[1] * img.height).toInt().coerceIn(0, img.height - 1)
        val maxX = (img.fgBoundingBox[2] * img.width).toInt().coerceIn(minX + 1, img.width - 1)
        val maxY = (img.fgBoundingBox[3] * img.height).toInt().coerceIn(minY + 1, img.height - 1)
        return PixelBox(minX, minY, maxX, maxY)
    }

    private fun darkenRgb(color: Int, factor: Float): Int {
        val r = (((color ushr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = (((color ushr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((color and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun lerpColor(c0: Int, c1: Int, t: Float): Int {
        val r0 = (c0 ushr 16) and 0xFF; val g0 = (c0 ushr 8) and 0xFF; val b0 = c0 and 0xFF
        val r1 = (c1 ushr 16) and 0xFF; val g1 = (c1 ushr 8) and 0xFF; val b1 = c1 and 0xFF
        val r = (r0 + (r1 - r0) * t).toInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * t).toInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
