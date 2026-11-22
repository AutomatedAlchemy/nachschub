package work.probable.nachschub

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val state get() = (application as App).state

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Light status bar icons on the black feed and the dark menu.
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFF2D55))) { Root(state) }
        }
    }

    // Keep a copy of the stats next to the images, so they sync along with the folder.
    override fun onStop() {
        super.onStop()
        val tree = state.tree ?: return
        val ctx = applicationContext
        Thread { if (runCatching { MediaRepo.export(ctx, tree, state.log) }.isSuccess) state.markExported() }.start()
    }
}

@Composable
private fun Root(state: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showStats by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            state.chooseTree(uri)
            showStats = false
        }
    }
    LaunchedEffect(state.tree) { state.rescan(context) }
    // Expiry and the age boost are read at scan time; rescan when the app comes back after a long absence.
    // A shorter absence only looks for a newer build in the folder.
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        var stoppedAt = 0L
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) stoppedAt = System.currentTimeMillis()
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START && stoppedAt != 0L) scope.launch {
                if (System.currentTimeMillis() - stoppedAt > 30 * 60_000L) state.rescan(context) else state.checkUpdate(context)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val tree = state.tree
    if (tree == null) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(32.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Pick a folder with GIFs and images.\nSubfolders are included.", color = Color.White,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Button(onClick = { picker.launch(null) }) { Text("Pick folder") }
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        // The feed stays composed under the menu so the scroll position is kept.
        FeedScreen(state, active = !showStats, onStats = { showStats = true })
        if (showStats) MenuScreen(
            state,
            onClose = { showStats = false },
            onPickFolder = { picker.launch(tree) },
            onRescan = { scope.launch { state.rescan(context) } },
            onExport = {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { runCatching { MediaRepo.export(context, tree, state.log) }.isSuccess }
                    if (ok) state.markExported()
                    Toast.makeText(context, if (ok) "Saved ${MediaRepo.STATS_CSV} and ${MediaRepo.EVENTS_TSV} in the folder"
                        else "Export failed", Toast.LENGTH_LONG).show()
                }
            },
        )
    }
}
