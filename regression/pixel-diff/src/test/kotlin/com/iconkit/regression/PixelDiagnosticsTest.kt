package com.iconkit.regression

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PixelDiagnosticsTest {
    private val snapshots = PixelSnapshots(maximumSamples = 5, includeDiagnostics = true)
    @get:Rule val paparazzi = snapshots.paparazzi

    @Test
    fun measuresSubpixelTranslationInBothDirections() {
        val source = fixture("rectangle", """<path d="M4 4H20V20H4Z" fill="#ff0000"/>""")
        val identical = snapshots.check("diagnostic-identical", rectangle(0f), source).getJSONObject("diagnostics")
        val silhouette = identical.getJSONObject("silhouette")
        assertEquals(0.0, silhouette.getJSONObject("referenceToCompose").getDouble("maxPx"), 0.0)
        assertEquals(0, identical.getJSONObject("color").getInt("flatPixelsOver12"))
        val images = File(requireNotNull(System.getProperty("iconkit.pixelReports")))
        val transparent = ImageIO.read(images.resolve("diagnostic-identical/compose-transparent-samples.png"))
        assertEquals(0, transparent.getRGB(0, 0) ushr 24)
        assertEquals(255, transparent.getRGB(480, 480) ushr 24)

        for ((suffix, offset) in listOf("quarter" to 0.25f, "half" to 0.5f, "one" to 1f)) {
            val report = snapshots.check(
                "diagnostic-shift-$suffix", rectangle(offset / 8), source, enforceThreshold = false,
            )
            val edges = report.getJSONObject("diagnostics").getJSONObject("silhouette")
            for (direction in listOf("referenceToCompose", "composeToReference")) {
                val distance = edges.getJSONObject(direction).getDouble("p95Px")
                assertTrue("$suffix $direction measured $distance px", distance in 0.1..1.2)
                assertEquals(offset.toDouble(), distance, 0.21)
            }
        }
    }

    @Test
    fun locatesAMissingSectionOfAFineStroke() {
        val source = fixture("stroke", """<path d="M12 4h.25v16H12Z" fill="#ffffff"/>""")
        val broken = vector("broken") {
            addPath(nodes("M12 4h.25v7H12Z M12 13h.25v7H12Z"), fill = SolidColor(Color.White))
        }
        val report = snapshots.check("diagnostic-broken-stroke", broken, source, enforceThreshold = false)
        val diagnostics = report.getJSONObject("diagnostics")
        val edges = diagnostics.getJSONObject("silhouette")
        assertTrue(edges.getJSONObject("referenceToCompose").getDouble("maxPx") >= 7.0)
        assertTrue(edges.getJSONObject("composeToReference").getDouble("maxPx") <= 1.0)
        val internal = diagnostics.getJSONObject("internalEdges")
        assertEquals(0, internal.getJSONObject("referenceToCompose").getInt("points"))
        assertEquals(0, internal.getJSONObject("composeToReference").getInt("points"))
    }

    @Test
    fun measuresInternalColorBoundaryWithoutMovingTheSilhouette() {
        val source = fixture("color-boundary", """<path d="M4 4H20V20H4Z" fill="#ffffff"/>
            <path d="M12 4H20V20H12Z" fill="#000000"/>""")
        fun measure(name: String, boundary: Float) = snapshots.check(
            name, vector(name) {
                addPath(nodes("M4 4H20V20H4Z"), fill = SolidColor(Color.White))
                addPath(nodes("M${boundary} 4H20V20H${boundary}Z"), fill = SolidColor(Color.Black))
            }, source, enforceThreshold = false,
        ).getJSONObject("diagnostics")
        val shifted = measure("diagnostic-internal-shift", 12.125f)
        assertEquals(0.0, shifted.getJSONObject("silhouette").getJSONObject("referenceToCompose")
            .getDouble("maxPx"), 0.0)
        val reverse = shifted.getJSONObject("internalEdges").getJSONObject("composeToReference")
        assertEquals(1.0, reverse.getDouble("p95Px"), 0.2)
        val distant = measure("diagnostic-internal-unmatched", 13f)
            .getJSONObject("internalEdges").getJSONObject("referenceToCompose")
        assertTrue(distant.getInt("largestUnmatchedComponentSamples") > 100)
        assertTrue(distant.isNull("p95Px"))
    }

    @Test
    fun detectsAMissingTranslucentStrokeBelowHalfAlpha() {
        val source = fixture("translucent-stroke",
            """<path d="M12 4h.25v16H12Z" fill="#ffffff" fill-opacity=".25"/>""")
        val broken = vector("broken translucent stroke") {
            addPath(nodes("M12 4h.25v7H12Z M12 13h.25v7H12Z"), fill = SolidColor(Color.White.copy(alpha = 0.25f)))
        }
        val diagnostics = snapshots.check("diagnostic-translucent-stroke", broken, source, enforceThreshold = false)
            .getJSONObject("diagnostics")
        assertEquals(0, diagnostics.getJSONObject("silhouette").getJSONObject("referenceToCompose").getInt("points"))
        assertTrue(diagnostics.getJSONObject("lowAlphaSilhouette").getJSONObject("referenceToCompose")
            .getDouble("maxPx") >= 7.0)
        assertTrue(diagnostics.getJSONObject("color").getDouble("localAlphaMeanPeak") > 25)
    }

    @Test
    fun reportsOpacityChangesInsideAGradient() {
        val source = fixture(
            "gradient",
            """<defs><linearGradient id="g"><stop stop-color="#ff0000" stop-opacity=".25"/>
               <stop offset="1" stop-color="#ff0000"/></linearGradient></defs>
               <path d="M4 4H20V20H4Z" fill="url(#g)"/>""",
        )
        fun gradient(alpha: Float) = vector("gradient") {
            addPath(nodes("M4 4H20V20H4Z"), fill = Brush.linearGradient(
                colors = listOf(Color.Red.copy(alpha = alpha), Color.Red),
                start = Offset(4f, 0f), end = Offset(20f, 0f),
            ))
        }
        val baseline = snapshots.check("diagnostic-gradient-baseline", gradient(0.25f), source)
        val baselineColors = baseline.getJSONObject("diagnostics").getJSONObject("color")
        assertEquals(0, baselineColors.getInt("flatPixelsOver12"))
        val image = ImageIO.read(File(requireNotNull(System.getProperty("iconkit.pixelReports")))
            .resolve("diagnostic-gradient-baseline/compose-transparent-samples.png"))
        val alpha = image.getRGB(480, 480) ushr 24
        assertTrue("Expected partial alpha, got $alpha", alpha in 150..170)

        val faulty = snapshots.check(
            "diagnostic-gradient-opacity", gradient(0.55f), source, enforceThreshold = false,
        )
        val colors = faulty.getJSONObject("diagnostics").getJSONObject("color")
        assertTrue(colors.getInt("flatPixelsOver12") > 1000)
        assertTrue(colors.getDouble("localMeanPeak") > 50)
    }

    private fun rectangle(x: Float) = vector("rectangle") {
        addGroup(translationX = x)
        addPath(nodes("M4 4H20V20H4Z"), fill = SolidColor(Color.Red))
        clearGroup()
    }

    private fun vector(name: String, build: ImageVector.Builder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(build).build()

    private fun nodes(path: String) = PathParser().parsePathString(path).toNodes()

    private fun fixture(name: String, content: String): String {
        val directory = File(requireNotNull(System.getProperty("iconkit.pixelReports")), "diagnostic-fixtures")
        directory.mkdirs()
        return directory.resolve("$name.svg").apply {
            writeText("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">$content</svg>""")
        }.absolutePath
    }
}
