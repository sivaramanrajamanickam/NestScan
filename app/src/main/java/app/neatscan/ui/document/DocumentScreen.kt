package app.neatscan.ui.document

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.neatscan.AppViewModel
import app.neatscan.Route
import app.neatscan.data.ScanPage
import app.neatscan.imaging.ScanMode
import app.neatscan.ui.common.PagePreview
import app.neatscan.ui.crop.CropTarget
import app.neatscan.ui.export.ExportSheet
import app.neatscan.ui.home.RenameDialog
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun DocumentScreen(vm: AppViewModel, route: Route.Document) {
    val docs by vm.ns.repo.docs.collectAsState()
    val doc = docs.firstOrNull { it.id == route.docId }
    val scope = rememberCoroutineScope()
    if (doc == null) {
        LaunchedEffect(Unit) { vm.back() }
        return
    }
    var pages by remember { mutableStateOf(doc.pages) }
    LaunchedEffect(doc.pages) { pages = doc.pages }
    var rename by remember { mutableStateOf(false) }
    var exportOpen by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmDeletePage by remember { mutableStateOf<ScanPage?>(null) }
    var filterAll by remember { mutableStateOf(false) }

    val gridState = rememberLazyGridState()
    val reorder = rememberReorderableLazyGridState(gridState) { from, to ->
        pages = pages.toMutableList().apply { add(to.index, removeAt(from.index)) }
    }
    fun saveOrder() = scope.launch { vm.ns.repo.update(doc.id) { it.copy(pages = pages.map { p -> it.pages.firstOrNull { it.id == p.id } ?: p }) } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            vm.busy = "Adding ${uris.size} page${if (uris.size > 1) "s" else ""}…"
            val added = uris.mapNotNull { vm.ns.scanner.storeUri(doc.id, it, ScanMode.DOCUMENT) }
            vm.busy = null
            vm.addPages(doc.id, added)
            vm.go(Route.Crop(doc.id, added.map { CropTarget(it.id, false) }, thenOpenDoc = false))
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Column(Modifier.weight(1f).clickable { rename = true }.padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(doc.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Rounded.Edit, "Rename", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("${pages.size} page${if (pages.size == 1) "" else "s"} · hold and drag to reorder", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Same filter for all pages") }, leadingIcon = { Icon(Icons.Rounded.Palette, null) }, onClick = {
                        menu = false; filterAll = true
                    })
                    DropdownMenuItem(text = { Text("Reverse page order") }, leadingIcon = { Icon(Icons.Rounded.SwapVert, null) }, onClick = {
                        menu = false; pages = pages.reversed(); saveOrder()
                    })
                    DropdownMenuItem(text = { Text("Delete scan") }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = {
                        menu = false; scope.launch { vm.ns.repo.delete(doc.id); vm.back() }
                    })
                }
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            state = gridState,
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(pages, key = { it.id }) { page ->
                ReorderableItem(reorder, key = page.id) { dragging ->
                    val elevation by animateDpAsState(if (dragging) 16.dp else 2.dp, label = "drag")
                    val number = pages.indexOfFirst { it.id == page.id } + 1
                    PageCard(
                        vm, doc.id, page, number, elevation,
                        onOpen = { vm.go(Route.Editor(doc.id, page.id)) },
                        onRotate = { scope.launch { vm.ns.repo.updatePage(doc.id, page.id) { it.copy(params = it.params.copy(rotation = (it.params.rotation + 1) % 4)) } } },
                        onDelete = { confirmDeletePage = page },
                        handle = Modifier.longPressDraggableHandle(onDragStopped = { saveOrder() }),
                    )
                }
            }
            item {
                AddCard(onCamera = { vm.go(Route.Camera(ScanMode.BATCH, doc.id)) }, onGallery = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                })
            }
        }

        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 16.dp, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = { vm.go(Route.Camera(ScanMode.BATCH, doc.id)) }, shape = RoundedCornerShape(16.dp), modifier = Modifier.height(52.dp)) {
                    Icon(Icons.Rounded.AddAPhoto, null); Spacer(Modifier.width(6.dp)); Text("Add")
                }
                Button(
                    onClick = { exportOpen = true }, enabled = pages.isNotEmpty(),
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f).height(52.dp),
                ) {
                    Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(8.dp)); Text("Save & share PDF")
                }
            }
        }
    }

    if (filterAll) {
        val current = pages.firstOrNull()?.params?.filter
        AlertDialog(
            onDismissRequest = { filterAll = false },
            title = { Text("Filter for all pages") },
            text = {
                Column {
                    Text("Every page gets this filter. Fold correction and other fixes stay as you set them on each page.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        app.neatscan.core.Filter.entries.forEach { f ->
                            androidx.compose.material3.FilterChip(f == current, {
                                filterAll = false
                                scope.launch {
                                    vm.ns.repo.update(doc.id) { d ->
                                        d.copy(pages = d.pages.map { p -> if (p.kind == app.neatscan.data.PageKind.NORMAL) p.copy(params = p.params.copy(filter = f), rev = p.rev + 1) else p })
                                    }
                                    vm.toast("${f.label} applied to all pages")
                                }
                            }, { Text(f.label) })
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { filterAll = false }) { Text("Close") } },
        )
    }
    if (rename) RenameDialog(doc.name, { rename = false }) { n -> scope.launch { vm.ns.repo.update(doc.id) { it.copy(name = n) } } }
    if (exportOpen) ExportSheet(vm, doc) { exportOpen = false }
    confirmDeletePage?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDeletePage = null },
            title = { Text("Delete this page?") },
            confirmButton = { TextButton(onClick = { confirmDeletePage = null; scope.launch { vm.ns.repo.deletePage(doc.id, p.id) } }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDeletePage = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PageCard(
    vm: AppViewModel, docId: String, page: ScanPage, number: Int, elevation: androidx.compose.ui.unit.Dp,
    onOpen: () -> Unit, onRotate: () -> Unit, onDelete: () -> Unit, handle: Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    Column {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.74f).shadow(elevation, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                .then(handle)
                .clickable(onClick = onOpen),
        ) {
            PagePreview(vm, docId, page, 480, Modifier.fillMaxSize().padding(6.dp), ContentScale.Fit)
            Box(
                Modifier.align(Alignment.TopStart).padding(8.dp).size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) { Text("$number", color = Color.White, style = MaterialTheme.typography.labelMedium) }
            Box(Modifier.align(Alignment.TopEnd)) {
                IconButton(onClick = { menu = true }, modifier = Modifier.padding(2.dp).size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))) {
                    Icon(Icons.Rounded.MoreVert, "Page options", Modifier.size(20.dp))
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, leadingIcon = { Icon(Icons.Rounded.Edit, null) }, onClick = { menu = false; onOpen() })
                    DropdownMenuItem(text = { Text("Rotate") }, leadingIcon = { Icon(Icons.Rounded.RotateRight, null) }, onClick = { menu = false; onRotate() })
                    DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = { menu = false; onDelete() })
                }
            }
            Icon(
                Icons.Rounded.DragIndicator, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).size(18.dp),
            )
        }
    }
}

@Composable
private fun AddCard(onCamera: () -> Unit, onGallery: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().aspectRatio(0.74f).clip(RoundedCornerShape(14.dp))
            .border(2.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Text("Add pages", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconButton(onClick = onCamera, modifier = Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)) {
                Icon(Icons.Rounded.AddAPhoto, "Camera", tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            IconButton(onClick = onGallery, modifier = Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer)) {
                Icon(Icons.Rounded.PhotoLibrary, "Gallery", tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}
