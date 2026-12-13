package com.example.renderer

import android.opengl.GLES20
import android.opengl.Matrix
import com.example.model.AnimationLibrary
import com.example.model.CameraPreset
import com.example.model.MeshData
import com.example.model.RigPartId
import com.example.model.RiggedCharacter
import com.example.model.StageBackdrop
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class GlCharacterRenderer {

    private class PartBuffers(
        val posBuf: FloatBuffer,
        val normBuf: FloatBuffer,
        val colBuf: FloatBuffer,
        val vertexCount: Int
    )

    private var program = 0
    private var bgProgram = 0

    private var aPos = 0
    private var aNorm = 0
    private var aCol = 0
    private var uMvp = 0
    private var uModel = 0
    private var uRimColor = 0
    private var uUnlit = 0

    private var bgAPos = 0
    private var bgACol = 0

    private var cachedCharId: String? = null
    private val partBuffers = mutableMapOf<RigPartId, PartBuffers>()

    private var gridPosBuf: FloatBuffer? = null
    private var gridColBuf: FloatBuffer? = null
    private var gridVertCount = 0

    private var shadowPosBuf: FloatBuffer? = null
    private var shadowColBuf: FloatBuffer? = null
    private var shadowVertCount = 0

    private var bgPosBuf: FloatBuffer? = null
    private var bgColBuf: FloatBuffer? = null
    private val bgColArr = FloatArray(24)

    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val tmpMatrix = FloatArray(16)

    // Interactive state updated from ViewModel/UI
    @Volatile var character: RiggedCharacter? = null
    @Volatile var activeAnimationId: String = "dance_hiphop"
    @Volatile var comboSequenceIds: List<String> = emptyList()
    @Volatile var isPlaying: Boolean = true
    @Volatile var playbackSpeed: Float = 1.0f
    @Volatile var showWireframe: Boolean = false
    @Volatile var backdrop: StageBackdrop = StageBackdrop.OBSIDIAN_GRID
    @Volatile var autoOrbit: Boolean = false

    @Volatile var cameraYawDeg: Float = 28f
    @Volatile var cameraPitchDeg: Float = 14f
    @Volatile var cameraDistance: Float = 3.35f
    private var unifiedCenterY: Float = 0.72f

    private var lastNanoTime = System.nanoTime()
    private var accumulatedAnimTimeSec = 0f

    fun applyCameraPreset(preset: CameraPreset) {
        cameraYawDeg = preset.yawDeg
        cameraPitchDeg = preset.pitchDeg
        cameraDistance = preset.distance
        autoOrbit = (preset == CameraPreset.TURNTABLE_AUTO)
    }

    fun initGl() {
        program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPos = GLES20.glGetAttribLocation(program, "aPosition")
        aNorm = GLES20.glGetAttribLocation(program, "aNormal")
        aCol = GLES20.glGetAttribLocation(program, "aColor")
        uMvp = GLES20.glGetUniformLocation(program, "uMvpMatrix")
        uModel = GLES20.glGetUniformLocation(program, "uModelMatrix")
        uRimColor = GLES20.glGetUniformLocation(program, "uRimColor")
        uUnlit = GLES20.glGetUniformLocation(program, "uUnlit")

        bgProgram = buildProgram(BG_VERTEX_SHADER, BG_FRAGMENT_SHADER)
        bgAPos = GLES20.glGetAttribLocation(bgProgram, "aPosition")
        bgACol = GLES20.glGetAttribLocation(bgProgram, "aColor")

        buildStageGeometry()
        bgPosBuf = toFloatBuffer(
            floatArrayOf(
                -1f, -1f, 1f, -1f, 1f, 1f,
                -1f, -1f, 1f, 1f, -1f, 1f
            )
        )
        bgColBuf = toFloatBuffer(bgColArr)
        cachedCharId = null
        partBuffers.clear()

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
    }

    fun resize(width: Int, height: Int) {
        val h = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, width, h)
        val aspect = width.toFloat() / h.toFloat()
        Matrix.perspectiveM(projMatrix, 0, 42f, aspect, 0.1f, 30f)
    }

    fun drawLiveFrame() {
        val now = System.nanoTime()
        val dt = ((now - lastNanoTime) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastNanoTime = now

        if (isPlaying) {
            accumulatedAnimTimeSec += dt * playbackSpeed
        }
        val orbitOffset = if (autoOrbit && isPlaying) accumulatedAnimTimeSec * 28f else 0f

        val (animId, tNorm) = resolveAnimationAndPhase(accumulatedAnimTimeSec)
        drawFrameInternal(
            character = character,
            animationId = animId,
            tNorm = tNorm,
            yawDeg = cameraYawDeg + orbitOffset,
            pitchDeg = cameraPitchDeg,
            distance = cameraDistance,
            backdrop = backdrop,
            wireframe = showWireframe
        )
    }

    fun drawExportFrame(
        exportCharacter: RiggedCharacter,
        sequenceIds: List<String>,
        fallbackAnimId: String,
        elapsedSec: Float,
        backdrop: StageBackdrop,
        yawDeg: Float,
        pitchDeg: Float,
        distance: Float,
        autoOrbitExport: Boolean,
        wireframe: Boolean
    ) {
        val effectiveIds = if (sequenceIds.isNotEmpty()) sequenceIds else listOf(fallbackAnimId)
        val (animId, tNorm) = resolveSequencePhase(effectiveIds, elapsedSec)
        val orbitYaw = if (autoOrbitExport) yawDeg + elapsedSec * 36f else yawDeg
        drawFrameInternal(
            character = exportCharacter,
            animationId = animId,
            tNorm = tNorm,
            yawDeg = orbitYaw,
            pitchDeg = pitchDeg,
            distance = distance,
            backdrop = backdrop,
            wireframe = wireframe
        )
    }

    private fun resolveAnimationAndPhase(timeSec: Float): Pair<String, Float> {
        val seq = comboSequenceIds
        return if (seq.isNotEmpty()) {
            resolveSequencePhase(seq, timeSec)
        } else {
            val anim = AnimationLibrary.findById(activeAnimationId)
            val dur = anim.durationSec.coerceAtLeast(0.5f)
            anim.id to ((timeSec % dur) / dur)
        }
    }

    private fun resolveSequencePhase(seq: List<String>, timeSec: Float): Pair<String, Float> {
        val anims = seq.map { AnimationLibrary.findById(it) }
        val totalDur = anims.sumOf { it.durationSec.toDouble() }.toFloat().coerceAtLeast(0.5f)
        var cursor = timeSec % totalDur
        for (a in anims) {
            val d = a.durationSec.coerceAtLeast(0.5f)
            if (cursor <= d) {
                return a.id to (cursor / d)
            }
            cursor -= d
        }
        val last = anims.last()
        return last.id to 0f
    }

    private fun drawFrameInternal(
        character: RiggedCharacter?,
        animationId: String,
        tNorm: Float,
        yawDeg: Float,
        pitchDeg: Float,
        distance: Float,
        backdrop: StageBackdrop,
        wireframe: Boolean
    ) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        drawBackdropQuad(backdrop)

        val ch = character
        val yawRad = Math.toRadians(yawDeg.toDouble()).toFloat()
        val pitchRad = Math.toRadians(pitchDeg.coerceIn(-35f, 70f).toDouble()).toFloat()
        val targetY = if (ch != null && !ch.isArticulatedRig) unifiedCenterY.coerceIn(0.32f, 0.90f) else 0.88f
        val eyeX = distance * cos(pitchRad) * sin(yawRad)
        val eyeY = targetY + distance * sin(pitchRad)
        val eyeZ = distance * cos(pitchRad) * cos(yawRad)

        Matrix.setLookAtM(viewMatrix, 0, eyeX, eyeY, eyeZ, 0f, targetY, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        GLES20.glUseProgram(program)
        val rim = backdrop.gridColorRgb
        GLES20.glUniform3f(uRimColor, rim[0], rim[1], rim[2])

        if (backdrop.showGrid) {
            drawStageGrid(backdrop)
        }

        if (ch == null) return
        ensureCharacterBuffers(ch)

        val pose = PoseEvaluator.evaluate(animationId, tNorm)
        drawDropShadow(pose.pelvisOffsetX, pose.pelvisOffsetY, pose.pelvisOffsetZ)

        GLES20.glUniform1f(uUnlit, 0f)
        if (ch.isArticulatedRig) {
            drawArticulatedSkeleton(ch, pose, wireframe)
        } else {
            drawUnifiedMesh(ch, pose, wireframe)
        }
    }

    private fun drawBackdropQuad(backdrop: StageBackdrop) {
        val posBuf = bgPosBuf ?: return
        val colBuf = bgColBuf ?: return
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(bgProgram)

        val b = backdrop.bgBottomRgb
        val t = backdrop.bgTopRgb
        // 6 vertices * 4 floats (RGBA)
        bgColArr[0] = b[0]; bgColArr[1] = b[1]; bgColArr[2] = b[2]; bgColArr[3] = 1f
        bgColArr[4] = b[0]; bgColArr[5] = b[1]; bgColArr[6] = b[2]; bgColArr[7] = 1f
        bgColArr[8] = t[0]; bgColArr[9] = t[1]; bgColArr[10] = t[2]; bgColArr[11] = 1f
        bgColArr[12] = b[0]; bgColArr[13] = b[1]; bgColArr[14] = b[2]; bgColArr[15] = 1f
        bgColArr[16] = t[0]; bgColArr[17] = t[1]; bgColArr[18] = t[2]; bgColArr[19] = 1f
        bgColArr[20] = t[0]; bgColArr[21] = t[1]; bgColArr[22] = t[2]; bgColArr[23] = 1f
        colBuf.position(0)
        colBuf.put(bgColArr)
        colBuf.position(0)

        GLES20.glEnableVertexAttribArray(bgAPos)
        GLES20.glVertexAttribPointer(bgAPos, 2, GLES20.GL_FLOAT, false, 0, posBuf)
        GLES20.glEnableVertexAttribArray(bgACol)
        GLES20.glVertexAttribPointer(bgACol, 4, GLES20.GL_FLOAT, false, 0, colBuf)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(bgAPos)
        GLES20.glDisableVertexAttribArray(bgACol)

        GLES20.glDepthMask(true)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun drawStageGrid(backdrop: StageBackdrop) {
        val gPos = gridPosBuf ?: return
        val gCol = gridColBuf ?: return

        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMatrix, 0)
        GLES20.glUniform1f(uUnlit, 1f)

        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, gPos)
        GLES20.glEnableVertexAttribArray(aNorm)
        GLES20.glVertexAttribPointer(aNorm, 3, GLES20.GL_FLOAT, false, 0, gCol) // unused when unlit=1
        GLES20.glEnableVertexAttribArray(aCol)
        GLES20.glVertexAttribPointer(aCol, 3, GLES20.GL_FLOAT, false, 0, gCol)

        GLES20.glLineWidth(2f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridVertCount)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNorm)
        GLES20.glDisableVertexAttribArray(aCol)
    }

    private fun drawDropShadow(ox: Float, oy: Float, oz: Float) {
        val sPos = shadowPosBuf ?: return
        val sCol = shadowColBuf ?: return
        val scale = (1f - oy * 0.65f).coerceIn(0.45f, 1.15f)
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, ox, 0.004f, oz)
        Matrix.scaleM(modelMatrix, 0, scale, 1f, scale)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(uModel, 1, false, modelMatrix, 0)
        GLES20.glUniform1f(uUnlit, 1f)

        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, sPos)
        GLES20.glEnableVertexAttribArray(aNorm)
        GLES20.glVertexAttribPointer(aNorm, 3, GLES20.GL_FLOAT, false, 0, sCol)
        GLES20.glEnableVertexAttribArray(aCol)
        GLES20.glVertexAttribPointer(aCol, 3, GLES20.GL_FLOAT, false, 0, sCol)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, shadowVertCount)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNorm)
        GLES20.glDisableVertexAttribArray(aCol)
    }

    private fun drawUnifiedMesh(ch: RiggedCharacter, pose: SkeletonPose, wireframe: Boolean) {
        val pivotY = unifiedCenterY.coerceIn(0.18f, 1.0f)
        val root = FloatArray(16)
        Matrix.setIdentityM(root, 0)
        Matrix.translateM(root, 0, pose.pelvisOffsetX, pose.pelvisOffsetY.coerceAtLeast(-0.15f), pose.pelvisOffsetZ)
        val squashY = (1f + pose.pelvisOffsetY * 0.14f).coerceIn(0.90f, 1.12f)
        val squashXZ = 1f / kotlin.math.sqrt(squashY)
        Matrix.translateM(root, 0, 0f, pivotY, 0f)
        applyEuler(root, pose.pelvisRotX + pose.spineRotX * 0.5f, pose.pelvisRotY + pose.chestRotY * 0.4f, pose.pelvisRotZ + pose.spineRotZ * 0.5f)
        Matrix.scaleM(root, 0, squashXZ, squashY, squashXZ)
        Matrix.translateM(root, 0, 0f, -pivotY, 0f)
        drawPart(RigPartId.FULL_MESH_BODY, root, wireframe)
    }

    private fun drawArticulatedSkeleton(ch: RiggedCharacter, pose: SkeletonPose, wireframe: Boolean) {
        val ss = ch.bodyStyle.shoulderScale
        val lt = ch.bodyStyle.limbThickness
        val hipX = 0.115f * lt
        val shoulderX = 0.235f * ss

        fun pivot(id: RigPartId): FloatArray = ch.partPivots[id] ?: when (id) {
            RigPartId.PELVIS -> floatArrayOf(0f, 0.77f, 0f)
            RigPartId.TORSO -> floatArrayOf(0f, 0.85f, 0f)
            RigPartId.CHEST, RigPartId.ACCESSORY_BACK -> floatArrayOf(0f, 1.05f, 0f)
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

        val pPelvis = pivot(RigPartId.PELVIS)
        val pTorso = pivot(RigPartId.TORSO)
        val pChest = pivot(RigPartId.CHEST)
        val pHead = pivot(RigPartId.HEAD)
        val pArmL = pivot(RigPartId.UPPER_ARM_L)
        val pForeL = pivot(RigPartId.FOREARM_L)
        val pHandL = pivot(RigPartId.HAND_L)
        val pArmR = pivot(RigPartId.UPPER_ARM_R)
        val pForeR = pivot(RigPartId.FOREARM_R)
        val pHandR = pivot(RigPartId.HAND_R)
        val pThighL = pivot(RigPartId.THIGH_L)
        val pShinL = pivot(RigPartId.SHIN_L)
        val pFootL = pivot(RigPartId.FOOT_L)
        val pThighR = pivot(RigPartId.THIGH_R)
        val pShinR = pivot(RigPartId.SHIN_R)
        val pFootR = pivot(RigPartId.FOOT_R)

        // Neutralize wide A-pose / T-pose outward arm spread before applying animation Euler angles
        val armRelaxDeg = (ch.armRestOutwardDeg - 10f).coerceIn(0f, 75f)

        // Root / Pelvis
        val pelvisM = FloatArray(16)
        Matrix.setIdentityM(pelvisM, 0)
        Matrix.translateM(pelvisM, 0, pPelvis[0] + pose.pelvisOffsetX, pPelvis[1] + pose.pelvisOffsetY, pPelvis[2] + pose.pelvisOffsetZ)
        applyEuler(pelvisM, pose.pelvisRotX, pose.pelvisRotY, pose.pelvisRotZ)
        drawPart(RigPartId.PELVIS, pelvisM, wireframe)

        // Torso
        val torsoM = pelvisM.copyOf()
        Matrix.translateM(torsoM, 0, pTorso[0] - pPelvis[0], pTorso[1] - pPelvis[1], pTorso[2] - pPelvis[2])
        applyEuler(torsoM, pose.spineRotX, pose.spineRotY, pose.spineRotZ)
        drawPart(RigPartId.TORSO, torsoM, wireframe)

        // Chest
        val chestM = torsoM.copyOf()
        Matrix.translateM(chestM, 0, pChest[0] - pTorso[0], pChest[1] - pTorso[1], pChest[2] - pTorso[2])
        applyEuler(chestM, pose.chestRotX, pose.chestRotY, pose.chestRotZ)
        drawPart(RigPartId.CHEST, chestM, wireframe)
        drawPart(RigPartId.ACCESSORY_BACK, chestM, wireframe)

        // Head
        val headM = chestM.copyOf()
        Matrix.translateM(headM, 0, pHead[0] - pChest[0], pHead[1] - pChest[1], pHead[2] - pChest[2])
        applyEuler(headM, pose.headRotX, pose.headRotY, pose.headRotZ)
        drawPart(RigPartId.HEAD, headM, wireframe)

        // Left Arm (+X in character space)
        val armLM = chestM.copyOf()
        Matrix.translateM(armLM, 0, pArmL[0] - pChest[0], pArmL[1] - pChest[1], pArmL[2] - pChest[2])
        applyEuler(armLM, pose.armLRotX, pose.armLRotY, pose.armLRotZ)
        if (armRelaxDeg > 0f) Matrix.rotateM(armLM, 0, -armRelaxDeg, 0f, 0f, 1f)
        drawPart(RigPartId.UPPER_ARM_L, armLM, wireframe)

        val forearmLM = armLM.copyOf()
        Matrix.translateM(forearmLM, 0, pForeL[0] - pArmL[0], pForeL[1] - pArmL[1], pForeL[2] - pArmL[2])
        applyEuler(forearmLM, pose.forearmLRotX, 0f, 0f)
        drawPart(RigPartId.FOREARM_L, forearmLM, wireframe)

        val handLM = forearmLM.copyOf()
        Matrix.translateM(handLM, 0, pHandL[0] - pForeL[0], pHandL[1] - pForeL[1], pHandL[2] - pForeL[2])
        drawPart(RigPartId.HAND_L, handLM, wireframe)

        // Right Arm (-X in character space)
        val armRM = chestM.copyOf()
        Matrix.translateM(armRM, 0, pArmR[0] - pChest[0], pArmR[1] - pChest[1], pArmR[2] - pChest[2])
        applyEuler(armRM, pose.armRRotX, pose.armRRotY, pose.armRRotZ)
        if (armRelaxDeg > 0f) Matrix.rotateM(armRM, 0, armRelaxDeg, 0f, 0f, 1f)
        drawPart(RigPartId.UPPER_ARM_R, armRM, wireframe)

        val forearmRM = armRM.copyOf()
        Matrix.translateM(forearmRM, 0, pForeR[0] - pArmR[0], pForeR[1] - pArmR[1], pForeR[2] - pArmR[2])
        applyEuler(forearmRM, pose.forearmRRotX, 0f, 0f)
        drawPart(RigPartId.FOREARM_R, forearmRM, wireframe)

        val handRM = forearmRM.copyOf()
        Matrix.translateM(handRM, 0, pHandR[0] - pForeR[0], pHandR[1] - pForeR[1], pHandR[2] - pForeR[2])
        drawPart(RigPartId.HAND_R, handRM, wireframe)

        // Left Leg (+X)
        val thighLM = pelvisM.copyOf()
        Matrix.translateM(thighLM, 0, pThighL[0] - pPelvis[0], pThighL[1] - pPelvis[1], pThighL[2] - pPelvis[2])
        applyEuler(thighLM, pose.legLRotX, pose.legLRotY, pose.legLRotZ)
        drawPart(RigPartId.THIGH_L, thighLM, wireframe)

        val shinLM = thighLM.copyOf()
        Matrix.translateM(shinLM, 0, pShinL[0] - pThighL[0], pShinL[1] - pThighL[1], pShinL[2] - pThighL[2])
        applyEuler(shinLM, pose.shinLRotX, 0f, 0f)
        drawPart(RigPartId.SHIN_L, shinLM, wireframe)

        val footLM = shinLM.copyOf()
        Matrix.translateM(footLM, 0, pFootL[0] - pShinL[0], pFootL[1] - pShinL[1], pFootL[2] - pShinL[2])
        applyEuler(footLM, pose.footLRotX, 0f, 0f)
        drawPart(RigPartId.FOOT_L, footLM, wireframe)

        // Right Leg (-X)
        val thighRM = pelvisM.copyOf()
        Matrix.translateM(thighRM, 0, pThighR[0] - pPelvis[0], pThighR[1] - pPelvis[1], pThighR[2] - pPelvis[2])
        applyEuler(thighRM, pose.legRRotX, pose.legRRotY, pose.legRRotZ)
        drawPart(RigPartId.THIGH_R, thighRM, wireframe)

        val shinRM = thighRM.copyOf()
        Matrix.translateM(shinRM, 0, pShinR[0] - pThighR[0], pShinR[1] - pThighR[1], pShinR[2] - pThighR[2])
        applyEuler(shinRM, pose.shinRRotX, 0f, 0f)
        drawPart(RigPartId.SHIN_R, shinRM, wireframe)

        val footRM = shinRM.copyOf()
        Matrix.translateM(footRM, 0, pFootR[0] - pShinR[0], pFootR[1] - pShinR[1], pFootR[2] - pShinR[2])
        applyEuler(footRM, pose.footRRotX, 0f, 0f)
        drawPart(RigPartId.FOOT_R, footRM, wireframe)
    }

    private fun drawPart(partId: RigPartId, model: FloatArray, wireframe: Boolean) {
        val buf = partBuffers[partId] ?: return
        if (buf.vertexCount == 0) return

        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, model, 0)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(uModel, 1, false, model, 0)

        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, buf.posBuf)
        GLES20.glEnableVertexAttribArray(aNorm)
        GLES20.glVertexAttribPointer(aNorm, 3, GLES20.GL_FLOAT, false, 0, buf.normBuf)
        GLES20.glEnableVertexAttribArray(aCol)
        GLES20.glVertexAttribPointer(aCol, 3, GLES20.GL_FLOAT, false, 0, buf.colBuf)

        val mode = if (wireframe) GLES20.GL_LINES else GLES20.GL_TRIANGLES
        if (wireframe) GLES20.glLineWidth(1.6f)
        GLES20.glDrawArrays(mode, 0, buf.vertexCount)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNorm)
        GLES20.glDisableVertexAttribArray(aCol)
    }

    private fun applyEuler(m: FloatArray, rx: Float, ry: Float, rz: Float) {
        if (ry != 0f) Matrix.rotateM(m, 0, ry, 0f, 1f, 0f)
        if (rx != 0f) Matrix.rotateM(m, 0, rx, 1f, 0f, 0f)
        if (rz != 0f) Matrix.rotateM(m, 0, rz, 0f, 0f, 1f)
    }

    private fun ensureCharacterBuffers(ch: RiggedCharacter) {
        if (cachedCharId == ch.id) return
        cachedCharId = ch.id
        partBuffers.clear()
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        ch.parts.forEach { (id, mesh) ->
            if (id == RigPartId.FULL_MESH_BODY) {
                var i = 1
                while (i < mesh.positions.size) {
                    val y = mesh.positions[i]
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    i += 3
                }
            }
            partBuffers[id] = PartBuffers(
                posBuf = toFloatBuffer(mesh.positions),
                normBuf = toFloatBuffer(mesh.normals),
                colBuf = toFloatBuffer(mesh.colors),
                vertexCount = mesh.vertexCount
            )
        }
        unifiedCenterY = if (minY < maxY) ((minY + maxY) * 0.5f) else 0.72f
    }

    private fun buildStageGeometry() {
        val pos = ArrayList<Float>()
        val col = ArrayList<Float>()
        val half = 2.4f
        val step = 0.4f
        var x = -half
        while (x <= half + 0.01f) {
            val isAxis = kotlin.math.abs(x) < 0.05f
            val c = if (isAxis) 0.45f else 0.18f
            // Z line
            pos.add(x); pos.add(0f); pos.add(-half)
            pos.add(x); pos.add(0f); pos.add(half)
            col.add(0f); col.add(c); col.add(c * 1.4f)
            col.add(0f); col.add(c); col.add(c * 1.4f)
            // X line
            pos.add(-half); pos.add(0f); pos.add(x)
            pos.add(half); pos.add(0f); pos.add(x)
            col.add(0f); col.add(c); col.add(c * 1.4f)
            col.add(0f); col.add(c); col.add(c * 1.4f)
            x += step
        }
        // Studio ring circle
        val ringSegs = 40
        val ringR = 0.95f
        for (i in 0 until ringSegs) {
            val a0 = (2.0 * PI * i / ringSegs).toFloat()
            val a1 = (2.0 * PI * (i + 1) / ringSegs).toFloat()
            pos.add(ringR * cos(a0)); pos.add(0.002f); pos.add(ringR * sin(a0))
            pos.add(ringR * cos(a1)); pos.add(0.002f); pos.add(ringR * sin(a1))
            col.add(0f); col.add(0.75f); col.add(0.95f)
            col.add(0f); col.add(0.75f); col.add(0.95f)
        }
        gridPosBuf = toFloatBuffer(pos.toFloatArray())
        gridColBuf = toFloatBuffer(col.toFloatArray())
        gridVertCount = pos.size / 3

        // Contact shadow disc
        val sPos = ArrayList<Float>()
        val sCol = ArrayList<Float>()
        val sSegs = 24
        val sr = 0.46f
        for (i in 0 until sSegs) {
            val a0 = (2.0 * PI * i / sSegs).toFloat()
            val a1 = (2.0 * PI * (i + 1) / sSegs).toFloat()
            sPos.add(0f); sPos.add(0f); sPos.add(0f)
            sPos.add(sr * cos(a0)); sPos.add(0f); sPos.add(sr * sin(a0))
            sPos.add(sr * cos(a1)); sPos.add(0f); sPos.add(sr * sin(a1))
            repeat(3) { sCol.add(0.02f); sCol.add(0.03f); sCol.add(0.05f) }
        }
        shadowPosBuf = toFloatBuffer(sPos.toFloatArray())
        shadowColBuf = toFloatBuffer(sCol.toFloatArray())
        shadowVertCount = sPos.size / 3
    }

    private fun toFloatBuffer(arr: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(arr.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(arr)
                position(0)
            }
    }

    private fun buildProgram(vs: String, fs: String): Int {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        return GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vShader)
            GLES20.glAttachShader(prog, fShader)
            GLES20.glLinkProgram(prog)
        }
    }

    private fun compileShader(type: Int, src: String): Int {
        return GLES20.glCreateShader(type).also { shader ->
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
        }
    }

    companion object {
        private const val VERTEX_SHADER = """
            uniform mat4 uMvpMatrix;
            uniform mat4 uModelMatrix;
            attribute vec3 aPosition;
            attribute vec3 aNormal;
            attribute vec3 aColor;
            varying vec3 vNormal;
            varying vec3 vColor;
            varying vec3 vWorldPos;
            void main() {
                vec4 worldPos = uModelMatrix * vec4(aPosition, 1.0);
                vWorldPos = worldPos.xyz;
                vec3 transformedNorm = (uModelMatrix * vec4(aNormal, 0.0)).xyz;
                float nLen = length(transformedNorm);
                vNormal = nLen > 0.0001 ? transformedNorm / nLen : vec3(0.0, 1.0, 0.0);
                vColor = aColor;
                gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec3 uRimColor;
            uniform float uUnlit;
            varying vec3 vNormal;
            varying vec3 vColor;
            varying vec3 vWorldPos;
            void main() {
                if (uUnlit > 0.5) {
                    gl_FragColor = vec4(vColor, 1.0);
                    return;
                }
                vec3 N = normalize(vNormal);
                vec3 keyDir = normalize(vec3(0.55, 0.80, 0.65));
                vec3 fillDir = normalize(vec3(-0.75, 0.30, -0.45));
                vec3 viewDir = normalize(vec3(0.0, 1.0, 3.0) - vWorldPos);

                float keyDiff = max(dot(N, keyDir), 0.0);
                float fillDiff = max(dot(N, fillDir), 0.0) * 0.32;
                float hemi = (N.y * 0.5 + 0.5) * 0.28 + 0.18;

                vec3 halfVec = normalize(keyDir + viewDir);
                float spec = pow(max(dot(N, halfVec), 0.001), 28.0) * 0.26;

                float fresnel = pow(max(1.0 - max(dot(N, viewDir), 0.0), 0.001), 3.0) * 0.35;
                vec3 lit = vColor * (hemi + keyDiff * 0.78 + fillDiff) + vec3(spec) + uRimColor * fresnel;
                gl_FragColor = vec4(clamp(lit, 0.0, 1.0), 1.0);
            }
        """

        private const val BG_VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec4 aColor;
            varying vec4 vColor;
            void main() {
                vColor = aColor;
                gl_Position = vec4(aPosition, 0.999, 1.0);
            }
        """

        private const val BG_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec4 vColor;
            void main() {
                gl_FragColor = vColor;
            }
        """
    }
}
