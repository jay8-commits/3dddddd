package com.example

import com.example.engine.MeshBuilder
import com.example.engine.MeshParsers
import com.example.model.AnimationLibrary
import com.example.model.BodyStyle
import com.example.model.CharacterPalette
import com.example.model.EngineRuntimeType
import com.example.model.OpenSource3DEngines
import com.example.model.RigPartId
import com.example.model.RiggedCharacter
import com.example.renderer.PoseEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ExampleUnitTest {

    @Test
    fun all_10_engines_and_36_moves_are_valid() {
        assertEquals(10, OpenSource3DEngines.all.size)
        assertEquals(4, OpenSource3DEngines.all.count { it.runtimeType == EngineRuntimeType.ON_DEVICE_INSTANT })
        assertEquals(6, OpenSource3DEngines.all.count { it.runtimeType == EngineRuntimeType.CLOUD_OPEN_SOURCE })
        assertEquals(36, AnimationLibrary.all.size)

        AnimationLibrary.all.forEach { anim ->
            val p0 = PoseEvaluator.evaluate(anim.id, 0.0f)
            val p5 = PoseEvaluator.evaluate(anim.id, 0.5f)
            assertTrue(p0.pelvisOffsetY.isFinite())
            assertTrue(p5.pelvisRotY.isFinite())
        }
    }

    @Test
    fun glb_binary_export_produces_valid_gltf2_container() {
        val mesh = MeshBuilder().apply {
            addBox(0f, 0.5f, 0f, 0.4f, 0.8f, 0.3f, 0xFF00E5FF.toInt())
        }.build()

        val ch = RiggedCharacter(
            id = "test_1",
            name = "UnitBot",
            engineId = "autorig_humanoid",
            engineName = "AutoRig Humanoid v2",
            sourceNote = "Test",
            isArticulatedRig = true,
            parts = mapOf(RigPartId.TORSO to mesh),
            palette = CharacterPalette(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            bodyStyle = BodyStyle.HEROIC,
            generationMs = 15L
        )

        val glbBytes = MeshParsers.exportCharacterToGlb(ch)
        assertTrue(glbBytes.size > 100)
        assertEquals(0, glbBytes.size % 4)

        val bb = ByteBuffer.wrap(glbBytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x46546C67, bb.int) // "glTF"
        assertEquals(2, bb.int)          // version 2
        assertEquals(glbBytes.size, bb.int)

        val jsonLen = bb.int
        assertEquals(0x4E4F534A, bb.int) // "JSON"
        val jsonBytes = ByteArray(jsonLen)
        bb.get(jsonBytes)
        val jsonText = jsonBytes.toString(Charsets.UTF_8)
        assertTrue(jsonText.contains("\"version\":\"2.0\""))
        assertTrue(jsonText.contains("\"TORSO\""))

        val binLen = bb.int
        assertEquals(0x004E4942, bb.int) // "BIN\0"
        assertTrue(binLen > 0)

        // Also check OBJ roundtrip
        val objText = MeshParsers.exportCharacterToObj(ch)
        val parsedObj = MeshParsers.parseObj(objText.toByteArray())
        assertNotNull(parsedObj)
        assertEquals(mesh.vertexCount, parsedObj!!.vertexCount)
    }

    @Test
    fun different_photo_silhouettes_produce_distinct_3d_meshes_not_template() {
        fun makeFakeAnalysis(wide: Boolean, colorHex: Int): com.example.engine.AnalyzedImage {
            val w = 32
            val h = 48
            val pixels = IntArray(w * h) { colorHex }
            val mask = BooleanArray(w * h)
            val depth = FloatArray(w * h)
            var minX = w; var maxX = 0; var minY = h; var maxY = 0
            for (y in 4 until 44) {
                val halfSpan = if (wide) 12 else 4
                for (x in (16 - halfSpan)..(16 + halfSpan)) {
                    val idx = y * w + x
                    mask[idx] = true
                    depth[idx] = 0.6f
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
            return com.example.engine.AnalyzedImage(
                width = w,
                height = h,
                pixels = pixels,
                foregroundMask = mask,
                depthMap = depth,
                palette = CharacterPalette(colorHex, colorHex, colorHex, colorHex, colorHex, colorHex, colorHex, colorHex, colorHex, colorHex),
                fgBoundingBox = floatArrayOf(minX.toFloat() / w, minY.toFloat() / h, maxX.toFloat() / w, maxY.toFloat() / h)
            )
        }

        val wideAnalysis = makeFakeAnalysis(wide = true, colorHex = 0xFFFF4400.toInt())
        val slimAnalysis = makeFakeAnalysis(wide = false, colorHex = 0xFF00AAFF.toInt())

        listOf("autorig_humanoid", "depth_relief_3d", "voxel_craft_3d", "facet_lowpoly_3d").forEach { engineId ->
            val wideChar = com.example.engine.OnDevice3DGenerator.generate(
                engineId = engineId,
                engineName = engineId,
                characterName = "Wide",
                analysis = wideAnalysis,
                style = BodyStyle.HEROIC,
                depthScale = 1.0f
            )
            val slimChar = com.example.engine.OnDevice3DGenerator.generate(
                engineId = engineId,
                engineName = engineId,
                characterName = "Slim",
                analysis = slimAnalysis,
                style = BodyStyle.HEROIC,
                depthScale = 1.0f
            )
            assertTrue("Engine $engineId wide vertices > 0", wideChar.totalVertices > 0)
            assertTrue("Engine $engineId slim vertices > 0", slimChar.totalVertices > 0)
            fun maxAbsX(ch: RiggedCharacter): Float {
                var m = 0f
                ch.parts.values.forEach { mesh ->
                    var i = 0
                    while (i + 2 < mesh.positions.size) {
                        val ax = kotlin.math.abs(mesh.positions[i])
                        if (ax > m) m = ax
                        i += 3
                    }
                }
                return m
            }
            assertTrue(
                "Engine $engineId must generate wider geometry for wide silhouette",
                maxAbsX(wideChar) > maxAbsX(slimChar) * 1.4f
            )
            assertTrue(MeshParsers.exportCharacterToGlb(wideChar).size > 120)
        }
    }

    @Test
    fun a_pose_humanoid_silhouette_detects_arms_legs_and_pivots() {
        val w = 80
        val h = 120
        val pixels = IntArray(w * h) { 0xFF222428.toInt() }
        val mask = BooleanArray(w * h)
        val depth = FloatArray(w * h)

        fun fillRect(x0: Int, x1: Int, y0: Int, y1: Int, z: Float = 5f) {
            for (y in y0..y1) {
                for (x in x0..x1) {
                    if (x in 0 until w && y in 0 until h) {
                        mask[y * w + x] = true
                        depth[y * w + x] = z
                    }
                }
            }
        }

        // Head (narrow neck around y=24)
        fillRect(34, 46, 8, 22, 6f)
        fillRect(37, 43, 23, 26, 3f)
        // Torso
        fillRect(30, 50, 27, 62, 8f)
        // Separated A-pose arms angling outward left and right
        for (y in 30..65) {
            val offset = 12 + ((y - 30) * 18) / 35
            fillRect(40 + offset, 44 + offset, y, y, 2.5f)
            fillRect(40 - offset - 4, 40 - offset, y, y, 2.5f)
        }
        // Two separated legs
        fillRect(31, 38, 63, 112, 4f)
        fillRect(42, 49, 63, 112, 4f)

        val analysis = com.example.engine.AnalyzedImage(
            width = w,
            height = h,
            pixels = pixels,
            foregroundMask = mask,
            depthMap = depth,
            palette = CharacterPalette(0xFF222428.toInt(), 0, 0xFFFF8822.toInt(), 0xFF222428.toInt(), 0, 0, 0, 0, 0, 0),
            fgBoundingBox = floatArrayOf(6f / w, 8f / h, 74f / w, 112f / h),
            depthUnitIsPixelRadius = true
        )

        val rigged = com.example.engine.OnDevice3DGenerator.generate(
            engineId = "autorig_humanoid",
            engineName = "PhotoSculpt Rig 3D",
            characterName = "APoseHero",
            analysis = analysis,
            style = BodyStyle.HEROIC,
            depthScale = 1.0f
        )

        assertTrue(rigged.isArticulatedRig)
        assertTrue("Expected separated left arm", (rigged.parts[RigPartId.FOREARM_L]?.vertexCount ?: 0) > 0)
        assertTrue("Expected separated right arm", (rigged.parts[RigPartId.FOREARM_R]?.vertexCount ?: 0) > 0)
        assertTrue("Expected separated thighs", (rigged.parts[RigPartId.THIGH_L]?.vertexCount ?: 0) > 0)
        assertTrue("Expected outward A-pose detection", rigged.armRestOutwardDeg > 12f)
        assertTrue("Expected dynamic pivots populated", rigged.partPivots.containsKey(RigPartId.UPPER_ARM_L))
        assertTrue(MeshParsers.exportCharacterToGlb(rigged).size > 500)
    }

    @Test
    fun t_pose_horizontal_arms_and_cloud_autorig_work_cleanly() {
        val w = 96
        val h = 120
        val pixels = IntArray(w * h) { 0xFF334455.toInt() }
        val mask = BooleanArray(w * h)
        val depth = FloatArray(w * h)

        fun fillRect(x0: Int, x1: Int, y0: Int, y1: Int, z: Float = 5f) {
            for (y in y0..y1) {
                for (x in x0..x1) {
                    if (x in 0 until w && y in 0 until h) {
                        mask[y * w + x] = true
                        depth[y * w + x] = z
                    }
                }
            }
        }

        // Head + neck
        fillRect(42, 54, 6, 22, 6f)
        fillRect(45, 51, 23, 27, 3f)
        // Torso
        fillRect(38, 58, 28, 64, 7f)
        // Horizontal T-pose arms!
        fillRect(8, 37, 30, 36, 3f)
        fillRect(59, 88, 30, 36, 3f)
        // Legs
        fillRect(39, 46, 65, 114, 4f)
        fillRect(50, 57, 65, 114, 4f)

        val analysis = com.example.engine.AnalyzedImage(
            width = w,
            height = h,
            pixels = pixels,
            foregroundMask = mask,
            depthMap = depth,
            palette = CharacterPalette(0xFF334455.toInt(), 0, 0xFFFF8822.toInt(), 0xFF334455.toInt(), 0, 0, 0, 0, 0, 0),
            fgBoundingBox = floatArrayOf(8f / w, 6f / h, 88f / w, 114f / h),
            depthUnitIsPixelRadius = true
        )

        val tPoseRig = com.example.engine.OnDevice3DGenerator.generate(
            engineId = "autorig_humanoid",
            engineName = "PhotoSculpt Rig 3D",
            characterName = "TPoseHero",
            analysis = analysis,
            style = BodyStyle.HEROIC,
            depthScale = 1.0f
        )

        assertTrue("Expected T-pose forearm", (tPoseRig.parts[RigPartId.FOREARM_L]?.vertexCount ?: 0) > 0)
        assertTrue("Expected T-pose hand", (tPoseRig.parts[RigPartId.HAND_L]?.vertexCount ?: 0) > 0)
        assertTrue("Expected wide T-pose arm angle", tPoseRig.armRestOutwardDeg > 55f)

        // Also test cloud unified mesh -> auto-rig conversion
        val unified = com.example.engine.OnDevice3DGenerator.generate(
            engineId = "depth_relief_3d",
            engineName = "Unified",
            characterName = "CloudRaw",
            analysis = analysis,
            style = BodyStyle.HEROIC,
            depthScale = 1.0f
        ).parts[RigPartId.FULL_MESH_BODY]!!

        val autoRigged = com.example.engine.OnDevice3DGenerator.autoRigCloudMeshIfHumanoid(unified, analysis.palette)
        assertNotNull("Expected humanoid cloud mesh to auto-rig", autoRigged)
        assertTrue(autoRigged!!.first.containsKey(RigPartId.HEAD))
        assertTrue(autoRigged.first.containsKey(RigPartId.THIGH_L))

        val exportedGlb = MeshParsers.exportCharacterToGlb(tPoseRig)
        assertTrue(exportedGlb.size > 1000)
        val glbBuf = ByteBuffer.wrap(exportedGlb).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x46546C67, glbBuf.int) // glTF
        assertEquals(2, glbBuf.int)
        assertEquals(exportedGlb.size, glbBuf.int)
        val jsonLen = glbBuf.int
        assertEquals(0x4E4F534A, glbBuf.int) // JSON
        val jsonBytes = ByteArray(jsonLen)
        glbBuf.get(jsonBytes)
        val jsonText = jsonBytes.toString(Charsets.UTF_8)
        assertTrue("Expected skeletal parent-child hierarchy in GLB", jsonText.contains("\"children\""))
        assertTrue("Expected UPPER_ARM_L node in GLB", jsonText.contains("\"UPPER_ARM_L\""))

        // Verify outward normals on both smooth and faceted low-poly meshes
        listOf("autorig_humanoid", "facet_lowpoly_3d").forEach { engineId ->
            val ch = com.example.engine.OnDevice3DGenerator.generate(
                engineId = engineId,
                engineName = engineId,
                characterName = "NormalCheck",
                analysis = analysis,
                style = BodyStyle.HEROIC,
                depthScale = 1.0f
            )
            val head = ch.parts[RigPartId.HEAD]!!
            var frontDotSum = 0f
            var frontCount = 0
            for (i in 0 until head.vertexCount) {
                val z = head.positions[i * 3 + 2]
                val nz = head.normals[i * 3 + 2]
                if (z > 0.02f) {
                    frontDotSum += nz
                    frontCount++
                }
            }
            assertTrue("$engineId front vertices must have outward +Z normals", frontCount > 0 && frontDotSum / frontCount > 0.3f)
        }
    }

    @Test
    fun universal_vehicle_object_and_multiview_hull_preserve_angles_and_colors() {
        fun makeSolidBoxAnalysis(
            w: Int,
            h: Int,
            x0: Int,
            x1: Int,
            y0: Int,
            y1: Int,
            color: Int
        ): com.example.engine.AnalyzedImage {
            val pixels = IntArray(w * h) { color }
            val mask = BooleanArray(w * h)
            val depth = FloatArray(w * h)
            for (y in y0..y1) {
                for (x in x0..x1) {
                    mask[y * w + x] = true
                    depth[y * w + x] = (x1 - x0) * 0.35f
                }
            }
            return com.example.engine.AnalyzedImage(
                width = w,
                height = h,
                pixels = pixels,
                foregroundMask = mask,
                depthMap = depth,
                palette = CharacterPalette(color, color, color, color, color, color, color, color, color, color),
                fgBoundingBox = floatArrayOf(x0.toFloat() / w, y0.toFloat() / h, x1.toFloat() / w, y1.toFloat() / h),
                depthUnitIsPixelRadius = true
            )
        }

        // 1. Wide Sports Car single-view reconstruction must stay non-humanoid & wide
        val carFront = makeSolidBoxAnalysis(120, 64, 10, 110, 16, 52, 0xFFE53935.toInt())
        val carProfile = com.example.model.AiShapeProfile(
            subjectType = com.example.model.SubjectType.VEHICLE,
            crossSectionStyle = com.example.model.CrossSectionStyle.BOX_CHAMFERED,
            depthToWidthRatio = 0.58f,
            suggestedName = "Sports Car",
            summaryNote = "Low-slung wide sports car body"
        )
        val carResult = com.example.engine.Universal3DReconstructor.generateUniversal(
            engineId = "autorig_humanoid",
            engineName = "PhotoSculpt Rig 3D",
            characterName = "Sports Car",
            multiViewSet = com.example.engine.MultiViewAnalyzedSet(
                views = mapOf(com.example.model.ViewAngleSlot.FRONT to carFront),
                primaryFront = carFront,
                aiProfile = carProfile
            ),
            style = BodyStyle.HEROIC,
            depthScale = 1.0f
        )
        assertEquals(com.example.model.SubjectType.VEHICLE, carResult.subjectType)
        assertEquals(false, carResult.isArticulatedRig)
        assertTrue(carResult.parts.containsKey(RigPartId.FULL_MESH_BODY))
        val carMesh = carResult.parts[RigPartId.FULL_MESH_BODY]!!
        var maxX = 0f; var maxY = 0f
        for (i in 0 until carMesh.vertexCount) {
            val ax = kotlin.math.abs(carMesh.positions[i * 3])
            val ay = carMesh.positions[i * 3 + 1]
            if (ax > maxX) maxX = ax
            if (ay > maxY) maxY = ay
        }
        assertTrue("Car mesh should remain wider than tall", maxX * 2f > maxY)
        assertTrue(MeshParsers.exportCharacterToGlb(carResult).size > 200)

        // 2. Multi-View 3-angle Visual Hull projects distinct Front (Red), Right (Blue), Back (Green) colors
        val redFront = makeSolidBoxAnalysis(64, 80, 16, 48, 10, 70, 0xFFFF1111.toInt())
        val blueRight = makeSolidBoxAnalysis(64, 80, 18, 46, 10, 70, 0xFF1111FF.toInt())
        val greenBack = makeSolidBoxAnalysis(64, 80, 16, 48, 10, 70, 0xFF11FF11.toInt())
        val hullMesh = com.example.engine.Universal3DReconstructor.buildMultiViewSurfaceMesh(
            views = mapOf(
                com.example.model.ViewAngleSlot.FRONT to redFront,
                com.example.model.ViewAngleSlot.RIGHT_SIDE to blueRight,
                com.example.model.ViewAngleSlot.BACK to greenBack
            ),
            profile = carProfile.copy(subjectType = com.example.model.SubjectType.OBJECT_PROP),
            depthScale = 1.0f,
            gridRes = 26,
            smoothPasses = 2
        )
        assertTrue(hullMesh.vertexCount > 100)
        var frontRedDom = 0; var backGreenDom = 0; var rightBlueDom = 0
        for (i in 0 until hullMesh.vertexCount) {
            val nz = hullMesh.normals[i * 3 + 2]
            val nx = hullMesh.normals[i * 3]
            val r = hullMesh.colors[i * 3]
            val g = hullMesh.colors[i * 3 + 1]
            val b = hullMesh.colors[i * 3 + 2]
            if (nz > 0.7f && r > g && r > b) frontRedDom++
            if (nz < -0.7f && g > r && g > b) backGreenDom++
            if (nx > 0.7f && b > r && b > g) rightBlueDom++
        }
        assertTrue("Front (+Z) faces must sample Front red view", frontRedDom > 10)
        assertTrue("Back (-Z) faces must sample Back green view", backGreenDom > 10)
        assertTrue("Right (+X) faces must sample Right Side blue view", rightBlueDom > 10)
    }

    @Test
    fun turnaround_sheet_splitter_and_object_showcase_moves_work() {
        val w = 180
        val h = 90
        val mask = BooleanArray(w * h)
        fun addPanel(x0: Int, x1: Int) {
            for (y in 12..78) {
                for (x in x0..x1) mask[y * w + x] = true
            }
        }
        addPanel(10, 46)
        addPanel(72, 108)
        addPanel(134, 170)

        val regions = com.example.engine.ImageAnalyzer.findTurnaroundRegions(mask, w, h)
        assertEquals(3, regions.size)
        assertTrue(regions[0][2] < regions[1][0])
        assertTrue(regions[1][2] < regions[2][0])

        val showcase = AnimationLibrary.filterForSubject(
            isArticulatedHumanoid = false,
            category = com.example.model.AnimationCategory.ALL,
            query = ""
        )
        assertEquals(AnimationLibrary.objectShowcaseMoves.size, showcase.size)
        showcase.forEach { anim ->
            val p0 = PoseEvaluator.evaluate(anim.id, 0.25f)
            assertTrue(p0.pelvisOffsetY.isFinite())
            assertTrue(p0.pelvisRotY.isFinite())
            assertTrue(p0.pelvisRotX.isFinite())
        }
    }

    @Test
    fun compact_boxy_mascot_keeps_unified_torso_and_bounded_depth() {
        val w = 80
        val h = 120
        val pixels = IntArray(w * h) { 0xFFFFE135.toInt() }
        val mask = BooleanArray(w * h)
        val depth = FloatArray(w * h)

        fun fillRect(x0: Int, x1: Int, y0: Int, y1: Int, color: Int, z: Float = 14f) {
            for (y in y0..y1) {
                for (x in x0..x1) {
                    if (x in 0 until w && y in 0 until h) {
                        mask[y * w + x] = true
                        pixels[y * w + x] = color
                        depth[y * w + x] = z
                    }
                }
            }
        }

        // Boxy square sponge head+torso (no narrow neck!)
        fillRect(20, 60, 10, 48, 0xFFFFE135.toInt(), 18f)
        fillRect(20, 60, 49, 65, 0xFF8B4513.toInt(), 18f)
        // Thin arms separated out to the sides
        fillRect(8, 17, 40, 62, 0xFFFFE135.toInt(), 3f)
        fillRect(63, 72, 40, 62, 0xFFFFE135.toInt(), 3f)
        // Thin legs + shoes
        fillRect(30, 34, 66, 100, 0xFFFFE135.toInt(), 2.5f)
        fillRect(46, 50, 66, 100, 0xFFFFE135.toInt(), 2.5f)
        fillRect(25, 36, 101, 109, 0xFF1A1A1A.toInt(), 4f)
        fillRect(44, 55, 101, 109, 0xFF1A1A1A.toInt(), 4f)

        val analysis = com.example.engine.AnalyzedImage(
            width = w,
            height = h,
            pixels = pixels,
            foregroundMask = mask,
            depthMap = depth,
            palette = CharacterPalette(0xFFFFE135.toInt(), 0, 0xFF8B4513.toInt(), 0xFF1A1A1A.toInt(), 0, 0, 0, 0, 0, 0),
            fgBoundingBox = floatArrayOf(8f / w, 10f / h, 72f / w, 109f / h),
            depthUnitIsPixelRadius = true
        )

        val mascot = com.example.engine.OnDevice3DGenerator.generate(
            engineId = "autorig_humanoid",
            engineName = "PhotoSculpt Rig 3D",
            characterName = "BoxMascot",
            analysis = analysis,
            style = BodyStyle.HEROIC,
            depthScale = 1.0f
        )

        assertTrue(mascot.isArticulatedRig)
        val torso = mascot.parts[RigPartId.TORSO]
        assertNotNull("Expected unified mascot TORSO mesh", torso)
        assertTrue("Expected no separate HEAD slice on neckless mascot", !mascot.parts.containsKey(RigPartId.HEAD))
        assertTrue("Expected no separate CHEST slice on neckless mascot", !mascot.parts.containsKey(RigPartId.CHEST))
        assertTrue("Expected no separate PELVIS slice on neckless mascot", !mascot.parts.containsKey(RigPartId.PELVIS))
        assertTrue("Expected articulated left arm", (mascot.parts[RigPartId.UPPER_ARM_L]?.vertexCount ?: 0) > 0)
        assertTrue("Expected articulated legs", (mascot.parts[RigPartId.THIGH_L]?.vertexCount ?: 0) > 0)

        var minZ = Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        var frontNormSum = 0f
        var frontVerts = 0
        for (i in 0 until torso!!.vertexCount) {
            val z = torso.positions[i * 3 + 2]
            if (z < minZ) minZ = z
            if (z > maxZ) maxZ = z
            if (z > 0.02f) {
                frontNormSum += torso.normals[i * 3 + 2]
                frontVerts++
            }
        }
        val zThickness = maxZ - minZ
        assertTrue("Mascot Z thickness must stay bounded ($zThickness)", zThickness in 0.12f..0.62f)
        assertTrue("Front vertices must face outward +Z", frontVerts > 0 && frontNormSum / frontVerts > 0.25f)
        assertTrue(MeshParsers.exportCharacterToGlb(mascot).size > 500)
    }
}
