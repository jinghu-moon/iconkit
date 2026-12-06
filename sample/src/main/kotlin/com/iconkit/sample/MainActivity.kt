package com.iconkit.sample

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.iconkit.core.ColorIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val catalog by produceState<Result<SampleCatalog>?>(initialValue = null) {
                value = withContext(Dispatchers.IO) { runCatching { SampleCatalog.read(assets) } }
            }
            Column(Modifier.safeDrawingPadding().padding(16.dp)) {
                val result = catalog
                if (result == null) BasicText("Loading icons…")
                else result.fold(onSuccess = { Browser(it) }, onFailure = { LoadError(it) })
            }
        }
    }
}

@Composable
internal fun Browser(catalog: SampleCatalog) {
    val search = rememberTextFieldState()
    val query = search.text.toString()
    var pack by remember { mutableIntStateOf(0) }
    var style by remember { mutableIntStateOf(0) }
    var quality by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<String?>(null) }
    val packs = remember(catalog) { listOf("All packs") + catalog.icons.map { it.pack }.distinct().sorted() }
    val styles = remember(catalog) { listOf("All styles") + catalog.icons.map { it.style }.distinct().sorted() }
    val states = listOf("Any status", "pass", "warn", "fail", "outdated", "missing")
    val matching = remember(query, pack, style, quality, catalog) {
        catalog.search(query, packs[pack].takeIf { pack != 0 }, styles[style].takeIf { style != 0 },
            states[quality].takeIf { quality != 0 })
    }
    val item = catalog.icons.firstOrNull { it.id == selected }
    if (selected != null) {
        if (item == null) BasicText("Unknown icon $selected") else Detail(item, catalog.reports(item))
        Action("Back to icons") { selected = null }
        return
    }
    BasicText("IconKit", style = TextStyle(fontSize = 26.sp))
    BasicTextField(
        state = search,
        modifier = Modifier.testTag("iconSearch").fillMaxWidth().padding(vertical = 8.dp).border(1.dp, Color.Gray).padding(12.dp),
        lineLimits = TextFieldLineLimits.SingleLine,
        decorator = { field ->
            if (query.isEmpty()) BasicText("Search icons by name or source", style = TextStyle(color = Color.DarkGray))
            field()
        },
    )
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Action(packs[pack]) { pack = (pack + 1) % packs.size }
        Action(styles[style]) { style = (style + 1) % styles.size }
        Action(states[quality]) { quality = (quality + 1) % states.size }
    }
    BasicText(if (matching.isEmpty()) "No matching icons" else "${matching.size} icons")
    LazyColumn {
        items(matching, key = { it.id }) { icon ->
            Row(
                Modifier.fillMaxWidth().clickable { selected = icon.id }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                findVector(icon.index)?.let {
                    ColorIcon(it, null, Modifier.size(36.dp, 36.dp * icon.height / icon.width))
                }
                Column {
                    BasicText(icon.name, style = TextStyle(fontSize = 16.sp))
                    BasicText("${icon.pack} · ${icon.style} · ${catalog.status(icon)}",
                        style = TextStyle(color = Color.DarkGray, fontSize = 12.sp))
                }
            }
        }
    }
}

@Composable
internal fun LoadError(error: Throwable) {
    BasicText("Could not load the icon index. ${error.message}")
}

@Composable
private fun Detail(icon: SampleIcon, reports: List<SampleReport>) {
    val context = LocalContext.current
    var dark by remember(icon.id) { mutableStateOf(false) }
    var tint by remember(icon.id) { mutableStateOf(false) }
    var scale by remember(icon.id) { mutableIntStateOf(1) }
    var stroke by remember(icon.id) { mutableStateOf<Float?>(null) }
    var copied by remember(icon.id) { mutableStateOf(false) }
    val vector = remember(icon.id, stroke) { findVector(icon.index, stroke) }
    val background = if (dark) Color(0xff303030) else Color(0xfff0f2f6)
    val color = if (tint) Color(0xff1976d2) else if (dark) Color.White else Color.Black
    LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            BasicText(icon.name, style = TextStyle(fontSize = 23.sp))
            BasicText("${icon.source} ${icon.version}")
            BasicText("${icon.width} × ${icon.height} dp")
            if (vector == null) {
                BasicText("No vector for ${icon.id}")
            } else {
                val size = Modifier.size((icon.width * scale).dp, (icon.height * scale).dp).background(background)
                if (icon.monochrome && (tint || dark)) {
                    Image(rememberVectorPainter(vector), icon.name, size, colorFilter = ColorFilter.tint(color))
                } else {
                    ColorIcon(vector, icon.name, size)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Action(if (dark) "Dark" else "Light") { dark = !dark }
                Action("${scale}×") { scale = scale % 4 + 1 }
                if (icon.monochrome) Action(if (tint) "Blue tint" else "Tint") { tint = !tint }
                if (icon.dynamicStroke) Action(stroke?.let { "Stroke $it" } ?: "Default stroke") {
                    stroke = when (stroke) { null -> 1f; 1f -> 2f; 2f -> 3f; else -> null }
                }
            }
            BasicText(icon.reference)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Action("Copy reference") {
                    copy(context, icon, icon.reference)
                    copied = true
                }
                Action("Copy Compose call") {
                    copy(context, icon, "ColorIcon(${icon.reference}, contentDescription = null)", "com.iconkit.core.ColorIcon")
                    copied = true
                }
            }
            if (copied) BasicText("Kotlin copied")
            BasicText("Pixel comparison", style = TextStyle(fontSize = 18.sp))
            if (reports.isEmpty()) BasicText("No pixel report for ${icon.id}")
        }
        items(reports, key = { it.id }) { report ->
            if (!report.matches(icon)) {
                BasicText("${report.id} · outdated report")
            } else {
                BasicText("${report.status} · ${report.ratio * 100}% · ${report.width} × ${report.height} · ${report.environment}")
                BasicText("Fixed settings · ${report.scale}× · ${report.background} · stroke ${report.stroke ?: "default"}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("reference" to "SVG reference", "compose" to "Android Compose", "diff" to "Difference").forEach { (file, label) ->
                        Column(Modifier.weight(1f)) {
                            val bitmap = remember(report.id, file) {
                                runCatching { context.assets.open("pixels/${report.id}/$file.png").use(BitmapFactory::decodeStream) }.getOrNull()
                            }
                            BasicText(label)
                            if (bitmap != null) Image(bitmap.asImageBitmap(), label, Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height))
                            else BasicText("Image missing")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Action(label: String, onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).border(1.dp, Color.LightGray).clickable(onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(label)
    }
}

private fun copy(context: Context, icon: SampleIcon, reference: String, extraImport: String? = null) {
    val imports = (icon.imports + listOfNotNull(extraImport)).distinct().joinToString("\n") { "import $it" }
    context.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText("Kotlin", "$imports\n\n$reference"))
}
