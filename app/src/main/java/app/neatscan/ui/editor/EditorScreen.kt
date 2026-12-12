package app.neatscan.ui.editor

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.FormatColorFill
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RotateLeft
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.neatscan.AppViewModel
import app.neatscan.Route
import app.neatscan.core.Adjust
import app.neatscan.core.FillMode
import app.neatscan.core.Filter
import app.neatscan.core.PageParams
import app.neatscan.core.Pt
import app.neatscan.core.TidyOptions
import app.neatscan.data.PageKind
import app.neatscan.data.ScanPage
import app.neatscan.data.Stroke
import app.neatscan.ui.common.ToolButton
import app.neatscan.ui.crop.CropTarget
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Tool(val label: String, val icon: ImageVector) {
    FILTERS("Filters", Icons.Rounded.Palette),
    ADJUST("Adjust", Icons.Rounded.Tune),
    FIX("Fix", Icons.Rounded.Healing),
    HANDWRITING("Notes", Icons.Rounded.Gesture),
    MARK("Highlight", Icons.Rounded.BorderColor),
    ROTATE("Rotate", Icons.Rounded.RotateRight),
    CROP("Crop", Icons.Rounded.Crop),
}

@Composable
fun EditorScreen(vm: AppViewModel, route: Route.Editor) {
    val scope = rememberCoroutineScope()
    val doc = vm.ns.repo.get(route.docId) ?: run { vm.back(); return }
    var pageId by remember { mutableStateOf(route.pageId) }
    val stored = doc.pages.firstOrNull { it.id == pageId } ?: doc.pages.firstOrNull() ?: run { vm.back(); return }
    var page by remember(pageId) { mutableStateOf(stored) }
    var tool by remember { mutableStateOf(Tool.FILTERS) }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var rendering by remember { mutableStateOf(false) }
    var applyAllDialog by remember { mutableStateOf(false) }
    val index = doc.pages.indexOfFirst { it.id == pageId }

    // Re-render shortly after the last change (sliders send many updates)
    LaunchedEffect(page) {
        rendering = true
        delay(180)
        val b = vm.ns.renderer.preview(route.docId, page, 1300)
        if (b != null) bmp = b
        rendering = false
    }
    // Persist edits
    LaunchedEffect(page) {
        delay(400)
        if (page != stored) vm.ns.repo.updatePage(route.docId, page.id) { page.copy(rev = it.rev) }
    }
    fun edit(f: (PageParams) -> PageParams) {
        page = page.copy(params = f(page.params), backParams = if (page.kind == PageKind.ID_CARD) page.backParams?.let(f) else page.backParams)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // Top bar
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text("Edit page", style = MaterialTheme.typography.titleMedium)
                Text("Page ${index + 1} of ${doc.pages.size}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(enabled = index > 0, onClick = { pageId = doc.pages[index - 1].id }) { Icon(Icons.Rounded.ChevronLeft, "Previous page") }
            IconButton(enabled = index < doc.pages.lastIndex, onClick = { pageId = doc.pages[index + 1].id }) { Icon(Icons.Rounded.ChevronRight, "Next page") }
            if (doc.pages.size > 1) IconButton(onClick = { applyAllDialog = true }) { Icon(Icons.Rounded.DoneAll, "Apply to all pages") }
            IconButton(onClick = { vm.back() }) { Icon(Icons.Rounded.Check, "Done", tint = MaterialTheme.colorScheme.primary) }
        }

        // Preview
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            val b = bmp
            if (b == null) CircularProgressIndicator()
            else if (tool == Tool.MARK) MarkCanvas(b, page.strokes, currentMark) { strokes -> page = page.copy(strokes = strokes) }
            else Image(
                b.asImageBitmap(), null, contentScale = ContentScale.Fit,
                modifier = Modifier.shadow(10.dp, RoundedCornerShape(4.dp)).clip(RoundedCornerShape(4.dp)),
            )
            AnimatedVisibility(rendering, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopEnd)) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp, modifier = Modifier.padding(6.dp)) {
                    CircularProgressIndicator(Modifier.padding(8.dp).size(20.dp), strokeWidth = 2.5.dp)
                }
            }
        }

        // Tool panel
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 12.dp, shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                Box(Modifier.fillMaxWidth().heightIn(min = 120.dp).padding(top = 14.dp)) {
                    AnimatedContent(tool, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tool") { t ->
                        when (t) {
                            Tool.FILTERS -> FiltersPanel(vm, route.docId, page) { f -> edit { it.copy(filter = f) } }
                            Tool.ADJUST -> AdjustPanel(page.params.adjust) { a -> edit { it.copy(adjust = a) } }
                            Tool.FIX -> FixPanel(vm, page, ::edit)
                            Tool.HANDWRITING -> HandwritingPanel(page.params, ::edit)
                            Tool.MARK -> MarkPanel(page.strokes, { page = page.copy(strokes = it) })
                            Tool.ROTATE -> RotatePanel(page.params, ::edit)
                            Tool.CROP -> CropPanel {
                                scope.launch {
                                    vm.ns.repo.updatePage(route.docId, page.id) { page.copy(rev = it.rev) }
                                    val targets = buildList {
                                        add(CropTarget(page.id, false))
                                        if (page.kind == PageKind.ID_CARD && page.hasBack) add(CropTarget(page.id, true))
                                    }
                                    vm.go(Route.Crop(route.docId, targets, thenOpenDoc = false))
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Tool.entries.forEach { t ->
                        ToolButton(t.icon, t.label, selected = t == tool, onClick = { tool = t })
                    }
                }
            }
        }
    }

    if (applyAllDialog) {
        AlertDialog(
            onDismissRequest = { applyAllDialog = false },
            title = { Text("Apply to all pages?") },
            text = { Text("Use this page's filter, adjustments, fixes and handwriting settings on every page. Crops, rotation and highlights stay as they are.") },
            confirmButton = {
                TextButton(onClick = {
                    applyAllDialog = false
                    val src = page.params
                    scope.launch {
                        vm.ns.repo.updatePage(route.docId, page.id) { page.copy(rev = it.rev) }
                        vm.ns.repo.update(route.docId) { d ->
                            d.copy(pages = d.pages.map { p ->
                                if (p.id == page.id) p else p.copy(
                                    params = p.params.copy(filter = src.filter, adjust = src.adjust, flatten = src.flatten, fill = src.fill, fillColor = src.fillColor, tidy = src.tidy),
                                    rev = p.rev + 1,
                                )
                            })
                        }
                        vm.toast("Applied to ${doc.pages.size} pages")
                    }
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { applyAllDialog = false }) { Text("Cancel") } },
        )
    }
}

// ---------- Filters ----------

@Composable
private fun FiltersPanel(vm: AppViewModel, docId: String, page: ScanPage, onPick: (Filter) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(Filter.entries) { f ->
            val sel = page.params.filter == f
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onPick(f) }) {
                val thumbPage = remember(page.params.quad, page.params.rotation, page.params.skew, page.id, f) {
                    page.copy(params = page.params.copy(filter = f, adjust = Adjust(), tidy = null, fill = FillMode.NONE, flatten = false), strokes = emptyList())
                }
                Box(
                    Modifier.size(width = 66.dp, height = 86.dp).clip(RoundedCornerShape(12.dp))
                        .border(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                ) {
                    app.neatscan.ui.common.PagePreview(vm, docId, thumbPage, 200, Modifier.fillMaxSize(), ContentScale.Crop)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    f.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---------- Adjust ----------

@Composable
private fun AdjustPanel(a: Adjust, onChange: (Adjust) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        LabeledSlider("Brightness", a.brightness.toFloat(), -1f..1f) { onChange(a.copy(brightness = it.toDouble())) }
        LabeledSlider("Contrast", a.contrast.toFloat(), -1f..1f) { onChange(a.copy(contrast = it.toDouble())) }
        LabeledSlider("Sharpen", a.sharpness.toFloat(), 0f..1f) { onChange(a.copy(sharpness = it.toDouble())) }
        LabeledSlider("Clarity", a.clarity.toFloat(), 0f..1f) { onChange(a.copy(clarity = it.toDouble())) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { onChange(Adjust(sharpness = 0.5, clarity = 0.35)) }) { Icon(Icons.Rounded.AutoFixHigh, null); Spacer(Modifier.width(6.dp)); Text("Make text crisp") }
            TextButton(onClick = { onChange(Adjust()) }) { Text("Reset") }
        }
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    var local by remember(value) { mutableFloatStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(86.dp))
        Slider(
            value = local, onValueChange = { local = it }, onValueChangeFinished = { onChange(local) },
            valueRange = range, modifier = Modifier.weight(1f).height(36.dp),
        )
        Text(
            (if (range.start < 0) (local * 100).toInt().let { if (it > 0) "+$it" else "$it" } else "${(local * 100).toInt()}"),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(40.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
}

// ---------- Fix ----------

private val fillSwatches = listOf(0xFFFFFFFF, 0xFFFFFBEA, 0xFFF1F5F9, 0xFFE0F2FE, 0xFFDCFCE7, 0xFFFCE7F3, 0xFF111827).map { it.toInt() }

@Composable
private fun FixPanel(vm: AppViewModel, page: ScanPage, edit: ((PageParams) -> PageParams) -> Unit) {
    val p = page.params
    Column(Modifier.padding(horizontal = 20.dp)) {
        SwitchRow("Flatten curved or folded page", "Straightens bent edges and removes fold shadows", p.flatten) { v -> edit { it.copy(flatten = v) } }
        Spacer(Modifier.height(6.dp))
        Text("Outside the page", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FillMode.entries.forEach { m ->
                FilterChip(selected = p.fill == m, onClick = { edit { it.copy(fill = m) } }, label = { Text(m.label) },
                    leadingIcon = if (m == FillMode.SMART) ({ Icon(Icons.Rounded.AutoFixHigh, null, Modifier.size(18.dp)) }) else null)
            }
        }
        if (p.fill == FillMode.CUSTOM) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                fillSwatches.forEach { c ->
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(Color(c))
                            .border(if (p.fillColor == c) 3.dp else 1.dp, if (p.fillColor == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable { edit { it.copy(fillColor = c) } },
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun SwitchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}

// ---------- Handwriting ----------

@Composable
private fun HandwritingPanel(p: PageParams, edit: ((PageParams) -> PageParams) -> Unit) {
    val t = p.tidy
    Column(Modifier.padding(horizontal = 20.dp)) {
        SwitchRow("Ink boost", "Clean white paper, darker and richer pen strokes", p.filter == Filter.INK) { v ->
            edit { it.copy(filter = if (v) Filter.INK else Filter.AUTO) }
        }
        SwitchRow("Tidy lines", "Moves whole lines into neat rows. Your writing itself is never redrawn.", t != null) { v ->
            edit { it.copy(tidy = if (v) TidyOptions() else null) }
        }
        if (t != null) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(t.straighten, { edit { it.copy(tidy = t.copy(straighten = !t.straighten)) } }, { Text("Level each line") })
                FilterChip(t.alignLeft, { edit { it.copy(tidy = t.copy(alignLeft = !t.alignLeft)) } }, { Text("Align left") })
                FilterChip(t.evenSpacing, { edit { it.copy(tidy = t.copy(evenSpacing = !t.evenSpacing)) } }, { Text("Even spacing") })
                FilterChip(t.removeRuledLines, { edit { it.copy(tidy = t.copy(removeRuledLines = !t.removeRuledLines)) } }, { Text("Remove ruled lines") })
            }
            LabeledSlider("Spacing", t.spacing.toFloat(), 0.7f..1.6f) { v -> edit { it.copy(tidy = t.copy(spacing = v.toDouble())) } }
        }
    }
}

// ---------- Highlight / pen ----------

data class MarkTool(val color: Int, val width: Float, val pen: Boolean)

private val markColours = listOf(
    MarkTool(0xFFFFE066.toInt(), 0.03f, false),
    MarkTool(0xFFA7F3A0.toInt(), 0.03f, false),
    MarkTool(0xFFFFB3D9.toInt(), 0.03f, false),
    MarkTool(0xFFA5D8FF.toInt(), 0.03f, false),
    MarkTool(0xFF1D3FBB.toInt(), 0.004f, true),
    MarkTool(0xFFE03131.toInt(), 0.004f, true),
    MarkTool(0xFF111111.toInt(), 0.004f, true),
)

private var currentMark by mutableStateOf(markColours[0])

@Composable
private fun MarkPanel(strokes: List<Stroke>, onChange: (List<Stroke>) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        Text("Draw on the page. Highlighter keeps text readable underneath.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            markColours.forEach { m ->
                val sel = currentMark.color == m.color
                Box(
                    Modifier.size(if (m.pen) 30.dp else 34.dp).clip(if (m.pen) CircleShape else RoundedCornerShape(8.dp))
                        .background(Color(m.color))
                        .border(if (sel) 3.dp else 0.dp, if (sel) MaterialTheme.colorScheme.primary else Color.Transparent, if (m.pen) CircleShape else RoundedCornerShape(8.dp))
                        .clickable { currentMark = m.copy(width = if (m.pen == currentMark.pen) currentMark.width else m.width) },
                    contentAlignment = Alignment.Center,
                ) { if (m.pen) Icon(Icons.Rounded.Draw, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
            }
        }
        LabeledSlider("Size", currentMark.width * 100, if (currentMark.pen) 0.2f..1.5f else 1f..6f) { currentMark = currentMark.copy(width = it / 100f) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { if (strokes.isNotEmpty()) onChange(strokes.dropLast(1)) }, enabled = strokes.isNotEmpty()) {
                Icon(Icons.AutoMirrored.Rounded.Undo, null); Spacer(Modifier.width(6.dp)); Text("Undo")
            }
            OutlinedButton(onClick = { onChange(emptyList()) }, enabled = strokes.isNotEmpty()) {
                Icon(Icons.Rounded.DeleteSweep, null); Spacer(Modifier.width(6.dp)); Text("Clear")
            }
        }
    }
}

@Composable
private fun MarkCanvas(bmp: Bitmap, strokes: List<Stroke>, tool: MarkTool, onStrokes: (List<Stroke>) -> Unit) {
    val image = remember(bmp) { bmp.asImageBitmap() }
    val live = remember { mutableStateListOf<Offset>() }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val bw = constraints.maxWidth.toFloat(); val bh = constraints.maxHeight.toFloat()
        val s = minOf(bw / bmp.width, bh / bmp.height)
        val dw = bmp.width * s; val dh = bmp.height * s
        val ox = (bw - dw) / 2; val oy = (bh - dh) / 2
        fun norm(o: Offset) = Pt(((o.x - ox) / dw).toDouble().coerceIn(0.0, 1.0), ((o.y - oy) / dh).toDouble().coerceIn(0.0, 1.0))
        val current by androidx.compose.runtime.rememberUpdatedState(strokes)
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(tool) {
                    detectDragGestures(
                        onDragStart = { live.clear(); live.add(it) },
                        onDrag = { c, _ -> c.consume(); live.add(c.position) },
                        onDragEnd = {
                            if (live.size > 1) onStrokes(current + Stroke(tool.color, tool.width, live.map { norm(it) }, tool.pen))
                            live.clear()
                        },
                    )
                }
                .pointerInput(tool) {
                    detectTapGestures { onStrokes(current + Stroke(tool.color, tool.width, listOf(norm(it)), tool.pen)) }
                }
        ) {
            drawImage(image, dstOffset = androidx.compose.ui.unit.IntOffset(ox.toInt(), oy.toInt()), dstSize = androidx.compose.ui.unit.IntSize(dw.toInt(), dh.toInt()))
            if (live.size > 1) {
                val path = Path().apply { moveTo(live[0].x, live[0].y); live.drop(1).forEach { lineTo(it.x, it.y) } }
                drawPath(
                    path, Color(tool.color).copy(alpha = if (tool.pen) 1f else 0.45f),
                    style = DrawStroke(width = tool.width * dw, cap = if (tool.pen) StrokeCap.Round else StrokeCap.Butt, join = StrokeJoin.Round),
                )
            }
        }
    }
}

// ---------- Rotate ----------

@Composable
private fun RotatePanel(p: PageParams, edit: ((PageParams) -> PageParams) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { edit { it.copy(rotation = (it.rotation + 3) % 4) } }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.RotateLeft, null); Spacer(Modifier.width(6.dp)); Text("Left")
            }
            OutlinedButton(onClick = { edit { it.copy(rotation = (it.rotation + 1) % 4) } }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.RotateRight, null); Spacer(Modifier.width(6.dp)); Text("Right")
            }
        }
        Spacer(Modifier.height(8.dp))
        LabeledSlider("Fine tilt", (p.skew / 10.0).toFloat(), -1f..1f) { v -> edit { it.copy(skew = v * 10.0) } }
        Text("Tip: text tilt is fixed automatically after scanning.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CropPanel(onCrop: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Move the page corners on the original photo.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        androidx.compose.material3.Button(onClick = onCrop, shape = RoundedCornerShape(16.dp)) {
            Icon(Icons.Rounded.Crop, null); Spacer(Modifier.width(8.dp)); Text("Adjust edges")
        }
    }
}

@Suppress("unused") private val unusedFill = Icons.Rounded.FormatColorFill
@Suppress("unused") private fun argb(c: Color) = c.toArgb()
