package app.neatscan.ui.camera

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaActionSound
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.neatscan.AppViewModel
import app.neatscan.Route
import app.neatscan.core.EdgeDetector
import app.neatscan.core.Quad
import app.neatscan.data.PageKind
import app.neatscan.data.ScanPage
import app.neatscan.imaging.ImageIo
import app.neatscan.imaging.ScanMode
import app.neatscan.ui.crop.CropTarget
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

private class Shot(val page: ScanPage, val thumb: Bitmap?)

@Composable
fun CameraScreen(vm: AppViewModel, route: Route.Camera) {
    val ctx = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) permLauncher.launch(Manifest.permission.CAMERA) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) CameraContent(vm, route)
        else Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("NeatScan needs the camera to scan documents.", color = Color.White, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            TextButton(onClick = { vm.back() }) { Text("Go back", color = Color.White) }
        }
    }
}

@Composable
private fun CameraContent(vm: AppViewModel, route: Route.Camera) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val settings = vm.ns.settings.value

    var mode by remember { mutableStateOf(route.mode) }
    // One filter for every photo in this session (null = the mode's usual filter)
    var sessionFilter by remember { mutableStateOf<app.neatscan.core.Filter?>(null) }
    var showFilters by remember { mutableStateOf(false) }
    fun withFilter(p: ScanPage) = sessionFilter?.let { f -> p.copy(params = p.params.copy(filter = f)) } ?: p
    var docId by remember { mutableStateOf(route.docId) }
    val shots = remember { mutableStateListOf<Shot>() }
    var torchMode by remember { mutableIntStateOf(settings.torchMode) }
    var autoTorchOn by remember { mutableStateOf(false) }
    var brightness by remember { mutableStateOf(128.0) }
    val torch = torchMode == 1 || (torchMode == 2 && autoTorchOn)
    var autoCapture by remember { mutableStateOf(settings.autoCapture) }
    var capturing by remember { mutableStateOf(false) }
    var flash by remember { mutableStateOf(false) }
    // ID card: 0 = front, 1 = back
    var idStep by remember { mutableIntStateOf(0) }
    var idPage by remember { mutableStateOf<ScanPage?>(null) }

    var liveQuad by remember { mutableStateOf<Quad?>(null) }
    var frameAspect by remember { mutableStateOf(3f / 4f) }
    var stableSince by remember { mutableStateOf(0L) }

    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy(Size(3264, 2448), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                    .build()
            ).build()
    }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val sound = remember { MediaActionSound() }

    DisposableEffect(Unit) {
        val providerFuture = ProcessCameraProvider.getInstance(ctx)
        val busy = AtomicBoolean(false)
        var last = 0L
        providerFuture.addListener({
            val provider = providerFuture.get()
            val preview = Preview.Builder()
                .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build())
                .build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build()
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(analysisExecutor) { proxy ->
                val now = System.currentTimeMillis()
                if (now - last < 120 || busy.get()) { proxy.close(); return@setAnalyzer }
                busy.set(true); last = now
                try {
                    val bmp = proxy.toBitmap()
                    val rot = proxy.imageInfo.rotationDegrees
                    val upright = if (rot != 0) Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, false) else bmp
                    val small = ImageIo.scaleToFit(upright, 480)
                    val m = ImageIo.toMat(small)
                    val d = EdgeDetector.detect(m)
                    brightness = org.opencv.core.Core.mean(m).`val`.take(3).average()
                    m.release()
                    frameAspect = small.width.toFloat() / small.height
                    liveQuad = if (d.confidence > 0.25) d.quad else null
                } catch (_: Throwable) {
                } finally {
                    busy.set(false)
                    proxy.close()
                }
            }
            runCatching {
                provider.unbindAll()
                camera = provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture, analysis)
            }.onFailure { vm.toast("Camera couldn't start: ${it.message}") }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            runCatching { providerFuture.get().unbindAll() }
            analysisExecutor.shutdown()
            sound.release()
        }
    }
    LaunchedEffect(torch, camera) { camera?.cameraControl?.enableTorch(torch) }
    // Auto light: switch on when the scene stays dark, off when it gets very bright (glare)
    var darkSince by remember { mutableStateOf(0L) }
    var brightSince by remember { mutableStateOf(0L) }
    LaunchedEffect(brightness, torchMode) {
        if (torchMode != 2) { autoTorchOn = false; return@LaunchedEffect }
        val now = System.currentTimeMillis()
        if (!autoTorchOn) {
            if (brightness < 55) { if (darkSince == 0L) darkSince = now; if (now - darkSince > 800) { autoTorchOn = true; darkSince = 0L } } else darkSince = 0L
        } else {
            if (brightness > 200) { if (brightSince == 0L) brightSince = now; if (now - brightSince > 2000) { autoTorchOn = false; brightSince = 0L } } else brightSince = 0L
        }
    }

    suspend fun ensureDoc(): String {
        docId?.let { return it }
        val d = vm.ns.repo.create()
        docId = d.id
        return d.id
    }

    fun finish() {
        val id = docId ?: run { vm.back(); return }
        val pages = shots.map { it.page }
        if (pages.isEmpty()) { vm.back(); return }
        vm.addPages(id, pages)
        val targets = pages.flatMap { p ->
            if (p.kind == PageKind.ID_CARD && p.hasBack) listOf(CropTarget(p.id, false), CropTarget(p.id, true)) else listOf(CropTarget(p.id, false))
        }
        vm.replace(Route.Crop(id, targets, thenOpenDoc = route.docId == null))
    }

    fun handleFile(file: File) {
        scope.launch {
            val id = ensureDoc()
            if (mode == ScanMode.ID_CARD) {
                if (idStep == 0) {
                    val r = vm.ns.scanner.storeFile(id, file, ScanMode.ID_CARD)
                    file.delete()
                    if (r != null) { idPage = r.first; idStep = 1 }
                    capturing = false
                } else {
                    val front = idPage
                    if (front != null) {
                        val r = vm.ns.scanner.storeFile(id, file, ScanMode.ID_CARD, pageId = front.id, back = true)
                        if (r != null) {
                            val page = front.copy(hasBack = true, backParams = r.second)
                            shots += Shot(page, null)
                        }
                    }
                    file.delete()
                    capturing = false
                    finish()
                }
                return@launch
            }
            val r = vm.ns.scanner.storeFile(id, file, mode)
            file.delete()
            capturing = false
            if (r != null) {
                val thumb = runCatching { ImageIo.decodeFile(vm.ns.repo.originalFile(id, r.first.id), 200) }.getOrNull()
                shots += Shot(withFilter(r.first), thumb)
                if (mode != ScanMode.BATCH) finish()
            }
        }
    }

    fun capture() {
        if (capturing) return
        capturing = true
        flash = true
        if (settings.shutterSound) sound.play(MediaActionSound.SHUTTER_CLICK)
        val dir = File(ctx.cacheDir, "capture").apply { mkdirs() }
        val file = File(dir, "shot_${System.currentTimeMillis()}.jpg")
        imageCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(ctx),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) = handleFile(file)
                override fun onError(exception: ImageCaptureException) {
                    capturing = false
                    vm.toast("Capture failed: ${exception.message}")
                }
            },
        )
    }

    // Auto-capture once the page has been held steady
    LaunchedEffect(liveQuad, autoCapture) {
        val q = liveQuad
        if (!autoCapture || q == null || capturing) { stableSince = 0L; return@LaunchedEffect }
        val now = System.currentTimeMillis()
        if (stableSince == 0L) stableSince = now
        if (now - stableSince > 1300) { stableSince = 0L; capture() }
    }
    LaunchedEffect(flash) { if (flash) { kotlinx.coroutines.delay(120); flash = false } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            vm.busy = "Importing…"
            val id = ensureDoc()
            for (u in uris) {
                val p = vm.ns.scanner.storeUri(id, u, if (mode == ScanMode.ID_CARD) ScanMode.DOCUMENT else mode)
                if (p != null) shots += Shot(withFilter(p), runCatching { ImageIo.decodeFile(vm.ns.repo.originalFile(id, p.id), 200) }.getOrNull())
            }
            vm.busy = null
            finish()
        }
    }

    Box(Modifier.fillMaxSize()) {
        // Preview + overlay share the same fitted area
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = 0.dp, bottom = 170.dp).statusBarsPadding().padding(top = 56.dp)) {
            AndroidView({ previewView }, Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { pos ->
                    val point = previewView.meteringPointFactory.createPoint(pos.x, pos.y)
                    camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
                }
            })
            val q = liveQuad
            val alpha by animateFloatAsState(if (q != null) 1f else 0f, label = "quad")
            Canvas(Modifier.fillMaxSize()) {
                val cw = size.width; val ch = size.height
                val fw: Float; val fh: Float
                if (cw / ch > frameAspect) { fh = ch; fw = ch * frameAspect } else { fw = cw; fh = cw / frameAspect }
                val ox = (cw - fw) / 2; val oy = (ch - fh) / 2
                if (q != null) {
                    val path = Path().apply {
                        val p = q.points.map { Offset(ox + it.x.toFloat() * fw, oy + it.y.toFloat() * fh) }
                        moveTo(p[0].x, p[0].y); p.drop(1).forEach { lineTo(it.x, it.y) }; close()
                    }
                    drawPath(path, Color(0xFF2F5BEA).copy(alpha = 0.22f * alpha))
                    drawPath(path, Color(0xFF7FA0FF).copy(alpha = alpha), style = Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round))
                }
                if (mode == ScanMode.ID_CARD) {
                    // card guide
                    val gw = fw * 0.82f; val gh = gw / 1.586f
                    drawRoundRect(
                        Color.White.copy(alpha = 0.85f),
                        topLeft = Offset(ox + (fw - gw) / 2, oy + (fh - gh) / 2),
                        size = androidx.compose.ui.geometry.Size(gw, gh),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
            if (mode == ScanMode.ID_CARD) {
                Surface(
                    color = Color.Black.copy(alpha = 0.55f), shape = RoundedCornerShape(50),
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
                ) {
                    Text(
                        if (idStep == 0) "Step 1 of 2: front of the card" else "Step 2 of 2: now the back",
                        color = Color.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            } else if (q == null) {
                Surface(
                    color = Color.Black.copy(alpha = 0.45f), shape = RoundedCornerShape(50),
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
                ) {
                    Text("Looking for the page…", color = Color.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
        }
        AnimatedVisibility(flash, enter = fadeIn(), exit = fadeOut()) { Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.6f))) }

        // Top bar
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { if (shots.isNotEmpty()) finish() else vm.back() }) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            if (mode != ScanMode.ID_CARD) {
                TopToggle(Icons.Rounded.Palette, sessionFilter?.label ?: "Filter", showFilters || sessionFilter != null) { showFilters = !showFilters }
                Spacer(Modifier.width(6.dp))
            }
            TopToggle(Icons.Rounded.AutoMode, "Auto", autoCapture) { autoCapture = !autoCapture; vm.ns.settings.update { it.copy(autoCapture = autoCapture) } }
            Spacer(Modifier.width(6.dp))
            TopToggle(
                if (torch) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                when (torchMode) { 1 -> "Light on"; 2 -> if (autoTorchOn) "Auto (on)" else "Auto light"; else -> "Light off" },
                torchMode != 0,
            ) {
                torchMode = (torchMode + 1) % 3
                autoTorchOn = false
                vm.ns.settings.update { it.copy(torchMode = torchMode) }
            }
        }

        // Bottom controls
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black).navigationBarsPadding().padding(bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (showFilters && mode != ScanMode.ID_CARD) {
                Text(
                    if (mode == ScanMode.BATCH) "Filter for every page in this batch" else "Filter for this scan",
                    color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 10.dp),
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    itemsIndexed(app.neatscan.core.Filter.entries) { _, f ->
                        val sel = sessionFilter == f
                        Text(
                            f.label,
                            color = if (sel) Color.White else Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp))
                                .background(if (sel) Color(0xFF2F5BEA) else Color.White.copy(alpha = 0.08f))
                                .clickable {
                                    sessionFilter = if (sel) null else f
                                    // pages already taken in this batch follow the new choice too
                                    for (i in shots.indices) {
                                        val s = shots[i]
                                        if (s.page.kind == PageKind.NORMAL) shots[i] = Shot(
                                            s.page.copy(params = s.page.params.copy(filter = sessionFilter ?: vm.ns.scanner.defaultParams(mode, null).filter)), s.thumb,
                                        )
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            val modes = ScanMode.entries
            val listState = rememberLazyListState()
            LazyRow(
                state = listState,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) {
                itemsIndexed(modes) { _, m ->
                    val sel = m == mode
                    Text(
                        m.label,
                        color = if (sel) Color.Black else Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) Color(0xFFFFD34D) else Color.White.copy(alpha = 0.08f))
                            .clickable(enabled = shots.isEmpty() && idStep == 0) { mode = m }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    IconButton(
                        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        modifier = Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)),
                    ) { Icon(Icons.Rounded.PhotoLibrary, "Gallery", tint = Color.White) }
                }
                // Shutter
                Box(
                    Modifier.size(78.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).padding(7.dp)
                        .clip(CircleShape).background(if (capturing) Color.White.copy(alpha = 0.5f) else Color.White)
                        .clickable(enabled = !capturing) { capture() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (capturing) CircularProgressIndicator(Modifier.size(28.dp), color = Color(0xFF2F5BEA), strokeWidth = 3.dp)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (mode == ScanMode.ID_CARD && idStep == 1) {
                        TextButton(onClick = {
                            idPage?.let { shots += Shot(it, null) }
                            finish()
                        }) { Text("No back", color = Color.White) }
                    } else if (shots.isNotEmpty()) {
                        Box {
                            val last = shots.last()
                            Box(
                                Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).border(2.dp, Color.White, RoundedCornerShape(12.dp))
                                    .background(Color.DarkGray).clickable { finish() },
                            ) {
                                last.thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                            }
                            Box(
                                Modifier.offset(x = 40.dp, y = (-8).dp).size(24.dp).clip(CircleShape).background(Color(0xFF2F5BEA)),
                                contentAlignment = Alignment.Center,
                            ) { Text("${shots.size}", color = Color.White, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            }
            if (mode == ScanMode.BATCH && shots.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { finish() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2F5BEA)),
                    shape = RoundedCornerShape(16.dp),
                ) { Icon(Icons.Rounded.Check, null); Spacer(Modifier.width(6.dp)); Text("Done · ${shots.size} page${if (shots.size > 1) "s" else ""}") }
            }
        }
    }
}

@Composable
private fun TopToggle(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (on) Color(0xFFFFD34D) else Color.White.copy(alpha = 0.12f))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (on) Color.Black else Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = if (on) Color.Black else Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

@Suppress("unused") private fun clamp(v: Float) = max(0f, min(1f, v))
