package com.example.engine

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.scale
import com.example.model.CharacterPalette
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
    val fgBoundingBox: FloatArray // [minX, minY, maxX, maxY] normalized 0..1
)

object ImageAnalyzer {

    fun analyze(bitmap: Bitmap, targetWidth: Int = 112, targetHeight: Int = 144): AnalyzedImage {
        val scaled = bitmap.scale(targetWidth, targetHeight)
        val w = scaled.width
        val h = scaled.height
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) scaled.recycle()

        // 1. Detect if bitmap already carries meaningful alpha transparency
        var transparentBorderCount = 0
        var borderCount = 0
        var bgR = 0L
        var bgG = 0L
        var bgB = 0L

        for (y in 0 until h) {
            for (x in 0 until w) {
                if (x < 3 || x >= w - 3 || y < 3 || y >= h - 3) {
                    val c = pixels[y * w + x]
                    borderCount++
                    if (Color.alpha(c) < 128) {
                        transparentBorderCount++
                    } else {
                        bgR += Color.red(c)
                        bgG += Color.green(c)
                        bgB += Color.blue(c)
                    }
                }
            }
        }

        val hasAlphaCutout = transparentBorderCount > (borderCount * 0.25f)
        val rawMask = BooleanArray(w * h)

        if (hasAlphaCutout) {
            for (i in pixels.indices) {
                rawMask[i] = Color.alpha(pixels[i]) >= 80
            }
        } else {
            val opaqueBorder = max(1, borderCount - transparentBorderCount)
            val meanBgR = (bgR / opaqueBorder).toInt()
            val meanBgG = (bgG / opaqueBorder).toInt()
            val meanBgB = (bgB / opaqueBorder).toInt()

            // Measure border color variance for adaptive flood-fill threshold
            var borderDistSum = 0.0
            for (y in 0 until h) {
                for (x in 0 until w) {
                    if (x < 3 || x >= w - 3 || y < 3 || y >= h - 3) {
                        borderDistSum += colorDist(pixels[y * w + x], meanBgR, meanBgG, meanBgB)
                    }
                }
            }
            val borderAvgDist = borderDistSum / max(1, borderCount)
            val bgThresh = max(28.0, min(78.0, borderAvgDist * 2.1 + 26.0))
            val stepThresh = max(24.0, min(55.0, borderAvgDist * 1.4 + 24.0))

            // Edge-connected BFS flood fill so interior bright spots (eyes, white armor/shirt) stay solid
            val isBg = BooleanArray(w * h)
            val queue = IntArray(w * h)
            var qHead = 0
            var qTail = 0

            fun tryEnqueue(x: Int, y: Int) {
                val idx = y * w + x
                if (isBg[idx]) return
                val c = pixels[idx]
                if (Color.alpha(c) < 40 || colorDist(c, meanBgR, meanBgG, meanBgB) <= bgThresh * 1.25) {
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
                    val nc = pixels[nIdx]
                    val distToGlobal = colorDist(nc, meanBgR, meanBgG, meanBgB)
                    val distToStep = colorDist(nc, cr, cg, cb)
                    if (Color.alpha(nc) < 40 || (distToGlobal <= bgThresh && distToStep <= stepThresh)) {
                        isBg[nIdx] = true
                        queue[qTail++] = nIdx
                    }
                }
            }

            var fgPixels = 0
            for (i in rawMask.indices) {
                val fg = !isBg[i] && Color.alpha(pixels[i]) >= 40
                rawMask[i] = fg
                if (fg) fgPixels++
            }

            // If photo fills whole frame or was completely cut out, keep centered subject silhouette
            val ratio = fgPixels.toFloat() / (w * h)
            if (ratio < 0.05f || ratio > 0.94f) {
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val nx = (x - w * 0.5f) / (w * 0.40f)
                        val ny = (y - h * 0.5f) / (h * 0.45f)
                        rawMask[y * w + x] = (nx * nx + ny * ny) <= 1.0f
                    }
                }
            }
        }

        // 2. Morphological 1-pass majority cleanup to remove speckles
        val mask = BooleanArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var count = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, w - 1)
                        val yy = (y + dy).coerceIn(0, h - 1)
                        if (rawMask[yy * w + xx]) count++
                    }
                }
                mask[y * w + x] = count >= 4
            }
        }

        // 3. Compute bounding box & 2-pass chamfer Euclidean distance transform
        var minX = w
        var maxX = 0
        var minY = h
        var maxY = 0
        val distToEdge = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                if (mask[idx]) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    distToEdge[idx] = 120f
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

        val maxDist = distToEdge.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        val rawDepth = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val idx = y * w + x
                if (!mask[idx]) {
                    rawDepth[idx] = 0f
                } else {
                    val c = pixels[idx]
                    val lum = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
                    val shapeInflate = sqrt((distToEdge[idx] / maxDist).coerceIn(0f, 1f))
                    // Strong smooth dome inflation + subtle surface relief from brightness
                    rawDepth[idx] = (shapeInflate * 0.84f + lum * 0.16f).coerceIn(0.14f, 1f)
                }
            }
        }

        // Smooth depth map with 1 box blur pass inside foreground for organic curved surfaces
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

        // 4. Extract CharacterPalette metadata
        val boxH = max(1, maxY - minY)
        val boxW = max(1, maxX - minX)

        fun sampleZoneColor(yStartFrac: Float, yEndFrac: Float, xStartFrac: Float, xEndFrac: Float, fallback: Int): Int {
            val ys = (minY + (boxH * yStartFrac).toInt()).coerceIn(0, h - 1)
            val ye = (minY + (boxH * yEndFrac).toInt()).coerceIn(ys + 1, h)
            val xs = (minX + (boxW * xStartFrac).toInt()).coerceIn(0, w - 1)
            val xe = (minX + (boxW * xEndFrac).toInt()).coerceIn(xs + 1, w)
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var cnt = 0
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

        val headPrimary = sampleZoneColor(0.02f, 0.24f, 0.28f, 0.72f, Color.rgb(68, 82, 108))
        val visorColor = sampleBrightestAccent(0.06f, 0.22f, Color.rgb(0, 229, 255))
        val torsoPrimary = sampleZoneColor(0.25f, 0.54f, 0.26f, 0.74f, Color.rgb(48, 60, 82))
        val torsoAccent = sampleBrightestAccent(0.24f, 0.56f, Color.rgb(255, 107, 53))
        val armColor = sampleZoneColor(0.28f, 0.52f, 0.05f, 0.26f, torsoPrimary)
        val gloveColor = sampleZoneColor(0.46f, 0.60f, 0.02f, 0.24f, visorColor)
        val legColor = sampleZoneColor(0.56f, 0.85f, 0.24f, 0.76f, Color.rgb(34, 40, 56))
        val bootColor = sampleZoneColor(0.86f, 0.99f, 0.22f, 0.78f, torsoAccent)
        val headAccent = shiftBrightness(headPrimary, 1.28f)
        val skinTone = sampleZoneColor(0.10f, 0.21f, 0.38f, 0.62f, headPrimary)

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
            )
        )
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
