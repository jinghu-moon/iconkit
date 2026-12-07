package com.iconkit.regression

import java.awt.image.BufferedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PixelComparisonTest {
    @Test
    fun ignoresFullyTransparentRgbAndAcceptsTheChannelThreshold() {
        val reference = canvas(4, 3)
        val composed = canvas(4, 3)
        reference.setRGB(0, 0, 0x00aa00cc)
        composed.setRGB(0, 0, 0x000000ff)
        reference.setRGB(0, 1, 0xff000000.toInt())
        composed.setRGB(0, 1, 0xff0c0000.toInt())
        assertEquals("pass", comparePixels(reference, composed).status)

        composed.setRGB(0, 1, 0xff0d0000.toInt())
        assertEquals(1, comparePixels(reference, composed).differences)
        assertEquals(1.0 / 12, comparePixels(reference, composed).ratio, 0.0)
    }

    @Test
    fun distinguishesTheInclusiveRatioThresholdFromFailure() {
        val reference = canvas(40, 25)
        val composed = canvas(40, 25)
        for (x in 0 until 5) composed.setRGB(x, 0, 0xff000000.toInt())
        assertEquals(0.005, comparePixels(reference, composed).ratio, 0.0)
        assertEquals("warn", comparePixels(reference, composed).status)
        composed.setRGB(5, 0, 0xffff0000.toInt())
        assertEquals("fail", comparePixels(reference, composed).status)
    }

    @Test
    fun rejectsUnequalCanvases() {
        assertThrows(IllegalArgumentException::class.java) {
            comparePixels(canvas(3, 4), canvas(4, 3))
        }
    }

    private fun canvas(width: Int, height: Int) =
        BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
}
