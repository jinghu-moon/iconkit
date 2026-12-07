package com.iconkit.animated

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AnimatedIconTest {
    @get:Rule val compose = createComposeRule()

    @Test fun revealsStrokeAndShowsTheCompletePathWhenDisabled() {
        val enabled = mutableStateOf(true)
        val path = PathParser().parsePathString("M2 12H22").toNodes()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            AnimatedStrokeIcon(
                path, SolidColor(Color.Red), 2f, 48.dp, 48.dp, 24f, 24f,
                contentDescription = "Stroke", trigger = 1, enabled = enabled.value,
                durationMillis = 320,
            )
        }
        fun isRedAt(fraction: Float): Boolean {
            val pixels = compose.onNodeWithContentDescription("Stroke").captureToImage().toPixelMap()
            val color = pixels[(pixels.width * fraction).toInt(), pixels.height / 2]
            return color.red > 0.9f && color.green < 0.1f && color.blue < 0.1f
        }
        assertTrue(!isRedAt(0.25f))
        compose.mainClock.advanceTimeBy(200)
        assertTrue(isRedAt(0.25f))
        assertTrue(!isRedAt(0.75f))
        compose.runOnIdle { enabled.value = false }
        compose.mainClock.advanceTimeByFrame()
        assertTrue(isRedAt(0.75f))
    }

    @Test fun animatesRestartsCancelsAndDisposes() {
        val trigger = mutableStateOf<Int?>(1)
        val enabled = mutableStateOf(true)
        val visible = mutableStateOf(true)
        val frames = mutableListOf<Float>()
        val icon = ImageVector.Builder("Fixture", 24.dp, 24.dp, 24f, 24f).build()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            if (visible.value) {
                AnimatedIcon(
                    icon, "Animated fixture", trigger = trigger.value, enabled = enabled.value,
                    motion = IconMotion.Rotate(), durationMillis = 320,
                    onProgress = { frames += it },
                )
            }
        }
        compose.onNodeWithContentDescription("Animated fixture").assertExists()
        compose.runOnIdle { assertEquals(0f, frames.first(), 0f) }
        compose.mainClock.advanceTimeBy(160)
        compose.runOnIdle { assertTrue(frames.last() in 0.01f..0.99f) }
        compose.runOnIdle { trigger.value = 2 }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertEquals(0f, frames.last(), 0f) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertEquals(1f, frames.last(), 0f) }
        compose.runOnIdle { trigger.value = 3 }
        compose.mainClock.advanceTimeBy(120)
        compose.runOnIdle { trigger.value = null }
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle { assertEquals(1f, frames.last(), 0f) }
        compose.runOnIdle {
            enabled.value = false
            trigger.value = 4
        }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertEquals(1f, frames.last(), 0f) }
        compose.runOnIdle {
            enabled.value = true
            trigger.value = 5
        }
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle { visible.value = false }
        compose.mainClock.advanceTimeByFrame()
        val last = compose.runOnIdle { frames.size }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertEquals(last, frames.size) }
        compose.onNodeWithContentDescription("Animated fixture").assertDoesNotExist()
    }
}
