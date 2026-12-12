package app.neatscan.ui.crop

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.RotateLeft
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.neatscan.AppViewModel
import app.neatscan.Route
import app.neatscan.core.Pt
import app.neatscan.core.Quad
import app.neatscan.imaging.ImageIo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

data class CropTarget(val pageId: String, val back: Boolean)

@Composable
fun CropScreen(vm: AppViewModel, route: Route.Crop) {
    val scope = rememberCoroutineScope()
    var index by remember { mutableIntStateOf(0) }
    val target = route.targets.getOrNull(index) ?: return
    val docId = route.docId

    var bmp by remember(target) { mutableStateOf<Bitmap?>(null) }
    var quad by remember(target) { mutableStateOf<Quad?>(null) }
    var initialQuad by remember(target) { mutableStateOf<Quad?>(null) }
    var rotation by remember(target) { mutableIntStateOf(0) }

    LaunchedEffect(target) {
        val page = vm.ns.repo.get(docId)?.pages?.firstOrNull { it.id == target.pageId }
        val params = if (target.back) page?.backParams else page?.params
        bmp = withContext(Dispatchers.IO) { ImageIo.decodeFile(vm.ns.repo.originalFile(docId, target.pageId, target.back), 1600) }
        quad = params?.quad ?: Quad.FULL
        initialQuad = quad
        rotation = params?.rotation ?: 0
    }

    suspend fun saveCurrent() {
        val q = quad ?: return
        val moved = initialQuad?.let { iq -> iq.points.zip(q.points).any { (a, b) -> a.dist(b) > 0.02 } } ?: true
        vm.ns.repo.updatePage(docId, target.pageId) { p ->
            fun upd(pp: app.neatscan.core.PageParams) = pp.copy(
                quad = if (q == Quad.FULL) null else q,
                outline = if (moved || q == Quad.FULL) null else pp.outline,
                rotation = rotation,
            )
            if (target.back) p.copy(backParams = upd(p.backParams ?: p.params)) else p.copy(params = upd(p.params))
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF0F1115))) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text("Adjust edges", color = Color.White, style = MaterialTheme.typography.titleMedium)
                val label = if (route.targets.size > 1) "Page ${index + 1} of ${route.targets.size}" else "Drag the corners or edges"
                Text(label + if (target.back) " · back of card" else "", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
            val b = bmp; val q = quad
            if (b == null || q == null) CircularProgressIndicator(color = Color.White)
            else QuadEditor(b, q, rotation) { quad = it }
        }

        Column(Modifier.fillMaxWidth().background(Color(0xFF181B22)).navigationBarsPadding().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                DarkTool(Icons.Rounded.AutoFixHigh, "Auto") {
                    scope.launch {
                        val d = vm.ns.scanner.detect(docId, target.pageId, target.back, card = target.back || vm.ns.repo.get(docId)?.pages?.firstOrNull { it.id == target.pageId }?.kind == app.neatscan.data.PageKind.ID_CARD)
                        if (d != null && d.confidence > 0.05) {
                            quad = d.quad
                            // a fresh detection brings back its outline
                            vm.ns.repo.updatePage(docId, target.pageId) { p ->
                                if (target.back) p.copy(backParams = (p.backParams ?: p.params).copy(outline = d.outline))
                                else p.copy(params = p.params.copy(outline = d.outline))
                            }
                            initialQuad = d.quad
                        } else vm.toast("Couldn't find the page edges. Drag the corners instead.")
                    }
                }
                DarkTool(Icons.Rounded.CropFree, "Full") { quad = Quad.FULL }
                DarkTool(Icons.Rounded.RotateLeft, "Left") { rotation = (rotation + 3) % 4 }
                DarkTool(Icons.Rounded.RotateRight, "Right") { rotation = (rotation + 1) % 4 }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (index > 0) {
                    IconButton(onClick = { scope.launch { saveCurrent(); index-- } }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous", tint = Color.White)
                    }
                }
                Spacer(Modifier.weight(1f))
                val last = index == route.targets.lastIndex
                Button(
                    onClick = {
                        scope.launch {
                            saveCurrent()
                            if (!last) index++ else {
                                if (route.thenOpenDoc) vm.replace(Route.Document(docId)) else vm.back()
                            }
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                ) {
                    Text(if (last) "Done" else "Next")
                    Spacer(Modifier.width(6.dp))
                    Icon(if (last) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.ArrowForward, null)
                }
            }
        }
    }
}

@Composable
private fun DarkTool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick, modifier = Modifier.size(50.dp).background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))) {
            Icon(icon, label, tint = Color.White)
        }
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * Shows the photo with a draggable four-corner frame. Corners and edge midpoints can be
 * dragged; a magnifier shows the area under the finger for precise placement.
 */
@Composable
fun QuadEditor(bmp: Bitmap, quad: Quad, rotation: Int, onChange: (Quad) -> Unit) {
    val image = remember(bmp) { bmp.asImageBitmap() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rotated = rotation % 2 == 1
        val iw = if (rotated) bmp.height.toFloat() else bmp.width.toFloat()
        val ih = if (rotated) bmp.width.toFloat() else bmp.height.toFloat()
        val bw = constraints.maxWidth.toFloat(); val bh = constraints.maxHeight.toFloat()
        val scale = minOf(bw / iw, bh / ih)
        val dw = iw * scale; val dh = ih * scale
        val ox = (bw - dw) / 2; val oy = (bh - dh) / 2

        // normalised (unrotated photo) <-> screen
        fun toScreen(p: Pt): Offset {
            val (x, y) = when (rotation % 4) {
                1 -> (1 - p.y) to p.x
                2 -> (1 - p.x) to (1 - p.y)
                3 -> p.y to (1 - p.x)
                else -> p.x to p.y
            }
            return Offset(ox + x.toFloat() * dw, oy + y.toFloat() * dh)
        }
        fun fromScreen(o: Offset): Pt {
            val x = ((o.x - ox) / dw).toDouble().coerceIn(0.0, 1.0)
            val y = ((o.y - oy) / dh).toDouble().coerceIn(0.0, 1.0)
            return when (rotation % 4) {
                1 -> Pt(y, 1 - x)
                2 -> Pt(1 - x, 1 - y)
                3 -> Pt(1 - y, x)
                else -> Pt(x, y)
            }
        }

        var active by remember { mutableIntStateOf(-1) }
        var finger by remember { mutableStateOf(Offset.Zero) }
        val current by androidx.compose.runtime.rememberUpdatedState(quad)

        Canvas(
            Modifier.fillMaxSize().pointerInput(rotation, bw, bh) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val q = current
                        val pts = q.points.map { toScreen(it) }
                        val mids = (0 until 4).map { (pts[it] + pts[(it + 1) % 4]) / 2f }
                        val all = pts + mids
                        val nearest = all.indices.minBy { (all[it] - pos).getDistance() }
                        active = if ((all[nearest] - pos).getDistance() < 48.dp.toPx()) nearest else -1
                        finger = pos
                    },
                    onDrag = { change, drag ->
                        change.consume()
                        if (active < 0) return@detectDragGestures
                        finger += drag
                        val q = current
                        val pts = q.points.toMutableList()
                        if (active < 4) {
                            pts[active] = fromScreen(toScreen(pts[active]) + drag)
                        } else {
                            val i = active - 4; val j = (i + 1) % 4
                            pts[i] = fromScreen(toScreen(pts[i]) + drag)
                            pts[j] = fromScreen(toScreen(pts[j]) + drag)
                        }
                        val nq = Quad(pts[0], pts[1], pts[2], pts[3])
                        if (nq.isConvex()) onChange(nq)
                    },
                    onDragEnd = { active = -1 },
                    onDragCancel = { active = -1 },
                )
            }
        ) {
            // photo (rotated as the page will be)
            val center = Offset(bw / 2, bh / 2)
            rotate(rotation * 90f, center) {
                val w = bmp.width * scale; val h = bmp.height * scale
                drawImage(
                    image,
                    srcOffset = IntOffset.Zero, srcSize = IntSize(bmp.width, bmp.height),
                    dstOffset = IntOffset((center.x - w / 2).roundToInt(), (center.y - h / 2).roundToInt()),
                    dstSize = IntSize(w.roundToInt(), h.roundToInt()),
                )
            }
            val pts = quad.points.map { toScreen(it) }
            val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }
            // dim outside the page
            val outside = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(ox, oy, ox + dw, oy + dh)); addPath(path)
            }
            drawPath(outside, Color.Black.copy(alpha = 0.45f))
            val accent = Color(0xFF7FA0FF)
            drawPath(path, accent, style = Stroke(width = 2.5.dp.toPx(), join = StrokeJoin.Round))
            pts.forEachIndexed { i, p ->
                drawCircle(Color.White, 11.dp.toPx(), p)
                drawCircle(if (active == i) Color(0xFFFFD34D) else accent, 7.dp.toPx(), p)
            }
            (0 until 4).forEach { i ->
                val m = (pts[i] + pts[(i + 1) % 4]) / 2f
                drawCircle(Color.White, 7.dp.toPx(), m)
                drawCircle(if (active == i + 4) Color(0xFFFFD34D) else accent, 4.dp.toPx(), m)
            }
            // magnifier
            if (active in 0..3) {
                val r = 56.dp.toPx()
                val p = pts[active]
                val mc = Offset(if (p.x < bw / 2) bw - r - 8.dp.toPx() else r + 8.dp.toPx(), r + 8.dp.toPx())
                val zoom = 2.5f
                val circle = Path().apply { addOval(Rect(mc, r)) }
                clipPath(circle) {
                    drawRect(Color.Black, Offset(mc.x - r, mc.y - r), Size(2 * r, 2 * r))
                    // draw the photo scaled around the corner point
                    val tx = mc.x - p.x * zoom; val ty = mc.y - p.y * zoom
                    drawContext.transform.translate(tx, ty)
                    drawContext.transform.scale(zoom, zoom, Offset.Zero)
                    rotate(rotation * 90f, center) {
                        val w = bmp.width * scale; val h = bmp.height * scale
                        drawImage(
                            image, srcOffset = IntOffset.Zero, srcSize = IntSize(bmp.width, bmp.height),
                            dstOffset = IntOffset((center.x - w / 2).roundToInt(), (center.y - h / 2).roundToInt()),
                            dstSize = IntSize(w.roundToInt(), h.roundToInt()),
                        )
                    }
                    drawPath(path, accent, style = Stroke(width = 1.dp.toPx()))
                    drawContext.transform.scale(1 / zoom, 1 / zoom, Offset.Zero)
                    drawContext.transform.translate(-tx, -ty)
                }
                drawCircle(Color.White, r, mc, style = Stroke(3.dp.toPx()))
                drawLine(Color(0xFFFFD34D), mc - Offset(10f, 0f), mc + Offset(10f, 0f), 2.dp.toPx())
                drawLine(Color(0xFFFFD34D), mc - Offset(0f, 10f), mc + Offset(0f, 10f), 2.dp.toPx())
            }
        }
    }
}
