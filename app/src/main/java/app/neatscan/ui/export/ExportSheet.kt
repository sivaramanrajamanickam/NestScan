package app.neatscan.ui.export

import android.content.ActivityNotFoundException
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.neatscan.AppViewModel
import app.neatscan.core.Export
import app.neatscan.core.ExportProfile
import app.neatscan.core.PageSize
import app.neatscan.core.isGray
import app.neatscan.data.ScanDoc
import app.neatscan.export.ShareTarget
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(vm: AppViewModel, doc: ScanDoc, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val s = vm.ns.settings.value
    var profile by remember { mutableStateOf(s.profile) }
    var size by remember { mutableStateOf(s.pageSize) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var lastFile by remember { mutableStateOf<Pair<String, File>?>(null) }

    val grayShare = doc.pages.count { it.params.filter.isGray }.toDouble() / doc.pages.size.coerceAtLeast(1)

    suspend fun pdf(): File? {
        val key = "${profile.name}_${size.name}_${doc.updated}"
        lastFile?.let { if (it.first == key && it.second.exists()) return it.second }
        progress = 0f
        val f = runCatching {
            vm.ns.exporter.buildPdf(doc, profile, size, { done, total -> progress = done.toFloat() / total.coerceAtLeast(1) })
        }.onFailure { vm.toast("Couldn't make the PDF: ${it.message}") }.getOrNull()
        progress = null
        vm.ns.settings.update { it.copy(profile = profile, pageSize = size) }
        if (f != null) lastFile = key to f
        return f
    }

    fun share(target: ShareTarget) = scope.launch {
        val f = pdf() ?: return@launch
        if (target != ShareTarget.ANY && vm.ns.exporter.installed(target) == null) vm.toast("${target.label} isn't installed, choose another app")
        try { ctx.startActivity(vm.ns.exporter.shareIntent(listOf(f), "application/pdf", target)) }
        catch (_: ActivityNotFoundException) { vm.toast("No app can receive the PDF") }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Text("Save & share", style = MaterialTheme.typography.titleLarge)
            Text("${doc.pages.size} page${if (doc.pages.size > 1) "s" else ""} · ${doc.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))

            Text("Quality", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ExportProfile.entries.forEach { p ->
                    ProfileCard(
                        p, selected = profile == p,
                        icon = when (p) { ExportProfile.ORIGINAL -> Icons.Rounded.HighQuality; ExportProfile.PRINT -> Icons.Rounded.Print; ExportProfile.SHARE -> Icons.Rounded.Speed },
                        estimate = Export.estimateKb(doc.pages.size, p, grayShare),
                        modifier = Modifier.weight(1f),
                    ) { profile = p }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(profile.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Spacer(Modifier.height(14.dp))
            Text("Page size", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PageSize.entries.forEach { ps -> FilterChip(size == ps, { size = ps }, { Text(ps.label) }) }
            }

            Spacer(Modifier.height(16.dp))
            progress?.let {
                LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)))
                Spacer(Modifier.height(4.dp))
                Text("Making PDF… ${(it * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                ShareButton("WhatsApp", Icons.Rounded.Chat, Color(0xFF25D366), progress == null) { share(ShareTarget.WHATSAPP) }
                ShareButton("Telegram", Icons.AutoMirrored.Rounded.Send, Color(0xFF229ED9), progress == null) { share(ShareTarget.TELEGRAM) }
                ShareButton("Save to folder", Icons.Rounded.Folder, Color(0xFFF59E0B), progress == null) {
                    scope.launch {
                        val f = pdf() ?: return@launch
                        runCatching { vm.ns.exporter.saveToFolder(f, "application/pdf") }
                            .onSuccess { vm.toast("Saved to $it") }
                            .onFailure { vm.toast("Couldn't save: ${it.message}") }
                    }
                }
                ShareButton("More apps", Icons.Rounded.IosShare, MaterialTheme.colorScheme.primary, progress == null) { share(ShareTarget.ANY) }
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable(enabled = progress == null) {
                        scope.launch {
                            progress = 0f
                            val files = runCatching { vm.ns.exporter.buildJpegs(doc, profile) { d, t -> progress = d.toFloat() / t } }.getOrNull()
                            progress = null
                            if (files.isNullOrEmpty()) { vm.toast("Couldn't make images"); return@launch }
                            var saved = 0
                            files.forEach { f -> if (runCatching { vm.ns.exporter.saveToFolder(f, "image/jpeg") }.isSuccess) saved++ }
                            vm.toast("Saved $saved image${if (saved != 1) "s" else ""} to Pictures/NeatScan")
                        }
                    }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Save pages as JPG images", style = MaterialTheme.typography.bodyLarge)
                    Text("Goes to Pictures/NeatScan", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "PDFs saved to folder go to Documents/NeatScan, which you can open in the Files app.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProfileCard(p: ExportProfile, selected: Boolean, icon: ImageVector, estimate: Int, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(if (selected) cs.primaryContainer else cs.surfaceContainer)
            .border(if (selected) 2.dp else 0.dp, if (selected) cs.primary else Color.Transparent, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (selected) cs.primary else cs.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (selected) Icon(Icons.Rounded.CheckCircle, null, tint = cs.primary, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(p.label, style = MaterialTheme.typography.labelLarge)
        Text("≈ " + formatKb(estimate), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}

private fun formatKb(kb: Int) = if (kb >= 1024) String.format("%.1f MB", kb / 1024.0) else "$kb KB"

@Composable
private fun ShareButton(label: String, icon: ImageVector, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, onClick = onClick).padding(6.dp).width(72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(54.dp).clip(CircleShape).background(color.copy(alpha = if (enabled) 0.15f else 0.06f)), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = color.copy(alpha = if (enabled) 1f else 0.4f))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
