package com.iconkit.regression

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Icon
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
import kotlin.math.roundToInt


internal class PixelSnapshots(
    private val maximumSamples: Int = 1,
    private val includeDiagnostics: Boolean = java.lang.Boolean.getBoolean("iconkit.pixelDiagnostics"),
) {
    private val frameLimit = 4096
    private lateinit var frame: BufferedImage

    val paparazzi = Paparazzi(
        theme = "IconKitPixelTheme",
        deviceConfig = DeviceConfig.PIXEL_5.copy(
            density = Density.MEDIUM,
            screenWidth = frameLimit,
            screenHeight = frameLimit,
            softButtons = false,
        ),
        renderingMode = SessionParams.RenderingMode.SHRINK,
        useDeviceResolution = true,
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

    fun check(
        name: String,
        icon: ImageVector,
        relative: String,
        iconId: String? = null,
        stroke: Double? = null,
        displayHeight: Float = icon.defaultHeight.value,
        tint: Color? = null,
        enforceThreshold: Boolean = true,
        entry: JSONObject? = null,
    ): JSONObject {
        val height = (displayHeight * 8).roundToInt()
        val width = (height * icon.defaultWidth.value / icon.defaultHeight.value).roundToInt()
        val samplesPerAxis = minOf(maximumSamples, frameLimit / maxOf(width, height))
        require(samplesPerAxis >= 1) { "Canvas ${width}×${height} exceeds Paparazzi's frame limit" }
        val root = File(requireNotNull(System.getProperty("iconkit.root")))
        val executable = requireNotNull(System.getProperty("iconkit.generator"))
        val directory = File(requireNotNull(System.getProperty("iconkit.pixelReports")), name)
        directory.mkdirs()
        val reference = File(directory, "reference.png")
        val rawReference = File(directory, "reference-samples.png")
        val original = File(relative).let { if (it.isAbsolute) it else File(root, relative) }
        val source = if (tint == null) original else File(directory, "tinted.svg").apply {
            val svg = original.readText()
            check("fill=\"currentColor\"" in svg)
            writeText(svg.replace("fill=\"currentColor\"", "fill=\"#00cc77\""))
        }
        val renderWidth = width * samplesPerAxis
        val renderHeight = height * samplesPerAxis
        val process = ProcessBuilder(executable, "render-ref", source.path, rawReference.path, "--width", "$renderWidth", "--height", "$renderHeight")
            .redirectErrorStream(true)
            .start()
        val diagnostics = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0) { diagnostics }
        val referenceSamples = ImageIO.read(rawReference)
        val referenceFrame = averageSamples(renderOnBackground(referenceSamples), samplesPerAxis)
        ImageIO.write(referenceFrame, "png", reference)
        paparazzi.snapshot(name = name) {
            val bounds = Modifier.requiredSize(renderWidth.dp, renderHeight.dp).background(Color(0xff303030))
            if (tint == null) ColorIcon(icon, contentDescription = null, modifier = bounds)
            else Icon(icon, contentDescription = null, modifier = bounds, tint = tint)
        }

        checkFrame(frame, renderWidth, renderHeight)
        if (samplesPerAxis > 1) ImageIO.write(frame, "png", File(directory, "compose-samples.png"))
        val composeFrame = averageSamples(frame, samplesPerAxis)
        ImageIO.write(composeFrame, "png", File(directory, "compose.png"))
        val diff = comparePixels(referenceFrame, composeFrame)
        ImageIO.write(diff.image, "png", File(directory, "diff.png"))
        val report = JSONObject()
            .put("id", name).put("width", width).put("height", height).put("scale", 8)
            .put("background", "#303030").put("environment", "Paparazzi · Pixel 5 · mdpi")
            .put("differentPixels", diff.differences).put("diffRatio", diff.ratio).put("status", diff.status)
            .put("samplesPerAxis", samplesPerAxis)
        val transparentSamples = File(directory, "compose-transparent-samples.png")
        if (includeDiagnostics) {
            paparazzi.snapshot(name = "$name-transparent") {
                val bounds = Modifier.requiredSize(renderWidth.dp, renderHeight.dp)
                if (tint == null) ColorIcon(icon, contentDescription = null, modifier = bounds)
                else Icon(icon, contentDescription = null, modifier = bounds, tint = tint)
            }
            checkFrame(frame, renderWidth, renderHeight)
            ImageIO.write(frame, "png", transparentSamples)
            report.put("diagnostics", diagnosePixels(referenceSamples, frame, samplesPerAxis))
        } else {
            java.nio.file.Files.deleteIfExists(transparentSamples.toPath())
        }
        if (stroke != null) report.put("stroke", stroke)
        if (entry != null) {
            report.put("iconId", entry.getString("iconId")).put("sourceSha", entry.getString("sourceSha"))
            report.put("version", entry.optString("upstreamVersion"))
        } else if (iconId != null) {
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
        if (enforceThreshold) assertNotEquals("See $directory (diff ratio ${diff.ratio})", "fail", diff.status)
        return report
    }

    private fun checkFrame(image: BufferedImage, width: Int, height: Int) {
        check(image.width == width && image.height == height) {
            "Expected a ${width}x${height} screenshot, received ${image.width}x${image.height}"
        }
    }

    private fun averageSamples(image: BufferedImage, scale: Int): BufferedImage {
        if (scale == 1) return image
        require(image.width % scale == 0 && image.height % scale == 0)
        val result = BufferedImage(image.width / scale, image.height / scale, BufferedImage.TYPE_INT_RGB)
        val samples = scale * scale
        for (y in 0 until result.height) {
            for (x in 0 until result.width) {
                var red = 0
                var green = 0
                var blue = 0
                for (dy in 0 until scale) {
                    for (dx in 0 until scale) {
                        val rgb = image.getRGB(x * scale + dx, y * scale + dy)
                        red += rgb ushr 16 and 0xff
                        green += rgb ushr 8 and 0xff
                        blue += rgb and 0xff
                    }
                }
                val r = (red + samples / 2) / samples
                val g = (green + samples / 2) / samples
                val b = (blue + samples / 2) / samples
                result.setRGB(x, y, (r shl 16) or (g shl 8) or b)
            }
        }
        return result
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
