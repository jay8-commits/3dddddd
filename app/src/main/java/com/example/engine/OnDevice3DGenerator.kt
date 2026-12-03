package com.example.engine

import android.graphics.Color
import com.example.model.BodyStyle
import com.example.model.MeshData
import com.example.model.RigPartId
import com.example.model.RiggedCharacter
import java.util.UUID
import kotlin.math.PI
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
        sourceNote: String = "Generated locally on-device"
    ): RiggedCharacter {
        val start = System.currentTimeMillis()
        val parts = when (engineId) {
            "depth_relief_3d" -> buildDepthReliefMesh(analysis, depthScale)
            "voxel_craft_3d" -> buildVoxelArticulatedRig(analysis, style)
            "facet_lowpoly_3d" -> buildArticulatedCharacter(analysis, style, lowPoly = true)
            else -> buildArticulatedCharacter(analysis, style, lowPoly = false)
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

    private fun buildArticulatedCharacter(
        analysis: AnalyzedImage,
        style: BodyStyle,
        lowPoly: Boolean
    ): Map<RigPartId, MeshData> {
        val p = analysis.palette
        val segs = if (lowPoly) 6 else 16
        val rings = if (lowPoly) 4 else 10
        val hs = style.headScale
        val ss = style.shoulderScale
        val lt = style.limbThickness

        val parts = mutableMapOf<RigPartId, MeshData>()

        // Pelvis (centered at joint origin 0,0,0)
        parts[RigPartId.PELVIS] = MeshBuilder().apply {
            addTaperedCapsule(0f, -0.05f, 0f, 0f, 0.09f, 0f, 0.145f * lt, 0.135f * lt, segs, rings, p.legColor, darken(p.legColor, 0.8f))
            addBox(0f, 0.05f, 0.01f, 0.29f * lt, 0.055f, 0.21f * lt, p.torsoAccent)
        }.build()

        // Torso / Waist
        parts[RigPartId.TORSO] = MeshBuilder().apply {
            addTaperedCapsule(0f, 0f, 0f, 0f, 0.22f, 0f, 0.135f * lt, 0.155f * ss, segs, rings, p.torsoPrimary, p.torsoPrimary)
            addBox(0f, 0.12f, 0.08f, 0.16f * ss, 0.11f, 0.09f, p.torsoAccent)
        }.build()

        // Chest + Shoulder Pads
        parts[RigPartId.CHEST] = MeshBuilder().apply {
            addTaperedCapsule(0f, 0f, 0f, 0f, 0.26f, 0f, 0.155f * ss, 0.195f * ss, segs, rings, p.torsoPrimary, p.headAccent)
            // Chest core emblem
            addSphere(0f, 0.15f, 0.145f, 0.055f, 10, p.visorColor)
            // Collar / Shoulder pauldrons
            addTaperedCapsule(-0.18f * ss, 0.22f, 0f, -0.26f * ss, 0.19f, 0f, 0.085f * lt, 0.075f * lt, segs, 6, p.torsoAccent, p.torsoPrimary)
            addTaperedCapsule(0.18f * ss, 0.22f, 0f, 0.26f * ss, 0.19f, 0f, 0.085f * lt, 0.075f * lt, segs, 6, p.torsoAccent, p.torsoPrimary)
        }.build()

        // Head + Visor/Eyes + Crest
        parts[RigPartId.HEAD] = MeshBuilder().apply {
            val hr = 0.155f * hs
            addSphere(0f, hr * 1.05f, 0f, hr, if (lowPoly) 7 else 16, p.headPrimary)
            // Face / Visor front plate
            addBox(0f, hr * 1.06f, hr * 0.72f, hr * 1.15f, hr * 0.42f, hr * 0.46f, p.visorColor)
            // Head crest / hair crown
            addTaperedCapsule(0f, hr * 1.75f, -0.02f, 0f, hr * 2.15f, -0.05f, hr * 0.55f, hr * 0.22f, segs, 6, p.headAccent, p.torsoAccent)
            // Ear pods
            addSphere(-hr * 0.96f, hr * 1.05f, 0f, hr * 0.28f, 8, p.torsoAccent)
            addSphere(hr * 0.96f, hr * 1.05f, 0f, hr * 0.28f, 8, p.torsoAccent)
        }.build()

        // Optional Back Jetpack / Thruster Accent
        parts[RigPartId.ACCESSORY_BACK] = MeshBuilder().apply {
            addBox(-0.08f, 0.14f, -0.15f, 0.09f, 0.22f, 0.09f, p.torsoAccent)
            addBox(0.08f, 0.14f, -0.15f, 0.09f, 0.22f, 0.09f, p.torsoAccent)
            addSphere(-0.08f, 0.03f, -0.15f, 0.042f, 8, p.visorColor)
            addSphere(0.08f, 0.03f, -0.15f, 0.042f, 8, p.visorColor)
        }.build()

        // Left & Right Arms (origin at shoulder / elbow / wrist extending downward -Y)
        val armR1 = 0.068f * lt
        val armR2 = 0.055f * lt
        listOf(RigPartId.UPPER_ARM_L, RigPartId.UPPER_ARM_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addTaperedCapsule(0f, 0f, 0f, 0f, -0.25f, 0f, armR1, armR2, segs, rings, p.armColor, p.armColor)
                addSphere(0f, 0f, 0f, armR1 * 1.08f, 10, p.torsoAccent)
            }.build()
        }
        listOf(RigPartId.FOREARM_L, RigPartId.FOREARM_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addTaperedCapsule(0f, 0f, 0f, 0f, -0.24f, 0f, armR2 * 1.02f, armR2 * 0.84f, segs, rings, p.armColor, p.gloveColor)
                addSphere(0f, 0f, 0f, armR2 * 1.04f, 8, p.torsoAccent)
            }.build()
        }
        listOf(RigPartId.HAND_L, RigPartId.HAND_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addBox(0f, -0.055f, 0f, 0.08f * lt, 0.11f, 0.065f * lt, p.gloveColor)
            }.build()
        }

        // Left & Right Legs (origin at hip / knee / ankle extending downward -Y)
        val legR1 = 0.086f * lt
        val legR2 = 0.068f * lt
        listOf(RigPartId.THIGH_L, RigPartId.THIGH_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addTaperedCapsule(0f, 0f, 0f, 0f, -0.34f, 0f, legR1, legR2, segs, rings, p.legColor, p.legColor)
                addSphere(0f, 0f, 0f, legR1 * 1.02f, 10, p.legColor)
            }.build()
        }
        listOf(RigPartId.SHIN_L, RigPartId.SHIN_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addTaperedCapsule(0f, 0f, 0f, 0f, -0.34f, 0f, legR2 * 1.04f, legR2 * 0.78f, segs, rings, p.legColor, p.bootColor)
                addSphere(0f, 0f, 0f, legR2 * 1.08f, 8, p.torsoAccent)
            }.build()
        }
        listOf(RigPartId.FOOT_L, RigPartId.FOOT_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addBox(0f, -0.045f, 0.045f, 0.11f * lt, 0.09f, 0.21f * lt, p.bootColor)
                addBox(0f, -0.075f, 0.05f, 0.12f * lt, 0.032f, 0.225f * lt, p.visorColor)
            }.build()
        }

        return parts
    }

    private fun buildVoxelArticulatedRig(analysis: AnalyzedImage, style: BodyStyle): Map<RigPartId, MeshData> {
        val p = analysis.palette
        val hs = style.headScale
        val ss = style.shoulderScale
        val lt = style.limbThickness
        val parts = mutableMapOf<RigPartId, MeshData>()

        fun addVoxelCluster(mb: MeshBuilder, cx: Float, cy: Float, cz: Float, nx: Int, ny: Int, nz: Int, step: Float, cMain: Int, cTrim: Int) {
            val startX = cx - (nx - 1) * step * 0.5f
            val startY = cy - (ny - 1) * step * 0.5f
            val startZ = cz - (nz - 1) * step * 0.5f
            for (ix in 0 until nx) {
                for (iy in 0 until ny) {
                    for (iz in 0 until nz) {
                        val isBorder = ix == 0 || ix == nx - 1 || iz == nz - 1 && iy == ny / 2
                        val col = if (isBorder && (ix + iy) % 2 == 0) cTrim else cMain
                        mb.addBox(
                            startX + ix * step,
                            startY + iy * step,
                            startZ + iz * step,
                            step * 0.94f,
                            step * 0.94f,
                            step * 0.94f,
                            col
                        )
                    }
                }
            }
        }

        parts[RigPartId.PELVIS] = MeshBuilder().apply {
            addVoxelCluster(this, 0f, 0.02f, 0f, 5, 2, 3, 0.058f * lt, p.legColor, p.torsoAccent)
        }.build()

        parts[RigPartId.TORSO] = MeshBuilder().apply {
            addVoxelCluster(this, 0f, 0.11f, 0f, 5, 4, 3, 0.055f * lt, p.torsoPrimary, p.torsoAccent)
        }.build()

        parts[RigPartId.CHEST] = MeshBuilder().apply {
            addVoxelCluster(this, 0f, 0.13f, 0f, 6, 4, 4, 0.062f * ss, p.torsoPrimary, p.visorColor)
        }.build()

        parts[RigPartId.HEAD] = MeshBuilder().apply {
            val s = 0.064f * hs
            addVoxelCluster(this, 0f, 0.16f * hs, 0f, 5, 5, 5, s, p.headPrimary, p.headAccent)
            addBox(-s * 1.1f, 0.17f * hs, s * 2.55f, s * 1.4f, s * 0.85f, s * 0.4f, p.visorColor)
            addBox(s * 1.1f, 0.17f * hs, s * 2.55f, s * 1.4f, s * 0.85f, s * 0.4f, p.visorColor)
        }.build()

        listOf(RigPartId.UPPER_ARM_L, RigPartId.UPPER_ARM_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addVoxelCluster(this, 0f, -0.125f, 0f, 2, 4, 2, 0.056f * lt, p.armColor, p.torsoAccent)
            }.build()
        }
        listOf(RigPartId.FOREARM_L, RigPartId.FOREARM_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addVoxelCluster(this, 0f, -0.12f, 0f, 2, 4, 2, 0.050f * lt, p.armColor, p.gloveColor)
            }.build()
        }
        listOf(RigPartId.HAND_L, RigPartId.HAND_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addBox(0f, -0.05f, 0f, 0.09f * lt, 0.10f, 0.09f * lt, p.gloveColor)
            }.build()
        }
        listOf(RigPartId.THIGH_L, RigPartId.THIGH_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addVoxelCluster(this, 0f, -0.17f, 0f, 2, 5, 2, 0.065f * lt, p.legColor, p.legColor)
            }.build()
        }
        listOf(RigPartId.SHIN_L, RigPartId.SHIN_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addVoxelCluster(this, 0f, -0.17f, 0f, 2, 5, 2, 0.058f * lt, p.legColor, p.torsoAccent)
            }.build()
        }
        listOf(RigPartId.FOOT_L, RigPartId.FOOT_R).forEach { id ->
            parts[id] = MeshBuilder().apply {
                addBox(0f, -0.045f, 0.04f, 0.12f * lt, 0.09f, 0.21f * lt, p.bootColor)
            }.build()
        }
        return parts
    }

    private fun buildDepthReliefMesh(analysis: AnalyzedImage, depthScale: Float): Map<RigPartId, MeshData> {
        val w = analysis.width
        val h = analysis.height
        val mask = analysis.foregroundMask
        val depth = analysis.depthMap
        val pixels = analysis.pixels

        val minX = analysis.fgBoundingBox[0] * w
        val minY = analysis.fgBoundingBox[1] * h
        val maxX = analysis.fgBoundingBox[2] * w
        val maxY = analysis.fgBoundingBox[3] * h
        val spanY = max(1f, maxY - minY)
        val centerX = (minX + maxX) * 0.5f
        val scale = 1.72f / spanY
        val zAmp = 0.24f * depthScale.coerceIn(0.4f, 2.0f)

        val mb = MeshBuilder()

        fun posX(x: Int) = (x - centerX) * scale
        fun posY(y: Int) = (maxY - y) * scale // bottom stands on Y=0
        fun posZ(idx: Int) = depth[idx] * zAmp

        // Front & mirrored back relief triangles for foreground cells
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

                val x0 = posX(x); val x1 = posX(x + 1)
                val y0 = posY(y); val y1 = posY(y + 1)
                val z00 = if (m00) posZ(i00) else 0f
                val z10 = if (m10) posZ(i10) else 0f
                val z01 = if (m01) posZ(i01) else 0f
                val z11 = if (m11) posZ(i11) else 0f

                val c00 = pixels[i00]
                val c10 = pixels[i10]
                val c01 = pixels[i01]
                val c11 = pixels[i11]

                if (m00 && m01 && m11) {
                    // Front
                    mb.addColoredTri(x0, y0, z00, x0, y1, z01, x1, y1, z11, c00, c01, c11)
                    // Back (mirrored)
                    mb.addColoredTri(x0, y0, -z00, x1, y1, -z11, x0, y1, -z01, darken(c00, 0.85f), darken(c11, 0.85f), darken(c01, 0.85f))
                }
                if (m00 && m11 && m10) {
                    mb.addColoredTri(x0, y0, z00, x1, y1, z11, x1, y0, z10, c00, c11, c10)
                    mb.addColoredTri(x0, y0, -z00, x1, y0, -z10, x1, y1, -z11, darken(c00, 0.85f), darken(c10, 0.85f), darken(c11, 0.85f))
                }

                // Side stitch along silhouette boundary so mesh is watertight
                if (m00 && !m10) {
                    mb.addColoredQuad(x0, y0, z00, x0, y0, -z00, x0, y1, -z01, x0, y1, z01, c00)
                }
                if (!m00 && m10) {
                    mb.addColoredQuad(x1, y0, -z10, x1, y0, z10, x1, y1, z11, x1, y1, -z11, c10)
                }
            }
        }

        return mapOf(RigPartId.FULL_MESH_BODY to mb.build())
    }

    private fun darken(color: Int, factor: Float): Int {
        return Color.rgb(
            (Color.red(color) * factor).toInt().coerceIn(0, 255),
            (Color.green(color) * factor).toInt().coerceIn(0, 255),
            (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        )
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

        // Orthonormal basis perpendicular to axis u
        var tx = if (kotlin.math.abs(uy) < 0.9f) 0f else 1f
        var ty = if (kotlin.math.abs(uy) < 0.9f) 1f else 0f
        var tz = 0f
        // v = normalize(u x t)
        var vx = uy * tz - uz * ty; var vy = uz * tx - ux * tz; var vz = ux * ty - uy * tx
        val vLen = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1e-5f)
        vx /= vLen; vy /= vLen; vz /= vLen
        // w = u x v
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
        // End caps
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
