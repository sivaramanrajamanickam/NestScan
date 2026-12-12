package app.neatscan

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.neatscan.data.ScanPage
import app.neatscan.imaging.ScanMode
import app.neatscan.ui.camera.CameraScreen
import app.neatscan.ui.crop.CropScreen
import app.neatscan.ui.crop.CropTarget
import app.neatscan.ui.document.DocumentScreen
import app.neatscan.ui.editor.EditorScreen
import app.neatscan.ui.home.HomeScreen
import app.neatscan.ui.settings.SettingsScreen
import app.neatscan.ui.theme.NeatScanTheme
import kotlinx.coroutines.launch

sealed interface Route {
    data object Home : Route
    data class Camera(val mode: ScanMode, val docId: String? = null) : Route
    data class Crop(val docId: String, val targets: List<CropTarget>, val thenOpenDoc: Boolean = true) : Route
    data class Editor(val docId: String, val pageId: String) : Route
    data class Document(val docId: String) : Route
    data object Settings : Route
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val ns = app as NeatScanApp
    val stack = mutableStateListOf<Route>(Route.Home)
    val current get() = stack.last()
    var forward by mutableStateOf(true)
    val snackbar = SnackbarHostState()
    var busy by mutableStateOf<String?>(null)

    init {
        viewModelScope.launch { ns.repo.load() }
    }

    fun go(r: Route) { forward = true; stack.add(r) }
    fun replace(r: Route) { forward = true; stack[stack.lastIndex] = r }
    fun back(): Boolean {
        if (stack.size <= 1) return false
        forward = false
        stack.removeAt(stack.lastIndex)
        return true
    }
    fun home() { forward = false; stack.clear(); stack.add(Route.Home) }

    fun toast(msg: String) { viewModelScope.launch { snackbar.showSnackbar(msg) } }

    /** Adds pages (photos already stored) to a document, then fixes orientation in the background. */
    fun addPages(docId: String, pages: List<ScanPage>) {
        viewModelScope.launch {
            ns.repo.update(docId) { it.copy(pages = it.pages + pages) }
            for (p in pages) ns.scanner.autoOrient(docId, p.id)
        }
    }

    /** Images shared to the app from the gallery or another app. */
    fun importShared(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            busy = "Importing ${uris.size} image${if (uris.size > 1) "s" else ""}…"
            val doc = ns.repo.create()
            val pages = uris.mapNotNull { ns.scanner.storeUri(doc.id, it, ScanMode.DOCUMENT) }
            busy = null
            if (pages.isEmpty()) { toast("Couldn't read those images"); ns.repo.delete(doc.id); return@launch }
            ns.repo.update(doc.id) { it.copy(pages = pages) }
            go(Route.Crop(doc.id, pages.map { CropTarget(it.id, false) }))
            pages.forEach { ns.scanner.autoOrient(doc.id, it.id) }
        }
    }
}

class MainActivity : ComponentActivity() {
    private var vmRef: AppViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NeatScanTheme {
                val vm: AppViewModel = viewModel()
                vmRef = vm
                LaunchedEffect(Unit) { handleIntent(intent) }
                AppRoot(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            )
            Intent.ACTION_SEND_MULTIPLE -> (
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                ) ?: emptyList()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            intent.action = null
            vmRef?.importShared(uris)
        }
    }
}

@Composable
fun AppRoot(vm: AppViewModel) {
    BackHandler(enabled = vm.stack.size > 1) { vm.back() }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AnimatedContent(
            targetState = vm.current,
            transitionSpec = {
                val dir = if (vm.forward) 1 else -1
                (slideInHorizontally(tween(260)) { it / 6 * dir } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(260)) { -it / 6 * dir } + fadeOut(tween(160)))
            },
            label = "nav",
        ) { route ->
            when (route) {
                Route.Home -> HomeScreen(vm)
                is Route.Camera -> CameraScreen(vm, route)
                is Route.Crop -> CropScreen(vm, route)
                is Route.Editor -> EditorScreen(vm, route)
                is Route.Document -> DocumentScreen(vm, route)
                Route.Settings -> SettingsScreen(vm)
            }
        }
        app.neatscan.ui.common.BusyOverlay(vm.busy)
        androidx.compose.material3.SnackbarHost(vm.snackbar, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
    }
}
