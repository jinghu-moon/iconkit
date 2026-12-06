package com.iconkit.consumer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.Paparazzi
import com.iconkit.core.ColorIcon
import org.junit.Rule
import org.junit.Test

class IconScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi()

    @Test
    fun rendersPublishedIcon() {
        paparazzi.snapshot {
            Row(Modifier.background(Color.White)) {
                ColorIcon(selectedIcon, contentDescription = "Selected icon")
            }
        }
    }
}
