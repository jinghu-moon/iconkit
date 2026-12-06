package com.iconkit.consumer

import com.iconkit.core.KitIcons
import com.iconkit.lucide.Lucide
import com.iconkit.lucide.Send as LucideSend
import com.iconkit.phosphor.bold.Bold
import com.iconkit.phosphor.bold.Heart as BoldHeart
import com.iconkit.phosphor.duotone.Duotone
import com.iconkit.phosphor.duotone.Heart as DuotoneHeart
import com.iconkit.phosphor.fill.Fill
import com.iconkit.phosphor.fill.Heart as FillHeart
import com.iconkit.phosphor.light.Light
import com.iconkit.phosphor.light.Heart as LightHeart
import com.iconkit.phosphor.regular.Regular
import com.iconkit.phosphor.regular.Heart as RegularHeart
import com.iconkit.phosphor.thin.Thin
import com.iconkit.phosphor.thin.Heart as ThinHeart
import com.iconkit.tabler.outline.Outline
import com.iconkit.tabler.outline.Send as TablerSend

internal val selectedIcon get() = KitIcons.Phosphor.Duotone.DuotoneHeart

internal fun allWeights() = listOf(
    KitIcons.Phosphor.Thin.ThinHeart,
    KitIcons.Phosphor.Light.LightHeart,
    KitIcons.Phosphor.Regular.RegularHeart,
    KitIcons.Phosphor.Bold.BoldHeart,
    KitIcons.Phosphor.Fill.FillHeart,
    selectedIcon,
    KitIcons.Lucide.LucideSend,
    KitIcons.Tabler.Outline.TablerSend,
)
