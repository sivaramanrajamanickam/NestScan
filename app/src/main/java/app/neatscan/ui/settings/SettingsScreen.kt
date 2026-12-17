package app.neatscan.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.neatscan.AppViewModel
import app.neatscan.BuildConfig
import app.neatscan.core.ExportProfile
import app.neatscan.core.FillMode
import app.neatscan.core.Filter
import app.neatscan.core.PageSize

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val s by vm.ns.settings.state.collectAsState()
    val set = vm.ns.settings
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding()) {
            Section("Scanning") {
                Toggle("Turn pages the right way up", "Reads the text to find which way is up", s.autoOrient) { v -> set.update { it.copy(autoOrient = v) } }
                Toggle("Level tilted text", "Fixes small tilts after cropping", s.autoDeskew) { v -> set.update { it.copy(autoDeskew = v) } }
                Toggle("Correct folded pages on new scans", "Off: turn it on per page in Edit > Fix", s.flatten) { v -> set.update { it.copy(flatten = v) } }
                Toggle("Auto capture", "Takes the photo when the page is held steady", s.autoCapture) { v -> set.update { it.copy(autoCapture = v) } }
                Toggle("Shutter sound", null, s.shutterSound) { v -> set.update { it.copy(shutterSound = v) } }
                Label("Light")
                Chips(listOf("Off", "On", "Auto"), listOf("Off", "On", "Auto")[s.torchMode.coerceIn(0, 2)]) { v -> set.update { it.copy(torchMode = listOf("Off", "On", "Auto").indexOf(v)) } }
                Label("Photo size (lower is faster on older phones)")
                Chips(listOf("2000", "3000", "4000"), s.photoSize.toString()) { v -> set.update { it.copy(photoSize = v.toInt()) } }
            }
            Section("New pages") {
                Label("Default filter")
                Chips(Filter.entries.map { it.label }, s.defaultFilter.label) { v -> set.update { it.copy(defaultFilter = Filter.entries.first { f -> f.label == v }) } }
                Label("Outside the page")
                Chips(FillMode.entries.map { it.label }, s.fill.label) { v -> set.update { it.copy(fill = FillMode.entries.first { f -> f.label == v }) } }
            }
            Section("Export") {
                Label("Default quality")
                Chips(ExportProfile.entries.map { it.label }, s.profile.label) { v -> set.update { it.copy(profile = ExportProfile.entries.first { f -> f.label == v }) } }
                Label("Default page size")
                Chips(PageSize.entries.map { it.label }, s.pageSize.label) { v -> set.update { it.copy(pageSize = PageSize.entries.first { f -> f.label == v }) } }
            }
            Section("About") {
                Text("NeatScan ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Everything is processed on your phone. Scans are never uploaded. The optional \"AI scan\" uses Google's on-device document scanner from Play services.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Spacer(Modifier.height(12.dp))
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun Toggle(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}

@Composable
private fun Label(t: String) {
    Text(t, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun Chips(options: List<String>, selected: String, onPick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(o == selected, { onPick(o) }, { Text(o) }) }
    }
}
