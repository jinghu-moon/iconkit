package com.iconkit.sample

import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class IconBrowserTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun filtersAndCopiesFilledSendWithItsMatchingImport() {
        compose.waitUntil(10_000) { compose.onAllNodesWithText("All packs").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("All packs").performClick()
        if (compose.onAllNodesWithText("custom").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("custom").performClick()
        }
        compose.onNodeWithText("tabler-filled").assertIsDisplayed()
        compose.onNodeWithText("All styles").performClick()
        compose.onNodeWithText("filled").assertIsDisplayed()
        compose.onNodeWithTag("iconSearch").performTextReplacement("zzzzzz")
        compose.onNodeWithText("No matching icons").assertIsDisplayed()
        compose.onNodeWithTag("iconSearch").performTextReplacement("send")
        compose.onNodeWithText("Send").performClick()
        compose.onNodeWithText("KitIcons.Tabler.Filled.Send").assertIsDisplayed()
        compose.onNodeWithText("Copy reference").performClick()
        compose.onNodeWithText("Kotlin copied").assertIsDisplayed()
        compose.runOnIdle {
            val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
            val value = clipboard.primaryClip!!.getItemAt(0).text.toString()
            assertTrue(value.contains("import com.iconkit.tabler.filled.Send"))
        }
    }
}
