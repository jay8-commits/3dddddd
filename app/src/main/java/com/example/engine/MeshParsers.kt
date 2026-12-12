package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import com.example.model.MeshData
import com.example.model.RigPartId
import com.example.model.RiggedCharacter
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

object MeshParsers {

    /**
     * Parses a standard Wavefront .OBJ byte payload into normalized MeshData standing on Y=0..1.70.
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
     * Parses a binary glTF 2.0 (.glb) file returned by TripoSR / Hunyuan3D / TRELLIS / InstantMesh / Shap-E.
     * Supports glTF node hierarchy transforms, COLOR_0 vertex colors, AND UV-mapped PBR baseColorTexture sampling!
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
        val bin = binChunk ?: ByteArray(0)
        val root = JSONObject(jsonStr)
        val meshes = root.optJSONArray("meshes") ?: return null
        val accessors = root.optJSONArray("accessors") ?: return null
        val bufferViews = root.optJSONArray("bufferViews") ?: return null
        val materials = root.optJSONArray("materials")
        val textures = root.optJSONArray("textures")
        val images = root.optJSONArray("images")
        val nodes = root.optJSONArray("nodes")
        val scenes = root.optJSONArray("scenes")

        val binBuf = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)

        // Decode embedded material textures if present (for UV-mapped models like Hunyuan3D / TRELLIS)
        val decodedImages = HashMap<Int, Bitmap>()
        if (images != null) {
            for (imgIdx in 0 until images.length()) {
                val imgObj = images.optJSONObject(imgIdx) ?: continue
                decodeGlbImage(imgObj, bufferViews, bin)?.let { decodedImages[imgIdx] = it }
            }
        }

        // Collect (meshIndex -> worldMatrix) pairs via scene/node hierarchy traversal
        val meshTransforms = ArrayList<Pair<Int, FloatArray>>()
        if (nodes != null && nodes.length() > 0) {
            val sceneIdx = root.optInt("scene", 0)
            val rootNodes = scenes?.optJSONObject(sceneIdx)?.optJSONArray("nodes")
            val visited = HashSet<Int>()

            fun traverse(nodeIdx: Int, parentMat: FloatArray) {
                if (!visited.add(nodeIdx) || nodeIdx !in 0 until nodes.length()) return
                val node = nodes.getJSONObject(nodeIdx)
                val local = readNodeMatrix(node)
                val world = mulMat4(parentMat, local)
                val meshIdx = node.optInt("mesh", -1)
                if (meshIdx in 0 until meshes.length()) {
                    meshTransforms.add(meshIdx to world)
                }
                val children = node.optJSONArray("children")
                if (children != null) {
                    for (c in 0 until children.length()) {
                        traverse(children.getInt(c), world)
                    }
                }
            }

            if (rootNodes != null && rootNodes.length() > 0) {
                for (i in 0 until rootNodes.length()) {
                    traverse(rootNodes.getInt(i), identityMat4())
                }
            } else {
                for (i in 0 until nodes.length()) {
                    val node = nodes.getJSONObject(i)
                    val mIdx = node.optInt("mesh", -1)
                    if (mIdx in 0 until meshes.length()) {
                        meshTransforms.add(mIdx to readNodeMatrix(node))
                    }
                }
            }
        }
        if (meshTransforms.isEmpty()) {
            for (mIdx in 0 until meshes.length()) {
                meshTransforms.add(mIdx to identityMat4())
            }
        }

        val outPos = ArrayList<Float>(8192)
        val outNorm = ArrayList<Float>(8192)
        val outCol = ArrayList<Float>(8192)

        val defR = ((fallbackColor ushr 16) and 0xFF) / 255f
        val defG = ((fallbackColor ushr 8) and 0xFF) / 255f
        val defB = (fallbackColor and 0xFF) / 255f

        try {
            for ((mIdx, mat4) in meshTransforms) {
                val prims = meshes.getJSONObject(mIdx).optJSONArray("primitives") ?: continue
                for (pIdx in 0 until prims.length()) {
                    val prim = prims.getJSONObject(pIdx)
                    val mode = prim.optInt("mode", 4)
                    if (mode != 4 && mode != 5) continue // TRIANGLES (4) or TRIANGLE_STRIP (5)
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
                    val texCoords = attrs.optInt("TEXCOORD_0", -1).takeIf { it >= 0 }?.let {
                        readFloatVecAccessor(binBuf, accessors.getJSONObject(it), bufferViews, 2)
                    }

                    var matR = defR; var matG = defG; var matB = defB
                    var texBmp: Bitmap? = null
                    val matIdx = prim.optInt("material", -1)
                    if (matIdx >= 0 && materials != null && matIdx < materials.length()) {
                        val pbr = materials.getJSONObject(matIdx).optJSONObject("pbrMetallicRoughness")
                        val bcf = pbr?.optJSONArray("baseColorFactor")
                        if (bcf != null && bcf.length() >= 3) {
                            matR = bcf.getDouble(0).toFloat()
                            matG = bcf.getDouble(1).toFloat()
                            matB = bcf.getDouble(2).toFloat()
                        } else if (texCoords != null) {
                            matR = 1f; matG = 1f; matB = 1f
                        }
                        val bct = pbr?.optJSONObject("baseColorTexture")
                        if (bct != null && textures != null) {
                            val texIdx = bct.optInt("index", -1)
                            if (texIdx in 0 until textures.length()) {
                                val srcIdx = textures.getJSONObject(texIdx).optInt("source", -1)
                                texBmp = decodedImages[srcIdx]
                            }
                        }
                    }

                    val idxAccIdx = prim.optInt("indices", -1)
                    val rawIndices: IntArray = if (idxAccIdx >= 0) {
                        readIndexAccessor(binBuf, accessors.getJSONObject(idxAccIdx), bufferViews)
                    } else {
                        IntArray(positions.size / 3) { it }
                    }

                    val indices = if (mode == 5 && rawIndices.size >= 3) {
                        // Convert TRIANGLE_STRIP -> TRIANGLES
                        val list = IntArray((rawIndices.size - 2) * 3)
                        for (s in 0 until rawIndices.size - 2) {
                            if (s % 2 == 0) {
                                list[s * 3] = rawIndices[s]
                                list[s * 3 + 1] = rawIndices[s + 1]
                                list[s * 3 + 2] = rawIndices[s + 2]
                            } else {
                                list[s * 3] = rawIndices[s + 1]
                                list[s * 3 + 1] = rawIndices[s]
                                list[s * 3 + 2] = rawIndices[s + 2]
                            }
                        }
                        list
                    } else {
                        rawIndices
                    }

                    var t = 0
                    while (t + 2 < indices.size) {
                        val i0 = indices[t]; val i1 = indices[t + 1]; val i2 = indices[t + 2]
                        t += 3
                        if (i0 * 3 + 2 >= positions.size || i1 * 3 + 2 >= positions.size || i2 * 3 + 2 >= positions.size) continue

                        val p0 = transformPos(mat4, positions[i0 * 3], positions[i0 * 3 + 1], positions[i0 * 3 + 2])
                        val p1 = transformPos(mat4, positions[i1 * 3], positions[i1 * 3 + 1], positions[i1 * 3 + 2])
                        val p2 = transformPos(mat4, positions[i2 * 3], positions[i2 * 3 + 1], positions[i2 * 3 + 2])
                        val fn = computeFaceNormal(p0[0], p0[1], p0[2], p1[0], p1[1], p1[2], p2[0], p2[1], p2[2])

                        val triPts = arrayOf(p0, p1, p2)
                        val triIdx = intArrayOf(i0, i1, i2)
                        for (k in 0..2) {
                            val vi = triIdx[k]
                            val wp = triPts[k]
                            outPos.add(wp[0]); outPos.add(wp[1]); outPos.add(wp[2])

                            if (normals != null && vi * 3 + 2 < normals.size) {
                                val wn = transformNorm(mat4, normals[vi * 3], normals[vi * 3 + 1], normals[vi * 3 + 2])
                                outNorm.add(wn[0]); outNorm.add(wn[1]); outNorm.add(wn[2])
                            } else {
                                outNorm.add(fn[0]); outNorm.add(fn[1]); outNorm.add(fn[2])
                            }

                            if (colors != null && vi * 3 + 2 < colors.size) {
                                outCol.add(colors[vi * 3]); outCol.add(colors[vi * 3 + 1]); outCol.add(colors[vi * 3 + 2])
                            } else if (texBmp != null && texCoords != null && vi * 2 + 1 < texCoords.size) {
                                val u = ((texCoords[vi * 2] % 1f) + 1f) % 1f
                                val v = ((texCoords[vi * 2 + 1] % 1f) + 1f) % 1f
                                val tx = (u * (texBmp.width - 1)).toInt().coerceIn(0, texBmp.width - 1)
                                val ty = (v * (texBmp.height - 1)).toInt().coerceIn(0, texBmp.height - 1)
                                val px = texBmp.getPixel(tx, ty)
                                outCol.add((Color.red(px) / 255f) * matR)
                                outCol.add((Color.green(px) / 255f) * matG)
                                outCol.add((Color.blue(px) / 255f) * matB)
                            } else {
                                outCol.add(matR); outCol.add(matG); outCol.add(matB)
                            }
                        }
                    }
                }
            }
        } finally {
            decodedImages.values.forEach { bmp ->
                try {
                    if (!bmp.isRecycled) bmp.recycle()
                } catch (_: Exception) { }
            }
        }

        if (outPos.isEmpty()) return null
        return normalizeMeshStandingOnFloor(outPos.toFloatArray(), outNorm.toFloatArray(), outCol.toFloatArray())
    }

    private fun decodeGlbImage(imgObj: JSONObject, bufferViews: JSONArray, bin: ByteArray): Bitmap? {
        return try {
            val bvIdx = imgObj.optInt("bufferView", -1)
            val imgBytes = if (bvIdx in 0 until bufferViews.length()) {
                val bv = bufferViews.getJSONObject(bvIdx)
                val off = bv.optInt("byteOffset", 0)
                val len = bv.optInt("byteLength", 0)
                if (off >= 0 && len > 0 && off + len <= bin.size) {
                    bin.copyOfRange(off, off + len)
                } else null
            } else {
                val uri = imgObj.optString("uri", "")
                if (uri.startsWith("data:image") && uri.contains("base64,")) {
                    val b64 = uri.substringAfter("base64,")
                    Base64.decode(b64, Base64.DEFAULT)
                } else null
            } ?: return null

            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size, opts)
        } catch (_: Throwable) {
            null
        }
    }

    fun exportCharacterToGlb(character: RiggedCharacter): ByteArray {
        val ss = character.bodyStyle.shoulderScale
        val lt = character.bodyStyle.limbThickness
        val hipX = 0.115f * lt
        val shoulderX = 0.235f * ss

        fun safe(v: Float): Float = if (v.isFinite()) v else 0f

        fun worldOffset(partId: RigPartId): FloatArray =
            character.partPivots[partId] ?: when (partId) {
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

        val parentMap = mapOf(
            RigPartId.TORSO to RigPartId.PELVIS,
            RigPartId.CHEST to RigPartId.TORSO,
            RigPartId.ACCESSORY_BACK to RigPartId.CHEST,
            RigPartId.HEAD to RigPartId.CHEST,
            RigPartId.UPPER_ARM_L to RigPartId.CHEST,
            RigPartId.FOREARM_L to RigPartId.UPPER_ARM_L,
            RigPartId.HAND_L to RigPartId.FOREARM_L,
            RigPartId.UPPER_ARM_R to RigPartId.CHEST,
            RigPartId.FOREARM_R to RigPartId.UPPER_ARM_R,
            RigPartId.HAND_R to RigPartId.FOREARM_R,
            RigPartId.THIGH_L to RigPartId.PELVIS,
            RigPartId.SHIN_L to RigPartId.THIGH_L,
            RigPartId.FOOT_L to RigPartId.SHIN_L,
            RigPartId.THIGH_R to RigPartId.PELVIS,
            RigPartId.SHIN_R to RigPartId.THIGH_R,
            RigPartId.FOOT_R to RigPartId.SHIN_R
        )

        val validParts = character.parts.entries.filter { it.value.vertexCount > 0 }
        val partToNodeIdx = validParts.mapIndexed { idx, entry -> entry.key to idx }.toMap()
        val childrenOf = HashMap<Int, MutableList<Int>>()
        val rootNodeIndices = ArrayList<Int>()

        validParts.forEachIndexed { idx, (partId, _) ->
            val parentPart = if (character.isArticulatedRig) parentMap[partId] else null
            val parentIdx = if (parentPart != null) partToNodeIdx[parentPart] else null
            if (parentIdx != null) {
                childrenOf.getOrPut(parentIdx) { ArrayList() }.add(idx)
            } else {
                rootNodeIndices.add(idx)
            }
        }

        val binStream = java.io.ByteArrayOutputStream(65536)
        val bufferViewsJson = ArrayList<String>()
        val accessorsJson = ArrayList<String>()
        val meshesJson = ArrayList<String>()
        val nodesJson = ArrayList<String>()

        fun writeFloatArrayLE(arr: FloatArray): Int {
            val offset = binStream.size()
            val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            arr.forEach { bb.putFloat(safe(it)) }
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
                val x = safe(mesh.positions[i]); val y = safe(mesh.positions[i + 1]); val z = safe(mesh.positions[i + 2])
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
                if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
                i += 3
            }
            if (minX > maxX) {
                minX = 0f; minY = 0f; minZ = 0f; maxX = 0f; maxY = 0f; maxZ = 0f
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

            val tr = if (character.isArticulatedRig) {
                val myW = worldOffset(partId)
                val parentPart = parentMap[partId]
                if (parentPart != null && partToNodeIdx.containsKey(parentPart)) {
                    val pW = worldOffset(parentPart)
                    floatArrayOf(safe(myW[0] - pW[0]), safe(myW[1] - pW[1]), safe(myW[2] - pW[2]))
                } else {
                    floatArrayOf(safe(myW[0]), safe(myW[1]), safe(myW[2]))
                }
            } else {
                floatArrayOf(0f, 0f, 0f)
            }

            val childList = childrenOf[idx]
            val childField = if (!childList.isNullOrEmpty()) ""","children":[${childList.joinToString(",")}]""" else ""
            nodesJson.add(
                """{"name":"${partId.name}","mesh":$idx,"translation":[${tr[0]},${tr[1]},${tr[2]}]$childField}"""
            )
        }

        while (binStream.size() % 4 != 0) binStream.write(0)
        val binBytes = binStream.toByteArray()

        val jsonStr = buildString {
            append("""{"asset":{"version":"2.0","generator":"RigForge 3D"},""")
            append(""""scene":0,"scenes":[{"name":"Character","nodes":[${rootNodeIndices.joinToString(",")}]}],""")
            append(""""nodes":[${nodesJson.joinToString(",")}],""")
            append(""""meshes":[${meshesJson.joinToString(",")}],""")
            append(""""materials":[{"name":"VertexColorPBR","doubleSided":true,"pbrMetallicRoughness":{"baseColorFactor":[1,1,1,1],"metallicFactor":0.12,"roughnessFactor":0.62}}],""")
            append(""""accessors":[${accessorsJson.joinToString(",")}],""")
            append(""""bufferViews":[${bufferViewsJson.joinToString(",")}],""")
            append(""""buffers":[{"byteLength":${binBytes.size}}]}""")
        }

        val jsonRaw = jsonStr.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (jsonRaw.size % 4)) % 4
        val jsonChunkLen = jsonRaw.size + jsonPad
        val totalLen = 12 + 8 + jsonChunkLen + 8 + binBytes.size

        val out = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67) // "glTF"
        out.putInt(2)
        out.putInt(totalLen)
        out.putInt(jsonChunkLen)
        out.putInt(0x4E4F534A) // "JSON"
        out.put(jsonRaw)
        repeat(jsonPad) { out.put(0x20.toByte()) }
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

    private fun readNodeMatrix(node: JSONObject): FloatArray {
        val mArr = node.optJSONArray("matrix")
        if (mArr != null && mArr.length() == 16) {
            return FloatArray(16) { mArr.getDouble(it).toFloat() }
        }
        val tArr = node.optJSONArray("translation")
        val rArr = node.optJSONArray("rotation")
        val sArr = node.optJSONArray("scale")

        val tx = if (tArr != null && tArr.length() >= 3) tArr.getDouble(0).toFloat() else 0f
        val ty = if (tArr != null && tArr.length() >= 3) tArr.getDouble(1).toFloat() else 0f
        val tz = if (tArr != null && tArr.length() >= 3) tArr.getDouble(2).toFloat() else 0f

        val qx = if (rArr != null && rArr.length() >= 4) rArr.getDouble(0).toFloat() else 0f
        val qy = if (rArr != null && rArr.length() >= 4) rArr.getDouble(1).toFloat() else 0f
        val qz = if (rArr != null && rArr.length() >= 4) rArr.getDouble(2).toFloat() else 0f
        val qw = if (rArr != null && rArr.length() >= 4) rArr.getDouble(3).toFloat() else 1f

        val sx = if (sArr != null && sArr.length() >= 3) sArr.getDouble(0).toFloat() else 1f
        val sy = if (sArr != null && sArr.length() >= 3) sArr.getDouble(1).toFloat() else 1f
        val sz = if (sArr != null && sArr.length() >= 3) sArr.getDouble(2).toFloat() else 1f

        val x2 = qx + qx; val y2 = qy + qy; val z2 = qz + qz
        val xx = qx * x2; val xy = qx * y2; val xz = qx * z2
        val yy = qy * y2; val yz = qy * z2; val zz = qz * z2
        val wx = qw * x2; val wy = qw * y2; val wz = qw * z2

        return floatArrayOf(
            (1f - (yy + zz)) * sx, (xy + wz) * sx, (xz - wy) * sx, 0f,
            (xy - wz) * sy, (1f - (xx + zz)) * sy, (yz + wx) * sy, 0f,
            (xz + wy) * sz, (yz - wx) * sz, (1f - (xx + yy)) * sz, 0f,
            tx, ty, tz, 1f
        )
    }

    private fun identityMat4(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f
    )

    private fun mulMat4(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (col in 0..3) {
            for (row in 0..3) {
                var sum = 0f
                for (k in 0..3) {
                    sum += a[k * 4 + row] * b[col * 4 + k]
                }
                out[col * 4 + row] = sum
            }
        }
        return out
    }

    private fun transformPos(m: FloatArray, x: Float, y: Float, z: Float): FloatArray = floatArrayOf(
        m[0] * x + m[4] * y + m[8] * z + m[12],
        m[1] * x + m[5] * y + m[9] * z + m[13],
        m[2] * x + m[6] * y + m[10] * z + m[14]
    )

    private fun transformNorm(m: FloatArray, nx: Float, ny: Float, nz: Float): FloatArray {
        var tx = m[0] * nx + m[4] * ny + m[8] * nz
        var ty = m[1] * nx + m[5] * ny + m[9] * nz
        var tz = m[2] * nx + m[6] * ny + m[10] * nz
        val len = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-6f)
        tx /= len; ty /= len; tz /= len
        return floatArrayOf(tx, ty, tz)
    }

    private fun readFloatVecAccessor(
        bin: ByteBuffer,
        acc: JSONObject,
        bufferViews: JSONArray,
        components: Int
    ): FloatArray {
        val count = acc.getInt("count")
        val compType = acc.optInt("componentType", 5126)
        val normalized = acc.optBoolean("normalized", false)
        val bvIdx = acc.optInt("bufferView", -1)
        if (bvIdx < 0) return FloatArray(count * components)
        val bv = bufferViews.getJSONObject(bvIdx)
        val baseOffset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
        val compBytes = when (compType) {
            5120, 5121 -> 1
            5122, 5123 -> 2
            else -> 4
        }
        val stride = bv.optInt("byteStride", components * compBytes).coerceAtLeast(components * compBytes)
        val out = FloatArray(count * components)
        for (i in 0 until count) {
            val pos = baseOffset + i * stride
            if (pos + components * compBytes > bin.limit()) break
            for (c in 0 until components) {
                val p = pos + c * compBytes
                out[i * components + c] = when (compType) {
                    5121 -> {
                        val v = (bin.get(p).toInt() and 0xFF).toFloat()
                        if (normalized) v / 255f else v
                    }
                    5123 -> {
                        val v = (bin.getShort(p).toInt() and 0xFFFF).toFloat()
                        if (normalized) v / 65535f else v
                    }
                    5122 -> {
                        val v = bin.getShort(p).toFloat()
                        if (normalized) max(-1f, v / 32767f) else v
                    }
                    else -> bin.getFloat(p)
                }
            }
        }
        return out
    }

    private fun readColorAccessor(
        bin: ByteBuffer,
        acc: JSONObject,
        bufferViews: JSONArray
    ): FloatArray {
        val count = acc.getInt("count")
        val compType = acc.getInt("componentType")
        val type = acc.optString("type", "VEC3")
        val numComp = if (type == "VEC4") 4 else 3
        val bvIdx = acc.optInt("bufferView", -1)
        if (bvIdx < 0) return FloatArray(count * 3) { 1f }
        val bv = bufferViews.getJSONObject(bvIdx)
        val baseOffset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
        val compBytes = when (compType) {
            5121 -> 1
            5123 -> 2
            else -> 4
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
        bufferViews: JSONArray
    ): IntArray {
        val count = acc.getInt("count")
        val compType = acc.getInt("componentType")
        val bv = bufferViews.getJSONObject(acc.getInt("bufferView"))
        val baseOffset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
        val compBytes = when (compType) {
            5121 -> 1
            5123 -> 2
            else -> 4
        }
        val stride = bv.optInt("byteStride", compBytes).coerceAtLeast(compBytes)
        val out = IntArray(count)
        for (i in 0 until count) {
            val pos = baseOffset + i * stride
            if (pos + compBytes > bin.limit()) break
            out[i] = when (compType) {
                5121 -> bin.get(pos).toInt() and 0xFF
                5123 -> bin.getShort(pos).toInt() and 0xFFFF
                else -> bin.getInt(pos)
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
