package com.iconkit.regression

import com.iconkit.core.KitIcons
import com.iconkit.lucide.Lucide
import com.iconkit.lucide.Send
import com.iconkit.phosphor.duotone.Duotone
import com.iconkit.phosphor.duotone.PaperPlaneTilt as PaperPlaneTiltDuotone
import com.iconkit.phosphor.fill.Fill
import com.iconkit.phosphor.fill.PaperPlaneTilt as PaperPlaneTiltFill
import org.junit.Rule
import org.junit.Test

class GeneralPacksPixelTest {
    private val snapshots = PixelSnapshots()

    @get:Rule val paparazzi = snapshots.paparazzi

    @Test fun comparesLucideRoundStroke() {
        snapshots.check("lucide-outline-send", KitIcons.Lucide.Send(2f), "assets/upstream/lucide/icons/send.svg", "lucide/outline/Send", 2.0)
    }

    @Test fun comparesPhosphorFillAndDuotone() {
        snapshots.check("phosphor-fill-paper-plane-tilt", KitIcons.Phosphor.Fill.PaperPlaneTiltFill,
            "assets/upstream/phosphor/assets/fill/paper-plane-tilt-fill.svg", "phosphor-fill/filled/PaperPlaneTilt")
        snapshots.check("phosphor-duotone-paper-plane-tilt", KitIcons.Phosphor.Duotone.PaperPlaneTiltDuotone,
            "assets/upstream/phosphor/assets/duotone/paper-plane-tilt-duotone.svg", "phosphor-duotone/duotone/PaperPlaneTilt")
    }
}
