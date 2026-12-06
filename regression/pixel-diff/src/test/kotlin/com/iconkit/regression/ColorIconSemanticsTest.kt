package com.iconkit.regression

import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import app.cash.paparazzi.Paparazzi
import app.cash.paparazzi.Snapshot
import app.cash.paparazzi.SnapshotHandler
import com.iconkit.core.ColorIcon
import com.iconkit.core.KitIcons
import com.iconkit.tabler.outline.Outline
import com.iconkit.tabler.outline.Send
import com.iconkit.tabler.outline.Tabler
import java.awt.image.BufferedImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ColorIconSemanticsTest {
    private lateinit var view: ComposeView
    private var descriptions: List<String>? = null

    @get:Rule
    val paparazzi = Paparazzi(snapshotHandler = object : SnapshotHandler {
        override fun newFrameHandler(snapshot: Snapshot, frameCount: Int, fps: Int) =
            object : SnapshotHandler.FrameHandler {
                override fun handle(image: BufferedImage) {
                    val root = view.getChildAt(0) as RootForTest
                    descriptions = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
                        .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                }

                override fun close() = Unit
            }

        override fun close() = Unit
    })

    @Test
    fun exposesTheContentDescription() {
        view = ComposeView(paparazzi.context).apply {
            setContent { ColorIcon(KitIcons.Tabler.Outline.Send, contentDescription = "Send message") }
        }
        paparazzi.snapshot(view)
        assertEquals(listOf("Send message"), descriptions)
    }
}
