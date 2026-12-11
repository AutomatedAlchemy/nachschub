package work.probable.nachschub

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

data class MediaItem(
    val uri: Uri,
    /** Path relative to the picked folder; the stats key. */
    val key: String,
    val name: String,
    val modified: Long,
    val size: Long,
    /** Id from manifest.jsonl, or "" when the file is not listed there. */
    val itemId: String = "",
    /** Sound sidecar with the same base name (gifs/x.gif + gifs/x.ogg), or null. */
    val audio: Uri? = null,
    /** `<size>-<mtime ms>` of the sound sidecar, "" without one. */
    val audioFingerprint: String = "",
    /** A video file; it plays its own sound track and takes no sidecar. */
    val video: Boolean = false,
    /** Manifest published_at in epoch ms, or null. Newer items are picked more often. */
    val publishedAt: Long? = null,
    /** Manifest expires_at in epoch ms, or null (never). Expired items are not shown. */
    val expiresAt: Long? = null,
    /** A quiz or word card (manifest `kind: "card"`): the card JSON. Such an item has no file; [uri] is empty. */
    val card: String? = null,
    /** Text fields of the manifest line (caption, purpose, …), or null when the file is not listed. */
    val info: ItemInfo? = null,
) {
    /** What the menu calls the item: manifest caption, else the card's front, else the file name. */
    val caption: String get() = info?.caption?.takeIf { it.isNotBlank() }
        ?: if (card != null) name else LibraryLogic.nameOf(key)

    /** Changes when a file is replaced under the same name, so history never merges two different files. */
    val fingerprint get() = "$size-$modified"
}

/** The descriptive manifest fields the menu shows. Empty strings when a field is absent. */
data class ItemInfo(
    val caption: String = "", val purpose: String = "", val format: String = "", val template: String = "",
    val source: String = "", val tags: List<String> = emptyList(),
)

/** Sound files that can sit next to an image, in order of preference when one image has several. */
val AUDIO_EXTENSIONS = listOf("ogg", "opus", "mp3", "m4a", "aac", "wav", "flac")

/** Video files the platform MediaPlayer plays (codecs permitting). */
val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "webm", "mkv", "3gp")

/**
 * Pairs each image key with the sound key that has the same path without extension
 * ("gifs/x.gif" + "gifs/x.ogg"). Matched by extension, case-insensitive; base names match exactly.
 */
fun pairSounds(imageKeys: Collection<String>, soundKeys: Collection<String>): Map<String, String> {
    fun base(key: String): String? {
        val dot = key.lastIndexOf('.')
        return if (dot > key.lastIndexOf('/') + 1) key.substring(0, dot) else null
    }
    fun rank(key: String) = AUDIO_EXTENSIONS.indexOf(key.substringAfterLast('.').lowercase())
    val byBase = HashMap<String, String>()
    for (s in soundKeys) {
        if (rank(s) < 0) continue
        val b = base(s) ?: continue
        val old = byBase[b]
        if (old == null || rank(s) < rank(old)) byBase[b] = s
    }
    val out = HashMap<String, String>()
    for (k in imageKeys) base(k)?.let { byBase[it] }?.let { out[k] = it }
    return out
}

object MediaRepo {
    private val EXTENSIONS = setOf("gif", "png", "jpg", "jpeg", "webp", "bmp", "heic", "avif")
    /** Folder names (lower case) that this build does not read. */
    private val SKIPPED_FOLDERS = setOf("secure")

    /** True for a folder the scan does not enter: hidden folders and [SKIPPED_FOLDERS]. */
    internal fun skipFolder(name: String) = name.startsWith(".") || name.lowercase() in SKIPPED_FOLDERS

    const val STATS_CSV = "gifscroll-stats.csv"
    const val EVENTS_TSV = "gifscroll-events.tsv"
    const val MANIFEST = "manifest.jsonl"
    const val SCORES = "scores.jsonl"

    /**
     * All images, GIFs and videos under the tree, recursively; hidden folders (.stversions, .trash…) are skipped.
     * A sound file with the same base name as an image becomes that image's [MediaItem.audio].
     */
    fun scan(context: Context, tree: Uri): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val sounds = HashMap<String, MediaItem>() // key -> the sound file's uri, size, mtime
        val stack = ArrayDeque<Pair<String, String>>() // documentId, relative path prefix
        stack.add(DocumentsContract.getTreeDocumentId(tree) to "")
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE)
        while (stack.isNotEmpty()) {
            val (docId, prefix) = stack.removeLast()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            context.contentResolver.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    if (name.startsWith(".")) continue
                    if (mime == Document.MIME_TYPE_DIR && skipFolder(name)) continue
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (mime == Document.MIME_TYPE_DIR) {
                        stack.add(id to "$prefix$name/")
                    } else if (ext in AUDIO_EXTENSIONS) {
                        sounds[prefix + name] = MediaItem(DocumentsContract.buildDocumentUriUsingTree(tree, id), prefix + name, name, c.getLong(3), c.getLong(4))
                    } else if (mime.startsWith("video/") || ext in VIDEO_EXTENSIONS) {
                        out.add(MediaItem(DocumentsContract.buildDocumentUriUsingTree(tree, id), prefix + name, name, c.getLong(3), c.getLong(4), video = true))
                    } else if (mime.startsWith("image/") || ext in EXTENSIONS) {
                        out.add(MediaItem(DocumentsContract.buildDocumentUriUsingTree(tree, id), prefix + name, name, c.getLong(3), c.getLong(4)))
                    }
                }
            }
        }
        val meta = readManifest(context, tree)
        out.addAll(readCards(context, tree))
        val paired = pairSounds(out.filterNot { it.video }.map { it.key }, sounds.keys)
        return out.map { item ->
            if (item.card != null) return@map item
            val snd = paired[item.key]?.let { sounds[it] }
            val m = meta[item.key]
            item.copy(itemId = m?.id ?: "", publishedAt = m?.publishedAt, expiresAt = m?.expiresAt, info = m?.info, audio = snd?.uri, audioFingerprint = snd?.fingerprint ?: "")
        }
    }

    /** One card line of the manifest, before it becomes a [MediaItem]. */
    class CardEntry(val id: String, val caption: String, val card: String, val publishedAt: Long?, val expiresAt: Long?, val purpose: String = "")

    /** Longest card JSON the app takes; a longer one is skipped. */
    const val MAX_CARD_JSON = 20_000

    /**
     * A manifest line with `kind: "card"` (docs/app.md "Quiz cards"): needs `id` and an object `card` with a text `front`,
     * a known `input.widget` and an `answer`. Anything else, or a card over [MAX_CARD_JSON] chars, gives null.
     */
    fun parseCardLine(line: String, zone: java.time.ZoneId): CardEntry? {
        if (line.isBlank() || !line.contains("\"card\"")) return null
        val o = runCatching { org.json.JSONObject(line) }.getOrNull() ?: return null
        if (o.optString("kind") != "card") return null
        val id = o.optString("id")
        val card = o.optJSONObject("card") ?: return null
        val widget = card.optJSONObject("input")?.optString("widget") ?: return null
        val front = card.opt("front") as? String ?: return null
        if (id.isEmpty() || front.isBlank() || widget !in CARD_WIDGETS || !card.has("answer")) return null
        val json = card.toString()
        if (json.length > MAX_CARD_JSON) return null
        return CardEntry(id, front, json, FeedOrder.parseIso(o.optString("published_at"), zone),
            FeedOrder.parseIso(o.optString("expires_at"), zone, endOfDay = true), o.optString("purpose"))
    }

    val CARD_WIDGETS = setOf("radio", "select", "number", "word", "game")

    /** The card lines of manifest.jsonl as feed items; the key is the manifest id. */
    private fun readCards(context: Context, tree: Uri): List<MediaItem> {
        val uri = findInRoot(context, tree, MANIFEST) ?: return emptyList()
        val zone = java.time.ZoneId.systemDefault()
        val seen = HashSet<String>()
        val out = ArrayList<MediaItem>()
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.useLines { lines ->
            lines.forEach { line ->
                val e = parseCardLine(line, zone) ?: return@forEach
                if (!seen.add(e.id)) return@forEach
                out.add(MediaItem(Uri.EMPTY, e.id, e.caption.replace('\n', ' ').take(60), e.publishedAt ?: 0L,
                    e.card.length.toLong(), itemId = e.id, publishedAt = e.publishedAt, expiresAt = e.expiresAt, card = e.card,
                    // The menu shows the whole front as plain text: no line breaks, no bold markers.
                    info = ItemInfo(caption = e.caption.replace('\n', ' ').replace("**", ""), purpose = e.purpose)))
            }
        }
        return out
    }

    /** What the app takes from a manifest line. */
    private class Meta(val id: String, val publishedAt: Long?, val expiresAt: Long?, val info: ItemInfo)

    private fun infoOf(o: org.json.JSONObject): ItemInfo {
        val tags = o.optJSONArray("tags")
        return ItemInfo(o.optString("caption").trim(), o.optString("purpose"), o.optString("format"), o.optString("template"),
            o.optString("source"), (0 until (tags?.length() ?: 0)).mapNotNull { tags?.optString(it)?.takeIf { t -> t.isNotBlank() } })
    }

    /**
     * manifest.jsonl in the folder root: one JSON object per line with at least "id" and "file" (see docs/feed-format.md).
     * Also reads published_at and expires_at; a bad value counts as absent.
     */
    private fun readManifest(context: Context, tree: Uri): Map<String, Meta> {
        val uri = findInRoot(context, tree, MANIFEST) ?: return emptyMap()
        val zone = java.time.ZoneId.systemDefault()
        val ids = HashMap<String, Meta>()
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.useLines { lines ->
            lines.filter { it.isNotBlank() }.forEach { line ->
                runCatching { org.json.JSONObject(line) }.getOrNull()?.let { o ->
                    val file = o.optString("file"); val id = o.optString("id")
                    if (file.isNotEmpty() && id.isNotEmpty()) ids[file.removePrefix("./")] = Meta(id,
                        FeedOrder.parseIso(o.optString("published_at"), zone),
                        FeedOrder.parseIso(o.optString("expires_at"), zone, endOfDay = true), infoOf(o))
                }
            }
        }
        return ids
    }

    /**
     * scores.jsonl in the folder root (see docs/feed-format.md "Learned scores"): a header object {"ver", "eps", "temp",
     * "clamp"} on the first line, then {"id", "score"} lines. Null when there is no file or the header is
     * broken; a broken score line is skipped.
     */
    fun readScores(context: Context, tree: Uri): FeedOrder.Scores? {
        val uri = findInRoot(context, tree, SCORES) ?: return null
        return runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.useLines { lines ->
                val it = lines.filter { l -> l.isNotBlank() }.iterator()
                if (!it.hasNext()) return@useLines null
                val h = org.json.JSONObject(it.next())
                val ver = h.opt("ver") as? String
                fun num(k: String) = (h.opt(k) as? Number)?.toDouble() ?: Double.NaN
                val byId = HashMap<String, Double>()
                while (it.hasNext()) {
                    val o = runCatching { org.json.JSONObject(it.next()) }.getOrNull() ?: continue
                    val id = o.opt("id") as? String ?: continue
                    val score = (o.opt("score") as? Number)?.toDouble() ?: continue
                    if (id.isNotEmpty() && score.isFinite()) byId[id] = score
                }
                FeedOrder.Scores.create(ver, num("eps"), num("temp"), num("clamp"), byId)
            }
        }.getOrNull()
    }

    const val FEEDBACK = "feedback.json"

    /** Text of feedback.json in the folder root, or null when there is none or it cannot be read. */
    fun readFeedback(context: Context, tree: Uri): String? = runCatching {
        val uri = findInRoot(context, tree, FEEDBACK) ?: return null
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
    }.getOrNull()

    /** A newer build of the app waiting in the folder's app/ subfolder [dir] (docs/app.md "Updates"). */
    class Update(val versionCode: Long, val versionName: String, val dir: Uri)

    /**
     * app/latest.json in the folder: {"versionCode", "versionName", "apk"}, with the APK named there next to it.
     * Null when there is none, it is broken or the APK has not arrived yet.
     */
    fun readUpdate(context: Context, tree: Uri): Update? = runCatching {
        val dir = findChild(context, tree, DocumentsContract.getTreeDocumentId(tree), UPDATE_DIR) ?: return null
        val json = findChild(context, tree, dir, UPDATE_JSON) ?: return null
        val o = context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, json))
            ?.bufferedReader()?.use { org.json.JSONObject(it.readText()) } ?: return null
        val code = (o.opt("versionCode") as? Number)?.toLong() ?: return null
        val name = o.optString("apk")
        if (name.isEmpty() || '/' in name) return null
        findChild(context, tree, dir, name) ?: return null
        Update(code, o.optString("versionName").ifEmpty { "$code" }, DocumentsContract.buildDocumentUriUsingTree(tree, dir))
    }.getOrNull()

    private const val UPDATE_DIR = "app"
    private const val UPDATE_JSON = "latest.json"

    private fun findInRoot(context: Context, tree: Uri, name: String): Uri? =
        findChild(context, tree, DocumentsContract.getTreeDocumentId(tree), name)?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it) }

    /** Document id of the child [name] of the folder [parentId], or null. */
    private fun findChild(context: Context, tree: Uri, parentId: String, name: String): String? {
        context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId),
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == name) return c.getString(0)
        }
        return null
    }

    /** The text of the event log an install exported into the folder, or null when there is none. */
    fun readEvents(context: Context, tree: Uri): String? = runCatching {
        val uri = findInRoot(context, tree, EVENTS_TSV) ?: return null
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
    }.getOrNull()

    /**
     * Writes the totals (CSV) and the raw event log into the picked folder, replacing older copies. A log without
     * data writes nothing, so a fresh install never replaces the folder's history (see StatsLog.adoptIfFresh).
     */
    fun export(context: Context, tree: Uri, log: StatsLog) {
        if (!log.hasData) return
        write(context, tree, STATS_CSV, "text/csv", log.csv())
        write(context, tree, EVENTS_TSV, "text/tab-separated-values", log.rawLog())
    }

    private fun write(context: Context, tree: Uri, name: String, mime: String, text: String) {
        val resolver = context.contentResolver
        val root = DocumentsContract.getTreeDocumentId(tree)
        val uri = findInRoot(context, tree, name) ?: DocumentsContract.createDocument(resolver,
            DocumentsContract.buildDocumentUriUsingTree(tree, root), mime, name) ?: return
        resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
    }
}
