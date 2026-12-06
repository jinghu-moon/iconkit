package com.iconkit.sample

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject

internal data class SampleIcon(
    val id: String,
    val index: Int,
    val pack: String,
    val style: String,
    val name: String,
    val source: String,
    val version: String,
    val sourceSha: String,
    val reference: String,
    val imports: List<String>,
    val width: Float,
    val height: Float,
    val monochrome: Boolean,
    val dynamicStroke: Boolean,
    val keywords: List<String>,
)

internal data class SampleReport(
    val id: String,
    val iconId: String,
    val sourceSha: String,
    val version: String,
    val status: String,
    val ratio: Double,
    val scale: Int,
    val width: Int,
    val height: Int,
    val background: String,
    val environment: String,
    val stroke: Double?,
) {
    fun matches(icon: SampleIcon) =
        sourceSha == icon.sourceSha && version == icon.version &&
            scale == 8 && background == "#303030" && environment == "Paparazzi · Pixel 5 · mdpi" &&
            width == (icon.width * scale).toInt() && height == (icon.height * scale).toInt()
}

internal class SampleCatalog(val icons: List<SampleIcon>, reports: List<SampleReport>) {
    private val byIcon = reports.groupBy { it.iconId }

    fun reports(icon: SampleIcon) = byIcon[icon.id].orEmpty()

    fun status(icon: SampleIcon): String {
        val reports = reports(icon)
        val matches = reports.filter { it.matches(icon) }
        return when {
            reports.isEmpty() -> "missing"
            matches.isEmpty() -> "outdated"
            matches.any { it.status == "fail" } -> "fail"
            matches.any { it.status == "warn" } -> "warn"
            else -> "pass"
        }
    }

    fun search(query: String, pack: String?, style: String?, quality: String?) = icons.filter { icon ->
        (pack == null || icon.pack == pack) &&
            (style == null || icon.style == style) &&
            (quality == null || status(icon) == quality) &&
            query.splitToSequence(' ', '-').filter { it.isNotBlank() }.all { term ->
                icon.name.contains(term, ignoreCase = true) || icon.source.contains(term, ignoreCase = true) ||
                    icon.version.contains(term, ignoreCase = true) || icon.keywords.any { it.contains(term, ignoreCase = true) }
            }
    }

    companion object {
        fun read(assets: AssetManager): SampleCatalog {
            fun readString(path: String) = assets.open(path).bufferedReader().use { it.readText() }
            val array = JSONArray(readString("iconkit-index.json"))
            val icons = List(array.length()) { index ->
                val item = array.getJSONObject(index)
                val size = item.getJSONArray("defaultSize")
                val imports = item.getJSONArray("imports")
                val keywords = item.optJSONArray("keywords") ?: JSONArray()
                SampleIcon(
                    item.getString("iconId"), item.getInt("index"), item.getString("pack"),
                    item.getString("style"), item.getString("name"), item.getString("source"),
                    if (item.isNull("upstreamVersion")) "" else item.getString("upstreamVersion"),
                    item.getString("sourceSha"), item.getString("kotlinReference"),
                    List(imports.length(), imports::getString), size.getDouble(0).toFloat(),
                    size.getDouble(1).toFloat(), item.getString("colorMode") == "monochrome",
                    item.getBoolean("dynamicStroke"), List(keywords.length(), keywords::getString),
                )
            }
            val reports = assets.list("pixels").orEmpty().mapNotNull { directory ->
                runCatching {
                    val item = JSONObject(readString("pixels/$directory/result.json"))
                    if (!item.has("iconId")) return@runCatching null
                    SampleReport(
                        directory, item.getString("iconId"), item.getString("sourceSha"), item.getString("version"),
                        item.getString("status"), item.getDouble("diffRatio"), item.getInt("scale"),
                        item.getInt("width"), item.getInt("height"), item.getString("background"),
                        item.getString("environment"), item.optDouble("stroke").takeIf { it.isFinite() },
                    )
                }.getOrNull()
            }
            return SampleCatalog(icons, reports)
        }
    }
}
