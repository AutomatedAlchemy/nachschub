package work.probable.nachschub

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.size.Precision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Thumbnails for the menu. Images and GIFs go through Coil with a loader that has no GIF decoder: the platform
 * bitmap decoder gives the first frame only, so a list of GIFs does not animate. Videos get a poster frame from
 * MediaMetadataRetriever, two at a time, kept in a small LRU cache. Cards are a text tile.
 */
object Thumbs {
    @Volatile private var loader: ImageLoader? = null

    /** The still-only loader (the app-wide one plays GIFs). Own memory cache, 12 % of the app's memory class. */
    fun stillLoader(context: Context): ImageLoader = loader ?: synchronized(this) {
        loader ?: ImageLoader.Builder(context.applicationContext)
            .crossfade(false)
            .memoryCache { MemoryCache.Builder(context.applicationContext).maxSizePercent(0.12).build() }
            .build().also { loader = it }
    }

    private val posters = object : LruCache<String, Bitmap>(16 * 1024) { // KB
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount / 1024
    }
    private val gate = Semaphore(2)

    suspend fun poster(context: Context, item: MediaItem, px: Int): Bitmap? {
        val ck = "${item.key}|${item.fingerprint}|$px"
        posters.get(ck)?.let { return it }
        val b = gate.withPermit {
            posters.get(ck) ?: withContext(Dispatchers.IO) { videoPoster(context, item.uri, px, px) }
        }
        if (b != null) posters.put(ck, b)
        return b
    }
}

/** A thumbnail of [item] filling [modifier]. [fit] shows the whole picture instead of a cropped square. */
@Composable
fun Thumb(item: MediaItem?, modifier: Modifier, fit: Boolean = false, maxPx: Int = 0) {
    val context = LocalContext.current
    val scale = if (fit) ContentScale.Fit else ContentScale.Crop
    val base = modifier.background(Color(0xFF262626))
    when {
        item == null -> Box(base, contentAlignment = Alignment.Center) { Text("gone", color = Color.Gray, fontSize = 10.sp) }
        // A card shows a symbol, not its text: the text sits next to every thumb, and a small thumb breaks long words.
        item.card != null -> Box(base, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("?", color = Color.White, fontSize = if (fit) 72.sp else 26.sp, fontWeight = FontWeight.Bold)
                Text(LibraryLogic.cardLabel(item.card), color = Color.LightGray, fontSize = if (fit) 20.sp else 11.sp)
            }
        }
        item.video -> {
            val px = maxPx.takeIf { it > 0 } ?: with(LocalDensity.current) { 128.dp.roundToPx() }
            val bmp by produceState<ImageBitmap?>(null, item.key, item.fingerprint, px) {
                value = Thumbs.poster(context, item, px)?.asImageBitmap()
            }
            Box(base) {
                bmp?.let { Image(it, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = scale) }
            }
        }
        else -> {
            val px = maxPx.takeIf { it > 0 } ?: with(LocalDensity.current) { 128.dp.roundToPx() }
            AsyncImage(
                model = ImageRequest.Builder(context).data(item.uri).size(px)
                    .precision(Precision.INEXACT).memoryCacheKey("thumb|${item.key}|${item.fingerprint}|$px").build(),
                imageLoader = Thumbs.stillLoader(context), contentDescription = null, contentScale = scale, modifier = base)
        }
    }
}

fun Modifier.thumbShape(size: Dp): Modifier = this.size(size).clip(RoundedCornerShape(6.dp))
