package com.iconkit.regression

import androidx.compose.ui.graphics.Color

import com.iconkit.core.KitIcons
import com.iconkit.devicon.Devicon
import com.iconkit.devicon.KotlinOriginal
import com.iconkit.lobe.AkashchatColor
import com.iconkit.lobe.BingColor
import com.iconkit.lobe.Lobe
import com.iconkit.lobe.Openai
import com.iconkit.thesvg.Japan
import com.iconkit.thesvg.TheSvg
import org.junit.Rule
import org.junit.Test

class BrandPacksPixelTest {
    private val snapshots = PixelSnapshots(maximumSamples = 3)

    @get:Rule val paparazzi = snapshots.paparazzi

    @Test fun comparesLobeLinearGradient() {
        snapshots.check(
            "lobe-akashchat", KitIcons.Lobe.AkashchatColor,
            "assets/upstream/lobe-icons/packages/static-svg/icons/akashchat-color.svg", "lobe-icons/flat/AkashchatColor",
        )
    }

    @Test fun comparesLobeMonochrome() {
        snapshots.check(
            "lobe-openai", KitIcons.Lobe.Openai,
            "assets/upstream/lobe-icons/packages/static-svg/icons/openai.svg", "lobe-icons/flat/Openai",
        )
    }

    @Test fun comparesLobeEllipticalGradient() {
        snapshots.check(
            "lobe-bing", KitIcons.Lobe.BingColor,
            "assets/upstream/lobe-icons/packages/static-svg/icons/bing-color.svg", "lobe-icons/flat/BingColor",
        )
    }

    @Test fun tintsLobeMonochrome() {
        snapshots.check(
            "lobe-openai-tinted", KitIcons.Lobe.Openai,
            "assets/upstream/lobe-icons/packages/static-svg/icons/openai.svg", tint = Color(0xff00cc77),
        )
    }

    @Test fun comparesDeviconOriginal() {
        snapshots.check(
            "devicon-kotlin", KitIcons.Devicon.KotlinOriginal,
            "assets/upstream/devicon/icons/kotlin/kotlin-original.svg", "devicon/flat/KotlinOriginal",
            displayHeight = 24f,
        )
    }

    @Test fun comparesReviewedTheSvgAsset() {
        snapshots.check(
            "thesvg-japan", KitIcons.TheSvg.Japan,
            "assets/upstream/thesvg/public/icons/flag-jp/default.svg", "thesvg/flat/Japan",
        )
    }
}
