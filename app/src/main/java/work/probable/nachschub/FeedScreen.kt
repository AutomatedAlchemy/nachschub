package work.probable.nachschub

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

val UpColor = Color(0xFFFF8A00)
val DownColor = Color(0xFF7C8CFF)
private val Shadowed = TextStyle(color = Color.White, shadow = Shadow(Color.Black, blurRadius = 8f))

// Material "volume_up" / "volume_off" / "chat_bubble_outline" / "chat_bubble" (Apache 2.0); material-icons-core does not have them.
internal fun vectorIcon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.White))
    .build()
private val SoundOn = vectorIcon("SoundOn", "M3,9v6h4l5,5V4L7,9H3zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 " +
    "2.5,-2.25 2.5,-4.02zM14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z")
private val SoundOff = vectorIcon("SoundOff", "M16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v2.21l2.45,2.45c0.03,-0.2 0.05,-0.41 " +
    "0.05,-0.63zM19,12c0,0.94 -0.2,1.82 -0.54,2.64l1.51,1.51C20.63,14.91 21,13.5 21,12c0,-4.28 -2.99,-7.86 -7,-8.77v2.06c2.89,0.86 " +
    "5,3.54 5,6.71zM4.27,3L3,4.27 7.73,9H3v6h4l5,5v-6.73l4.25,4.25c-0.67,0.52 -1.42,0.93 -2.25,1.18v2.06c1.38,-0.31 2.63,-0.95 " +
    "3.69,-1.81L19.73,21 21,19.73l-9,-9L4.27,3zM12,4L9.91,6.09 12,8.18V4z")
// Material "arrow_upward" / "arrow_downward".
internal val ArrowUp = vectorIcon("ArrowUp", "M4,12l1.41,1.41L11,7.83V20h2V7.83l5.58,5.59L20,12l-8,-8 -8,8z")
internal val ArrowDown = vectorIcon("ArrowDown", "M20,12l-1.41,-1.41L13,16.17V4h-2v12.17l-5.58,-5.59L4,12l8,8 8,-8z")
private val CommentOutline = vectorIcon("CommentOutline", "M20,2L4,2c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2L22,4c0,-1.1 -0.9,-2 -2,-2zM20,16L6,16l-2,2L4,4h16v12z")
private val CommentFilled = vectorIcon("CommentFilled", "M20,2H4C2.9,2 2,2.9 2,4v18l4,-4h14c1.1,0 2,-0.9 2,-2V4C22,2.9 21.1,2 20,2z")

@Composable
fun FeedScreen(state: AppState, active: Boolean, onStats: () -> Unit) {
    val items = state.ordered
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (state.loading) CircularProgressIndicator()
            else Text("No GIFs, images or videos in this folder.", color = Color.White)
        }
        if (!state.loading) TopBar(null, state, onStats)
        UpdateBanner(state)
        return
    }
    val pager = rememberPagerState { items.size }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val isActive by rememberUpdatedState(active)

    // One impression per settled page while the app is resumed and the menu (once the stats screen) is closed; its exit name stays "stats".
    // How it ends (next, back, background, stats, reorder) is part of the training label.
    LaunchedEffect(items) {
        // A new order (rescan, toggle) starts at its top; the pager would otherwise stay on the item it showed.
        if (pager.currentPage != 0) pager.scrollToPage(0)
        var openPage = -1
        try {
            combine(snapshotFlow { pager.settledPage to isActive }, lifecycle.currentStateFlow) { (page, act), ls ->
                Triple(page, act, ls.isAtLeast(Lifecycle.State.RESUMED))
            }.distinctUntilChanged().collect { (page, act, resumed) ->
                val showing = act && resumed
                if (openPage >= 0 && (!showing || page != openPage)) {
                    state.endImpression(when {
                        !resumed -> "background"
                        !act -> "stats"
                        page > openPage -> "next"
                        else -> "back"
                    })
                    openPage = -1
                }
                if (showing && openPage < 0) items.getOrNull(page)?.let { state.beginImpression(it, page); openPage = page }
            }
        } finally {
            if (openPage >= 0) state.endImpression("reorder")
        }
    }

    // A downvote of the item on screen swipes on to the next page; its impression then ends with exit "downvote".
    // On the last page nothing moves and the request is dropped.
    // Only a counter value newer than the one at first composition counts, so a re-composition does not swipe again.
    var handledSwipe by remember { mutableIntStateOf(state.downvoteSwipe) }
    LaunchedEffect(state.downvoteSwipe) {
        if (state.downvoteSwipe <= handledSwipe) return@LaunchedEffect
        handledSwipe = state.downvoteSwipe
        if (pager.currentPage < items.size - 1) pager.animateScrollToPage(pager.currentPage + 1) else state.cancelDownvoteSwipe()
    }

    // "Open in feed" from the menu: move to that item once the pager has the current order.
    val jump = state.jumpTo
    LaunchedEffect(jump, items) {
        if (jump == null) return@LaunchedEffect
        val at = items.indexOfFirst { it.key == jump }
        if (at >= 0 && at != pager.currentPage) { state.markJumped(); pager.scrollToPage(at) }
        state.clearJump()
    }

    // The soft keyboard of a card's word or number field is open: a swipe must not leave the card.
    val imeUp = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VerticalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1,
            userScrollEnabled = !state.commenting && !imeUp, key = { items[it].key }) { page ->
            val item = items[page]
            if (item.card != null) CardPage(item, state, pager, !state.commenting && !imeUp) else MediaPage(item, state)
        }
        TopBar("${pager.currentPage + 1} / ${items.size}", state, onStats, items.getOrNull(pager.currentPage)?.takeIf { it.card != null })
        UpdateBanner(state)
        if (state.commenting) CommentBox(state)
    }
}

/** Below the top bar while the folder holds a newer build: a tap opens its folder, ✕ hides it until the next start. */
@Composable
private fun UpdateBanner(state: AppState) {
    val u = state.update ?: return
    if (u.versionCode == state.dismissedUpdate) return
    val context = LocalContext.current
    Box(Modifier.fillMaxSize().statusBarsPadding().padding(top = 52.dp), contentAlignment = Alignment.TopCenter) {
        Row(Modifier.background(Color(0xE6FF2D55), RoundedCornerShape(20.dp)).padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Update ${u.versionName} · tap, then the APK", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                modifier = Modifier.clickable { openFolder(context, u.dir) }.padding(vertical = 10.dp))
            IconButton(onClick = { state.dismissUpdate() }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Hide update", tint = Color.White)
            }
        }
    }
}

/**
 * Opens the folder [dir] in the system Files app, where a tap on the APK installs it. The app itself holds no
 * install permission: in 0.9 it had one, and Play Protect called the app harmful for it.
 */
private fun openFolder(context: Context, dir: Uri) {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(dir, android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, "Open the folder app/ in the feed folder with a file manager", Toast.LENGTH_LONG).show() }
}

/** Text field at the bottom while the comment box is open. A tap on the item above closes it; so does Back. The text stays as a draft. */
@Composable
private fun CommentBox(state: AppState) {
    var text by remember { mutableStateOf(state.commentDraft()) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler { state.closeComment() }
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
    Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
        state.closeComment()
    })
    Box(Modifier.fillMaxSize().imePadding().navigationBarsPadding(), contentAlignment = Alignment.BottomCenter) {
        Row(Modifier.fillMaxWidth().background(Color(0xE6000000)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(text, { text = it; state.saveDraft(it) }, Modifier.weight(1f).focusRequester(focus),
                placeholder = { Text("Comment") }, maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                colors = TextFieldDefaults.colors(focusedContainerColor = Color(0xFF222222), unfocusedContainerColor = Color(0xFF222222),
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Color.White,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    focusedPlaceholderColor = Color.Gray, unfocusedPlaceholderColor = Color.Gray))
            IconButton(onClick = { state.sendComment(text) }, enabled = text.isNotBlank()) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send comment",
                    tint = if (text.isNotBlank()) Color.White else Color.Gray)
            }
        }
    }
}

@Composable
private fun TopBar(position: String?, state: AppState, onStats: () -> Unit, cardItem: MediaItem? = null) {
    Box(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 8.dp)) {
        if (position != null) Text(position, style = Shadowed, fontSize = 13.sp,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp, 14.dp))
        Row(Modifier.align(Alignment.TopEnd), verticalAlignment = Alignment.CenterVertically) {
            // On a card page the vote group lives here, left of the reload icon (media pages keep the rail).
            if (cardItem != null) {
                VoteGroup(cardItem.key, state, vertical = false)
                // Comments on cards (0.12): same icons and count as the media rail; a card has no time line, so nothing pauses.
                val comments = state.stats(cardItem.key).comments
                Row(Modifier.clickable { state.openComment(cardItem.key, 0, 0, canPause = false) }.padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (comments > 0) CommentFilled else CommentOutline, contentDescription = "Comment", tint = Color.White,
                        modifier = Modifier.size(36.dp).padding(4.dp))
                    Text("$comments", style = Shadowed, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
            // Shuffle (new order on each tap) or newest first.
            IconButton(onClick = { state.toggleShuffle() }) {
                Icon(if (state.shuffle) Icons.Filled.Refresh else Icons.Filled.DateRange,
                    contentDescription = if (state.shuffle) "Shuffled" else "Newest first", tint = Color.White)
            }
            IconButton(onClick = onStats) {
                Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Stats", tint = Color.White)
            }
        }
    }
}

private class Burst(val id: Int, val pos: Offset)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaPage(item: MediaItem, state: AppState) {
    val context = LocalContext.current
    val hearts = remember { mutableStateListOf<Burst>() }
    var nextId by remember { mutableIntStateOf(0) }
    val s = state.stats(item.key)
    var drawable by remember(item.key) { mutableStateOf<Drawable?>(null) }
    // Videos play through VideoPlayer, GIFs through GifClip, so both can pause and seek; other images, and
    // GIFs GifClip cannot read, go through Coil.
    val isGif = item.key.endsWith(".gif", ignoreCase = true)
    var gif by remember(item.key) { mutableStateOf<GifFrame?>(null) }
    var poster by remember(item.key) { mutableStateOf<ImageBitmap?>(null) }
    var useCoil by remember(item.key) { mutableStateOf(!isGif && !item.video) }
    val line = remember(item.key) { TimeLine() }
    val playing = state.currentKey == item.key
    val clocked = state.clockKey == item.key
    // Something that runs in time and can stand still: a video, an animated GIF, or the sound of a GIF or a
    // still image. An animated image shown by Coil cannot pause or seek, so it gets neither hold nor bar.
    val still = gif == null && drawable != null && drawable !is android.graphics.drawable.Animatable
    val timed = (item.video && clocked) || (gif?.clip?.frameCount ?: 0) > 1 || (clocked && (gif != null || still))
    val canHold by rememberUpdatedState(playing && timed)

    LaunchedEffect(item.key) {
        if (item.video) {
            val screen = context.resources.displayMetrics
            poster = withContext(Dispatchers.IO) {
                videoPoster(context, item.uri, screen.widthPixels, screen.heightPixels)?.asImageBitmap()
            }
            return@LaunchedEffect
        }
        if (!isGif) return@LaunchedEffect
        val frame = withContext(Dispatchers.IO) { runCatching { readGif(context, item)?.let(::GifFrame) }.getOrNull() }
        if (frame != null) gif = frame else useCoil = true
    }

    // Coil path (animated WebP, GIFs GifClip cannot read): the image starts over each time its sound does.
    LaunchedEffect(state.soundStarts, drawable) {
        if (state.soundKey == item.key) (drawable as? android.graphics.drawable.Animatable)?.run { stop(); start() }
    }

    // The time line of the page on screen. While its sound or video plays, that is the clock, so a sound of one
    // or more GIF loops stays in step; otherwise the page counts frame time itself, and not while paused.
    // The other pages wait on their first frame and start from 0 when they come back. A change of `clocked`
    // (mute, sound started or failed) keeps the position, so muting does not make the GIF jump.
    LaunchedEffect(item.key, gif, playing, clocked) {
        val g = gif
        if (!playing) {
            line.ms = 0
            line.positionMs = 0
            g?.show(0)
            g?.trim()
            return@LaunchedEffect
        }
        if ((g?.clip?.frameCount ?: 0) <= 1 && !clocked) {
            g?.show(0) // nothing moves (or the video is not ready yet): no frame loop
            return@LaunchedEffect
        }
        // The bar moves along with the GIF's frames, when the screen is drawn anyway, and at least every 100 ms;
        // moving it on every vsync would keep the whole screen redrawing. A video redraws the screen with each
        // of its frames anyway, so its bar moves about as often (every 33 ms) and does not jump on short clips.
        val step = if (item.video) 33 else 100
        var last = -1L
        var frame = -1
        while (true) {
            val now = withFrameMillis { it }
            if (last >= 0 && !state.paused) line.ms += now - last
            last = now
            state.positionMs(item.key)?.let { line.ms = it }
            val length = state.lengthMs(item.key).takeIf { it > 0 } ?: g?.clip?.durationMs ?: 0
            line.lengthMs = length
            val pos = if (length > 0) Math.floorMod(line.ms, length) else 0
            val next = g?.clip?.frameAt(line.ms) ?: -1
            if (next != frame || pos - line.positionMs !in 0 until step) line.positionMs = pos
            frame = next
            g?.show(next)
        }
    }

    // Tap the item to pause it and tap again to play on. Holding pauses it until the finger comes off.
    Box(Modifier.fillMaxSize().pointerInput(item.key) {
        var holding = false
        detectTapGestures(
            onTap = { if (canHold) state.tapPause(line.positionMs, line.lengthMs) },
            onDoubleTap = { pos ->
                state.upvote(item.key)
                hearts.add(Burst(nextId++, pos))
            },
            onLongPress = { if (canHold && !state.paused) { holding = true; state.hold(line.positionMs, line.lengthMs) } },
            onPress = {
                tryAwaitRelease()
                if (holding) { holding = false; state.release() }
            })
    }) {
        val g = gif
        if (item.video) VideoSurface(poster, if (playing) state.videoAspect else 0f, playing && state.videoShowing,
            keepScreenOn = playing && clocked, onSurface = { state.setVideoSurface(item.key, it) }, description = item.name)
        else if (g != null) GifCanvas(g, item.name)
        else if (useCoil) AsyncImage(model = item.uri, contentDescription = item.name, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(), onSuccess = { drawable = it.result.drawable })
        hearts.toList().forEach { h -> key(h.id) { FloatingUp(h.pos) { hearts.remove(h) } } }
        if (playing && state.tapPaused) Icon(Icons.Filled.PlayArrow, contentDescription = "Paused",
            tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.align(Alignment.Center).size(96.dp))

        // Right rail: up arrow, the vote, down arrow, comment. Tapping the active arrow takes the vote back.
        Column(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 10.dp, bottom = 90.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (item.audio != null || (item.video && playing && state.videoHasSound)) {
                Icon(if (state.muted) SoundOff else SoundOn, contentDescription = if (state.muted) "Sound off" else "Sound on",
                    tint = Color.White, modifier = Modifier.size(40.dp).clickable { state.toggleMute() }.padding(4.dp))
                Spacer(Modifier.height(18.dp))
            }
            VoteGroup(item.key, state, vertical = true)
            Spacer(Modifier.height(12.dp))
            Icon(if (s.comments > 0) CommentFilled else CommentOutline, contentDescription = "Comment", tint = Color.White,
                modifier = Modifier.size(40.dp).clickable { state.openComment(item.key, line.positionMs, line.lengthMs, canHold) }.padding(4.dp))
            Text("${s.comments}", style = Shadowed, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(18.dp))
            Text(formatDuration(s.viewMs), style = Shadowed, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("${s.views}×", style = Shadowed, fontSize = 12.sp)
        }
        Column(Modifier.align(Alignment.BottomStart).navigationBarsPadding()
            .padding(start = 16.dp, end = 80.dp, bottom = 28.dp)) {
            Text(item.name, style = Shadowed, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val folder = item.key.substringBeforeLast('/', "")
            if (folder.isNotEmpty()) Text(folder, style = Shadowed, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (playing && timed && line.lengthMs > 0) {
            if (line.scrubbing) Text("${seconds(line.positionMs)} / ${seconds(line.lengthMs)} s", style = Shadowed,
                fontWeight = FontWeight.Bold, fontSize = 18.sp,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 64.dp))
            ProgressBar(line,
                onStart = { line.scrubbing = true; state.beginSeek(line.positionMs) },
                onMove = { t -> line.ms = t; line.positionMs = t; state.scrubTo(t) },
                onEnd = { t -> line.scrubbing = false; state.endSeek(t, line.lengthMs) },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 8.dp))
        }
    }
}

/** Up arrow, the item's vote and down arrow; in the rail (vertical, 44 dp arrows) or in a card's header row (40 dp). */
@Composable
private fun VoteGroup(key: String, state: AppState, vertical: Boolean) {
    val vote = state.stats(key).vote
    val size = if (vertical) 50.dp else 40.dp
    val arrows: @Composable (Boolean) -> Unit = { up ->
        val active = if (up) vote > 0 else vote < 0
        Icon(if (up) ArrowUp else ArrowDown,
            contentDescription = (if (up) "Upvote" else "Downvote") + if (active) ", active" else "",
            tint = if (active) (if (up) UpColor else DownColor) else Color.White,
            modifier = Modifier.size(size).semantics { selected = active; role = Role.Button }
                // A dark disc behind rail arrows keeps them visible on light images.
                .then(if (vertical) Modifier.background(Color(0x66000000), CircleShape) else Modifier)
                .clickable { if (up) state.toggleUp(key) else state.toggleDown(key) }.padding(6.dp))
    }
    val number: @Composable () -> Unit = {
        Text(if (vote > 0) "+$vote" else "$vote", modifier = Modifier.semantics { contentDescription = "Vote $vote" }, style = Shadowed, fontWeight = FontWeight.Bold, fontSize = 14.sp,
            color = if (vote > 0) UpColor else if (vote < 0) DownColor else Color.White)
    }
    if (vertical) Column(horizontalAlignment = Alignment.CenterHorizontally) { arrows(true); number(); arrows(false) }
    else Row(verticalAlignment = Alignment.CenterVertically) { arrows(true); number(); arrows(false) }
}

private fun seconds(ms: Long) = "%.1f".format(Locale.ROOT, ms / 1000.0)

@Composable
private fun FloatingUp(pos: Offset, onDone: () -> Unit) {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        p.animateTo(1f, tween(800))
        onDone()
    }
    val sizePx = with(LocalDensity.current) { 100.dp.toPx() }
    Icon(ArrowUp, contentDescription = null, tint = UpColor,
        modifier = Modifier
            .offset { IntOffset((pos.x - sizePx / 2).roundToInt(), (pos.y - sizePx / 2 - 140 * p.value).roundToInt()) }
            .size(100.dp)
            .graphicsLayer {
                val grow = if (p.value < 0.2f) 0.6f + 2.5f * p.value else 1.1f
                scaleX = grow; scaleY = grow
                alpha = if (p.value < 0.6f) 1f else 1f - (p.value - 0.6f) / 0.4f
            })
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
