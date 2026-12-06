package com.iconkit.regression

import com.iconkit.core.KitIcons
import com.iconkit.custom.CapsLock
import com.iconkit.custom.Filled
import com.iconkit.custom.ImeZhLowerHalf
import com.iconkit.custom.Outline
import org.junit.Rule
import org.junit.Test

class CustomPixelTest {
    private val snapshots = PixelSnapshots()

    @get:Rule
    val paparazzi = snapshots.paparazzi

    @Test
    fun comparesBothStylesAndNonSquareCanvas() {
        snapshots.check("custom-outline-caps-lock", KitIcons.Custom.Outline.CapsLock, "assets/custom/outline/caps-lock.svg", "custom/outline/CapsLock")
        snapshots.check("custom-filled-caps-lock", KitIcons.Custom.Filled.CapsLock, "assets/custom/filled/caps-lock.svg", "custom/filled/CapsLock")
        snapshots.check("custom-outline-ime-zh-lower-half", KitIcons.Custom.Outline.ImeZhLowerHalf, "assets/custom/outline/ime-zh-lower-half.svg", "custom/outline/ImeZhLowerHalf")
    }
}
