package com.example.engine

import com.example.model.MeshData
import com.example.model.RiggedCharacter
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

object MeshParsers {

    /**
     * Parses a standard Wavefront .OBJ byte payload into normalized MeshData standing on Y=0..1.72.
     */
    fun parseObj(bytes: ByteArray, fallbackColor: Int = 0xFFB4C8DC.toInt()): MeshData? {
        val text = bytes.toString(Charsets.UTF_8)
        val rawVerts = ArrayList<Float>(4096)
        val rawColors = ArrayList<Float>(4096)
        val rawNormals = ArrayList<Float>(4096)

        val outPos = ArrayList<Float>(8192)
        val outNorm = ArrayList<Float>(8192)
        val outCol = ArrayList<Float>(8192)

        val defR = ((fallbackColor ushr 16) and 0xFF) / 255f
        val defG = ((fallbackColor ushr 8) and 0xFF) / 255f
        val defB = (fallbackColor and 0xFF) / 255f

        text.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val parts = trimmed.split(Regex("\\s+"))
            when (parts[0]) {
                "v" -> if (parts.size >= 4) {
                    rawVerts.add(parts[1].toFloatOrNull() ?: 0f)
                    rawVerts.add(parts[2].toFloatOrNull() ?: 0f)
                    rawVerts.add(parts[3].toFloatOrNull() ?: 0f)
                    if (parts.size >= 7) {
                        rawColors.add((parts[4].toFloatOrNull() ?: defR).coerceIn(0f, 1f))
                        rawColors.add((parts[5].toFloatOrNull() ?: defG).coerceIn(0f, 1f))
                        rawColors.add((parts[6].toFloatOrNull() ?: defB).coerceIn(0f, 1f))
                    } else {
                        rawColors.add(defR); rawColors.add(defG); rawColors.add(defB)
                    }
                }
                "vn" -> if (parts.size >= 4) {
                    rawNormals.add(parts[1].toFloatOrNull() ?: 0f)
                    rawNormals.add(parts[2].toFloatOrNull() ?: 1f)
                    rawNormals.add(parts[3].toFloatOrNull() ?: 0f)
                }
                "f" -> if (parts.size >= 4) {
                    val vCount = rawVerts.size / 3
                    val nCount = rawNormals.size / 3
                    val faceIndices = ArrayList<Int>(parts.size - 1)
                    val faceNorms = ArrayList<Int>(parts.size - 1)
                    for (i in 1 until parts.size) {
                        val tokens = parts[i].split("/")
                        val viRaw = tokens[0].toIntOrNull() ?: continue
                        val vi = if (viRaw > 0) viRaw - 1 else vCount + viRaw
                        if (vi !in 0 until vCount) continue
                        faceIndices.add(vi)

                        val niRaw = if (tokens.size >= 3) tokens[2].toIntOrNull() else null
                        val ni = when {
                            niRaw == null -> -1
                            niRaw > 0 -> niRaw - 1
                            else -> nCount + niRaw
                        }
                        faceNorms.add(if (ni in 0 until nCount) ni else -1)
                    }
                    // Fan-triangulate polygon
                    for (k in 1 until faceIndices.size - 1) {
                        val i0 = faceIndices[0]
                        val i1 = faceIndices[k]
                        val i2 = faceIndices[k + 1]
                        val x0 = rawVerts[i0 * 3]; val y0 = rawVerts[i0 * 3 + 1]; val z0 = rawVerts[i0 * 3 + 2]
                        val x1 = rawVerts[i1 * 3]; val y1 = rawVerts[i1 * 3 + 1]; val z1 = rawVerts[i1 * 3 + 2]
                        val x2 = rawVerts[i2 * 3]; val y2 = rawVerts[i2 * 3 + 1]; val z2 = rawVerts[i2 * 3 + 2]

                        val fn = computeFaceNormal(x0, y0, z0, x1, y1, z1, x2, y2, z2)
                        val tris = intArrayOf(i0, i1, i2)
                        val nTris = intArrayOf(faceNorms[0], faceNorms[k], faceNorms[k + 1])

                        for (m in 0..2) {
                            val idx = tris[m]
                            outPos.add(rawVerts[idx * 3])
                            outPos.add(rawVerts[idx * 3 + 1])
                            outPos.add(rawVerts[idx * 3 + 2])
                            outCol.add(rawColors[idx * 3])
                            outCol.add(rawColors[idx * 3 + 1])
                            outCol.add(rawColors[idx * 3 + 2])

                            val ni = nTris[m]
                            if (ni >= 0) {
                                outNorm.add(rawNormals[ni * 3])
                                outNorm.add(rawNormals[ni * 3 + 1])
                                outNorm.add(rawNormals[ni * 3 + 2])
                            } else {
                                outNorm.add(fn[0]); outNorm.add(fn[1]); outNorm.add(fn[2])
                            }
                        }
                    }
                }
            }
        }

        if (outPos.isEmpty()) return null
        return normalizeMeshStandingOnFloor(outPos.toFloatArray(), outNorm.toFloatArray(), outCol.toFloatArray())
    }

    /**
     * Parses a binary glTF 2.0 (.glb) file returned by TripoSR / Hunyuan3D / TRELLIS / Shap-E.
     */
    fun parseGlb(bytes: ByteArray, fallbackColor: Int = 0xFFB4C8DC.toInt()): MeshData? {
        if (bytes.size < 20) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        if (magic != 0x46546C67) return null // "glTF"
        buf.int // version
        buf.int // totalLength

        var jsonText: String? = null
        var binChunk: ByteArray? = null

        while (buf.remaining() >= 8) {
            val chunkLen = buf.int
            val chunkType = buf.int
            if (chunkLen < 0 || chunkLen > buf.remaining()) break
            val data = ByteArray(chunkLen)
            buf.get(data)
            when (chunkType) {
                0x4E4F534A -> jsonText = data.toString(Charsets.UTF_8) // JSON
                0x004E4942 -> binChunk = data // BIN
            }
        }

        val jsonStr = jsonText ?: return null
        val bin = binChunk ?: return null
        val root = JSONObject(jsonStr)
        val meshes = root.optJSONArray("meshes") ?: return null
        val accessors = root.optJSONArray("accessors") ?: return null
        val bufferViews = root.optJSONArray("bufferViews") ?: return null
        val materials = root.optJSONArray("materials")

        val outPos = ArrayList<Float>(8192)
        val outNorm = ArrayList<Float>(8192)
        val outCol = ArrayList<Float>(8192)

        val defR = ((fallbackColor ushr 16) and 0xFF) / 255f
        val defG = ((fallbackColor ushr 8) and 0xFF) / 255f
        val defB = (fallbackColor and 0xFF) / 255f

        val binBuf = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)

        for (mIdx in 0 until meshes.length()) {
            val prims = meshes.getJSONObject(mIdx).optJSONArray("primitives") ?: continue
            for (pIdx in 0 until prims.length()) {
                val prim = prims.getJSONObject(pIdx)
                val attrs = prim.optJSONObject("attributes") ?: continue
                val posAccIdx = attrs.optInt("POSITION", -1)
                if (posAccIdx < 0) continue

                val positions = readFloatVecAccessor(binBuf, accessors.getJSONObject(posAccIdx), bufferViews, 3)
                val normals = attrs.optInt("NORMAL", -1).takeIf { it >= 0 }?.let {
                    readFloatVecAccessor(binBuf, accessors.getJSONObject(it), bufferViews, 3)
                }
                val colors = attrs.optInt("COLOR_0", -1).takeIf { it >= 0 }?.let {
                    readColorAccessor(binBuf, accessors.getJSONObject(it), bufferViews)
                }

                // Check material baseColorFactor if no COLOR_0
                var matR = defR; var matG = defG; var matB = defB
                val matIdx = prim.optInt("material", -1)
                if (matIdx >= 0 && materials != null && matIdx < materials.length()) {
                    val pbr = materials.getJSONObject(matIdx).optJSONObject("pbrMetallicRoughness")
                    val bcf = pbr?.optJSONArray("baseColorFactor")
                    if (bcf != null && bcf.length() >= 3) {
                        matR = bcf.getDouble(0).toFloat()
                        matG = bcf.getDouble(1).toFloat()
                        matB = bcf.getDouble(2).toFloat()
                    }
                }

                val idxAccIdx = prim.optInt("indices", -1)
                val indices: IntArray = if (idxAccIdx >= 0) {
                    readIndexAccessor(binBuf, accessors.getJSONObject(idxAccIdx), bufferViews)
                } else {
                    IntArray(positions.size / 3) { it }
                }

                var t = 0
                while (t + 2 < indices.size) {
                    val i0 = indices[t]; val i1 = indices[t + 1]; val i2 = indices[t + 2]
                    t += 3
                    if (i0 * 3 + 2 >= positions.size || i1 * 3 + 2 >= positions.size || i2 * 3 + 2 >= positions.size) continue

                    val x0 = positions[i0 * 3]; val y0 = positions[i0 * 3 + 1]; val z0 = positions[i0 * 3 + 2]
                    val x1 = positions[i1 * 3]; val y1 = positions[i1 * 3 + 1]; val z1 = positions[i1 * 3 + 2]
                    val x2 = positions[i2 * 3]; val y2 = positions[i2 * 3 + 1]; val z2 = positions[i2 * 3 + 2]
                    val fn = computeFaceNormal(x0, y0, z0, x1, y1, z1, x2, y2, z2)

                    val tri = intArrayOf(i0, i1, i2)
                    for (vi in tri) {
                        outPos.add(positions[vi * 3]); outPos.add(positions[vi * 3 + 1]); outPos.add(positions[vi * 3 + 2])
                        if (normals != null && vi * 3 + 2 < normals.size) {
                            outNorm.add(normals[vi * 3]); outNorm.add(normals[vi * 3 + 1]); outNorm.add(normals[vi * 3 + 2])
                        } else {
                            outNorm.add(fn[0]); outNorm.add(fn[1]); outNorm.add(fn[2])
                        }
                        if (colors != null && vi * 3 + 2 < colors.size) {
                            outCol.add(colors[vi * 3]); outCol.add(colors[vi * 3 + 1]); outCol.add(colors[vi * 3 + 2])
                        } else {
                            outCol.add(matR); outCol.add(matG); outCol.add(matB)
                        }
                    }
                }
            }
        }

        if (outPos.isEmpty()) return null
        return normalizeMeshStandingOnFloor(outPos.toFloatArray(), outNorm.toFloatArray(), outCol.toFloatArray())
    }

    fun exportCharacterToGlb(character: RiggedCharacter): ByteArray {
        val ss = character.bodyStyle.shoulderScale
        val lt = character.bodyStyle.limbThickness
        val hipX = 0.115f * lt
        val shoulderX = 0.235f * ss

        fun worldOffset(partId: com.example.model.RigPartId): FloatArray = when (partId) {
            com.example.model.RigPartId.PELVIS -> floatArrayOf(0f, 0.77f, 0f)
            com.example.model.RigPartId.TORSO -> floatArrayOf(0f, 0.85f, 0f)
            com.example.model.RigPartId.CHEST -> floatArrayOf(0f, 1.05f, 0f)
            com.example.model.RigPartId.ACCESSORY_BACK -> floatArrayOf(0f, 1.05f, 0f)
            com.example.model.RigPartId.HEAD -> floatArrayOf(0f, 1.32f, 0f)
            com.example.model.RigPartId.UPPER_ARM_L -> floatArrayOf(shoulderX, 1.26f, 0f)
            com.example.model.RigPartId.FOREARM_L -> floatArrayOf(shoulderX, 1.01f, 0f)
            com.example.model.RigPartId.HAND_L -> floatArrayOf(shoulderX, 0.77f, 0f)
            com.example.model.RigPartId.UPPER_ARM_R -> floatArrayOf(-shoulderX, 1.26f, 0f)
            com.example.model.RigPartId.FOREARM_R -> floatArrayOf(-shoulderX, 1.01f, 0f)
            com.example.model.RigPartId.HAND_R -> floatArrayOf(-shoulderX, 0.77f, 0f)
            com.example.model.RigPartId.THIGH_L -> floatArrayOf(hipX, 0.73f, 0f)
            com.example.model.RigPartId.SHIN_L -> floatArrayOf(hipX, 0.39f, 0f)
            com.example.model.RigPartId.FOOT_L -> floatArrayOf(hipX, 0.05f, 0f)
            com.example.model.RigPartId.THIGH_R -> floatArrayOf(-hipX, 0.73f, 0f)
            com.example.model.RigPartId.SHIN_R -> floatArrayOf(-hipX, 0.39f, 0f)
            com.example.model.RigPartId.FOOT_R -> floatArrayOf(-hipX, 0.05f, 0f)
            com.example.model.RigPartId.FULL_MESH_BODY -> floatArrayOf(0f, 0f, 0f)
        }

        val validParts = character.parts.entries.filter { it.value.vertexCount > 0 }
        val binStream = java.io.ByteArrayOutputStream(65536)
        val bufferViewsJson = ArrayList<String>()
        val accessorsJson = ArrayList<String>()
        val meshesJson = ArrayList<String>()
        val nodesJson = ArrayList<String>()
        val nodeIndices = ArrayList<Int>()

        fun writeFloatArrayLE(arr: FloatArray): Int {
            val offset = binStream.size()
            val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            arr.forEach { bb.putFloat(it) }
            binStream.write(bb.array())
            return offset
        }

        validParts.forEachIndexed { idx, (partId, mesh) ->
            val vCount = mesh.vertexCount
            val posBytes = mesh.positions.size * 4
            val posOffset = writeFloatArrayLE(mesh.positions)
            val normOffset = writeFloatArrayLE(mesh.normals)
            val colOffset = writeFloatArrayLE(mesh.colors)

            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            var i = 0
            while (i + 2 < mesh.positions.size) {
                val x = mesh.positions[i]; val y = mesh.positions[i + 1]; val z = mesh.positions[i + 2]
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
                if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
                i += 3
            }

            val bvPosIdx = bufferViewsJson.size
            bufferViewsJson.add("""{"buffer":0,"byteOffset":$posOffset,"byteLength":$posBytes,"target":34962}""")
            val bvNormIdx = bufferViewsJson.size
            bufferViewsJson.add("""{"buffer":0,"byteOffset":$normOffset,"byteLength":$posBytes,"target":34962}""")
            val bvColIdx = bufferViewsJson.size
            bufferViewsJson.add("""{"buffer":0,"byteOffset":$colOffset,"byteLength":$posBytes,"target":34962}""")

            val accPosIdx = accessorsJson.size
            accessorsJson.add(
                """{"bufferView":$bvPosIdx,"componentType":5126,"count":$vCount,"type":"VEC3","min":[$minX,$minY,$minZ],"max":[$maxX,$maxY,$maxZ]}"""
            )
            val accNormIdx = accessorsJson.size
            accessorsJson.add(
                """{"bufferView":$bvNormIdx,"componentType":5126,"count":$vCount,"type":"VEC3"}"""
            )
            val accColIdx = accessorsJson.size
            accessorsJson.add(
                """{"bufferView":$bvColIdx,"componentType":5126,"count":$vCount,"type":"VEC3"}"""
            )

            meshesJson.add(
                """{"name":"${partId.name}","primitives":[{"attributes":{"POSITION":$accPosIdx,"NORMAL":$accNormIdx,"COLOR_0":$accColIdx},"material":0,"mode":4}]}"""
            )

            val tr = if (character.isArticulatedRig) worldOffset(partId) else floatArrayOf(0f, 0f, 0f)
            nodesJson.add(
                """{"name":"${partId.name}","mesh":$idx,"translation":[${tr[0]},${tr[1]},${tr[2]}]}"""
            )
            nodeIndices.add(idx)
        }

        // Pad BIN chunk to 4-byte boundary
        while (binStream.size() % 4 != 0) binStream.write(0)
        val binBytes = binStream.toByteArray()

        val jsonStr = buildString {
            append("""{"asset":{"version":"2.0","generator":"RigForge 3D"},""")
            append(""""scene":0,"scenes":[{"name":"Character","nodes":[${nodeIndices.joinToString(",")}]}],""")
            append(""""nodes":[${nodesJson.joinToString(",")}],""")
            append(""""meshes":[${meshesJson.joinToString(",")}],""")
            append(""""materials":[{"name":"VertexColorPBR","doubleSided":true,"pbrMetallicRoughness":{"baseColorFactor":[1,1,1,1],"metallicFactor":0.15,"roughnessFactor":0.65}}],""")
            append(""""accessors":[${accessorsJson.joinToString(",")}],""")
            append(""""bufferViews":[${bufferViewsJson.joinToString(",")}],""")
            append(""""buffers":[{"byteLength":${binBytes.size}}]}""")
        }

        val jsonRaw = jsonStr.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (jsonRaw.size % 4)) % 4
        val jsonChunkLen = jsonRaw.size + jsonPad
        val totalLen = 12 + 8 + jsonChunkLen + 8 + binBytes.size

        val out = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        // GLB Header
        out.putInt(0x46546C67) // "glTF"
        out.putInt(2)          // version 2
        out.putInt(totalLen)
        // JSON Chunk
        out.putInt(jsonChunkLen)
        out.putInt(0x4E4F534A) // "JSON"
        out.put(jsonRaw)
        repeat(jsonPad) { out.put(0x20.toByte()) } // space padding
        // BIN Chunk
        out.putInt(binBytes.size)
        out.putInt(0x004E4942) // "BIN\0"
        out.put(binBytes)
        return out.array()
    }

    fun exportCharacterToObj(character: RiggedCharacter): String {
        val sb = StringBuilder(32768)
        sb.append("# Exported by RigForge 3D (${character.engineName})\n")
        sb.append("# Vertices: ${character.totalVertices} | Triangles: ${character.totalTriangles}\n")
        var vertexOffset = 1
        character.parts.forEach { (partId, mesh) ->
            sb.append("o ${partId.name}\n")
            val vCount = mesh.vertexCount
            for (i in 0 until vCount) {
                val x = mesh.positions[i * 3]
                val y = mesh.positions[i * 3 + 1]
                val z = mesh.positions[i * 3 + 2]
                val r = mesh.colors[i * 3]
                val g = mesh.colors[i * 3 + 1]
                val b = mesh.colors[i * 3 + 2]
                sb.append("v %.4f %.4f %.4f %.3f %.3f %.3f\n".format(x, y, z, r, g, b))
            }
            for (i in 0 until vCount step 3) {
                if (i + 2 < vCount) {
                    val a = vertexOffset + i
                    val b = vertexOffset + i + 1
                    val c = vertexOffset + i + 2
                    sb.append("f $a $b $c\n")
                }
            }
            vertexOffset += vCount
        }
        return sb.toString()
    }

    private fun readFloatVecAccessor(
        bin: ByteBuffer,
        acc: JSONObject,
        bufferViews: org.json.JSONArray,
        components: Int
    ): FloatArray {
        val count = acc.getInt("count")
        val bv = bufferViews.getJSONObject(acc.getInt("bufferView"))
        val baseOffset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
        val stride = bv.optInt("byteStride", components * 4).coerceAtLeast(components * 4)
        val out = FloatArray(count * components)
        for (i in 0 until count) {
            val pos = baseOffset + i * stride
            if (pos + components * 4 > bin.limit()) break
            for (c in 0 until components) {
                out[i * components + c] = bin.getFloat(pos + c * 4)
            }
        }
        return out
    }

    private fun readColorAccessor(
        bin: ByteBuffer,
        acc: JSONObject,
        bufferViews: org.json.JSONArray
    ): FloatArray {
        val count = acc.getInt("count")
        val compType = acc.getInt("componentType")
        val type = acc.optString("type", "VEC3")
        val numComp = if (type == "VEC4") 4 else 3
        val bv = bufferViews.getJSONObject(acc.getInt("bufferView"))
        val baseOffset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
        val compBytes = when (compType) {
            5121 -> 1 // UNSIGNED_BYTE
            5123 -> 2 // UNSIGNED_SHORT
            else -> 4 // FLOAT
        }
        val stride = bv.optInt("byteStride", numComp * compBytes).coerceAtLeast(numComp * compBytes)
        val out = FloatArray(count * 3)
        for (i in 0 until count) {
            val pos = baseOffset + i * stride
            if (pos + numComp * compBytes > bin.limit()) break
            for (c in 0 until 3) {
                out[i * 3 + c] = when (compType) {
                    5121 -> (bin.get(pos + c).toInt() and 0xFF) / 255f
                    5123 -> (bin.getShort(pos + c * 2).toInt() and 0xFFFF) / 65535f
                    else -> bin.getFloat(pos + c * 4).coerceIn(0f, 1f)
                }
            }
        }
        return out
    }

    private fun readIndexAccessor(
        bin: ByteBuffer,
        acc: JSONObject,
        bufferViews: org.json.JSONArray
    ): IntArray {
        val count = acc.getInt("count")
        val compType = acc.getInt("componentType")
        val bv = bufferViews.getJSONObject(acc.getInt("bufferView"))
        val baseOffset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
        val out = IntArray(count)
        for (i in 0 until count) {
            out[i] = when (compType) {
                5121 -> bin.get(baseOffset + i).toInt() and 0xFF
                5123 -> bin.getShort(baseOffset + i * 2).toInt() and 0xFFFF
                else -> bin.getInt(baseOffset + i * 4)
            }
        }
        return out
    }

    private fun normalizeMeshStandingOnFloor(
        positions: FloatArray,
        normals: FloatArray,
        colors: FloatArray
    ): MeshData {
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        var i = 0
        while (i + 2 < positions.size) {
            val x = positions[i]; val y = positions[i + 1]; val z = positions[i + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
            i += 3
        }
        val cx = (minX + maxX) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val spanY = max(1e-4f, maxY - minY)
        val spanMax = max(spanY, max(maxX - minX, maxZ - minZ)).coerceAtLeast(1e-4f)
        val scale = 1.70f / spanMax

        val normPos = FloatArray(positions.size)
        i = 0
        while (i + 2 < positions.size) {
            normPos[i] = (positions[i] - cx) * scale
            normPos[i + 1] = (positions[i + 1] - minY) * scale
            normPos[i + 2] = (positions[i + 2] - cz) * scale
            i += 3
        }
        return MeshData(normPos, normals, colors)
    }

    private fun computeFaceNormal(
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float
    ): FloatArray {
        val ux = x2 - x1; val uy = y2 - y1; val uz = z2 - z1
        val vx = x3 - x1; val vy = y3 - y1; val vz = z3 - z1
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        nx /= len; ny /= len; nz /= len
        return floatArrayOf(nx, ny, nz)
    }
}
