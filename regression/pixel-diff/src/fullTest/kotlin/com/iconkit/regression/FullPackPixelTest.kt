package com.iconkit.regression

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test

class FullPackPixelTest {
    private val snapshots = PixelSnapshots(maximumSamples = property("pixelSamples").toInt())
    @get:Rule val paparazzi = snapshots.paparazzi

    @Test fun rendersAssignedIcons() {
        val entries = JSONArray(File(property("pixelIndex")).readText())
        val shard = property("pixelShard").toInt()
        val shards = property("pixelShards").toInt()
        val selected = System.getProperty("iconkit.pixelSelection")?.let { path ->
            val ids = JSONArray(File(path).readText())
            (0 until ids.length()).mapTo(HashSet(), ids::getString)
        }
        val results = JSONArray()
        for (index in shard until entries.length() step shards) {
            val entry = entries.getJSONObject(index)
            val id = entry.getString("iconId")
            if (selected != null && id !in selected) continue
            val sourceSha = entry.getString("sourceSha")
            val result = try {
                val icon = checkNotNull(findVector(entry.getInt("index"))) { "Missing Compose vector for $id" }
                snapshots.check(
                    id.replace('/', '_'), icon, entry.getString("source"),
                    displayHeight = 24f, enforceThreshold = false, entry = entry,
                )
            } catch (error: Exception) {
                JSONObject().put("iconId", id).put("sourceSha", sourceSha)
                    .put("status", "error").put("detail", error.message ?: error.javaClass.simpleName)
            }
            results.put(result)
        }
        val report = File(property("pixelShardReport")).toPath()
        Files.createDirectories(report.parent)
        val pending = Files.createTempFile(report.parent, "pixel-", ".tmp")
        try {
            Files.writeString(pending, JSONObject().put("schemaVersion", 1)
                .put("contract", property("pixelContract")).put("results", results).toString() + "\n")
            Files.move(pending, report, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    private fun property(name: String) = requireNotNull(System.getProperty("iconkit.$name"))
}
