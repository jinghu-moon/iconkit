// Temporary Phase 0 API fixture based on Tabler's Home icon. The generator replaces it in Phase 1.
package com.iconkit.tabler.filled

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

val TablerFilledIcons.Home: ImageVector
    get() = cachedHome ?: ImageVector.Builder("Home", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser()
                .parsePathString(
                    "M12.707 2.293l9 9c.63 .63 .184 1.707 -.707 1.707h-1v6a3 3 0 0 1 -3 3h-1" +
                        "v-7a3 3 0 0 0 -2.824 -2.995l-.176 -.005h-2a3 3 0 0 0 -3 3v7h-1a3 3 0 0 1 " +
                        "-3 -3v-6h-1c-.89 0 -1.337 -1.077 -.707 -1.707l9 -9a1 1 0 0 1 1.414 0" +
                        "m.293 11.707a1 1 0 0 1 1 1v7h-4v-7a1 1 0 0 1 .883 -.993l.117 -.007z",
                )
                .toNodes(),
            fill = SolidColor(Color.Black),
        )
        .build()
        .also { cachedHome = it }

private var cachedHome: ImageVector? = null
