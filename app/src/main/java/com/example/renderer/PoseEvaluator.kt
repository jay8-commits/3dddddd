package com.example.renderer

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

data class SkeletonPose(
    val pelvisOffsetX: Float = 0f,
    val pelvisOffsetY: Float = 0f,
    val pelvisOffsetZ: Float = 0f,
    val pelvisRotX: Float = 0f,
    val pelvisRotY: Float = 0f,
    val pelvisRotZ: Float = 0f,
    val spineRotX: Float = 0f,
    val spineRotY: Float = 0f,
    val spineRotZ: Float = 0f,
    val chestRotX: Float = 0f,
    val chestRotY: Float = 0f,
    val chestRotZ: Float = 0f,
    val headRotX: Float = 0f,
    val headRotY: Float = 0f,
    val headRotZ: Float = 0f,
    val armLRotX: Float = 0f,
    val armLRotY: Float = 0f,
    val armLRotZ: Float = 14f,
    val forearmLRotX: Float = -12f,
    val armRRotX: Float = 0f,
    val armRRotY: Float = 0f,
    val armRRotZ: Float = -14f,
    val forearmRRotX: Float = -12f,
    val legLRotX: Float = 0f,
    val legLRotY: Float = 0f,
    val legLRotZ: Float = 3f,
    val shinLRotX: Float = 0f,
    val footLRotX: Float = 0f,
    val legRRotX: Float = 0f,
    val legRRotY: Float = 0f,
    val legRRotZ: Float = -3f,
    val shinRRotX: Float = 0f,
    val footRRotX: Float = 0f
)

object PoseEvaluator {

    private const val TAU = (2.0 * PI).toFloat()

    fun evaluate(animationId: String, tNorm: Float): SkeletonPose {
        val t = ((tNorm % 1f) + 1f) % 1f
        val w1 = sin(t * TAU)
        val c1 = cos(t * TAU)
        val w2 = sin(t * TAU * 2f)
        val c2 = cos(t * TAU * 2f)
        val w4 = sin(t * TAU * 4f)

        return when (animationId) {
            // --- DANCE (8) ---
            "dance_hiphop" -> SkeletonPose(
                pelvisOffsetY = -0.045f * abs(w2),
                pelvisOffsetX = 0.04f * w1,
                pelvisRotZ = 7f * w1,
                spineRotX = 8f + 5f * w2,
                chestRotY = 18f * w1,
                headRotX = 10f * w2,
                headRotZ = -8f * w1,
                armLRotX = -35f + 35f * w1, armLRotZ = 28f + 16f * c1, forearmLRotX = -75f - 25f * w2,
                armRRotX = -35f - 35f * w1, armRRotZ = -28f - 16f * c1, forearmRRotX = -75f + 25f * w2,
                legLRotX = -14f * abs(w2), legLRotZ = 9f, shinLRotX = 28f * abs(w2),
                legRRotX = -14f * abs(w2), legRRotZ = -9f, shinRRotX = 28f * abs(w2)
            )
            "dance_breakdance" -> {
                val spin = t * 360f
                val drop = abs(w1) * 0.20f
                SkeletonPose(
                    pelvisOffsetY = -drop + 0.14f * max(0f, c2),
                    pelvisRotY = spin,
                    pelvisRotX = 18f * w1,
                    spineRotX = 22f,
                    headRotX = -15f,
                    armLRotX = -55f, armLRotZ = 68f + 25f * w2, forearmLRotX = -45f,
                    armRRotX = -55f, armRRotZ = -68f - 25f * w2, forearmRRotX = -45f,
                    legLRotX = -42f + 28f * w2, legLRotZ = 28f, shinLRotX = 55f,
                    legRRotX = -42f - 28f * w2, legRRotZ = -28f, shinRRotX = 55f
                )
            }
            "dance_moonwalk" -> SkeletonPose(
                pelvisOffsetY = -0.02f + 0.02f * w2,
                pelvisRotY = 14f * w1,
                spineRotX = 10f,
                chestRotY = -12f * w1,
                headRotX = 8f * w2,
                armLRotX = 32f * w1, armLRotZ = 18f, forearmLRotX = -38f,
                armRRotX = -32f * w1, armRRotZ = -18f, forearmRRotX = -38f,
                legLRotX = -26f * max(0f, w1) + 18f * max(0f, -w1), shinLRotX = 48f * max(0f, w1), footLRotX = -25f * max(0f, -w1),
                legRRotX = -26f * max(0f, -w1) + 18f * max(0f, w1), shinRRotX = 48f * max(0f, -w1), footRRotX = -25f * max(0f, w1)
            )
            "dance_robot" -> {
                val step = ((t * 8f).toInt()) / 8f
                val s1 = sin(step * TAU)
                val s2 = cos(step * TAU)
                SkeletonPose(
                    pelvisOffsetY = -0.02f * abs(s2),
                    pelvisRotY = 22f * s1,
                    spineRotZ = 10f * s2,
                    headRotY = -28f * s1,
                    headRotZ = 12f * s2,
                    armLRotX = -85f * abs(s1), armLRotZ = 45f + 35f * s2, forearmLRotX = -85f,
                    armRRotX = -85f * abs(s2), armRRotZ = -45f - 35f * s1, forearmRRotX = -85f,
                    legLRotX = -10f * abs(s1), legLRotZ = 6f, shinLRotX = 20f * abs(s1),
                    legRRotX = -10f * abs(s2), legRRotZ = -6f, shinRRotX = 20f * abs(s2)
                )
            }
            "dance_shuffle" -> SkeletonPose(
                pelvisOffsetY = 0.04f * abs(w2) - 0.02f,
                pelvisRotY = 12f * w1,
                spineRotX = 6f,
                armLRotX = -45f * w1, armLRotZ = 22f, forearmLRotX = -85f,
                armRRotX = 45f * w1, armRRotZ = -22f, forearmRRotX = -85f,
                legLRotX = -48f * max(0f, w1) + 22f * max(0f, -w1), legLRotZ = 10f * c1, shinLRotX = 72f * max(0f, w1),
                legRRotX = -48f * max(0f, -w1) + 22f * max(0f, w1), legRRotZ = -10f * c1, shinRRotX = 72f * max(0f, -w1)
            )
            "dance_salsa" -> SkeletonPose(
                pelvisOffsetX = 0.06f * w1,
                pelvisOffsetY = -0.025f * abs(w2),
                pelvisRotZ = 12f * w1,
                pelvisRotY = 18f * c1,
                spineRotZ = -10f * w1,
                chestRotY = -20f * w1,
                headRotY = 15f * w1,
                armLRotX = -48f, armLRotZ = 42f + 22f * w1, forearmLRotX = -65f,
                armRRotX = -48f, armRRotZ = -42f + 22f * w1, forearmRRotX = -65f,
                legLRotX = -16f * max(0f, w1), legLRotZ = 8f, shinLRotX = 32f * max(0f, w1),
                legRRotX = -16f * max(0f, -w1), legRRotZ = -8f, shinRRotX = 32f * max(0f, -w1)
            )
            "dance_kpop" -> SkeletonPose(
                pelvisOffsetY = -0.03f * abs(w4),
                pelvisRotY = 20f * w2,
                spineRotZ = 8f * w1,
                headRotZ = -12f * w1,
                headRotY = 18f * w2,
                armLRotX = -75f * abs(w1), armLRotY = 35f * w2, armLRotZ = 55f * c1 + 35f, forearmLRotX = -80f * abs(c1),
                armRRotX = -75f * abs(c1), armRRotY = -35f * w2, armRRotZ = -55f * c1 - 35f, forearmRRotX = -80f * abs(w1),
                legLRotX = -15f * abs(w2), legLRotZ = 12f, shinLRotX = 28f * abs(w2),
                legRRotX = -15f * abs(w2), legRRotZ = -12f, shinRRotX = 28f * abs(w2)
            )
            "dance_victory" -> SkeletonPose(
                pelvisOffsetY = 0.06f * abs(w2),
                pelvisOffsetX = 0.05f * w1,
                pelvisRotZ = 8f * w1,
                spineRotX = -5f,
                chestRotZ = -8f * w1,
                headRotX = -8f,
                armLRotX = -140f + 25f * w2, armLRotZ = 35f, forearmLRotX = -30f,
                armRRotX = -140f - 25f * w2, armRRotZ = -35f, forearmRRotX = -30f,
                legLRotX = -20f * max(0f, w1), legLRotZ = 10f, shinLRotX = 38f * max(0f, w1),
                legRRotX = -20f * max(0f, -w1), legRRotZ = -10f, shinRRotX = 38f * max(0f, -w1)
            )

            // --- COMBAT (8) ---
            "combat_guard" -> SkeletonPose(
                pelvisOffsetY = -0.07f + 0.025f * w2,
                pelvisRotY = -36f,
                spineRotX = 12f,
                chestRotY = 14f,
                headRotY = 22f,
                armLRotX = -65f, armLRotY = 24f, armLRotZ = 22f, forearmLRotX = -95f,
                armRRotX = -58f, armRRotY = -20f, armRRotZ = -26f, forearmRRotX = -105f,
                legLRotX = -26f, legLRotZ = 12f, shinLRotX = 36f,
                legRRotX = 14f, legRRotZ = -10f, shinRRotX = 22f
            )
            "combat_roundhouse" -> {
                val kickPeak = smoothPulse(t, 0.22f, 0.55f, 0.85f)
                SkeletonPose(
                    pelvisOffsetY = 0.06f * kickPeak - 0.04f,
                    pelvisRotY = -75f * kickPeak,
                    pelvisRotZ = -24f * kickPeak,
                    spineRotZ = 22f * kickPeak,
                    headRotY = 65f * kickPeak,
                    armLRotX = -65f, armLRotZ = 42f, forearmLRotX = -85f,
                    armRRotX = -55f, armRRotZ = -48f, forearmRRotX = -80f,
                    legLRotX = -12f, shinLRotX = 18f,
                    legRRotX = -95f * kickPeak, legRRotZ = -58f * kickPeak, shinRRotX = 15f * (1f - kickPeak)
                )
            }
            "combat_uppercut" -> {
                val punch = smoothPulse(t, 0.25f, 0.52f, 0.85f)
                SkeletonPose(
                    pelvisOffsetY = -0.09f * (1f - punch) + 0.07f * punch,
                    pelvisRotY = -30f + 78f * punch,
                    spineRotX = 18f * (1f - punch) - 14f * punch,
                    chestRotY = 45f * punch,
                    headRotX = -10f * punch,
                    armLRotX = -55f, armLRotZ = 24f, forearmLRotX = -95f,
                    armRRotX = 20f - 155f * punch, armRRotZ = -18f, forearmRRotX = -75f + 40f * punch,
                    legLRotX = -28f, shinLRotX = 42f,
                    legRRotX = 12f - 25f * punch, shinRRotX = 22f
                )
            }
            "combat_slash" -> {
                val slash = smoothPulse(t, 0.18f, 0.48f, 0.85f)
                SkeletonPose(
                    pelvisOffsetY = -0.06f * slash,
                    pelvisRotY = 38f - 95f * slash,
                    spineRotX = 10f + 16f * slash,
                    chestRotY = -38f * slash,
                    armRRotX = -145f + 165f * slash, armRRotY = -45f * slash, armRRotZ = -35f + 65f * slash, forearmRRotX = -22f,
                    armLRotX = -45f, armLRotZ = 35f, forearmLRotX = -75f,
                    legLRotX = -24f * slash - 8f, shinLRotX = 36f * slash + 12f,
                    legRRotX = 18f * slash, shinRRotX = 16f
                )
            }
            "combat_aura" -> {
                val tremor = sin(t * TAU * 9f) * 2.5f
                val charge = smoothPulse(t, 0.1f, 0.7f, 0.95f)
                SkeletonPose(
                    pelvisOffsetY = -0.11f + 0.04f * charge,
                    spineRotX = 18f - 32f * charge,
                    chestRotZ = tremor,
                    headRotX = 15f - 40f * charge,
                    armLRotX = -35f - 25f * charge, armLRotZ = 48f + 40f * charge + tremor, forearmLRotX = -85f + 35f * charge,
                    armRRotX = -35f - 25f * charge, armRRotZ = -48f - 40f * charge - tremor, forearmRRotX = -85f + 35f * charge,
                    legLRotX = -26f, legLRotZ = 16f, shinLRotX = 44f,
                    legRRotX = -26f, legRRotZ = -16f, shinRRotX = 44f
                )
            }
            "combat_ninja" -> SkeletonPose(
                pelvisOffsetY = -0.09f + 0.04f * abs(w2),
                pelvisRotX = 28f,
                spineRotX = 22f,
                headRotX = -32f,
                armLRotX = 68f + 10f * w1, armLRotZ = 22f, forearmLRotX = -15f,
                armRRotX = 68f - 10f * w1, armRRotZ = -22f, forearmRRotX = -15f,
                legLRotX = -52f * w1 - 12f, shinLRotX = 58f * max(0f, -w1) + 22f,
                legRRotX = 52f * w1 - 12f, shinRRotX = 58f * max(0f, w1) + 22f
            )
            "combat_backflip" -> {
                val air = smoothPulse(t, 0.18f, 0.50f, 0.85f)
                val flipDeg = if (t < 0.18f) 0f else if (t > 0.85f) -360f else -360f * ((t - 0.18f) / 0.67f)
                SkeletonPose(
                    pelvisOffsetY = -0.14f * (1f - air) + 0.58f * air,
                    pelvisRotX = flipDeg,
                    spineRotX = 24f * air,
                    headRotX = 16f * air,
                    armLRotX = -115f * air, armLRotZ = 28f, forearmLRotX = -65f * air,
                    armRRotX = -115f * air, armRRotZ = -28f, forearmRRotX = -65f * air,
                    legLRotX = -75f * air - 18f * (1f - air), shinLRotX = 115f * air + 30f * (1f - air),
                    legRRotX = -75f * air - 18f * (1f - air), shinRRotX = 115f * air + 30f * (1f - air)
                )
            }
            "combat_landing" -> {
                val slam = smoothPulse(t, 0.25f, 0.42f, 0.92f)
                val air = (1f - t * 2.5f).coerceIn(0f, 1f)
                SkeletonPose(
                    pelvisOffsetY = 0.52f * air - 0.24f * slam,
                    spineRotX = 36f * slam,
                    headRotX = -22f * slam,
                    armLRotX = -125f * air + 35f * slam, armLRotZ = 42f, forearmLRotX = -25f,
                    armRRotX = -125f * air - 65f * slam, armRRotZ = -18f, forearmRRotX = -15f,
                    legLRotX = -58f * slam, legLRotZ = 14f, shinLRotX = 95f * slam,
                    legRRotX = -22f * slam, legRRotZ = -14f, shinRRotX = 72f * slam
                )
            }

            // --- SPORTS (6) ---
            "sports_sprint" -> SkeletonPose(
                pelvisOffsetY = 0.05f * abs(w2) - 0.02f,
                pelvisRotX = 14f,
                pelvisRotY = 14f * w1,
                spineRotX = 12f,
                chestRotY = -18f * w1,
                armLRotX = 68f * w1, armLRotZ = 14f, forearmLRotX = -95f,
                armRRotX = -68f * w1, armRRotZ = -14f, forearmRRotX = -95f,
                legLRotX = -64f * w1 - 8f, shinLRotX = 85f * max(0f, w1) + 12f,
                legRRotX = 64f * w1 - 8f, shinRRotX = 85f * max(0f, -w1) + 12f
            )
            "sports_jump" -> {
                val air = smoothPulse(t, 0.20f, 0.50f, 0.85f)
                val crouch = smoothPulse(t, 0.0f, 0.16f, 0.26f) + smoothPulse(t, 0.78f, 0.88f, 1.0f)
                SkeletonPose(
                    pelvisOffsetY = 0.48f * air - 0.14f * crouch,
                    spineRotX = 18f * crouch - 8f * air,
                    armLRotX = -155f * air + 30f * crouch, armLRotZ = 24f, forearmLRotX = -15f,
                    armRRotX = -155f * air + 30f * crouch, armRRotZ = -24f, forearmRRotX = -15f,
                    legLRotX = -34f * crouch + 12f * air, shinLRotX = 68f * crouch + 24f * air,
                    legRRotX = -34f * crouch + 12f * air, shinRRotX = 68f * crouch + 24f * air
                )
            }
            "sports_boxing" -> SkeletonPose(
                pelvisOffsetY = -0.05f + 0.02f * w4,
                pelvisOffsetX = 0.05f * w1,
                pelvisRotY = -28f + 38f * w2,
                spineRotX = 14f,
                chestRotY = 34f * w2,
                armLRotX = -75f - 35f * max(0f, w2), armLRotZ = 18f, forearmLRotX = -105f + 85f * max(0f, w2),
                armRRotX = -75f - 35f * max(0f, -w2), armRRotZ = -18f, forearmRRotX = -105f + 85f * max(0f, -w2),
                legLRotX = -22f, legLRotZ = 10f, shinLRotX = 32f,
                legRRotX = 12f, legRRotZ = -10f, shinRRotX = 24f
            )
            "sports_dunk" -> {
                val air = smoothPulse(t, 0.22f, 0.56f, 0.88f)
                SkeletonPose(
                    pelvisOffsetY = 0.56f * air - 0.08f * (1f - air),
                    pelvisRotY = 20f * air,
                    spineRotX = -12f * air,
                    armRRotX = -168f * air - 20f, armRRotZ = -12f, forearmRRotX = -10f,
                    armLRotX = -45f * air, armLRotZ = 38f, forearmLRotX = -60f,
                    legLRotX = -48f * air, shinLRotX = 78f * air,
                    legRRotX = 18f * air, shinRRotX = 34f * air
                )
            }
            "sports_squat" -> {
                val down = smoothPulse(t, 0.12f, 0.50f, 0.88f)
                SkeletonPose(
                    pelvisOffsetY = -0.25f * down,
                    spineRotX = 24f * down,
                    armLRotX = -82f * down, armLRotZ = 12f, forearmLRotX = -15f,
                    armRRotX = -82f * down, armRRotZ = -12f, forearmRRotX = -15f,
                    legLRotX = -68f * down, legLRotZ = 12f, shinLRotX = 112f * down,
                    legRRotX = -68f * down, legRRotZ = -12f, shinRRotX = 112f * down
                )
            }
            "sports_vault" -> {
                val leap = smoothPulse(t, 0.18f, 0.50f, 0.82f)
                SkeletonPose(
                    pelvisOffsetY = 0.36f * leap,
                    pelvisRotX = 16f + 12f * leap,
                    spineRotX = 18f,
                    armLRotX = -95f * leap + 30f * w1, armLRotZ = 24f, forearmLRotX = -40f,
                    armRRotX = -95f * leap - 30f * w1, armRRotZ = -24f, forearmRRotX = -40f,
                    legLRotX = -65f * leap, shinLRotX = 95f * leap,
                    legRRotX = 32f * leap, shinRRotX = 48f * leap
                )
            }

            // --- EMOTES (8) ---
            "emote_wave" -> SkeletonPose(
                pelvisOffsetY = 0.015f * w2,
                spineRotZ = -6f,
                headRotZ = 10f,
                headRotY = 8f * w1,
                armRRotX = -148f, armRRotZ = -35f + 24f * w2, forearmRRotX = -25f + 18f * c2,
                armLRotX = 6f, armLRotZ = 18f, forearmLRotX = -22f
            )
            "emote_dab" -> {
                val hold = smoothPulse(t, 0.12f, 0.50f, 0.88f)
                SkeletonPose(
                    pelvisOffsetY = -0.07f * hold,
                    pelvisRotY = 18f * hold,
                    spineRotX = 16f * hold,
                    headRotX = 34f * hold,
                    headRotY = -28f * hold,
                    armLRotX = -88f * hold, armLRotY = -58f * hold, armLRotZ = 25f, forearmLRotX = -105f * hold,
                    armRRotX = -128f * hold, armRRotZ = -58f * hold, forearmRRotX = -8f,
                    legLRotX = -22f * hold, legLRotZ = 10f, shinLRotX = 38f * hold,
                    legRRotX = -16f * hold, legRRotZ = -10f, shinRRotX = 28f * hold
                )
            }
            "emote_mindblown" -> {
                val boom = smoothPulse(t, 0.35f, 0.68f, 0.95f)
                SkeletonPose(
                    pelvisOffsetY = -0.04f * (1f - boom) + 0.05f * boom,
                    spineRotX = -14f * boom,
                    headRotX = -22f * boom,
                    armLRotX = -115f, armLRotZ = 16f + 68f * boom, forearmLRotX = -105f + 95f * boom,
                    armRRotX = -115f, armRRotZ = -16f - 68f * boom, forearmRRotX = -105f + 95f * boom
                )
            }
            "emote_laugh" -> SkeletonPose(
                pelvisOffsetY = -0.04f * abs(w4),
                spineRotX = -14f + 8f * w4,
                chestRotX = -10f * abs(w4),
                headRotX = -24f + 10f * w4,
                armLRotX = -48f, armLRotZ = 22f, forearmLRotX = -85f + 18f * w4,
                armRRotX = -48f, armRRotZ = -22f, forearmRRotX = -85f - 18f * w4,
                legLRotX = -14f * abs(w4), shinLRotX = 26f * abs(w4),
                legRRotX = -14f * abs(w4), shinRRotX = 26f * abs(w4)
            )
            "emote_bow" -> {
                val bow = smoothPulse(t, 0.15f, 0.50f, 0.85f)
                SkeletonPose(
                    pelvisOffsetY = -0.04f * bow,
                    spineRotX = 48f * bow,
                    chestRotX = 16f * bow,
                    headRotX = 20f * bow,
                    armLRotX = -10f * bow, armLRotZ = 8f, forearmLRotX = -15f,
                    armRRotX = -10f * bow, armRRotZ = -8f, forearmRRotX = -15f
                )
            }
            "emote_confused" -> SkeletonPose(
                spineRotZ = 6f,
                headRotZ = -18f + 8f * w1,
                headRotY = 12f * w1,
                armRRotX = -125f, armRRotZ = -28f, forearmRRotX = -108f + 12f * w2,
                armLRotX = -25f, armLRotZ = 34f, forearmLRotX = -48f
            )
            "emote_cheer" -> SkeletonPose(
                pelvisOffsetY = 0.14f * abs(w2) - 0.02f,
                spineRotX = -8f * abs(w2),
                headRotX = -16f,
                armLRotX = -155f + 18f * w2, armLRotZ = 34f, forearmLRotX = -28f,
                armRRotX = -155f + 18f * w2, armRRotZ = -34f, forearmRRotX = -28f,
                legLRotX = -12f * abs(w2), legLRotZ = 8f, shinLRotX = 28f * abs(w2),
                legRRotX = -12f * abs(w2), legRRotZ = -8f, shinRRotX = 28f * abs(w2)
            )
            "emote_shy" -> SkeletonPose(
                pelvisRotY = 10f * w1,
                spineRotZ = 8f * w1,
                headRotX = 12f,
                headRotZ = -12f * w1,
                armLRotX = -32f, armLRotY = 22f, armLRotZ = 8f, forearmLRotX = -65f,
                armRRotX = -32f, armRRotY = -22f, armRRotZ = -8f, forearmRRotX = -65f,
                legLRotY = -12f, legRRotY = 12f
            )

            // --- CINEMATIC (6) ---
            "cine_idle" -> SkeletonPose(
                pelvisOffsetY = 0.012f * w1,
                pelvisRotY = 4f * w1,
                spineRotX = 2f * w1,
                headRotY = 10f * sin(t * TAU * 0.5f),
                armLRotX = 4f * w1, armLRotZ = 15f + 2f * w1, forearmLRotX = -16f,
                armRRotX = -4f * w1, armRRotZ = -15f - 2f * w1, forearmRRotX = -16f
            )
            "cine_turntable" -> SkeletonPose(
                pelvisRotY = t * 360f,
                armLRotZ = 22f,
                armRRotZ = -22f,
                forearmLRotX = -12f,
                forearmRRotX = -12f
            )
            "cine_zerog" -> SkeletonPose(
                pelvisOffsetY = 0.20f + 0.12f * w1,
                pelvisOffsetX = 0.06f * c1,
                pelvisRotX = 12f * w1,
                pelvisRotZ = 10f * c1,
                spineRotX = -8f * w1,
                headRotX = -12f * c1,
                armLRotX = -58f + 20f * w1, armLRotZ = 42f + 12f * c1, forearmLRotX = -36f,
                armRRotX = -58f - 20f * w1, armRRotZ = -42f - 12f * c1, forearmRRotX = -36f,
                legLRotX = -22f + 16f * w1, shinLRotX = 34f,
                legRRotX = -14f - 16f * w1, shinRRotX = 28f
            )
            "cine_zombie" -> SkeletonPose(
                pelvisOffsetY = -0.05f + 0.03f * abs(w2),
                pelvisRotZ = 10f * w1,
                spineRotX = 20f,
                headRotZ = 24f,
                headRotX = 12f,
                armLRotX = -85f + 10f * w1, armLRotZ = 10f, forearmLRotX = -18f,
                armRRotX = -78f - 10f * w1, armRRotZ = -10f, forearmRRotX = -24f,
                legLRotX = -24f * w1, shinLRotX = 30f * max(0f, w1),
                legRRotX = 24f * w1, shinRRotX = 30f * max(0f, -w1)
            )
            "cine_catwalk" -> SkeletonPose(
                pelvisOffsetX = 0.045f * w1,
                pelvisOffsetY = 0.02f * abs(w2),
                pelvisRotZ = -8f * w1,
                pelvisRotY = 16f * w1,
                chestRotY = -18f * w1,
                headRotY = 4f * w1,
                armLRotX = 26f * w1, armLRotZ = 12f, forearmLRotX = -14f,
                armRRotX = -26f * w1, armRRotZ = -12f, forearmRRotX = -14f,
                legLRotX = -32f * w1, legLRotZ = -3f, shinLRotX = 35f * max(0f, w1),
                legRRotX = 32f * w1, legRRotZ = 3f, shinRRotX = 35f * max(0f, -w1)
            )
            "cine_lookback" -> {
                val turn = smoothPulse(t, 0.15f, 0.55f, 0.90f)
                SkeletonPose(
                    pelvisRotY = 148f * turn,
                    spineRotY = 22f * turn,
                    headRotY = -62f * turn,
                    headRotX = -6f * turn,
                    armLRotX = -16f * turn, armLRotZ = 20f, forearmLRotX = -25f,
                    armRRotX = 14f * turn, armRRotZ = -20f, forearmRRotX = -25f
                )
            }

            // --- VEHICLE / OBJECT SHOWCASE (6) ---
            "obj_turntable" -> SkeletonPose(
                pelvisRotY = t * 360f
            )
            "obj_cruise" -> SkeletonPose(
                pelvisOffsetY = 0.015f * abs(w4),
                pelvisOffsetZ = 0.04f * w1,
                pelvisRotX = 2.5f * w2,
                pelvisRotY = 16f * w1,
                pelvisRotZ = 4.5f * c1
            )
            "obj_hover" -> SkeletonPose(
                pelvisOffsetY = 0.14f + 0.06f * w1,
                pelvisRotX = 7f * c1,
                pelvisRotY = t * 180f,
                pelvisRotZ = 6f * w1
            )
            "obj_hero_tilt" -> SkeletonPose(
                pelvisOffsetY = 0.03f * abs(w1),
                pelvisRotX = -5f + 4f * w2,
                pelvisRotY = 55f * w1
            )
            "obj_bounce" -> SkeletonPose(
                pelvisOffsetY = 0.16f * abs(w1),
                pelvisRotY = t * 360f,
                pelvisRotZ = 5f * w2
            )
            "obj_inspect" -> SkeletonPose(
                pelvisOffsetY = 0.08f,
                pelvisRotX = 18f * w1,
                pelvisRotY = t * 360f,
                pelvisRotZ = 8f * c1
            )
            else -> SkeletonPose()
        }
    }

    private fun smoothPulse(t: Float, start: Float, peak: Float, end: Float): Float {
        if (t <= start || t >= end) return 0f
        val u = if (t < peak) (t - start) / (peak - start) else (end - t) / (end - peak)
        val c = u.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }
}
