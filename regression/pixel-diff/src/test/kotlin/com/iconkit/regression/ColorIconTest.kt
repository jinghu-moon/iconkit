package com.iconkit.regression

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.Paparazzi
import com.iconkit.core.ColorIcon
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ColorIconTest {
    @get:Rule
    val paparazzi = Paparazzi()

    @Test
    fun rendersBothColorsOnANonSquareCanvas() {
        val icon = ImageVector.Builder("Two colors", 48.dp, 24.dp, 48f, 24f)
            .addPath(
                pathData = PathParser().parsePathString("M0 0H24V24H0Z").toNodes(),
                fill = SolidColor(Color.Red),
            )
            .addPath(
                pathData = PathParser().parsePathString("M24 0H48V24H24Z").toNodes(),
                fill = SolidColor(Color.Blue),
            )
            .build()
        assertEquals(48.dp, icon.defaultWidth)
        assertEquals(24.dp, icon.defaultHeight)

        paparazzi.snapshot {
            Row(Modifier.background(Color.White)) {
                ColorIcon(icon, contentDescription = "Two colors")
            }
        }
    }
}
