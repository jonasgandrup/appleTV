package app.lumen.core.apps

import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.WatchNextPrograms
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What an app shows above the top row, as a Top Shelf's row of tiles does on tvOS: what the user is in
 * the middle of in it, then what it recommends.
 */
class ShelfArt(
    val packageName: String,
    val recommendations: List<UpNextItem>,
    /** "Up Next" when the row starts with what the user is watching, else "Recommended". */
    val heading: String,
    /** Differs whenever anything shown here does, so a reread that changed nothing leaves the screen alone. */
    internal val signature: String,
)

/** A program shown as a tile, in Continue Watching or in an app's recommendations. */
class UpNextItem(
    val packageName: String,
    val title: String,
    /**
     * Tile art with the progress bar drawn in: 16:9, sized for the row it's shown in. Kept on the graphics
     * chip where it can be, so its pixels can't be read; use [glow] for that.
     */
    val thumbnail: Bitmap,
    /** A small copy of [thumbnail] whose pixels can be read, for the stage's colors. */
    val glow: Bitmap,
    /**
     * Where the user is, like "S3, E4 · 23 min left", or why an episode not yet started is here, like
     * "New Episode · S2, E1", leaving out whatever the app didn't say.
     */
    val detail: String?,
    /** Said on the tile itself, so it shows before focus arrives: "New Episode" for one just out. Null for most. */
    val badge: String?,
    /** Opens the program in its app; null when the app gave none. */
    val intentUri: String?,
    /** Where the user is in it. When this changes, they've watched it, or a new episode is out. */
    internal val place: String,
    /** Differs whenever anything drawn on this tile would, so an unchanged tile needn't be made again. */
    internal val key: String,
)

/**
 * Reads what apps publish to the system TV provider: each app's row above the top row, like tvOS's
 * Top Shelf, and Continue Watching across them.
 *
 * The provider normally limits a caller to its own rows, but a query from an app holding
 * READ_TV_LISTINGS also returns every other app's searchable rows. An app's row comes from its
 * Watch Next first (what the user is in the middle of), then its preview channels.
 * Results, including "nothing there", are cached so moving along the dock stays quick. Rather than
 * checking on a timer, the provider tells this class when an app changes what it publishes, and only
 * then is anything read again: see [watchNextChanges]. A read that fails never replaces a good result:
 * only what the app actually published does.
 */
class TopShelfRepository(context: Context) {

    private val context = context.applicationContext
    private val reader = TvProgramReader(this.context.contentResolver)
    private val artwork = ArtworkSource(this.context)
    // Enough for the visible shelf and its two neighbors at the largest tile
    // size. Count even empty rows so package churn cannot grow this indefinitely.
    private val cache = ShelfCache<Entry>(48L * 1024 * 1024) { entry ->
        1024L + entry.art?.recommendations.orEmpty().sumOf {
            it.thumbnail.byteCount.toLong() + it.glow.byteCount
        }
    }
    private val reads = ConcurrentHashMap<String, Mutex>()
    // Few at a time, so a row being read doesn't compete with the animation on screen for this device's four cores.
    private val downloading = Dispatchers.IO.limitedParallelism(MAX_DOWNLOADS)
    private val pipeline = ArtworkPipeline(MAX_DOWNLOADS, downloading)
    private val decoding = Dispatchers.Default.limitedParallelism(MAX_DECODES)
    private val continuing = MutableStateFlow<List<UpNextItem>>(emptyList())
    val continueWatching = continuing.asStateFlow()

    /** Programs the user removed, and where they were in each then. See [removeProgram]. */
    @Volatile
    var removedPrograms: Map<String, String> = emptyMap()

    private val watchNextChanged = MutableStateFlow(0)
    private val anythingChanged = MutableStateFlow(0)

    /**
     * Goes up each time the TV provider says an app changed its Watch Next, which is all Continue Watching
     * shows. Read again when this moves, rather than on a timer or just in case.
     */
    val watchNextChanges: StateFlow<Int> = watchNextChanged.asStateFlow()

    /** Goes up each time an app changes anything it publishes, Watch Next or preview channels: what an app's own row shows. */
    val programChanges: StateFlow<Int> = anythingChanged.asStateFlow()

    /**
     * Whether [watchNextChanges] and [programChanges] can be relied on alone. True from the first time the
     * provider is heard from, which shows its word reaches this app. Until then, rows are also read on
     * coming back from an app, as they always were.
     */
    @Volatile
    var trustsChanges: Boolean = false
        private set

    /**
     * Told by the provider whenever an app adds, changes or removes a program, on one of the provider's
     * threads. It only counts and marks what's cached out of date: reading waits until the home screen
     * is in front and wants it, so an app busy writing while the user watches something costs nothing.
     */
    private inner class Changes(private val watchNext: Boolean) : ContentObserver(null) {
        override fun onChange(selfChange: Boolean) {
            trustsChanges = true
            expireAll()
            if (watchNext) watchNextChanged.update { it + 1 }
            anythingChanged.update { it + 1 }
        }
    }

    init {
        // Kept for the life of the process: until the provider has something to say, it costs nothing.
        runCatching {
            context.contentResolver.registerContentObserver(WatchNextPrograms.CONTENT_URI, true, Changes(watchNext = true))
            context.contentResolver.registerContentObserver(PreviewPrograms.CONTENT_URI, true, Changes(watchNext = false))
        }.onFailure { Log.w(TAG, "The TV provider won't say when programs change; rows are read on coming back instead", it) }
    }

    /** [source] says what the app published for this, so a reread that finds the same can stop there. */
    private class Entry(val art: ShelfArt?, val staleAt: Long, val complete: Boolean, val source: String?, val preview: Boolean)

    /** What a read found, and whether everything it asked for arrived. */
    private class Loaded(val art: ShelfArt?, val complete: Boolean, val source: String, val preview: Boolean = false)

    val hasPermission: Boolean
        get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** The cached art for [packageName] without loading anything, or null. Safe on the main thread. */
    fun peek(packageName: String): ShelfArt? = cache[packageName]?.art

    /** Only the first two posters and the edge of a third fit above the dock.
     * Skip already known rows, including providers that publish nothing. */
    suspend fun prefetch(packageName: String) {
        fun known(): Boolean = cache[packageName]?.art != null ||
            cache.fresh(packageName)?.let { SystemClock.elapsedRealtime() < it.staleAt } == true
        if (known()) return
        reads.getOrPut(packageName) { Mutex() }.withLock {
            if (!known()) readShelf(packageName, previewOnly = true)
        }
    }

    suspend fun load(packageName: String): ShelfArt? {
        cache.fresh(packageName)?.takeIf { !it.preview && SystemClock.elapsedRealtime() < it.staleAt }?.let { return it.art }
        // The user can reach a tile while its speculative read is still in flight.
        return reads.getOrPut(packageName) { Mutex() }.withLock {
            cache.fresh(packageName)?.takeIf { !it.preview && SystemClock.elapsedRealtime() < it.staleAt }?.let { return it.art }
            readShelf(packageName)
        }
    }

    /** Reads [packageName]'s art again whatever the cache says. Hands back what was already there if nothing changed, or if the read failed. */
    suspend fun refresh(packageName: String): ShelfArt? =
        reads.getOrPut(packageName) { Mutex() }.withLock { readShelf(packageName) }

    private suspend fun readShelf(packageName: String, previewOnly: Boolean = false): ShelfArt? {
        return withContext(Dispatchers.IO) {
            if (!hasPermission) return@withContext null
            val stamp = cache.stamp()
            val loaded = try {
                query(packageName, previewOnly)
            } catch (e: CancellationException) {
                // Focus moved on. That says nothing about the app, so nothing gets remembered.
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No shelf art for $packageName", e)
                null
            }
            val previous = cache[packageName]?.art
            val art = when {
                loaded == null -> previous
                previous != null && !loaded.complete && loaded.art.isWorseThan(previous) -> previous
                loaded.art?.signature == previous?.signature -> previous
                else -> loaded.art
            }
            val complete = loaded?.complete == true
            val now = SystemClock.elapsedRealtime()
            // Once the provider's word can be relied on, a full row stands until it says something changed.
            val staleAt = when {
                !complete -> now + RETRY_MS
                trustsChanges -> Long.MAX_VALUE
                else -> now + CACHE_MS
            }
            cache.put(packageName, Entry(art, staleAt, complete, loaded?.source, loaded?.preview == true), stamp)
            art
        }
    }

    /** True when the last read of [packageName] came up short, so another try is worthwhile. */
    fun isIncomplete(packageName: String): Boolean = cache[packageName]?.complete == false

    /** Everything is reread the next time it's asked for, while still showing what's known until then. */
    fun expireAll() = cache.expireAll()

    /**
     * Lets go of every app's row, for when another app has the screen and could use the memory. Only the
     * references go: what's on screen may still be drawing these. Each is read again when it's next wanted.
     */
    fun releaseRows() = cache.clear()

    /**
     * What the user is in the middle of across all of [packageNames], most recent first: what they've
     * started, the next episode of what they've been watching, and new episodes of shows they've caught
     * up on, which apps usually date to when they came out, so a new one comes in at the front. Programs an app
     * merely suggests or has on a watchlist stay out. Anything that didn't change since last time isn't
     * fetched again.
     */
    suspend fun refreshContinueWatching(packageNames: List<String>): Boolean = withContext(Dispatchers.IO) {
        if (!hasPermission) {
            continuing.value = emptyList()
            return@withContext false
        }
        val previous = continuing.value
        val programs = reader.continuing(packageNames, MAX_UP_NEXT, removedPrograms).take(MAX_CONTINUING)
        // The displayed row itself is the signature. Partial downloads leave
        // missing items unmatched, so the next refresh will retry them.
        if (previous.size == programs.size && previous.indices.all { i ->
                previous[i].packageName == programs[i].first && previous[i].key == programs[i].second.key
            }
        ) return@withContext true
        val known = previous.associateBy { it.packageName to it.key }
        val requests = programs.map { (pkg, program) ->
            if ((pkg to program.key) in known) emptyList() else program.art.take(1)
        }
        val items = pipeline.load(requests, artwork::read) { index, images ->
            val (pkg, program) = programs[index]
            known[pkg to program.key] ?: images.firstOrNull()?.let { bytes ->
                withContext(decoding) { upNextItem(pkg, program, bytes) }
            }
        }.filterNotNull()
        // Keep a fuller row on transient failure. Never overwrite a removal
        // that happened while the new artwork was being downloaded.
        if (items.size >= previous.size || items.size == programs.size) {
            continuing.compareAndSet(previous, items)
        }
        true
    }

    /**
     * Hides [item] from Continue Watching, the stage and full screen. Apps' own lists can't be changed
     * from here, so it comes back only once where the user is in it changes, meaning they've watched
     * it, or once a new episode is out. Continue Watching updates immediately. The stage catches up
     * on its next read.
     */
    fun removeProgram(item: UpNextItem) {
        val key = programKey(item.packageName, item.title)
        // Taken out first, so the newest removal goes last and is the last to be forgotten.
        removedPrograms = removedPrograms - key + (key to item.place)
        cache.expireAll()
        continuing.update { items ->
            items.filterNot { it.packageName == item.packageName && it.title == item.title && it.place == item.place }
        }
    }

    /** Whether a read that came up short lost something, rather than the app having dropped it. */
    private fun ShelfArt?.isWorseThan(previous: ShelfArt): Boolean =
        this == null || recommendations.size < previous.recommendations.size

    private suspend fun query(packageName: String, previewOnly: Boolean): Loaded = coroutineScope {
        val watchNext = reader.watchNext(packageName, MAX_UP_NEXT, removedPrograms)
        val preview = reader.previews(packageName, MAX_ROW)
        Log.d(TAG, "$packageName publishes ${watchNext.size} Watch Next and ${preview.size} preview programs")
        // What the user is in the middle of first, as tvOS's Up Next does, then what the app suggests.
        val all = (watchNext + preview).distinctBy { it.title }.take(MAX_ROW)
        val programs = shelfPrograms(all, previewOnly)
        val partial = programs.size < all.size
        val source = programs.joinToString("\n") { it.key }
        // Nothing has changed since last time, so there's nothing to fetch.
        val previous = cache[packageName]
        if (previous?.complete == true && !previous.preview && previous.source == source) return@coroutineScope Loaded(previous.art, true, source)
        val known = previous?.art?.recommendations.orEmpty().associateBy { it.key }
        // Only what's new is fetched: usually just the program the user was watching.
        val requests = programs.map { if (it.key in known) emptyList() else it.art }
        val results = pipeline.load(requests, artwork::read) { index, images ->
            val program = programs[index]
            val cached = known[program.key]
            if (cached != null) return@load cached to true
            val tile = if (images.isEmpty()) null else withContext(decoding) {
                // A single candidate needs no extra header decode to compare widths.
                val bytes = images.singleOrNull() ?: images.maxBy { landscapeWidth(it) ?: 0 }
                upNextItem(packageName, program, bytes, large = true)
            }
            tile to images.isNotEmpty()
        }
        val recommendations = results.mapNotNull { it.first }
        Log.d(TAG, "Shelf ready $packageName preview=$partial items=${recommendations.size} reused=${programs.count { it.key in known }}")
        val complete = results.all { it.second }
        val signature = recommendations.joinToString("\n") { it.key }
        val heading = if (watchNext.any { program -> recommendations.any { it.title == program.title } }) "Up Next" else "Recommended"
        Loaded(recommendations.takeIf { it.isNotEmpty() }?.let { ShelfArt(packageName, it, heading, signature) }, complete, source, partial)
    }

    /** The tile for [program], or null if it has no title or its art is too small to use. */
    private fun upNextItem(packageName: String, program: Program, art: ByteArray, large: Boolean = false): UpNextItem? {
        val title = program.title?.takeIf(String::isNotBlank) ?: return null
        val thumbnail = if (large) {
            decodeArt(art, LARGE_THUMB_WIDTH, LARGE_THUMB_HEIGHT, upscale = false, minWidth = MIN_THUMB_WIDTH)
        } else {
            decodeArt(art, THUMB_WIDTH, THUMB_HEIGHT, upscale = true, minWidth = MIN_THUMB_WIDTH)
        } ?: return null
        program.progress?.let { drawProgress(thumbnail, it) }
        val glow = Bitmap.createScaledBitmap(thumbnail, GLOW_WIDTH, GLOW_HEIGHT, true)
        return UpNextItem(packageName, title, thumbnail.onGraphicsChip(), glow, program.detail, program.badge, program.intentUri, program.place, program.key)
    }

    /** The image's width if it's landscape, else null. Reads only its header. */
    private fun landscapeWidth(bytes: ByteArray): Int? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return bounds.outWidth.takeIf { it > 0 && it >= bounds.outHeight }
    }

    /**
     * This bitmap moved to the graphics chip, where it's drawn from, rather than kept in ordinary memory and
     * copied there as well: a row of large tiles is over 10 MB in each place. Falls back to this one when
     * the chip won't take it.
     */
    private fun Bitmap.onGraphicsChip(): Bitmap {
        val moved = runCatching { copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: return this
        recycle()
        return moved
    }

    /** tvOS's thin progress bar along the bottom of the tile: a white fill on a translucent track. */
    private fun drawProgress(thumbnail: Bitmap, progress: Float) {
        val canvas = Canvas(thumbnail)
        val w = thumbnail.width.toFloat()
        val h = thumbnail.height.toFloat()
        val inset = w * PROGRESS_INSET
        val bar = h * PROGRESS_HEIGHT
        val bottom = h - inset
        val track = RectF(inset, bottom - bar, w - inset, bottom)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // A soft shade under the bar keeps it visible on bright art.
        paint.color = 0x59000000
        canvas.drawRoundRect(RectF(track.left - 1, track.top - 1, track.right + 1, track.bottom + 1), bar, bar, paint)
        paint.color = 0x66FFFFFF
        canvas.drawRoundRect(track, bar / 2, bar / 2, paint)
        paint.color = 0xFFFFFFFF.toInt()
        val fill = RectF(track.left, track.top, track.left + track.width() * progress.coerceAtLeast(PROGRESS_MIN), track.bottom)
        canvas.drawRoundRect(fill, bar / 2, bar / 2, paint)
    }

    companion object {
        /** Not in the public SDK's Manifest.permission, but an ordinary runtime permission. */
        const val PERMISSION = "android.permission.READ_TV_LISTINGS"

        /** Up Next tiles are 16:9, unlike the dock's; this is their focused size in pixels. */
        const val THUMB_WIDTH = 448
        const val THUMB_HEIGHT = 252

        /** The most a tile in an app's own row decodes, its size on screen; smaller art keeps its own size. */
        private const val LARGE_THUMB_WIDTH = 782
        private const val LARGE_THUMB_HEIGHT = 440

        private const val TAG = "TopShelf"
        private const val MIN_THUMB_WIDTH = 200
        private const val MAX_UP_NEXT = 8
        /** About what fits across the screen twice, as tvOS's rows hold. */
        private const val MAX_ROW = 10
        private const val MAX_DOWNLOADS = 4
        private const val MAX_DECODES = 2
        /** Plenty for a picture that's only ever blurred into the stage's colors. */
        private const val GLOW_WIDTH = 192
        private const val GLOW_HEIGHT = 108
        private const val MAX_CONTINUING = 12
        private const val PROGRESS_INSET = 0.05f
        private const val PROGRESS_HEIGHT = 0.024f
        /** A sliver of fill even at the very start, so the bar reads as progress rather than a line. */
        private const val PROGRESS_MIN = 0.04f
        private const val CACHE_MS = 15 * 60_000L
        private const val RETRY_MS = 30_000L
    }
}
