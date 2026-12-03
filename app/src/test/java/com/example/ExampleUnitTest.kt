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
}
