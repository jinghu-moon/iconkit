package com.iconkit.consumer

import androidx.compose.ui.graphics.vector.ImageVector
import com.iconkit.core.KitIcons
import com.iconkit.devicon.Devicon
import com.iconkit.devicon.KotlinOriginal
import com.iconkit.flags.rect.Bz
import com.iconkit.flags.rect.Rect
import com.iconkit.flags.square.Mx
import com.iconkit.flags.square.Square
import com.iconkit.lobe.AkashchatColor
import com.iconkit.lobe.Lobe
import com.iconkit.thesvg.Japan
import com.iconkit.thesvg.TheSvg

internal val selectedIcon: ImageVector
    get() {
        check(KitIcons.Lobe.AkashchatColor.name == "AkashchatColor")
        check(KitIcons.Devicon.KotlinOriginal.name == "KotlinOriginal")
        check(KitIcons.Flags.Rect.Bz.name == "Bz")
        check(KitIcons.Flags.Square.Mx.name == "Mx")
        return KitIcons.TheSvg.Japan
    }
