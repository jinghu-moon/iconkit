package com.iconkit.consumer

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import com.iconkit.core.ColorIcon
import com.iconkit.core.KitIcons
import com.iconkit.tabler.filled.Filled
import com.iconkit.tabler.filled.Home
import com.iconkit.tabler.outline.Outline
import com.iconkit.tabler.outline.Send

internal val selectedIcon get() = KitIcons.Tabler.Outline.Send

@Composable
internal fun RenderIcons() {
    Row {
        ColorIcon(KitIcons.Tabler.Outline.Send, contentDescription = "Send")
        ColorIcon(KitIcons.Tabler.Filled.Home, contentDescription = "Home")
    }
}
