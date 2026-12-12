package app.neatscan.ui.home

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.neatscan.AppViewModel
import app.neatscan.Route
import app.neatscan.core.FillMode
import app.neatscan.core.Filter
import app.neatscan.data.ScanDoc
import app.neatscan.imaging.ScanMode
import app.neatscan.ui.common.PagePreview
import app.neatscan.ui.crop.CropTarget
import app.neatscan.ui.theme.Brand
import app.neatscan.ui.theme.BrandDeep
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(vm: AppViewModel) {
    val docs by vm.ns.repo.docs.collectAsState()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60)) { uris ->
        vm.importShared(uris)
    }
    // Google's on-device AI scanner (Play services). Pages come back already cropped & cleaned.
    val aiScan = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val result = GmsDocumentScanningResult.fromActivityResultIntent(res.data) ?: return@rememberLauncherForActivityResult
        val uris = result.pages?.map { it.imageUri } ?: emptyList()
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            vm.busy = "Adding ${uris.size} page${if (uris.size > 1) "s" else ""}…"
            val doc = vm.ns.repo.create()
            val pages = uris.mapNotNull { vm.ns.scanner.storeUri(doc.id, it, ScanMode.DOCUMENT) }
                .map { it.copy(params = it.params.copy(quad = null, outline = null, filter = Filter.ORIGINAL, fill = FillMode.NONE)) }
            vm.ns.repo.update(doc.id) { it.copy(pages = pages) }
            vm.busy = null
            vm.go(Route.Document(doc.id))
        }
    }
    fun startAiScan() {
        val activity = ctx as? ComponentActivity ?: return
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(50)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
            .addOnSuccessListener { aiScan.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { vm.toast("Google AI scanner isn't available on this phone: ${it.message}") }
    }

    val shown = remember(docs, query) {
        if (query.isBlank()) docs else docs.filter { it.name.contains(query, ignoreCase = true) }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 120.dp),
        ) {
            item { Header(vm, searching, query, { query = it }, { searching = !searching; if (!searching) query = "" }) }
            item {
                Text("Quick scan", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 10.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    item { ModeCard(Icons.Rounded.DocumentScanner, "Document", "Auto crop", Color(0xFF2F5BEA)) { vm.go(Route.Camera(ScanMode.DOCUMENT)) } }
                    item { ModeCard(Icons.Rounded.Collections, "Batch", "Many pages", Color(0xFF7C3AED)) { vm.go(Route.Camera(ScanMode.BATCH)) } }
                    item { ModeCard(Icons.Rounded.Badge, "ID card", "Front + back", Color(0xFF0EA5E9)) { vm.go(Route.Camera(ScanMode.ID_CARD)) } }
                    item { ModeCard(Icons.AutoMirrored.Rounded.Notes, "Handwriting", "Neat notes", Color(0xFF14B8A6)) { vm.go(Route.Camera(ScanMode.NOTES)) } }
                    item { ModeCard(Icons.Rounded.MenuBook, "Book", "Curved pages", Color(0xFFF59E0B)) { vm.go(Route.Camera(ScanMode.BOOK)) } }
                    item { ModeCard(Icons.Rounded.AutoAwesome, "AI scan", "Google AI", Color(0xFFEC4899)) { startAiScan() } }
                    item {
                        ModeCard(Icons.Rounded.PhotoLibrary, "Import", "From gallery", Color(0xFF64748B)) {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("My scans", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (docs.isNotEmpty()) Text("${docs.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
            }
            if (shown.isEmpty()) {
                item { EmptyState(query.isNotBlank()) }
            }
            items(shown, key = { it.id }) { d -> DocRow(vm, d) }
        }
        ExtendedFloatingActionButton(
            onClick = { vm.go(Route.Camera(ScanMode.DOCUMENT)) },
            icon = { Icon(Icons.Rounded.CameraAlt, null) },
            text = { Text("Scan") },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp),
        )
    }
}

@Composable
private fun Header(vm: AppViewModel, searching: Boolean, query: String, onQuery: (String) -> Unit, toggleSearch: () -> Unit) {
    Box(
        Modifier.fillMaxWidth()
            .background(Brush.linearGradient(listOf(Brand, BrandDeep)))
            .statusBarsPadding()
            .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 20.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("NeatScan", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    Text("Scan, clean and share documents", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
                }
                IconButton(onClick = toggleSearch) { Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, "Search", tint = Color.White) }
                IconButton(onClick = { vm.go(Route.Settings) }) { Icon(Icons.Rounded.Settings, "Settings", tint = Color.White) }
            }
            if (searching) {
                Spacer(Modifier.height(12.dp))
                TextField(
                    value = query, onValueChange = onQuery, singleLine = true,
                    placeholder = { Text("Search scans") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    shape = RoundedCornerShape(16.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = Color.White, unfocusedContainerColor = Color.White,
                        focusedTextColor = Color(0xFF151821), unfocusedTextColor = Color(0xFF151821),
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth().padding(end = 12.dp),
                )
            }
        }
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun ModeCard(icon: ImageVector, title: String, sub: String, color: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.width(108.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = color)
            }
            Spacer(Modifier.height(10.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun EmptyState(searching: Boolean) {
    Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(88.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(if (searching) "Nothing matches" else "No scans yet", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            if (searching) "Try another name." else "Tap Scan to capture your first document, or pick a quick mode above.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun DocRow(vm: AppViewModel, d: ScanDoc) {
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Surface(
        onClick = { vm.go(Route.Document(d.id)) },
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val first = d.pages.firstOrNull()
            Box(
                Modifier.size(width = 58.dp, height = 76.dp).clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
            ) {
                if (first != null) PagePreview(vm, d.id, first, 240, Modifier.fillMaxSize(), ContentScale.Crop)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(
                    "${d.pages.size} page${if (d.pages.size == 1) "" else "s"}  ·  " +
                        SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(d.updated)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) }, onClick = { menu = false; rename = true })
                    DropdownMenuItem(text = { Text("Duplicate") }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, onClick = {
                        menu = false; scope.launch { vm.ns.repo.duplicate(d.id) }
                    })
                    DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Rounded.Delete, null) }, onClick = { menu = false; confirmDelete = true })
                }
            }
        }
    }
    if (rename) RenameDialog(d.name, { rename = false }) { n -> scope.launch { vm.ns.repo.update(d.id) { it.copy(name = n) } } }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this scan?") },
            text = { Text("\"${d.name}\" and its ${d.pages.size} page(s) will be removed from NeatScan. Files you already saved or shared are not affected.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; scope.launch { vm.ns.repo.delete(d.id) } }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, shape = RoundedCornerShape(14.dp)) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onSave(text.trim()); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Suppress("unused")
private val unusedCrop = CropTarget::class
