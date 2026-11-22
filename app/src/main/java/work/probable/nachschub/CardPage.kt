package work.probable.nachschub

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AColor
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

private const val ASSET_DIR = "file:///android_asset/lernkit/"
private const val KIT_PAGE = ASSET_DIR + "card.html"
private val BoardGreen = Color(0xFF27352C)

/**
 * A quiz or word card (docs/app.md "Quiz cards"). The page is the offline card kit from assets/lernkit in a locked-down
 * WebView; taps go to the card. The vote group and the comment button are in the header row.
 */
@Composable
fun CardPage(item: MediaItem, state: AppState, pager: PagerState, swipeEnabled: Boolean) {
    val scope = rememberCoroutineScope()
    // The vote group of a card page sits in the header row (FeedScreen), so the page can use the full width.
    // The card always makes room for the keyboard, also for the comment box: without it the page scrolled up under
    // the header row while a comment was typed (seen on the emulator, 0.12.0).
    val imeModifier = Modifier.imePadding()
    Box(Modifier.fillMaxSize().background(BoardGreen).verticalSwipe(pager, scope, swipeEnabled)) {
        // A new cardResets value (failed cards were cleared) builds the page again, so it loads the empty state.
        key(state.cardResets) {
            AndroidView(
                factory = { ctx -> createCardView(ctx, item, state) },
                onRelease = { releaseCardView(it) },
                modifier = Modifier.fillMaxSize().navigationBarsPadding().then(imeModifier)
                    .statusBarsPadding().padding(top = 44.dp))
        }
    }
}

/**
 * A vertical drag on a card moves the pager. The WebView would otherwise take the touch first and pass a drag on only
 * some of the time (it first asks the page whether it handles the touch), so swipes starting on the card got lost.
 * This looks at the touch before the WebView does (initial pass), takes a drag that is mainly vertical and feeds it
 * to the pager; a tap or a horizontal move still reaches the card. [enabled] is false while the keyboard is open.
 */
private fun Modifier.verticalSwipe(pager: PagerState, scope: CoroutineScope, enabled: Boolean): Modifier =
    pointerInput(pager, enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val tracker = VelocityTracker()
            tracker.addPointerInputChange(down)
            val startPage = pager.currentPage
            var moved = Offset.Zero
            var dragging = false
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    if (dragging) {
                        change.consume()
                        val v = tracker.calculateVelocity().y // px/s, positive = finger moving down
                        val at = pager.currentPage + pager.currentPageOffsetFraction - startPage
                        val step = when {
                            v < -SWIPE_FLING -> 1
                            v > SWIPE_FLING -> -1
                            at > 0.3f -> 1
                            at < -0.3f -> -1
                            else -> 0
                        }
                        scope.launch { pager.animateScrollToPage((startPage + step).coerceIn(0, pager.pageCount - 1)) }
                    }
                    break
                }
                tracker.addPointerInputChange(change)
                val d = change.positionChange()
                if (dragging) {
                    pager.dispatchRawDelta(-d.y)
                    change.consume()
                } else {
                    moved += d
                    if (abs(moved.x) > viewConfiguration.touchSlop && abs(moved.x) > abs(moved.y)) break // sideways: the card's
                    if (abs(moved.y) > viewConfiguration.touchSlop && abs(moved.y) > abs(moved.x) * 1.2f) {
                        dragging = true
                        pager.dispatchRawDelta(-moved.y)
                        change.consume()
                    }
                }
            }
        }
    }

private const val SWIPE_FLING = 900f

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
private fun createCardView(context: Context, item: MediaItem, state: AppState): WebView {
    val web = WebView(context)
    web.setBackgroundColor(AColor.parseColor("#27352C"))
    web.settings.apply {
        javaScriptEnabled = true // the kit is a script; it is the app's own file and loads nothing else
        blockNetworkLoads = true
        allowContentAccess = false
        allowFileAccess = false // file:///android_asset stays readable, the device's files do not
        @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
        setGeolocationEnabled(false)
        domStorageEnabled = false
        setSupportMultipleWindows(false)
        javaScriptCanOpenWindowsAutomatically = false
        mediaPlaybackRequiresUserGesture = true
        cacheMode = WebSettings.LOAD_NO_CACHE
        @Suppress("DEPRECATION") saveFormData = false
    }
    web.isLongClickable = false
    web.overScrollMode = android.view.View.OVER_SCROLL_NEVER
    val bridge = CardBridge(item, state)
    web.addJavascriptInterface(bridge, "GifScrollBridge")
    web.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            !request.url.toString().startsWith(ASSET_DIR)

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            if (request.url.toString().startsWith(ASSET_DIR)) null
            else WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

        override fun onPageFinished(view: WebView, url: String?) {
            if (url != KIT_PAGE) return
            val saved = state.cardState(item.key)
            view.evaluateJavascript("LernKit.show(${JSONObject.quote(item.card)},${saved?.let { JSONObject.quote(it) } ?: "null"})", null)
        }

        // A dead renderer must not take the app with it; the page stays blank until it is scrolled back.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail) = true
    }
    web.loadUrl(KIT_PAGE)
    return web
}

private fun releaseCardView(web: WebView) {
    web.removeJavascriptInterface("GifScrollBridge")
    web.stopLoading()
    web.loadUrl("about:blank")
    web.destroy()
}

/**
 * The two calls the kit makes into the app (`window.GifScrollBridge`). They arrive on a WebView thread with text
 * from the page, so everything is size-capped and checked against the card before it is logged or stored.
 */
class CardBridge(private val item: MediaItem, private val state: AppState) {
    private val main = Handler(Looper.getMainLooper())
    private val card = JSONObject(item.card ?: "{}")
    private val input = card.optJSONObject("input") ?: JSONObject()
    private val widget = input.optString("widget")
    /** True once this card has an answer, in this page or in an earlier one (the stored state says answered):
     *  a card is logged once, a rebuilt page shows the result without a second `answer` row. */
    @Volatile private var answered = isAnswered(state.cardState(item.key))

    @JavascriptInterface
    fun onAnswer(json: String?) {
        if (answered || json == null || json.length > MAX_JSON) return
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return
        var correct = o.opt("correct") as? Boolean ?: return
        val value = o.opt("value")
        var tries: Int? = null
        val valueJson: String = when (widget) {
            "radio", "select" -> {
                val text = value as? String ?: return
                val options = input.optJSONArray("options") ?: return
                if ((0 until options.length()).none { options.opt(it) == text }) return
                JSONObject.quote(text)
            }
            "number" -> {
                // The kit hands over what was typed ("0,004"); the log gets the number, as the exporter expects.
                when (value) {
                    is Number -> if (value.toDouble().isFinite()) value.toString() else return
                    is String -> if (value.length > 64) return else readNumber(value)?.toString() ?: JSONObject.quote(value)
                    else -> return
                }
            }
            "word" -> {
                val list = value as? JSONArray ?: return
                if (list.length() !in 1..10) return
                val words = (0 until list.length()).map { list.opt(it) as? String ?: return }
                if (words.any { !WORD.matches(it) }) return
                tries = words.size
                JSONArray(words).toString()
            }
            "game" -> {
                // The page's `correct` is only a hint: the app grades the index list against the card's own answer.
                val list = value as? JSONArray ?: return
                val params = input.optJSONObject("params") ?: return
                val shape = gameShape(input.optString("engine"), params) ?: return
                val graded = validateGame(shape, intList(card.optJSONArray("answer")), intListOrNull(list)) ?: return
                correct = graded.second
                graded.first
            }
            else -> return
        }
        answered = true
        main.post { state.recordAnswer(item, card.optString("id"), valueJson, correct, tries) }
    }

    @JavascriptInterface
    fun onState(json: String?) {
        if (json == null || json.length > MAX_JSON) return
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return
        if (o.optInt("v") != 1) return
        // After the answer only the answered state is kept; a half-played one must not overwrite it.
        if (answered && !o.optBoolean("answered")) return
        main.post { state.saveCardState(item.key, json) }
    }

    companion object {
        const val MAX_JSON = 8_000

        /** Does a stored card state say the card was answered? */
        fun isAnswered(stored: String?): Boolean =
            stored != null && runCatching { JSONObject(stored).optBoolean("answered") }.getOrDefault(false)
        private val NUMBER = Regex("""^[-+]?(?:\d+(?:[.,]\d+)?|[.,]\d+)(?:[eE][-+]?\d+)?$""")

        /** One typed number as the kit reads it: comma or point, spaces and the unicode minus tolerated; else null. */
        fun readNumber(s: String): Double? {
            val t = s.replace(Regex("[\\s\u00a0\u202f]"), "").replace('\u2212', '-').replace('\u2013', '-')
            if (!NUMBER.matches(t)) return null
            return t.replaceFirst(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
        }

        private val WORD = Regex("[A-ZÄÖÜ]{1,12}")

        /** What a game card's value must look like: `n` entries, each -1 (empty) up to `range - 1`.
         *  `distinct` = non-negative entries may not repeat (match, order, cloze); sort lets them repeat. */
        data class GameShape(val n: Int, val range: Int, val distinct: Boolean)

        private const val GAP = "___"

        /** Number of "___" gaps in a cloze text; null if there is a "____" run or no gap. */
        fun countGaps(text: String): Int? {
            if (text.contains("____")) return null
            var n = 0
            var i = text.indexOf(GAP)
            while (i >= 0) { n++; i = text.indexOf(GAP, i + GAP.length) }
            return n.takeIf { it > 0 }
        }

        /** The value shape of one engine from the card's own params; null for an unknown engine or unusable params. */
        fun gameShape(engine: String, params: JSONObject): GameShape? {
            fun len(key: String) = params.optJSONArray(key)?.length() ?: -1
            return when (engine) {
                "match" -> GameShape(len("left"), len("right"), true).takeIf { it.n in 3..6 && it.range == it.n }
                "order" -> GameShape(len("items"), len("items"), true).takeIf { it.n in 3..8 }
                "sort" -> GameShape(len("items"), len("bins"), false).takeIf { it.n in 4..8 && it.range in 2..4 }
                "cloze" -> {
                    val gaps = countGaps(params.optString("text")) ?: return null
                    GameShape(gaps, len("chips"), true).takeIf { gaps in 1..4 && it.range in 2..7 && it.range >= gaps }
                }
                else -> null
            }
        }

        /** A JSON array of whole numbers as ints; null if it is missing or holds anything else. */
        fun intListOrNull(a: JSONArray?): List<Int>? {
            if (a == null || a.length() > 16) return null
            return (0 until a.length()).map { i ->
                when (val x = a.opt(i)) {
                    is Int -> x
                    is Long -> if (x in -1L..1000L) x.toInt() else return null
                    else -> return null
                }
            }
        }

        private fun intList(a: JSONArray?): List<Int>? = intListOrNull(a)

        /**
         * Checks a game value against the card and grades it. Returns the value as JSON for the log and whether it
         * equals the card's answer, or null if the value does not fit the shape (wrong length, out of range,
         * repeated entries where they must be distinct). An all -1 value (the timer ran out) fits and is wrong.
         */
        fun validateGame(shape: GameShape, answer: List<Int>?, value: List<Int>?): Pair<String, Boolean>? {
            if (value == null || value.size != shape.n) return null
            if (value.any { it < -1 || it >= shape.range }) return null
            val filled = value.filter { it >= 0 }
            if (shape.distinct && filled.toSet().size != filled.size) return null
            if (answer == null || answer.size != shape.n || answer.any { it < 0 || it >= shape.range }) return null
            return value.joinToString(",", "[", "]") to (value == answer)
        }
    }
}
