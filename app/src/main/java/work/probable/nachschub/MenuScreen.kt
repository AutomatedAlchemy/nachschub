package work.probable.nachschub

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Colours of the menu; the same dark look as the old stats screen. */
object Pal {
    val Bg = Color(0xFF101010)
    val Panel = Color(0xFF1C1C1C)
    val Line = Color(0xFF333333)
    val Dim = Color(0xFF9A9A9A)
    val Text = Color(0xFFEDEDED)
    val Longer = Color(0xFF58C4A0)
    val Shorter = Color(0xFFD9788F)
    val Warn = Color(0xFFFFB74D)
}

private val LibraryIcon = vectorIcon("Library", "M22,16V4c0,-1.1 -0.9,-2 -2,-2H8c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2zM11,12l2.03,2.71L16,11l4,5H8l3,-4zM2,6v14c0,1.1 0.9,2 2,2h14v-2H4V6H2z")
private val AnalysisIcon = vectorIcon("Analysis", "M5,9.2h3V19H5zM10.6,5h2.8v14h-2.8zM16.2,13H19v6h-2.8z")

private fun MenuTab.icon(): ImageVector = when (this) {
    MenuTab.Library -> LibraryIcon
    MenuTab.Analysis -> AnalysisIcon
    MenuTab.Settings -> Icons.Filled.Settings
}

/** What the Analysis pages know about feedback.json. */
sealed interface FbState {
    data object Loading : FbState
    data object Missing : FbState
    data object Broken : FbState
    data class Ready(val report: FeedbackReport) : FbState
}

/**
 * The menu that replaced the stats screen: a bottom bar with Library, Analysis and Settings, state-based
 * navigation with a small back stack. Back goes from a sub page to its parent and from a tab root to the feed.
 */
@Composable
fun MenuScreen(
    state: AppState,
    onClose: () -> Unit,
    onPickFolder: () -> Unit,
    onRescan: () -> Unit,
    onExport: () -> Unit,
) {
    var nav by remember { mutableStateOf(MenuNav()) }
    var closing by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val feedback by produceState<FbState>(FbState.Loading, state.tree, reload) {
        val tree = state.tree
        value = FbState.Loading
        value = if (tree == null) FbState.Missing else withContext(Dispatchers.IO) {
            val text = MediaRepo.readFeedback(context, tree)
            if (text == null) FbState.Missing else FeedbackReport.parse(text)?.let { FbState.Ready(it) } ?: FbState.Broken
        }
    }

    BackHandler { nav.back()?.let { nav = it } ?: onClose() }
    // "Open in feed": the feed moves to the item while the menu is still open, then the menu closes.
    LaunchedEffect(closing, state.jumpTo) { if (closing && state.jumpTo == null) onClose() }

    Column(Modifier.fillMaxSize().background(Pal.Bg).statusBarsPadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val r = nav.top) {
                Route.Library -> LibraryScreen(state, onOpen = { nav = nav.push(Route.Detail(it)) })
                is Route.Detail -> DetailScreen(state, r.key, onBack = { nav.back()?.let { nav = it } },
                    onOpenInFeed = { if (state.requestJump(r.key)) closing = true else onClose() })
                Route.Analysis -> AnalysisHome(feedback, onOpen = { nav = nav.push(Route.AnalysisPage(it)) }, onReload = { reload++ })
                is Route.AnalysisPage -> AnalysisPageScreen(r.page, feedback, state, onBack = { nav.back()?.let { nav = it } })
                Route.Settings -> SettingsScreen(state, onPickFolder, onRescan, onExport)
            }
        }
        NavigationBar(containerColor = Color(0xFF161616)) {
            MenuTab.entries.forEach { t ->
                NavigationBarItem(
                    selected = nav.tab == t,
                    onClick = { if (nav.tab != t || nav.stack.size > 1) nav = nav.select(t) },
                    icon = { Icon(t.icon(), contentDescription = null) },
                    label = { Text(t.label) },
                    colors = NavigationBarItemDefaults.colors(indicatorColor = Color(0xFF3A3A3A)),
                )
            }
        }
    }
}

/** Title row of a sub page with the back arrow. */
@Composable
fun PageHeader(title: String, onBack: (() -> Unit)?, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
        } else Spacer(Modifier.padding(start = 16.dp))
        Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        trailing()
    }
}

@Composable
fun SettingsScreen(state: AppState, onPickFolder: () -> Unit, onRescan: () -> Unit, onExport: () -> Unit) {
    val fmt = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader("Settings", null)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            InfoRow("Version", "Nachschub ${state.versionName}")
            InfoRow("Folder", state.tree?.let { Uri.decode(it.lastPathSegment ?: it.toString()) } ?: "none")
            InfoRow("Items in the feed", if (state.loading) "scanning…" else "${state.items.size}")
            InfoRow("Last export", if (state.lastExport > 0) fmt.format(Date(state.lastExport)) else "never")
            HorizontalDivider(color = Pal.Line)
            SettingAction("Rescan", "Read the folder again. A new feed order starts.", onRescan)
            SettingAction("Export now", "Write ${MediaRepo.STATS_CSV} and ${MediaRepo.EVENTS_TSV} into the folder. " +
                "This also happens when you leave the app.", onExport)
            SettingAction("Change folder", "Pick another feed folder.", onPickFolder)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingAction(title: String, text: String, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(title) }
        Text(text, color = Pal.Dim, fontSize = 13.sp)
    }
}

@Composable
fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Pal.Dim, fontSize = 14.sp, modifier = Modifier.padding(end = 12.dp))
        Text(value, color = Pal.Text, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
    }
}

fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"
