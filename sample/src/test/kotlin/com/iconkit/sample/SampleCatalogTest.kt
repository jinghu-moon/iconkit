package com.iconkit.sample

import org.junit.Assert.assertEquals
import org.junit.Test

class SampleCatalogTest {
    private val icon = SampleIcon(
        "tabler-outline/outline/Send", 0, "tabler-outline", "outline", "Send",
        "assets/upstream/tabler/icons/outline/send.svg", "v3.55.0", "source-sha",
        "KitIcons.Tabler.Outline.Send", emptyList(), 48f, 24f, true, true, emptyList(),
    )
    private val report = SampleReport(
        "tabler-outline-send", icon.id, icon.sourceSha, icon.version, "fail", 0.01,
        8, 384, 192, "#303030", "Paparazzi · Pixel 5 · mdpi", null,
    )

    @Test fun filtersMatchingEvidenceAndRecognizesMissingOrOutdatedResults() {
        val latest = SampleCatalog(listOf(icon), listOf(report))
        assertEquals(listOf(icon), latest.search("send", "tabler-outline", "outline", "fail"))
        assertEquals(emptyList<SampleIcon>(), latest.search("send", "tabler-filled", "outline", "fail"))
        assertEquals("missing", SampleCatalog(listOf(icon), emptyList()).status(icon))
        for (outdated in listOf(report.copy(version = "v3.54.0"), report.copy(width = 192), report.copy(scale = 4))) {
            assertEquals("outdated", SampleCatalog(listOf(icon), listOf(outdated)).status(icon))
        }
    }
}
