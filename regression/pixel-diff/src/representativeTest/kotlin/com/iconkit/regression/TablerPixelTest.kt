package com.iconkit.regression

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.iconkit.core.KitIcons
import com.iconkit.tabler.filled.Filled
import com.iconkit.tabler.filled.Home
import com.iconkit.tabler.outline.AdjustmentsQuestion
import com.iconkit.tabler.outline.Outline
import com.iconkit.tabler.outline.Send
import org.junit.Rule
import org.junit.Test


class TablerPixelTest {
    private val snapshots = PixelSnapshots()

    @get:Rule
    val paparazzi = snapshots.paparazzi

    @Test
    fun comparesOutlineAndDynamicDefault() {
        val icons = KitIcons.Tabler.Outline
        snapshots.check("tabler-outline-send", icons.Send, "assets/upstream/tabler/icons/outline/send.svg", "tabler-outline/outline/Send")
        snapshots.check("tabler-dynamic-send", icons.Send(2f), "assets/upstream/tabler/icons/outline/send.svg", "tabler-outline/outline/Send", stroke = 2.0)
    }

    @Test
    fun comparesFilled() {
        snapshots.check("tabler-filled-home", KitIcons.Tabler.Filled.Home, "assets/upstream/tabler/icons/filled/home.svg", "tabler-filled/filled/Home")
    }

    @Test
    fun preservesMicroOffset() {
        snapshots.check("tabler-outline-adjustments-question", KitIcons.Tabler.Outline.AdjustmentsQuestion, "assets/upstream/tabler/icons/outline/adjustments-question.svg", "tabler-outline/outline/AdjustmentsQuestion")
    }

    @Test
    fun comparesScaledNonSquareEvenOddFixture() {
        val vector = ImageVector.Builder("EvenOddFixture", 48.dp, 24.dp, 48f, 24f)
            .path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                moveTo(2f, 2f)
                horizontalLineTo(46f)
                verticalLineTo(22f)
                horizontalLineTo(2f)
                close()
                moveTo(8f, 8f)
                horizontalLineTo(40f)
                verticalLineTo(16f)
                horizontalLineTo(8f)
                close()
            }
            .build()
        snapshots.check("fixture-even-odd-48x24", vector, "regression/pixel-diff/fixtures/even-odd-48x24.svg")
    }
}
