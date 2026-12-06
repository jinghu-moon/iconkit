package com.iconkit.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.iconkit.core.ColorIcon
import com.iconkit.core.KitIcons
import com.iconkit.tabler.filled.Filled
import com.iconkit.tabler.filled.Home
import com.iconkit.tabler.filled.Tabler as TablerFilled
import com.iconkit.tabler.outline.Outline
import com.iconkit.tabler.outline.Send
import com.iconkit.tabler.outline.Tabler as TablerOutline

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Row(Modifier.padding(24.dp)) {
                ColorIcon(KitIcons.TablerOutline.Outline.Send, contentDescription = "Send")
                ColorIcon(KitIcons.TablerFilled.Filled.Home, contentDescription = "Home")
            }
        }
    }
}
