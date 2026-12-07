package com.iconkit.regression

import com.iconkit.core.KitIcons
import com.iconkit.regression.baseline.Baseline
import com.iconkit.regression.baseline.Complex as BaselineComplex
import com.iconkit.regression.fixture.Complex
import com.iconkit.regression.fixture.Fixture
import java.io.File
import javax.imageio.ImageIO
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class GeneratedShapePixelTest {
    private val snapshots = PixelSnapshots(maximumSamples = 3)

    @get:Rule val paparazzi = snapshots.paparazzi

    @Test fun comparesSplitPathsAndClipGroups() {
        val source = requireNotNull(System.getProperty("iconkit.shapeFixture"))
        snapshots.check("generated-shape", KitIcons.Fixture.Complex, source)
        snapshots.check("generated-shape-baseline", KitIcons.Baseline.BaselineComplex, source)
        val reports = File(requireNotNull(System.getProperty("iconkit.pixelReports")))
        val compact = ImageIO.read(reports.resolve("generated-shape/compose.png"))
        val baseline = ImageIO.read(reports.resolve("generated-shape-baseline/compose.png"))
        val diff = comparePixels(baseline, compact)
        val compactBytes = propertyFile("shapeCompactSource").length()
        val baselineBytes = propertyFile("shapeBaselineSource").length()
        ImageIO.write(diff.image, "png", reports.resolve("generated-shape/optimization-diff.png"))
        reports.resolve("generated-shape/optimization.json").writeText(
            JSONObject()
                .put("baselineBytes", baselineBytes)
                .put("optimizedBytes", compactBytes)
                .put("differentPixels", diff.differences)
                .toString() + "\n",
        )
        assertEquals(0, diff.differences)
        check(compactBytes > 0 && compactBytes < baselineBytes)
    }

    private fun propertyFile(name: String) = File(requireNotNull(System.getProperty("iconkit.$name")))
}
