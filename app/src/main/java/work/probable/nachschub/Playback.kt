package work.probable.nachschub

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** All GIF decoding runs on this one thread, so a clip is never rendered twice at once. */
private val GifThread = Executors.newSingleThreadExecutor { Thread(it, "gif").apply { isDaemon = true } }
    .asCoroutineDispatcher()

private const val MAX_GIF_BYTES = 64L shl 20

/** Reads a GIF for [GifClip]; null when it is too big or not one it can read (Coil shows it then). */
fun readGif(context: Context, item: MediaItem): GifClip? {
    if (item.size > MAX_GIF_BYTES) return null
    val bytes = context.contentResolver.openInputStream(item.uri)?.use { it.readBytes() } ?: return null
    return GifClip.parse(bytes)
}

/** A [GifClip] on screen: the bitmap that holds the frame shown. */
class GifFrame(val clip: GifClip) {
    private val bitmap = Bitmap.createBitmap(clip.width, clip.height, Bitmap.Config.ARGB_8888)
    val image = bitmap.asImageBitmap()
    private var shown = -1

    /** Bumped when the bitmap changes, so the canvas draws again. */
    var version by mutableIntStateOf(0)
        private set

    /** Decodes frame [index] off the main thread and puts it into the bitmap. Call from the main thread. */
    suspend fun show(index: Int) {
        if (index == shown) return
        val px = withContext(GifThread) { clip.render(index) { !isActive } }
        bitmap.setPixels(px, 0, clip.width, 0, 0, clip.width, clip.height)
        shown = index
        version++
    }

    suspend fun trim() = withContext(GifThread) { clip.trim() }
}

/** Draws [frame] scaled to fit, centred, like ContentScale.Fit. */
@Composable
fun GifCanvas(frame: GifFrame, description: String) {
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
        frame.version // read here so each new frame redraws
        val w = frame.clip.width
        val h = frame.clip.height
        val scale = minOf(size.width / w, size.height / h)
        val dw = (w * scale).roundToInt()
        val dh = (h * scale).roundToInt()
        drawImage(frame.image, dstOffset = IntOffset((size.width - dw).roundToInt() / 2, (size.height - dh).roundToInt() / 2),
            dstSize = IntSize(dw, dh), filterQuality = FilterQuality.Low)
    }
}

/** The first frame of a video, scaled to fit [maxW] x [maxH]; null when the platform cannot read it. Blocks. */
fun videoPoster(context: Context, uri: Uri, maxW: Int, maxH: Int): Bitmap? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(context, uri)
        r.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxW, maxH)
    } catch (e: Exception) { // IllegalArgumentException, SecurityException, RuntimeException
        null
    } finally {
        runCatching { r.release() }
    }
}

/**
 * A video page: the TextureView the player draws into, sized to [aspect] (width / height), and above it the
 * [poster] until [showing] says the first frame of the video is there. The surface goes to [onSurface] when
 * it is created and null before it is released.
 */
@Composable
fun VideoSurface(poster: ImageBitmap?, aspect: Float, showing: Boolean, keepScreenOn: Boolean,
                 onSurface: (Surface?) -> Unit, description: String) {
    val report by rememberUpdatedState(onSurface)
    Box(Modifier.fillMaxSize().semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        val ratio = aspect.takeIf { it > 0 } ?: poster?.let { it.width.toFloat() / it.height }
        AndroidView(
            factory = { context ->
                TextureView(context).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        var surface: Surface? = null
                        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                            surface = Surface(texture).also { report(it) }
                        }
                        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                            report(null)
                            surface?.release()
                            surface = null
                            return true
                        }
                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {}
                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
                    }
                }
            },
            update = { it.keepScreenOn = keepScreenOn },
            modifier = if (ratio != null) Modifier.aspectRatio(ratio) else Modifier.fillMaxSize())
        if (!showing && poster != null) Image(poster, contentDescription = null, modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit)
    }
}

/** Where the page on screen is in its GIF, sound or video; the playback loop in MediaPage moves it. */
class TimeLine {
    /**
     * The page's clock in ms: follows the sound or the video while that plays, otherwise counts on past the
     * GIF loop.
     */
    var ms = 0L
    /** Position within [lengthMs], for the bar. */
    var positionMs by mutableLongStateOf(0L)
    /** The length of the sound or video while it plays, else one GIF loop. */
    var lengthMs by mutableLongStateOf(0L)
    var scrubbing by mutableStateOf(false)
}

/**
 * Thin progress bar along the bottom. Tap it or drag along it to seek; a vertical swipe that starts on it
 * still goes to the pager. [onStart] comes first, then [onMove] for each position, then [onEnd] with the last.
 */
@Composable
fun ProgressBar(line: TimeLine, onStart: () -> Unit, onMove: (Long) -> Unit, onEnd: (Long) -> Unit, modifier: Modifier) {
    fun at(x: Float, width: Int) =
        ((x / width).coerceIn(0f, 1f) * line.lengthMs).toLong().coerceIn(0, maxOf(0, line.lengthMs - 1))
    // The bar can vanish mid-drag (the sound of a still image fails); a cancelled drag gesture calls no
    // onDragCancel, so finish the drag here.
    DisposableEffect(line) { onDispose { if (line.scrubbing) onEnd(line.positionMs) } }
    Box(modifier.fillMaxWidth().height(24.dp)
        .pointerInput(line) {
            detectTapGestures { p -> val t = at(p.x, size.width); onStart(); onMove(t); onEnd(t) }
        }
        .pointerInput(line) {
            var t = 0L
            detectHorizontalDragGestures(
                onDragStart = { p -> onStart(); t = at(p.x, size.width); onMove(t) },
                onDragEnd = { onEnd(t) },
                onDragCancel = { onEnd(t) },
            ) { change, _ ->
                change.consume()
                t = at(change.position.x, size.width)
                onMove(t)
            }
        }
        .semantics { contentDescription = "Progress" }
        .drawBehind {
            val len = line.lengthMs
            val f = if (len > 0) line.positionMs.toFloat() / len else 0f
            val h = (if (line.scrubbing) 5.dp else 2.dp).toPx()
            val y = size.height - h - 4.dp.toPx()
            drawRect(Color.White.copy(alpha = 0.3f), Offset(0f, y), Size(size.width, h))
            drawRect(Color.White.copy(alpha = 0.9f), Offset(0f, y), Size(size.width * f, h))
            if (line.scrubbing) drawCircle(Color.White, 7.dp.toPx(), Offset(size.width * f, y + h / 2))
        })
}
