package work.probable.nachschub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private fun directionLabel(sort: LibSort, ascending: Boolean) = when (sort) {
    LibSort.LastSeen, LibSort.LastVote -> if (ascending) "Oldest first" else "Newest first"
    else -> if (ascending) "Smallest first" else "Largest first"
}

private fun voteColor(v: Int) = if (v > 0) UpColor else if (v < 0) DownColor else Pal.Dim

private fun shortTime(ms: Long): String = if (ms < 60_000) "%.1f s".format(java.util.Locale.ROOT, ms / 1000.0) else formatDuration(ms)

@Composable
fun LibraryScreen(state: AppState, onOpen: (String) -> Unit) {
    val all = state.allStats()
    val byKey = remember(state.items) { state.items.associateBy { StatsLog.cleanKey(it.key) } }
    val rows = remember(all, byKey) {
        LibraryLogic.rows(all) { key -> byKey[key]?.caption ?: LibraryLogic.nameOf(key) }
    }
    val shown = remember(rows, state.libFilter, state.libSort, state.libAscending) {
        LibraryLogic.view(rows, state.libFilter, state.libSort, state.libAscending)
    }
    val sum = remember(rows) { LibraryLogic.summary(rows) }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val thumbPx = with(LocalDensity.current) { 64.dp.roundToPx() }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Library", null)
        Text("${plural(sum.items, "item")} · ${sum.up} upvoted · ${sum.down} downvoted · ${formatDuration(sum.viewMs)} watched",
            color = Pal.Dim, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibFilter.entries.forEach { f ->
                FilterChip(selected = state.libFilter == f, onClick = { state.setLibrary(filter = f) }, label = { Text(f.label) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Sort", color = Pal.Dim, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
            FilterChip(selected = true, onClick = { state.setLibrary(ascending = !state.libAscending) },
                label = { Text((if (state.libAscending) "↑ " else "↓ ") + directionLabel(state.libSort, state.libAscending)) })
            LibSort.entries.forEach { s ->
                FilterChip(selected = state.libSort == s, onClick = { state.setLibrary(sort = s) }, label = { Text(s.label) })
            }
        }
        if (state.libFilter != LibFilter.All) Text("showing ${shown.size} of ${rows.size}", color = Pal.Dim, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp))
        if (shown.isEmpty()) {
            Text(if (rows.isEmpty()) "Nothing here yet. Items show up after you have looked at or voted on them."
                else "No item matches this filter.", color = Pal.Dim, modifier = Modifier.padding(16.dp))
        }
        // With item keys a re-sorted list keeps the old first item in view; start at the top after every sort or filter change.
        val listState = rememberLazyListState()
        LaunchedEffect(state.libFilter, state.libSort, state.libAscending) { listState.scrollToItem(0) }
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(shown, key = { it.key }) { r ->
                val item = byKey[r.key]
                Row(Modifier.fillMaxWidth().clickable { onOpen(r.key) }.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Thumb(item, Modifier.size(64.dp).clip(RoundedCornerShape(6.dp)), maxPx = thumbPx)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.caption, color = Pal.Text, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${formatDuration(r.viewMs)} watched · ${plural(r.views, "view")}", color = Pal.Dim, fontSize = 12.sp)
                        if (r.lastVote > 0 && r.vote != 0) Text("voted ${fmt.format(Date(r.lastVote))}", color = voteColor(r.vote), fontSize = 11.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    if (r.vote != 0) Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (r.vote > 0) ArrowUp else ArrowDown, contentDescription = if (r.vote > 0) "Upvoted" else "Downvoted",
                            tint = voteColor(r.vote), modifier = Modifier.size(18.dp))
                        Text(if (r.vote > 0) "+1" else "-1", color = voteColor(r.vote), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
fun DetailScreen(state: AppState, key: String, onBack: () -> Unit, onOpenInFeed: () -> Unit) {
    val item = remember(state.items, key) { state.items.firstOrNull { StatsLog.cleanKey(it.key) == key } }
    val s = state.stats(key)
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    val log by produceState<ItemLog?>(null, key, s.views, s.comments, s.lastVote) {
        value = withContext(Dispatchers.IO) { ItemLog.parse(state.rawLog(), key) }
    }
    val bigPx = with(LocalDensity.current) { 360.dp.roundToPx() }
    val inFeed = item != null && state.feedIndexOf(item.key) >= 0

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader("Item", onBack)
        Thumb(item, Modifier.fillMaxWidth().height(280.dp), fit = true, maxPx = bigPx)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(item?.caption ?: LibraryLogic.nameOf(key), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(key, color = Pal.Dim, fontSize = 12.sp)

            val info = item?.info
            if (info != null) {
                Section("Manifest")
                listOf("Purpose" to info.purpose, "Format" to info.format, "Template" to info.template, "Source" to info.source,
                    "Tags" to info.tags.joinToString(", ")).filter { it.second.isNotBlank() }.forEach { (l, v) -> InfoRow(l, v) }
            }

            Section("Stats")
            InfoRow("Views", "${s.views}")
            InfoRow("Watch time", formatDuration(s.viewMs))
            InfoRow("Mean view time", if (s.views > 0) shortTime(s.viewMs / s.views) else "-")
            InfoRow("Last seen", if (s.lastSeen > 0) fmt.format(Date(s.lastSeen)) else "never")
            InfoRow("Vote", (if (s.vote > 0) "+1" else if (s.vote < 0) "-1" else "none") +
                (if (s.lastVote > 0) " (${fmt.format(Date(s.lastVote))})" else ""))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                VoteButton(up = true, active = s.vote > 0, modifier = Modifier.weight(1f)) { state.setVoteFromMenu(key, if (s.vote > 0) 0 else 1) }
                VoteButton(up = false, active = s.vote < 0, modifier = Modifier.weight(1f)) { state.setVoteFromMenu(key, if (s.vote < 0) 0 else -1) }
            }

            Button(onClick = onOpenInFeed, enabled = inFeed, modifier = Modifier.fillMaxWidth()) { Text("Open in feed") }
            if (!inFeed) Text(if (item == null) "The file is not in the folder any more." else "Not in the current feed order (it has expired).",
                color = Pal.Dim, fontSize = 13.sp)

            val l = log
            if (l != null && l.comments.isNotEmpty()) {
                Section("Your comments")
                l.comments.forEach { c ->
                    Column {
                        Text(fmt.format(Date(c.at)), color = Pal.Dim, fontSize = 11.sp)
                        Text(c.text, color = Pal.Text, fontSize = 14.sp)
                    }
                }
            }
            if (l != null && l.answers.isNotEmpty()) {
                Section("Quiz answers")
                l.answers.forEach { a ->
                    Text("${fmt.format(Date(a.at))}: ${a.value} · " + (if (a.correct) "correct" else "wrong") + (if (a.first) " · first answer" else ""),
                        color = Pal.Text, fontSize = 13.sp)
                }
            }
            if (l != null && l.votes.size > 1) {
                Section("Vote history")
                l.votes.forEach { v ->
                    Text("${fmt.format(Date(v.at))}: " + (if (v.value > 0) "up" else if (v.value < 0) "down" else "taken back"),
                        color = voteColor(v.value), fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun VoteButton(up: Boolean, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = if (up) UpColor else DownColor
    OutlinedButton(onClick = onClick, modifier = modifier.height(48.dp),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = if (active) c.copy(alpha = 0.25f) else Color.Transparent, contentColor = c)) {
        Icon(if (up) ArrowUp else ArrowDown, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (up) (if (active) "Upvoted" else "Upvote") else (if (active) "Downvoted" else "Downvote"))
    }
}

@Composable
fun Section(title: String) {
    Spacer(Modifier.height(4.dp))
    Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    HorizontalDivider(color = Pal.Line)
}
