package work.probable.nachschub

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private fun f2(x: Double?) = if (x == null) "-" else "%.2f".format(Locale.ROOT, x)

@Composable
private fun Body(text: String, color: Color = Pal.Text, size: Int = 14) =
    Text(text, color = color, fontSize = size.sp, lineHeight = (size + 5).sp)

@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader(title, onBack)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            content()
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** The Analysis tab: freshness and data basis on top, then the list of sub pages. */
@Composable
fun AnalysisHome(fb: FbState, onOpen: (AnalysisPageId) -> Unit, onReload: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader("Analysis", null) { TextButton(onClick = onReload) { Text("Reload") } }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (fb) {
                FbState.Loading -> Body("Loading…", Pal.Dim)
                FbState.Missing -> Card {
                    Body("No ${MediaRepo.FEEDBACK} in the feed folder yet.")
                    Body("The app does not write this file. A job on another machine makes it from the exported log (docs/feedback-json.md).", Pal.Dim, 13)
                }
                FbState.Broken -> Card {
                    Body("${MediaRepo.FEEDBACK} could not be read.")
                    Body("The file is there but is not valid JSON. It is rewritten every night.", Pal.Dim, 13)
                }
                is FbState.Ready -> StatusCard(fb.report)
            }
            // The Feed model page reads scores.jsonl, not feedback.json, so it is always listed.
            AnalysisPageId.entries.forEach { p ->
                val enabled = fb is FbState.Ready || p == AnalysisPageId.Model
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Pal.Panel)
                    .let { if (enabled) it.clickable { onOpen(p) } else it }.padding(14.dp)) {
                    Text(p.title, color = if (enabled) Color.White else Pal.Dim, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(p.blurb, color = Pal.Dim, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Pal.Panel).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun StatusCard(r: FeedbackReport) {
    val age = remember(r.generated) { AnalysisLogic.ageMs(r.generated, System.currentTimeMillis()) }
    val stale = age != null && age > AnalysisLogic.STALE_MS
    Card {
        Text(if (r.generated.isEmpty()) "Generated: unknown" else "Generated ${r.generated.replace('T', ' ').removeSuffix("Z")} UTC",
            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        if (stale) Body("Older than 2 days (${age!! / 86_400_000L} days). The nightly job may not be running.", Pal.Warn, 13)
        Body(basisLine(r.basis), Pal.Dim, 13)
        r.basis.caveat?.let { Body(it, Pal.Warn, 13) }
        if (r.schema < 2) Body("Older file format (schema ${r.schema}): the colour groups and vote columns are missing.", Pal.Dim, 13)
    }
}

internal fun basisLine(b: FeedbackReport.Basis): String =
    "${b.dateFrom} to ${b.dateTo} (${plural(b.days, "day")}) · ${plural(b.sessions, "session")} · ${b.impressions} impressions · " +
        "${b.firstViews} first views · ${b.labelled} labelled · ${b.likes} upvotes (old likes included) · ${b.downvotes} downvotes · " +
        plural(b.comments, "comment")

@Composable
fun AnalysisPageScreen(page: AnalysisPageId, fb: FbState, state: AppState, onBack: () -> Unit) {
    if (page == AnalysisPageId.Model) { ModelPage(state, onBack); return }
    val r = (fb as? FbState.Ready)?.report
    if (r == null) { Page(page.title, onBack) { Body("No analysis file loaded.", Pal.Dim) }; return }
    when (page) {
        AnalysisPageId.Overview -> OverviewPage(r, onBack)
        AnalysisPageId.Topics -> GroupsPage("Topics", r, FeedbackReport.TOPIC_DIMS, onBack)
        AnalysisPageId.Production -> GroupsPage("Production", r, FeedbackReport.PRODUCTION_DIMS, onBack)
        AnalysisPageId.Colour -> GroupsPage("Colour", r, FeedbackReport.COLOUR_DIMS, onBack)
        AnalysisPageId.Votes -> VotesPage(r, onBack)
        AnalysisPageId.Watched -> WatchedPage(r, onBack)
        AnalysisPageId.Comments -> CommentsPage(r, onBack)
        AnalysisPageId.Model -> Unit
    }
}

@Composable
private fun OverviewPage(r: FeedbackReport, onBack: () -> Unit) = Page("Overview", onBack) {
    Section("Data basis")
    Body(basisLine(r.basis))
    if (r.label.isNotBlank()) Body("How view time is measured: ${r.label}", Pal.Dim, 12)
    Section("Watched longer than usual")
    if (r.more.isEmpty()) Body("Nothing yet.", Pal.Dim) else r.more.forEach { Body("• $it") }
    Section("Watched shorter than usual")
    if (r.less.isEmpty()) Body("Nothing yet.", Pal.Dim) else r.less.forEach { Body("• $it") }
    Section("Liked")
    if (r.liked.isEmpty()) Body("Nothing yet.", Pal.Dim) else r.liked.forEach { Body("• $it") }
    Section("Votes")
    VotesSummary(r.votes)
}

@Composable
private fun VotesSummary(v: FeedbackReport.Votes) {
    if (v.full) {
        if (v.conclusions.isEmpty()) Body("The analysis ran but wrote no conclusions.", Pal.Dim)
        v.conclusions.forEach { Body("• $it") }
    } else {
        Body("Too few votes yet (n=${v.down} downvotes, the analysis starts at ${v.minDown}).")
        Body("${plural(v.votingSessions, "voting session")} so far" +
            (if (v.legacyUpAll > 0) "; ${v.legacyUpAll} old likes count as upvotes." else "."), Pal.Dim, 13)
    }
}

// --- Group pages ---

private val HUE = mapOf("red" to 0xFFE53935, "orange" to 0xFFFB8C00, "yellow" to 0xFFFDD835, "green" to 0xFF43A047, "cyan" to 0xFF00ACC1,
    "blue" to 0xFF1E66F5, "purple" to 0xFF8E44AD, "pink" to 0xFFEC407A, "grey" to 0xFF808080, "gray" to 0xFF808080,
    "dark" to 0xFF1A1A1A, "mid" to 0xFF808080, "light" to 0xFFE6E6E6)

@Composable
private fun GroupsPage(title: String, r: FeedbackReport, dims: List<String>, onBack: () -> Unit) = Page(title, onBack) {
    Body("Bars compare your view time with the usual view time of the same session. x1.00 is usual, x1.35 is 35 % longer. " +
        "The whisker is one standard error: if it crosses the centre line, the difference may be chance.", Pal.Dim, 13)
    val shownDims = dims.filter { r.groups.containsKey(it) || r.tooFew.containsKey(it) }
    if (shownDims.isEmpty()) Body("This file has no ${title.lowercase()} groups" +
        (if (dims == FeedbackReport.COLOUR_DIMS) " (the nightly job needs the colour cache)." else "."), Pal.Dim)
    shownDims.forEach { dim ->
        val rows = r.groups[dim].orEmpty()
        val small = r.tooFew[dim].orEmpty()
        Section(dim.replaceFirstChar { it.uppercase() })
        val scale = AnalysisLogic.barScale(rows)
        if (rows.isEmpty()) Body("No value has ${r.minN} or more first views yet.", Pal.Dim, 13)
        rows.forEach { GroupRowView(dim, it, scale) }
        if (small.isNotEmpty()) {
            var open by remember(dim) { mutableStateOf(false) }
            Text((if (open) "▾ " else "▸ ") + "Too few views (under ${r.minN}): ${small.size}", color = Pal.Dim, fontSize = 13.sp,
                modifier = Modifier.clickable { open = !open }.padding(vertical = 6.dp))
            if (open) small.forEach { Row { Swatch(it.value); Body("${it.value} · n=${it.n}", Pal.Dim, 13) } }
        }
    }
}

@Composable
private fun Swatch(value: String) {
    val c = HUE[value] ?: return
    Box(Modifier.padding(end = 8.dp).size(14.dp).clip(CircleShape).background(Color(c)).border(1.dp, Pal.Line, CircleShape))
}

@Composable
private fun GroupRowView(dim: String, g: FeedbackReport.GroupRow, scale: Double) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dim == "hue" || dim == "brightness") Swatch(g.value)
            Text(g.value, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("n=${g.n}" + (g.medianDwellS?.let { " · median ${"%.1f".format(Locale.ROOT, it)} s" } ?: ""), color = Pal.Dim, fontSize = 12.sp)
        }
        val res = g.meanResidual
        if (res != null) {
            ResidualBar(res, g.se ?: 0.0, scale)
            Body("${dwellFactorText(res)} of usual view time" + (g.se?.let { " (± ${"%.2f".format(Locale.ROOT, it)} on the log scale)" } ?: ""), Pal.Dim, 12)
        }
        if (g.votedN > 0) Body("Voted items: ${g.votedN} · ${g.up} up · ${g.down} down", UpColor.copy(alpha = 0.9f), 12)
    }
}

/** Bar from the centre line to [res], with a whisker for ± [se]; the full width is ±[scale]. */
@Composable
private fun ResidualBar(res: Double, se: Double, scale: Double) {
    Canvas(Modifier.fillMaxWidth().height(16.dp)) {
        val mid = size.width / 2
        fun x(v: Double) = (mid + (v / scale).coerceIn(-1.0, 1.0).toFloat() * mid)
        drawRect(Color(0xFF1F1F1F), Offset.Zero, size)
        val x0 = mid; val x1 = x(res)
        drawRect(if (res >= 0) Pal.Longer else Pal.Shorter, Offset(minOf(x0, x1), size.height * 0.2f), Size(Math.abs(x1 - x0), size.height * 0.6f))
        val a = x(res - se); val b = x(res + se); val cy = size.height / 2
        drawLine(Color.White, Offset(a, cy), Offset(b, cy), 2f)
        drawLine(Color.White, Offset(a, cy - 4f), Offset(a, cy + 4f), 2f)
        drawLine(Color.White, Offset(b, cy - 4f), Offset(b, cy + 4f), 2f)
        drawLine(Color(0xFFBBBBBB), Offset(mid, 0f), Offset(mid, size.height), 2f)
    }
}

// --- Votes page ---

@Composable
private fun VotesPage(r: FeedbackReport, onBack: () -> Unit) = Page("Votes", onBack) {
    val v = r.votes
    Body("${v.up} upvotes · ${v.down} downvotes · ${plural(v.votingSessions, "voting session")} · ${v.items} items shown in those sessions" +
        (if (v.quizHalf > 0) " · ${v.quizHalf} solved cards count as half an upvote" else ""), Pal.Dim, 13)
    if (v.legacyUpAll > 0) Body("${v.legacyUpAll} old likes (before 0.11) count as upvotes.", Pal.Dim, 13)
    Section("Result")
    VotesSummary(v)
    if (v.full) {
        Section("Which features predict a downvote")
        Body("AUC is the chance that a downvoted item scores higher than a not downvoted one. 0.5 = no better than chance, 1.0 = perfect. " +
            "The bar is the 90 % interval; the dot is the best guess.", Pal.Dim, 13)
        v.baseRate?.let { Body("Base downvote rate: ${AnalysisLogic.pct(it)}", Pal.Dim, 13) }
        v.compare.forEach { CompareRow(it, it.name == v.best) }
        Section("Look similarity")
        Body("Cosine similarity: 1 = same look, 0 = unrelated. The test asks whether downvoted items look more alike than random items.", Pal.Dim, 13)
        NeighbourLine("By picture", v.neighbourVis)
        NeighbourLine("By caption", v.neighbourCap)
        if (v.rates.isNotEmpty()) {
            Section("Downvote rate per value")
            Body("Share of the items with this value that you downvoted.", Pal.Dim, 13)
            v.rates.forEach { (dim, rows) ->
                if (rows.isNotEmpty()) {
                    Text(dim.replaceFirstChar { it.uppercase() }, color = Pal.Dim, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    val top = rows.maxOf { it.rate ?: 0.0 }.coerceAtLeast(0.05)
                    rows.forEach { RateRowView(it, top) }
                }
            }
        }
        if (v.colourRates.isNotEmpty()) {
            Section("Downvote rate by colour")
            val top = v.colourRates.maxOf { it.rate ?: 0.0 }.coerceAtLeast(0.05)
            v.colourRates.forEach { RateRowView(it, top, showUp = false) }
        }
    }
    Section("Downvoted items (${v.downvoted.size})")
    if (v.downvoted.isEmpty()) Body("None yet.", Pal.Dim)
    v.downvoted.forEach { d ->
        Column {
            Body(d.caption.ifBlank { d.id }, size = 14)
            Body(listOf(d.format, d.template).filter { it.isNotBlank() }.joinToString(" · "), Pal.Dim, 12)
        }
    }
}

@Composable
private fun CompareRow(c: FeedbackReport.Compare, best: Boolean) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row {
            Text(c.name.replaceFirstChar { it.uppercase() } + if (best) "  (best)" else "", color = Color.White, fontSize = 15.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (c.auc == null) "no data" else "AUC ${f2(c.auc)}", color = Color.White, fontSize = 14.sp)
        }
        AucBar(c)
        Body(buildString {
            if (c.auc != null) append("90 % interval ${f2(c.lo)} to ${f2(c.hi)}; ")
            c.loAdj?.let { append("lower bound adjusted for picking the best of 4: ${f2(it)}; ") }
            append("${AnalysisLogic.pct(c.coverage)} of items covered · ${c.columns} features")
            c.behindBest?.let { append("; ${f2(it)} behind the best") }
        }, Pal.Dim, 12)
    }
}

@Composable
private fun AucBar(c: FeedbackReport.Compare) {
    Canvas(Modifier.fillMaxWidth().height(18.dp)) {
        val w = size.width
        fun x(v: Double) = (v.coerceIn(0.0, 1.0) * w).toFloat()
        drawRect(Color(0xFF1F1F1F), Offset.Zero, size)
        if (c.auc != null && c.lo != null && c.hi != null) {
            drawRect(Color(0xFF4F7FD6), Offset(x(c.lo), size.height * 0.25f), Size(x(c.hi) - x(c.lo), size.height * 0.5f))
            drawCircle(Color.White, 6f, Offset(x(c.auc), size.height / 2))
        }
        drawLine(Color(0xFFFFB74D), Offset(x(0.5), 0f), Offset(x(0.5), size.height), 3f)
    }
}

@Composable
private fun NeighbourLine(label: String, n: FeedbackReport.Neighbour?) {
    if (n == null) { Body("$label: not computed (no data).", Pal.Dim, 13); return }
    Body("$label: ${n.downItems} downvoted items, mean cosine ${f2(n.meanCosDown)} against ${f2(n.meanCosRandom)} for random items (${AnalysisLogic.pText(n.p)}).")
}

@Composable
private fun RateRowView(r: FeedbackReport.RateRow, top: Double, showUp: Boolean = true) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Swatch(r.value.removePrefix("hue "))
            Text(r.value, color = Pal.Text, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${r.down} of ${r.n}" + (if (showUp) " · ${r.up} up" else "") + " · ${AnalysisLogic.pct(r.rate)}", color = Pal.Dim, fontSize = 12.sp)
        }
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            drawRect(Color(0xFF1F1F1F), Offset.Zero, size)
            drawRect(DownColor, Offset.Zero, Size(((r.rate ?: 0.0) / top).coerceIn(0.0, 1.0).toFloat() * size.width, size.height))
        }
    }
}

// --- Lists ---

@Composable
private fun WatchedPage(r: FeedbackReport, onBack: () -> Unit) = Page("Most / least watched", onBack) {
    Body("Compared with the usual view time of the same session (first views only).", Pal.Dim, 13)
    Section("Watched longest")
    if (r.top.isEmpty()) Body("None.", Pal.Dim)
    r.top.forEach { ItemRowView(it) }
    Section("Watched shortest")
    if (r.bottom.isEmpty()) Body("None.", Pal.Dim)
    r.bottom.forEach { ItemRowView(it) }
}

@Composable
private fun ItemRowView(i: FeedbackReport.ItemRow) {
    Column(Modifier.fillMaxWidth()) {
        Body(i.caption.ifBlank { i.id }, size = 14)
        Body(listOfNotNull(i.residual?.let { dwellFactorText(it) + " of usual" }, i.dwellS?.let { "%.1f s".format(Locale.ROOT, it) },
            i.template.takeIf { it.isNotBlank() }).joinToString(" · "), Pal.Dim, 12)
    }
}

@Composable
private fun CommentsPage(r: FeedbackReport, onBack: () -> Unit) = Page("Comments", onBack) {
    if (r.comments.isEmpty()) Body("No comments yet.", Pal.Dim)
    r.comments.forEach { c ->
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Pal.Panel).padding(12.dp)) {
            Body("${c.time} · ${c.caption.ifBlank { c.item }}", Pal.Dim, 12)
            Body(c.text)
        }
    }
}

// --- Feed model (scores.jsonl) ---

@Composable
private fun ModelPage(state: AppState, onBack: () -> Unit) = Page("Feed model", onBack) {
    val s = state.feedScores
    if (s == null) {
        Body("No usable ${MediaRepo.SCORES} in the folder. The feed uses the plain weighted shuffle.", Pal.Dim)
        return@Page
    }
    val captions = remember(state.items) {
        state.items.filter { it.itemId.isNotEmpty() }.associate { it.itemId to it.caption }
    }
    Body("Model ${s.ver} · ${s.byId.size} scores", Color.White, 15)
    Body("eps ${f2(s.eps)}: this share of the picking chance is spread evenly. temp ${f2(s.temp)} and clamp ${f2(s.clamp)}: " +
        "an item's weight is exp(score / temp), with the score cut to ±clamp.", Pal.Dim, 13)
    val (top, bottom) = remember(s) { AnalysisLogic.topBottom(s.byId, 15) }
    Section("Boosted most")
    top.forEach { (id, score) -> ScoreLine(id, score, s, captions) }
    Section("Lowered most")
    bottom.forEach { (id, score) -> ScoreLine(id, score, s, captions) }
}

@Composable
private fun ScoreLine(id: String, score: Double, s: FeedOrder.Scores, captions: Map<String, String>) {
    Column(Modifier.fillMaxWidth()) {
        Body(captions[id] ?: id, size = 14)
        Body("score ${if (score >= 0) "+" else ""}${f2(score)} · weight x${f2(AnalysisLogic.scoreFactor(score, s.clamp, s.temp))}" +
            (if (id in captions) "" else " · not in the folder"), Pal.Dim, 12)
    }
}
