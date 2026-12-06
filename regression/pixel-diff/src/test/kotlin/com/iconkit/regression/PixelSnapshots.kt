package com.iconkit.regression

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.cash.paparazzi.Snapshot
import app.cash.paparazzi.SnapshotHandler
import com.android.ide.common.rendering.api.SessionParams
import com.android.resources.Density
import com.iconkit.core.ColorIcon
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertNotEquals
import org.json.JSONObject


internal class PixelSnapshots {
    private lateinit var frame: BufferedImage

    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(
            density = Density.MEDIUM,
            screenWidth = 512,
            screenHeight = 512,
            softButtons = false,
        ),
        renderingMode = SessionParams.RenderingMode.SHRINK,
        snapshotHandler = object : SnapshotHandler {
            override fun newFrameHandler(snapshot: Snapshot, frameCount: Int, fps: Int) =
                object : SnapshotHandler.FrameHandler {
                    override fun handle(image: BufferedImage) {
                        frame = image
                    }

                    override fun close() = Unit
                }

            override fun close() = Unit
        },
    )

    fun check(name: String, icon: ImageVector, relative: String, iconId: String? = null, stroke: Double? = null) {
        val width = (icon.defaultWidth.value * 8).toInt()
        val height = (icon.defaultHeight.value * 8).toInt()
        val root = File(requireNotNull(System.getProperty("iconkit.root")))
        val executable = requireNotNull(System.getProperty("iconkit.generator"))
        val directory = File(requireNotNull(System.getProperty("iconkit.pixelReports")), name)
        directory.mkdirs()
        val reference = File(directory, "reference.png")
        val source = File(root, relative)
        val process = ProcessBuilder(executable, "render-ref", source.path, reference.path, "--width", "$width", "--height", "$height")
            .redirectErrorStream(true)
            .start()
        val diagnostics = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0) { diagnostics }
        val referenceFrame = renderOnBackground(ImageIO.read(reference))
        ImageIO.write(referenceFrame, "png", reference)
        paparazzi.snapshot(name = name) {
            ColorIcon(
                icon,
                contentDescription = null,
                modifier = Modifier.requiredSize(width.dp, height.dp).background(Color(0xff303030)),
            )
        }

        ImageIO.write(frame, "png", File(directory, "compose.png"))
        val diff = comparePixels(referenceFrame, frame)
        ImageIO.write(diff.image, "png", File(directory, "diff.png"))
        val report = JSONObject()
            .put("id", name).put("width", width).put("height", height).put("scale", 8)
            .put("background", "#303030").put("environment", "Paparazzi · Pixel 5 · mdpi")
            .put("differentPixels", diff.differences).put("diffRatio", diff.ratio).put("status", diff.status)
        if (stroke != null) report.put("stroke", stroke)
        if (iconId != null) {
            val internal = iconId.startsWith("custom/")
            val manifestPath = if (internal) "internal/manifest.json" else "manifest.json"
            val manifest = JSONObject(File(root, "build/generated/iconkit/$manifestPath").readText())
            val icons = manifest.getJSONArray("icons")
            val entry = (0 until icons.length()).asSequence().map(icons::getJSONObject)
                .first { it.getString("iconId") == iconId }
            check(entry.getString("source") == relative)
            report.put("iconId", iconId).put("sourceSha", entry.getString("sourceSha"))
            val library = relative.removePrefix("assets/upstream/").substringBefore('/')
            report.put("version", manifest.optJSONObject("upstream")?.optJSONObject(library)?.optString("tag").orEmpty())
        }
        File(directory, "result.json").writeText(report.toString() + "\n")
        assertNotEquals("See $directory (diff ratio ${diff.ratio})", "fail", diff.status)
    }

    private fun renderOnBackground(image: BufferedImage): BufferedImage {
        val result = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        val canvas = result.createGraphics()
        try {
            canvas.color = java.awt.Color(0x303030)
            canvas.fillRect(0, 0, image.width, image.height)
            canvas.drawImage(image, 0, 0, null)
        } finally {
            canvas.dispose()
        }
        return result
    }
}
