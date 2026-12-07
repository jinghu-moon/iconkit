package com.iconkit.regression

import java.awt.image.BufferedImage
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt
import org.json.JSONObject

private const val channelTolerance = 12

internal fun diagnosePixels(
    reference: BufferedImage,
    actual: BufferedImage,
    samplesPerAxis: Int,
): JSONObject {
    val width = reference.width
    val height = reference.height
    require(actual.width == width && actual.height == height &&
        samplesPerAxis > 0 && width % samplesPerAxis == 0 && height % samplesPerAxis == 0)
    val referenceColors = reference.getRGB(0, 0, width, height, null, 0, width)
    val actualColors = actual.getRGB(0, 0, width, height, null, 0, width)
    val before = IntArray(referenceColors.size)
    val after = IntArray(actualColors.size)
    for (i in before.indices) {
        before[i] = premultiply(referenceColors[i])
        after[i] = premultiply(actualColors[i])
    }
    val colors = compareLocalColors(before, after, width, height, samplesPerAxis)
    fun silhouette(threshold: Int) = compareEdges(
        alphaEdges(before, width, height, threshold), alphaEdges(after, width, height, threshold),
        width, height, samplesPerAxis,
    )
    return JSONObject()
        .put("version", 2)
        .put("color", colors)
        .put("silhouette", silhouette(128))
        .put("lowAlphaSilhouette", silhouette(32))
        .put("internalEdges", compareInternalEdges(referenceColors, actualColors, width, height, samplesPerAxis))
}

private fun compareLocalColors(
    reference: IntArray, actual: IntArray, width: Int, height: Int, scale: Int,
): JSONObject {
    val reducedWidth = width / scale
    val reducedHeight = height / scale
    val pixelCount = reducedWidth * reducedHeight
    val sums = Array(2) { IntArray(pixelCount * 4) }
    for (y in 0 until height) {
        for (x in 0 until width) {
            val sample = y * width + x
            val pixel = (y / scale * reducedWidth + x / scale) * 4
            for (channel in 0..3) {
                val shift = channel * 8
                sums[0][pixel + channel] += reference[sample] ushr shift and 255
                sums[1][pixel + channel] += actual[sample] ushr shift and 255
            }
        }
    }
    val samples = scale * scale
    for (image in sums) {
        for (i in image.indices) image[i] = (image[i] + samples / 2) / samples
    }
    var flatPixels = 0
    var edgePixels = 0
    var flatPeak = 0
    var edgePeak = 0
    var localPeak = 0.0
    var localAlphaPeak = 0.0
    for (y in 0 until reducedHeight) {
        for (x in 0 until reducedWidth) {
            val startX = maxOf(0, x - 1)
            val endX = minOf(reducedWidth - 1, x + 1)
            val startY = maxOf(0, y - 1)
            val endY = minOf(reducedHeight - 1, y + 1)
            val area = (endX - startX + 1) * (endY - startY + 1)
            val center = (y * reducedWidth + x) * 4
            var pixelDelta = 0
            var variation = 0
            var windowDelta = 0
            for (channel in 0..3) {
                var minBefore = 255
                var maxBefore = 0
                var minAfter = 255
                var maxAfter = 0
                var signedSum = 0
                for (row in startY..endY) {
                    for (column in startX..endX) {
                        val index = (row * reducedWidth + column) * 4 + channel
                        val a = sums[0][index]
                        val b = sums[1][index]
                        minBefore = minOf(minBefore, a)
                        maxBefore = maxOf(maxBefore, a)
                        minAfter = minOf(minAfter, b)
                        maxAfter = maxOf(maxAfter, b)
                        signedSum += a - b
                    }
                }
                pixelDelta = maxOf(pixelDelta, abs(sums[0][center + channel] - sums[1][center + channel]))
                variation = maxOf(variation, maxBefore - minBefore, maxAfter - minAfter)
                windowDelta = maxOf(windowDelta, abs(signedSum))
                if (channel == 3) localAlphaPeak = maxOf(localAlphaPeak, abs(signedSum).toDouble() / area)
            }
            localPeak = maxOf(localPeak, windowDelta.toDouble() / area)
            if (variation <= channelTolerance) {
                if (pixelDelta > channelTolerance) flatPixels++
                flatPeak = maxOf(flatPeak, pixelDelta)
            } else {
                if (pixelDelta > channelTolerance) edgePixels++
                edgePeak = maxOf(edgePeak, pixelDelta)
            }
        }
    }
    return JSONObject().put("flatPixelsOver12", flatPixels).put("flatPeak", flatPeak)
        .put("edgePixelsOver12", edgePixels).put("edgePeak", edgePeak).put("localMeanPeak", localPeak)
        .put("localAlphaMeanPeak", localAlphaPeak)
}

private fun alphaEdges(pixels: IntArray, width: Int, height: Int, threshold: Int): BooleanArray {
    val silhouette = BooleanArray(pixels.size)
    for (y in 0 until height) {
        for (x in 0 until width) {
            val i = y * width + x
            if (pixels[i] ushr 24 < threshold) continue
            silhouette[i] = x == 0 || x == width - 1 || y == 0 || y == height - 1 ||
                pixels[i - 1] ushr 24 < threshold || pixels[i + 1] ushr 24 < threshold ||
                pixels[i - width] ushr 24 < threshold || pixels[i + width] ushr 24 < threshold
        }
    }
    return silhouette
}

private fun compareInternalEdges(
    reference: IntArray, actual: IntArray, width: Int, height: Int, scale: Int,
): JSONObject {
    val radius = scale * 2
    val before = internalGradients(reference, width, height, scale)
    val after = internalGradients(actual, width, height, scale)

    fun direction(source: Array<IntArray>, target: Array<IntArray>): JSONObject {
        val unmatched = BooleanArray(reference.size)
        val distances = ArrayList<Int>()
        var points = 0
        var unmatchedPoints = 0
        for (axis in source.indices) {
            for (index in source[axis].indices) {
                val gradient = source[axis][index]
                if (gradient == 0) continue
                points++
                val x = index % width
                val y = index / width
                var nearest = radius * radius + 1
                for (dy in maxOf(-radius, -y)..minOf(radius, height - 1 - y)) {
                    for (dx in maxOf(-radius, -x)..minOf(radius, width - 1 - x)) {
                        val distance = dx * dx + dy * dy
                        if (distance >= nearest) continue
                        val candidate = target[axis][index + dy * width + dx]
                        if (candidate != 0 && sameColorTransition(gradient, candidate)) nearest = distance
                    }
                    if (nearest == 0) break
                }
                if (nearest > radius * radius) {
                    unmatched[index] = true
                    unmatchedPoints++
                } else {
                    distances.add(nearest)
                }
            }
        }
        distances.sort()
        return JSONObject().put("points", points).put("unmatchedPoints", unmatchedPoints)
            .put("largestUnmatchedComponentSamples", largestComponent(unmatched, width, height))
            .put("p95Px", if (distances.isEmpty()) JSONObject.NULL
                else sqrt(distances[ceil(distances.size * 0.95).toInt() - 1].toDouble()) / scale)
            .put("maxPx", if (distances.isEmpty()) JSONObject.NULL else sqrt(distances.last().toDouble()) / scale)
    }

    return JSONObject().put("searchRadiusPx", 2)
        .put("referenceToCompose", direction(before, after))
        .put("composeToReference", direction(after, before))
}

private fun internalGradients(pixels: IntArray, width: Int, height: Int, scale: Int): Array<IntArray> {
    val reach = maxOf(1, (scale + 2) / 3)
    return Array(2) { axis ->
        val stride = if (axis == 0) 1 else width
        val span = reach * stride
        val gradients = IntArray(pixels.size)
        val strength = IntArray(pixels.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val position = if (axis == 0) x else y
                val limit = if (axis == 0) width else height
                if (position !in reach until limit - reach) continue
                val i = y * width + x
                val before = pixels[i - span]
                val after = pixels[i + span]
                if (minOf(before ushr 24, pixels[i] ushr 24, after ushr 24) < 240) continue
                val red = (after ushr 16 and 255) - (before ushr 16 and 255)
                val green = (after ushr 8 and 255) - (before ushr 8 and 255)
                val blue = (after and 255) - (before and 255)
                val magnitude = maxOf(abs(red), abs(green), abs(blue))
                if (magnitude <= channelTolerance) continue
                strength[i] = magnitude
                gradients[i] = ((red + 256) shl 18) or ((green + 256) shl 9) or (blue + 256)
            }
        }
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = y * width + x
                if (strength[i] == 0) continue
                val previous = if ((if (axis == 0) x else y) > 0) strength[i - stride] else 0
                val next = if (if (axis == 0) x + 1 < width else y + 1 < height) strength[i + stride] else 0
                if (strength[i] < previous || strength[i] <= next) gradients[i] = 0
            }
        }
        gradients
    }
}

private fun sameColorTransition(first: Int, second: Int): Boolean {
    var dot = 0L
    var firstNorm = 0L
    var secondNorm = 0L
    for (shift in 0..18 step 9) {
        val a = (first ushr shift and 511) - 256
        val b = (second ushr shift and 511) - 256
        dot += a * b
        firstNorm += a * a
        secondNorm += b * b
    }
    return dot > 0 && 4 * dot * dot >= 3 * firstNorm * secondNorm
}

private fun largestComponent(mask: BooleanArray, width: Int, height: Int): Int {
    val count = mask.count { it }
    if (count == 0) return 0
    val queue = IntArray(count)
    var largest = 0
    for (start in mask.indices) {
        if (!mask[start]) continue
        mask[start] = false
        queue[0] = start
        var head = 0
        var end = 1
        while (head < end) {
            val position = queue[head++]
            val x = position % width
            val y = position / width
            for (row in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
                for (column in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                    val neighbor = row * width + column
                    if (!mask[neighbor]) continue
                    mask[neighbor] = false
                    queue[end++] = neighbor
                }
            }
        }
        largest = maxOf(largest, end)
    }
    return largest
}

private fun compareEdges(
    reference: BooleanArray, actual: BooleanArray, width: Int, height: Int, scale: Int,
): JSONObject {
    fun direction(source: BooleanArray, target: BooleanArray): JSONObject {
        val count = source.count { it }
        val result = JSONObject().put("points", count)
        if (count == 0) return result.put("p95Px", 0).put("maxPx", 0).put("overHalfPixel", 0)
        if (target.none { it }) return result.put("p95Px", JSONObject.NULL)
            .put("maxPx", JSONObject.NULL).put("overHalfPixel", count)
        val distances = if (source.contentEquals(target)) IntArray(source.size)
            else squaredDistances(target, width, height)
        val values = IntArray(count)
        var next = 0
        var unmatched = 0
        for (i in source.indices) {
            if (!source[i]) continue
            val distance = distances[i]
            values[next++] = distance
            if (4 * distance > scale * scale) unmatched++
        }
        values.sort()
        return result
            .put("p95Px", sqrt(values[ceil(count * 0.95).toInt() - 1].toDouble()) / scale)
            .put("maxPx", sqrt(values.last().toDouble()) / scale)
            .put("overHalfPixel", unmatched)
    }
    return JSONObject().put("referenceToCompose", direction(reference, actual))
        .put("composeToReference", direction(actual, reference))
}

private fun squaredDistances(mask: BooleanArray, width: Int, height: Int): IntArray {
    val missing = width * width + height * height
    val distances = IntArray(mask.size) { if (mask[it]) 0 else missing }
    val capacity = maxOf(width, height)
    val sites = IntArray(capacity)
    val boundaries = DoubleArray(capacity + 1)
    val buffer = IntArray(capacity)

    // Lower envelope of parabolas, applied once per axis for exact Euclidean distances.
    fun transformLine(start: Int, stride: Int, count: Int) {
        for (i in 0 until count) buffer[i] = distances[start + i * stride]
        var last = 0
        sites[0] = 0
        boundaries[0] = Double.NEGATIVE_INFINITY
        boundaries[1] = Double.POSITIVE_INFINITY
        for (i in 1 until count) {
            var crossing: Double
            do {
                val previous = sites[last]
                crossing = (buffer[i] + i * i - buffer[previous] - previous * previous) /
                    (2.0 * (i - previous))
                if (crossing > boundaries[last]) break
                last--
            } while (true)
            last++
            sites[last] = i
            boundaries[last] = crossing
            boundaries[last + 1] = Double.POSITIVE_INFINITY
        }
        last = 0
        for (i in 0 until count) {
            while (boundaries[last + 1] < i) last++
            val nearest = sites[last]
            val offset = i - nearest
            distances[start + i * stride] = buffer[nearest] + offset * offset
        }
    }
    for (y in 0 until height) transformLine(y * width, 1, width)
    for (x in 0 until width) transformLine(x, width, height)
    return distances
}
