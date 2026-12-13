package com.example.engine

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.scale
import com.example.model.AiShapeProfile
import com.example.model.CharacterPalette
import com.example.model.CrossSectionStyle
import com.example.model.DetectedSheetPanel
import com.example.model.SubjectType
import com.example.model.ViewAngleSlot
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class AnalyzedImage(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
    val foregroundMask: BooleanArray,
    val depthMap: FloatArray,
    val palette: CharacterPalette,
    val fgBoundingBox: FloatArray, // [minX, minY, maxX, maxY] normalized 0..1
    val depthUnitIsPixelRadius: Boolean = false
)

data class MultiViewAnalyzedSet(
    val views: Map<ViewAngleSlot, AnalyzedImage>,
    val primaryFront: AnalyzedImage,
    val aiProfile: AiShapeProfile
)

object ImageAnalyzer {

    fun analyze(
        bitmap: Bitmap,
        targetWidth: Int = 144,
        targetHeight: Int = 208
    ): AnalyzedImage {
        // Pass 1: Fast scan on full image to find clean subject bounds & drop stray dust/sparks
        val coarseW = 112
        val coarseH = 128
        val coarseBmp = bitmap.scale(coarseW, coarseH)
        val coarsePixels = IntArray(coarseW * coarseH)
        coarseBmp.getPixels(coarsePixels, 0, coarseW, 0, 0, coarseW, coarseH)
        if (coarseBmp !== bitmap) coarseBmp.recycle()

        val coarseMask = segmentForeground(coarsePixels, coarseW, coarseH)
        keepMainSubjectComponents(coarseMask, coarseW, coarseH)

        var cMinX = coarseW; var cMaxX = 0; var cMinY = coarseH; var cMaxY = 0
        for (y in 0 until coarseH) {
            for (x in 0 until coarseW) {
                if (coarseMask[y * coarseW + x]) {
                    if (x < cMinX) cMinX = x
                    if (x > cMaxX) cMaxX = x
                    if (y < cMinY) cMinY = y
                    if (y > cMaxY) cMaxY = y
                }
            }
        }
        if (cMaxX <= cMinX || cMaxY <= cMinY) {
            cMinX = 0; cMaxX = coarseW - 1
            cMinY = 0; cMaxY = coarseH - 1
        }

        // Map coarse bounds + padding back to original bitmap pixels for high-detail Pass 2 crop
        val padX = ((cMaxX - cMinX) * 0.06f).toInt().coerceAtLeast(3)
        val padY = ((cMaxY - cMinY) * 0.04f).toInt().coerceAtLeast(3)
        val normX0 = ((cMinX - padX).coerceAtLeast(0)).toFloat() / coarseW
        val normY0 = ((cMinY - padY).coerceAtLeast(0)).toFloat() / coarseH
        val normX1 = ((cMaxX + padX + 1).coerceAtMost(coarseW)).toFloat() / coarseW
        val normY1 = ((cMaxY + padY + 1).coerceAtMost(coarseH)).toFloat() / coarseH

        val srcX0 = (normX0 * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val srcY0 = (normY0 * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        val srcW = ((normX1 - normX0) * bitmap.width).toInt().coerceIn(1, bitmap.width - srcX0)
        val srcH = ((normY1 - normY0) * bitmap.height).toInt().coerceIn(1, bitmap.height - srcY0)

        val cropAspect = srcW.toFloat() / srcH.toFloat()
        val finalH: Int
        val finalW: Int
        if (cropAspect > 1.15f) {
            // Preserve horizontal resolution for wide objects (cars, bikes, weapons, ships)
            finalW = max(targetWidth, 210)
            finalH = (finalW / cropAspect).toInt().coerceIn(68, targetHeight)
        } else {
            finalH = targetHeight
            finalW = (finalH * cropAspect).toInt().coerceIn(68, max(targetWidth, 210))
        }

        val cropped = if (srcX0 == 0 && srcY0 == 0 && srcW == bitmap.width && srcH == bitmap.height) {
            bitmap
        } else {
            Bitmap.createBitmap(bitmap, srcX0, srcY0, srcW, srcH)
        }
        val scaled = cropped.scale(finalW, finalH)
        if (cropped !== bitmap && cropped !== scaled) cropped.recycle()

        val w = scaled.width
        val h = scaled.height
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) scaled.recycle()

        // Pass 2: High-detail gradient-aware segmentation & cleanup
        val rawMask = segmentForeground(pixels, w, h)
        keepMainSubjectComponents(rawMask, w, h)

        val mask = BooleanArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                var count = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, w - 1)
                        val yy = (y + dy).coerceIn(0, h - 1)
                        if (rawMask[yy * w + xx]) count++
                    }
                }
                mask[idx] = if (rawMask[idx]) count >= 3 else count >= 6
            }
        }
        keepMainSubjectComponents(mask, w, h)

        var minX = w; var maxX = 0; var minY = h; var maxY = 0
        val distToEdge = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                if (mask[idx]) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    distToEdge[idx] = 160f
                } else {
                    distToEdge[idx] = 0f
                }
            }
        }
        if (maxX <= minX || maxY <= minY) {
            minX = w / 4; maxX = (w * 3) / 4
            minY = h / 8; maxY = (h * 7) / 8
        }

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                if (mask[idx]) {
                    val d1 = distToEdge[(y - 1) * w + x] + 1f
                    val d2 = distToEdge[y * w + (x - 1)] + 1f
                    val d3 = distToEdge[(y - 1) * w + (x - 1)] + 1.414f
                    distToEdge[idx] = min(distToEdge[idx], min(d1, min(d2, d3)))
                }
            }
        }
        for (y in h - 2 downTo 1) {
            for (x in w - 2 downTo 1) {
                val idx = y * w + x
                if (mask[idx]) {
                    val d1 = distToEdge[(y + 1) * w + x] + 1f
                    val d2 = distToEdge[y * w + (x + 1)] + 1f
                    val d3 = distToEdge[(y + 1) * w + (x + 1)] + 1.414f
                    distToEdge[idx] = min(distToEdge[idx], min(d1, min(d2, d3)))
                }
            }
        }

        val boxH = max(1, maxY - minY)
        val boxW = max(1, maxX - minX)
        val rawDepth = FloatArray(w * h)

        for (y in minY..maxY) {
            val vNorm = (y - minY).toFloat() / boxH
            var x = minX
            while (x <= maxX) {
                val idx0 = y * w + x
                if (!mask[idx0]) {
                    x++
                    continue
                }
                val runStart = x
                while (x <= maxX && mask[y * w + x]) x++
                val runEnd = x - 1
                val runHalfW = ((runEnd - runStart + 1) * 0.5f).coerceAtLeast(1.0f)
                val runMid = (runStart + runEnd) * 0.5f

                val isWideTorso = runHalfW > boxH * 0.085f && vNorm in 0.22f..0.56f
                val depthAspect = if (isWideTorso) 0.72f else 0.98f

                for (rx in runStart..runEnd) {
                    val idx = y * w + rx
                    val u = ((rx - runMid) / runHalfW).coerceIn(-1f, 1f)
                    val cylZ = sqrt(max(0.06f, 1f - u * u)) * runHalfW * depthAspect
                    val capZ = distToEdge[idx] * 1.45f + 1.0f
                    val radiusPx = min(cylZ, capZ).coerceAtLeast(1.0f)
                    rawDepth[idx] = radiusPx
                }
            }
        }

        val depthMap = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                if (!mask[idx]) {
                    depthMap[idx] = 0f
                } else {
                    var sum = 0f
                    var cnt = 0
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val xx = (x + dx).coerceIn(0, w - 1)
                            val yy = (y + dy).coerceIn(0, h - 1)
                            val nIdx = yy * w + xx
                            if (mask[nIdx]) {
                                sum += rawDepth[nIdx]
                                cnt++
                            }
                        }
                    }
                    depthMap[idx] = if (cnt > 0) sum / cnt else rawDepth[idx]
                }
            }
        }

        fun sampleZoneColor(yStartFrac: Float, yEndFrac: Float, xStartFrac: Float, xEndFrac: Float, fallback: Int): Int {
            val ys = (minY + (boxH * yStartFrac).toInt()).coerceIn(0, h - 1)
            val ye = (minY + (boxH * yEndFrac).toInt()).coerceIn(ys + 1, h)
            val xs = (minX + (boxW * xStartFrac).toInt()).coerceIn(0, w - 1)
            val xe = (minX + (boxW * xEndFrac).toInt()).coerceIn(xs + 1, w)
            var rSum = 0L; var gSum = 0L; var bSum = 0L; var cnt = 0
            for (y in ys until ye) {
                for (x in xs until xe) {
                    val idx = y * w + x
                    if (mask[idx]) {
                        val c = pixels[idx]
                        rSum += Color.red(c)
                        gSum += Color.green(c)
                        bSum += Color.blue(c)
                        cnt++
                    }
                }
            }
            if (cnt == 0) return fallback
            return Color.rgb((rSum / cnt).toInt(), (gSum / cnt).toInt(), (bSum / cnt).toInt())
        }

        fun sampleBrightestAccent(yStartFrac: Float, yEndFrac: Float, fallback: Int): Int {
            val ys = (minY + (boxH * yStartFrac).toInt()).coerceIn(0, h - 1)
            val ye = (minY + (boxH * yEndFrac).toInt()).coerceIn(ys + 1, h)
            var bestScore = -1f
            var bestColor = fallback
            val hsv = FloatArray(3)
            for (y in ys until ye) {
                for (x in minX..maxX) {
                    val idx = y * w + x
                    if (mask[idx]) {
                        val c = pixels[idx]
                        Color.colorToHSV(c, hsv)
                        val score = hsv[1] * 0.65f + hsv[2] * 0.35f
                        if (score > bestScore) {
                            bestScore = score
                            bestColor = c
                        }
                    }
                }
            }
            return bestColor
        }

        val headPrimary = sampleZoneColor(0.02f, 0.20f, 0.30f, 0.70f, Color.rgb(68, 82, 108))
        val visorColor = sampleBrightestAccent(0.05f, 0.18f, Color.rgb(0, 229, 255))
        val torsoPrimary = sampleZoneColor(0.22f, 0.50f, 0.30f, 0.70f, Color.rgb(48, 60, 82))
        val torsoAccent = sampleBrightestAccent(0.22f, 0.50f, Color.rgb(255, 107, 53))
        val armColor = sampleZoneColor(0.25f, 0.48f, 0.04f, 0.25f, torsoPrimary)
        val gloveColor = sampleZoneColor(0.42f, 0.56f, 0.01f, 0.24f, visorColor)
        val legColor = sampleZoneColor(0.52f, 0.85f, 0.24f, 0.76f, Color.rgb(34, 40, 56))
        val bootColor = sampleZoneColor(0.86f, 0.99f, 0.22f, 0.78f, torsoAccent)
        val headAccent = shiftBrightness(headPrimary, 1.28f)
        val skinTone = sampleZoneColor(0.08f, 0.17f, 0.38f, 0.62f, headPrimary)

        return AnalyzedImage(
            width = w,
            height = h,
            pixels = pixels,
            foregroundMask = mask,
            depthMap = depthMap,
            palette = CharacterPalette(
                headPrimary = headPrimary,
                headAccent = headAccent,
                visorColor = visorColor,
                torsoPrimary = torsoPrimary,
                torsoAccent = torsoAccent,
                armColor = armColor,
                gloveColor = gloveColor,
                legColor = legColor,
                bootColor = bootColor,
                skinTone = skinTone
            ),
            fgBoundingBox = floatArrayOf(
                minX.toFloat() / w,
                minY.toFloat() / h,
                maxX.toFloat() / w,
                maxY.toFloat() / h
            ),
            depthUnitIsPixelRadius = true
        )
    }

    /**
     * Deterministic fallback subject classification when Gemini AI is unavailable/offline.
     * Detects non-humanoids cleanly from silhouette aspect ratio & bilateral leg gap.
     */
    fun inferLocalHeuristicProfile(analysis: AnalyzedImage, fallbackName: String): AiShapeProfile {
        val minX = (analysis.fgBoundingBox[0] * analysis.width).toInt().coerceIn(0, analysis.width - 1)
        val minY = (analysis.fgBoundingBox[1] * analysis.height).toInt().coerceIn(0, analysis.height - 1)
        val maxX = (analysis.fgBoundingBox[2] * analysis.width).toInt().coerceIn(minX + 1, analysis.width - 1)
        val maxY = (analysis.fgBoundingBox[3] * analysis.height).toInt().coerceIn(minY + 1, analysis.height - 1)
        val spanW = (maxX - minX).toFloat()
        val spanH = (maxY - minY).toFloat()
        val aspect = spanW / max(1f, spanH)

        // Check if lower half has two split legs around center X
        val legY0 = minY + (spanH * 0.65f).toInt()
        val legY1 = minY + (spanH * 0.88f).toInt()
        val midX = (minX + maxX) / 2
        var centerGapRows = 0
        var totalLegRows = 0
        for (y in legY0..legY1) {
            var hasL = false; var hasR = false
            for (x in minX until midX - 1) if (analysis.foregroundMask[y * analysis.width + x]) { hasL = true; break }
            for (x in (midX + 2)..maxX) if (analysis.foregroundMask[y * analysis.width + x]) { hasR = true; break }
            if (hasL && hasR) {
                totalLegRows++
                if (!analysis.foregroundMask[y * analysis.width + midX]) centerGapRows++
            }
        }
        val looksLikeBiped = aspect < 1.15f && totalLegRows >= 4 && centerGapRows >= (totalLegRows * 0.45f)

        return when {
            aspect > 1.25f -> AiShapeProfile(
                subjectType = SubjectType.VEHICLE,
                crossSectionStyle = CrossSectionStyle.BOX_CHAMFERED,
                depthToWidthRatio = 0.56f,
                suggestedName = fallbackName,
                summaryNote = "Wide horizontal silhouette classified locally as Vehicle / Object.",
                fromGeminiAi = false
            )
            looksLikeBiped -> AiShapeProfile(
                subjectType = SubjectType.HUMANOID,
                crossSectionStyle = CrossSectionStyle.ORGANIC_ROUNDED,
                depthToWidthRatio = 0.72f,
                suggestedName = fallbackName,
                summaryNote = "Standing biped silhouette classified locally as Humanoid.",
                fromGeminiAi = false
            )
            else -> AiShapeProfile(
                subjectType = SubjectType.OBJECT_PROP,
                crossSectionStyle = CrossSectionStyle.ORGANIC_ROUNDED,
                depthToWidthRatio = 0.82f,
                suggestedName = fallbackName,
                summaryNote = "Unified silhouette classified locally as 3D Object / Prop.",
                fromGeminiAi = false
            )
        }
    }

    /**
     * Splits a single Character Sheet / Turnaround Sheet image into separate angle bitmaps.
     * Uses Gemini AI bounding boxes when present, or falls back to local projection valley + island splitting.
     */
    fun splitTurnaroundSheet(
        sheetBitmap: Bitmap,
        aiPanels: List<DetectedSheetPanel> = emptyList()
    ): Map<ViewAngleSlot, Bitmap> {
        if (aiPanels.size >= 2) {
            val out = LinkedHashMap<ViewAngleSlot, Bitmap>()
            aiPanels.forEach { panel ->
                val x0 = (panel.x0 * sheetBitmap.width).toInt().coerceIn(0, sheetBitmap.width - 2)
                val y0 = (panel.y0 * sheetBitmap.height).toInt().coerceIn(0, sheetBitmap.height - 2)
                val x1 = (panel.x1 * sheetBitmap.width).toInt().coerceIn(x0 + 2, sheetBitmap.width)
                val y1 = (panel.y1 * sheetBitmap.height).toInt().coerceIn(y0 + 2, sheetBitmap.height)
                if (!out.containsKey(panel.angle)) {
                    out[panel.angle] = Bitmap.createBitmap(sheetBitmap, x0, y0, x1 - x0, y1 - y0)
                }
            }
            if (out.size >= 2) return out
        }

        // Local projection valley splitter (works offline for 2, 3, or 4 side-by-side views!)
        val scanW = 192
        val scanH = ((192f * sheetBitmap.height) / max(1, sheetBitmap.width)).toInt().coerceIn(64, 192)
        val scanBmp = sheetBitmap.scale(scanW, scanH)
        val scanPx = IntArray(scanW * scanH)
        scanBmp.getPixels(scanPx, 0, scanW, 0, 0, scanW, scanH)
        if (scanBmp !== sheetBitmap) scanBmp.recycle()

        val mask = segmentForeground(scanPx, scanW, scanH)
        val regions = findTurnaroundRegions(mask, scanW, scanH)
        if (regions.size < 2) {
            return mapOf(ViewAngleSlot.FRONT to sheetBitmap)
        }

        val sorted = regions.sortedBy { it[0] }.take(4)
        val slotsOrder = when (sorted.size) {
            2 -> listOf(ViewAngleSlot.FRONT, ViewAngleSlot.BACK)
            3 -> listOf(ViewAngleSlot.FRONT, ViewAngleSlot.RIGHT_SIDE, ViewAngleSlot.BACK)
            else -> listOf(ViewAngleSlot.FRONT, ViewAngleSlot.RIGHT_SIDE, ViewAngleSlot.BACK, ViewAngleSlot.LEFT_SIDE)
        }

        val result = LinkedHashMap<ViewAngleSlot, Bitmap>()
        sorted.forEachIndexed { idx, box ->
            val padX = max(2, ((box[2] - box[0]) * 0.08f).toInt())
            val padY = max(2, ((box[3] - box[1]) * 0.06f).toInt())
            val rx0 = (((box[0] - padX).coerceAtLeast(0).toFloat() / scanW) * sheetBitmap.width).toInt().coerceIn(0, sheetBitmap.width - 2)
            val ry0 = (((box[1] - padY).coerceAtLeast(0).toFloat() / scanH) * sheetBitmap.height).toInt().coerceIn(0, sheetBitmap.height - 2)
            val rx1 = (((box[2] + padX + 1).coerceAtMost(scanW).toFloat() / scanW) * sheetBitmap.width).toInt().coerceIn(rx0 + 2, sheetBitmap.width)
            val ry1 = (((box[3] + padY + 1).coerceAtMost(scanH).toFloat() / scanH) * sheetBitmap.height).toInt().coerceIn(ry0 + 2, sheetBitmap.height)
            result[slotsOrder[idx]] = Bitmap.createBitmap(sheetBitmap, rx0, ry0, rx1 - rx0, ry1 - ry0)
        }
        return result
    }

    /**
     * Pure-Kotlin turnaround column/island splitter testable directly on JVM.
     * Returns list of [minX, minY, maxX, maxY] in scan coordinates.
     */
    fun findTurnaroundRegions(mask: BooleanArray, w: Int, h: Int): List<IntArray> {
        val colCount = IntArray(w)
        var totalFg = 0
        for (x in 0 until w) {
            var c = 0
            for (y in 0 until h) {
                if (mask[y * w + x]) c++
            }
            colCount[x] = c
            totalFg += c
        }
        if (totalFg < 16) return emptyList()

        // Columns with <= 1% height active are gaps between character sheet views
        val minColThreshold = max(1, (h * 0.015f).toInt())
        val spans = ArrayList<IntRange>()
        var inSpan = false
        var startX = 0
        for (x in 0 until w) {
            val active = colCount[x] > minColThreshold
            if (active && !inSpan) {
                inSpan = true
                startX = x
            } else if (!active && inSpan) {
                if (x - startX >= max(6, w / 22)) {
                    spans.add(startX until x)
                }
                inSpan = false
            }
        }
        if (inSpan && w - startX >= max(6, w / 22)) {
            spans.add(startX until w)
        }

        // Merge tiny adjacent gaps (e.g. gap between outstretched hand and torso if under 2.5% width)
        val merged = ArrayList<IntRange>()
        val minGapPx = max(3, (w * 0.025f).toInt())
        for (s in spans) {
            if (merged.isEmpty()) {
                merged.add(s)
            } else {
                val prev = merged.last()
                if (s.first - prev.last - 1 < minGapPx) {
                    merged[merged.lastIndex] = prev.first..s.last
                } else {
                    merged.add(s)
                }
            }
        }

        val regions = ArrayList<IntArray>()
        for (range in merged) {
            var minX = range.last; var maxX = range.first
            var minY = h; var maxY = 0
            var fgInSpan = 0
            for (y in 0 until h) {
                for (x in range) {
                    if (mask[y * w + x]) {
                        fgInSpan++
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (fgInSpan >= totalFg * 0.06f && maxX > minX && maxY > minY) {
                regions.add(intArrayOf(minX, minY, maxX, maxY))
            }
        }
        return regions
    }

    /**
     * Gradient-proof, edge-barrier foreground cutout:
     * 1) Handles alpha-cutout PNGs directly.
     * 2) Models studio vertical/horizontal lighting gradients per-row from side strips.
     * 3) Uses Sobel edge barriers so rim-lit object edges don't get eaten by flood-fill.
     * 4) Removes enclosed background pockets (e.g., car windows, wheel arches, arms-on-hips).
     */
    private fun segmentForeground(pixels: IntArray, w: Int, h: Int): BooleanArray {
        var transparentBorderCount = 0
        var borderCount = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (x < 3 || x >= w - 3 || y < 3 || y >= h - 3) {
                    borderCount++
                    if (Color.alpha(pixels[y * w + x]) < 128) transparentBorderCount++
                }
            }
        }

        val rawMask = BooleanArray(w * h)
        if (transparentBorderCount > (borderCount * 0.25f)) {
            for (i in pixels.indices) rawMask[i] = Color.alpha(pixels[i]) >= 80
            return rawMask
        }

        val rowBgLR = IntArray(h)
        val rowBgRR = IntArray(h)
        val rowBgLG = IntArray(h)
        val rowBgRG = IntArray(h)
        val rowBgLB = IntArray(h)
        val rowBgRB = IntArray(h)
        val stripW = min(2, max(1, w / 32))
        for (y in 0 until h) {
            var lr = 0; var lg = 0; var lb = 0
            var rr = 0; var rg = 0; var rb = 0
            for (dx in 0 until stripW) {
                val cl = pixels[y * w + dx]
                val cr = pixels[y * w + (w - 1 - dx)]
                lr += Color.red(cl); lg += Color.green(cl); lb += Color.blue(cl)
                rr += Color.red(cr); rg += Color.green(cr); rb += Color.blue(cr)
            }
            rowBgLR[y] = lr / stripW; rowBgLG[y] = lg / stripW; rowBgLB[y] = lb / stripW
            rowBgRR[y] = rr / stripW; rowBgRG[y] = rg / stripW; rowBgRB[y] = rb / stripW
        }

        val medL = rowBgLR.sorted()[h / 2]
        val medG = rowBgLG.sorted()[h / 2]
        val medB = rowBgLB.sorted()[h / 2]
        for (y in 0 until h) {
            val dL = abs(rowBgLR[y] - rowBgRR[y]) + abs(rowBgLG[y] - rowBgRG[y]) + abs(rowBgLB[y] - rowBgRB[y])
            if (dL > 90) {
                val distLMed = abs(rowBgLR[y] - medL) + abs(rowBgLG[y] - medG) + abs(rowBgLB[y] - medB)
                val distRMed = abs(rowBgRR[y] - medL) + abs(rowBgRG[y] - medG) + abs(rowBgRB[y] - medB)
                if (distLMed > distRMed + 45) {
                    rowBgLR[y] = rowBgRR[y]; rowBgLG[y] = rowBgRG[y]; rowBgLB[y] = rowBgRB[y]
                } else if (distRMed > distLMed + 45) {
                    rowBgRR[y] = rowBgLR[y]; rowBgRG[y] = rowBgLG[y]; rowBgRB[y] = rowBgLB[y]
                }
            }
        }

        var stepNoiseSum = 0.0
        var stepNoiseCnt = 0
        for (y in 1 until h - 1) {
            stepNoiseSum += colorDist(pixels[y * w + 1], rowBgLR[y - 1], rowBgLG[y - 1], rowBgLB[y - 1])
            stepNoiseSum += colorDist(pixels[y * w + (w - 2)], rowBgRR[y - 1], rowBgRG[y - 1], rowBgRB[y - 1])
            stepNoiseCnt += 2
        }
        val borderNoise = stepNoiseSum / max(1, stepNoiseCnt)
        val localBgThresh = max(17.0, min(58.0, borderNoise * 2.6 + 17.0))
        val stepThresh = max(12.0, min(38.0, borderNoise * 2.0 + 11.0))

        val edgeMag = FloatArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val cx0 = pixels[y * w + (x - 1)]
                val cx1 = pixels[y * w + (x + 1)]
                val cy0 = pixels[(y - 1) * w + x]
                val cy1 = pixels[(y + 1) * w + x]
                val dx = abs(Color.red(cx1) - Color.red(cx0)) +
                    abs(Color.green(cx1) - Color.green(cx0)) +
                    abs(Color.blue(cx1) - Color.blue(cx0))
                val dy = abs(Color.red(cy1) - Color.red(cy0)) +
                    abs(Color.green(cy1) - Color.green(cy0)) +
                    abs(Color.blue(cy1) - Color.blue(cy0))
                edgeMag[y * w + x] = (dx + dy) * 0.35f
            }
        }
        val edgeBarrier = max(16.0f, (borderNoise * 2.2 + 16.0).toFloat())

        fun localBgDist(x: Int, y: Int): Double {
            val u = x.toFloat() / max(1, w - 1)
            val er = (rowBgLR[y] + (rowBgRR[y] - rowBgLR[y]) * u).toInt()
            val eg = (rowBgLG[y] + (rowBgRG[y] - rowBgLG[y]) * u).toInt()
            val eb = (rowBgLB[y] + (rowBgRB[y] - rowBgLB[y]) * u).toInt()
            return colorDist(pixels[y * w + x], er, eg, eb)
        }

        fun isBackdropSmooth(x: Int, y: Int): Boolean {
            val idx = y * w + x
            val d = localBgDist(x, y)
            if (d <= localBgThresh) return true
            val cxDist = abs(x - w * 0.5f) / (w * 0.5f)
            val spotlightBoost = (1f - cxDist).coerceIn(0f, 1f) * 20.0
            return d <= localBgThresh + spotlightBoost && edgeMag[idx] <= edgeBarrier * 0.55f
        }

        val isBg = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var qHead = 0
        var qTail = 0

        fun tryEnqueue(x: Int, y: Int) {
            val idx = y * w + x
            if (isBg[idx]) return
            val c = pixels[idx]
            if (Color.alpha(c) < 40 || localBgDist(x, y) <= localBgThresh * 1.4) {
                isBg[idx] = true
                queue[qTail++] = idx
            }
        }

        for (x in 0 until w) {
            tryEnqueue(x, 0)
            tryEnqueue(x, h - 1)
        }
        for (y in 0 until h) {
            tryEnqueue(0, y)
            tryEnqueue(w - 1, y)
        }

        while (qHead < qTail) {
            val curr = queue[qHead++]
            val cx = curr % w
            val cy = curr / w
            val cc = pixels[curr]
            val cr = Color.red(cc)
            val cg = Color.green(cc)
            val cb = Color.blue(cc)

            val neighbors = intArrayOf(
                if (cx > 0) curr - 1 else -1,
                if (cx < w - 1) curr + 1 else -1,
                if (cy > 0) curr - w else -1,
                if (cy < h - 1) curr + w else -1
            )
            for (nIdx in neighbors) {
                if (nIdx < 0 || isBg[nIdx]) continue
                val nx = nIdx % w
                val ny = nIdx / w
                val nc = pixels[nIdx]
                if (Color.alpha(nc) < 40) {
                    isBg[nIdx] = true
                    queue[qTail++] = nIdx
                    continue
                }
                val distStep = colorDist(nc, cr, cg, cb)
                val clearEdge = edgeMag[nIdx] <= edgeBarrier || localBgDist(nx, ny) <= localBgThresh * 0.72
                if (distStep <= stepThresh && clearEdge && isBackdropSmooth(nx, ny)) {
                    isBg[nIdx] = true
                    queue[qTail++] = nIdx
                }
            }
        }

        val visitedPocket = BooleanArray(w * h)
        val pocketQueue = IntArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val startIdx = y * w + x
                if (isBg[startIdx] || visitedPocket[startIdx]) continue
                if (localBgDist(x, y) > localBgThresh * 0.85 || edgeMag[startIdx] > edgeBarrier * 0.6f) continue

                var pHead = 0
                var pTail = 0
                visitedPocket[startIdx] = true
                pocketQueue[pTail++] = startIdx
                var distSum = 0.0
                var touchesStrongEdge = false

                while (pHead < pTail) {
                    val cur = pocketQueue[pHead++]
                    val cx = cur % w
                    val cy = cur / w
                    distSum += localBgDist(cx, cy)
                    if (edgeMag[cur] > edgeBarrier * 1.1f) touchesStrongEdge = true

                    val nbs = intArrayOf(
                        if (cx > 0) cur - 1 else -1,
                        if (cx < w - 1) cur + 1 else -1,
                        if (cy > 0) cur - w else -1,
                        if (cy < h - 1) cur + w else -1
                    )
                    for (nb in nbs) {
                        if (nb < 0 || isBg[nb] || visitedPocket[nb]) continue
                        val nbx = nb % w
                        val nby = nb / w
                        if (localBgDist(nbx, nby) <= localBgThresh * 1.15 && edgeMag[nb] <= edgeBarrier * 0.75f) {
                            visitedPocket[nb] = true
                            pocketQueue[pTail++] = nb
                        }
                    }
                }

                if (pTail >= 20 && !touchesStrongEdge && (distSum / pTail) <= localBgThresh * 0.85) {
                    for (k in 0 until pTail) {
                        isBg[pocketQueue[k]] = true
                    }
                }
            }
        }

        var fgPixels = 0
        for (i in rawMask.indices) {
            val fg = !isBg[i] && Color.alpha(pixels[i]) >= 40
            rawMask[i] = fg
            if (fg) fgPixels++
        }

        val ratio = fgPixels.toFloat() / (w * h)
        if (ratio < 0.04f || ratio > 0.95f) {
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val nx = (x - w * 0.5f) / (w * 0.40f)
                    val ny = (y - h * 0.5f) / (h * 0.45f)
                    rawMask[y * w + x] = (nx * nx + ny * ny) <= 1.0f
                }
            }
        }
        return rawMask
    }

    private fun keepMainSubjectComponents(mask: BooleanArray, w: Int, h: Int) {
        val label = IntArray(w * h)
        val queue = IntArray(w * h)
        val compSizes = ArrayList<Int>()
        compSizes.add(0)

        var nextLabel = 1
        var maxCompSize = 0
        for (i in mask.indices) {
            if (!mask[i] || label[i] != 0) continue
            val curLabel = nextLabel++
            var qHead = 0
            var qTail = 0
            label[i] = curLabel
            queue[qTail++] = i
            while (qHead < qTail) {
                val curr = queue[qHead++]
                val cx = curr % w
                val cy = curr / w
                for (dy in -1..1) {
                    val ny = cy + dy
                    if (ny !in 0 until h) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = cx + dx
                        if (nx !in 0 until w) continue
                        val nb = ny * w + nx
                        if (mask[nb] && label[nb] == 0) {
                            label[nb] = curLabel
                            queue[qTail++] = nb
                        }
                    }
                }
            }
            compSizes.add(qTail)
            if (qTail > maxCompSize) maxCompSize = qTail
        }

        if (maxCompSize <= 0) return
        val minKeep = max(8, (maxCompSize * 0.04f).toInt())
        for (i in mask.indices) {
            val l = label[i]
            if (l > 0 && compSizes[l] < minKeep) {
                mask[i] = false
            }
        }
    }

    private fun colorDist(c: Int, r: Int, g: Int, b: Int): Double {
        val dr = Color.red(c) - r
        val dg = Color.green(c) - g
        val db = Color.blue(c) - b
        return sqrt((dr * dr + dg * dg + db * db).toDouble())
    }

    private fun shiftBrightness(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
