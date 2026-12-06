package com.iconkit.regression

import java.awt.image.BufferedImage
import kotlin.math.abs

internal data class PixelResult(
    val differences: Int,
    val total: Int,
    val image: BufferedImage,
) {
    val ratio get() = differences.toDouble() / total
    val status get() = when {
        differences == 0 -> "pass"
        differences.toLong() * 1000 <= total.toLong() * 3 -> "warn"
        else -> "fail"
    }
}

internal fun comparePixels(reference: BufferedImage, actual: BufferedImage): PixelResult {
    require(reference.width == actual.width && reference.height == actual.height) {
        "Canvas mismatch. Reference is ${reference.width}×${reference.height}, actual is ${actual.width}×${actual.height}"
    }
    val diff = BufferedImage(reference.width, reference.height, BufferedImage.TYPE_INT_ARGB)
    var differences = 0
    for (y in 0 until reference.height) {
        for (x in 0 until reference.width) {
            val before = premultiply(reference.getRGB(x, y))
            val after = premultiply(actual.getRGB(x, y))
            if ((0..24 step 8).any { shift ->
                abs((before ushr shift and 255) - (after ushr shift and 255)) > 12
            }) {
                differences++
                diff.setRGB(x, y, 0xffff2d55.toInt())
            }
        }
    }
    return PixelResult(differences, reference.width * reference.height, diff)
}

private fun premultiply(argb: Int): Int {
    val alpha = argb ushr 24
    var result = alpha shl 24
    for (shift in 0..16 step 8) {
        val channel = argb ushr shift and 255
        result = result or (((channel * alpha + 127) / 255) shl shift)
    }
    return result
}
