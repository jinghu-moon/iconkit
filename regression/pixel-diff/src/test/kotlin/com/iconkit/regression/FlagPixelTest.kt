package com.iconkit.regression

import androidx.compose.ui.unit.dp
import com.iconkit.core.KitIcons
import com.iconkit.flags.rect.Aq
import com.iconkit.flags.rect.Bz
import com.iconkit.flags.rect.Mx
import com.iconkit.flags.rect.Rect
import com.iconkit.flags.square.Mx as SquareMexico
import com.iconkit.flags.square.Square
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FlagPixelTest {
    private val snapshots = PixelSnapshots(samplesPerAxis = 3)

    @get:Rule val paparazzi = snapshots.paparazzi

    @Test fun comparesRectangularBelize() {
        val belize = KitIcons.Flags.Rect.Bz
        assertEquals(32.dp, belize.defaultWidth)
        assertEquals(24.dp, belize.defaultHeight)
        snapshots.check("flags-rect-belize", belize, "assets/upstream/flag-icons/flags/4x3/bz.svg", "flag-icons-4x3/flat/Bz")
    }

    @Test fun comparesRectangularMexico() {
        snapshots.check("flags-rect-mexico", KitIcons.Flags.Rect.Mx, "assets/upstream/flag-icons/flags/4x3/mx.svg", "flag-icons-4x3/flat/Mx")
    }

    @Test fun comparesRectangularAntarctica() {
        snapshots.check("flags-rect-antarctica", KitIcons.Flags.Rect.Aq, "assets/upstream/flag-icons/flags/4x3/aq.svg", "flag-icons-4x3/flat/Aq")
    }

    @Test fun comparesSquareFlag() {
        val mexico = KitIcons.Flags.Square.SquareMexico
        assertEquals(24.dp, mexico.defaultWidth)
        assertEquals(24.dp, mexico.defaultHeight)
        snapshots.check("flags-square-mexico", mexico, "assets/upstream/flag-icons/flags/1x1/mx.svg", "flag-icons-1x1/flat/Mx")
    }
}
