package app.lumen.core.apps

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.WatchNextPrograms
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    private val budget = this.context.getSystemService(ActivityManager::class.java).let {
        ArtworkBudget.forDevice(it.isLowRamDevice, it.memoryClass)
    }
    val previewNeighbors: Int get() = budget.neighbors
    private val artwork by lazy { ProgramArtwork(ArtworkSource(this.context), budget) }
    // Count even empty rows so package churn cannot grow this indefinitely.
    private val cache = ShelfCache<Entry>(budget.bytes) { entry ->
        1024L + entry.art?.recommendations.orEmpty().distinctBy { it.thumbnail }.sumOf {
            it.thumbnail.byteCount.toLong() + (it.glow?.byteCount ?: 0)
        }
    }
    private val reads = ConcurrentHashMap<String, Mutex>()
    private val continuing = MutableStateFlow<List<UpNextItem>>(emptyList())
    // Home asks for this list a moment after a cold start already has. Its turn then
    // finds the posters loaded, instead of fetching them all a second time.
    private val continuingRead = Mutex()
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

    // A vendor may notify only one of these two URIs. Don't let a preview
    // notification suppress resume checks for Continue Watching.
    val trustsWatchNext: Boolean get() = watchNextChanged.value != 0
    val trustsChanges: Boolean get() = trustsWatchNext && heardPreview
    @Volatile private var heardPreview = false

    /**
     * Told by the provider whenever an app adds, changes or removes a program, on one of the provider's
     * threads. It only counts and marks what's cached out of date: reading waits until the home screen
     * is in front and wants it, so an app busy writing while the user watches something costs nothing.
     */
    private inner class Changes(private val watchNext: Boolean) : ContentObserver(null) {
        override fun onChange(selfChange: Boolean) {
            if (!watchNext) heardPreview = true
            expireAll()
            if (watchNext) watchNextChanged.update { it + 1 }
            anythingChanged.update { it + 1 }
        }
    }

    // Register before the first query on IO. There is no cached provider
    // data to invalidate before that, and registration makes binder calls
    // that would otherwise block Application.onCreate on every cold launch.
    private val observers = lazy {
        runCatching {
            context.contentResolver.registerContentObserver(WatchNextPrograms.CONTENT_URI, true, Changes(watchNext = true))
            context.contentResolver.registerContentObserver(PreviewPrograms.CONTENT_URI, true, Changes(watchNext = false))
        }.onFailure { Log.w(TAG, "The TV provider won't say when programs change; rows are read on coming back instead", it) }
    }

    private class Entry(val art: ShelfArt?, val staleAt: Long, val complete: Boolean, val preview: Boolean)

    private class Loaded(val art: ShelfArt?, val complete: Boolean, val preview: Boolean)

    val hasPermission: Boolean
        get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** The cached art for [packageName] without loading anything, or null. Safe on the main thread. */
    fun peek(packageName: String): ShelfArt? = cache[packageName]?.art

    /** Only the first two posters and the edge of a third fit above the dock.
     * Skip already known rows, including providers that publish nothing. */
    fun previewKnown(packageName: String): Boolean = cache[packageName]?.art != null ||
        cache.fresh(packageName)?.let { SystemClock.elapsedRealtime() < it.staleAt } == true

    /** The row a cold start is reading, and for which app. Holds no artwork. */
    private class Warm(val packageName: String, val read: Job)
    @Volatile private var warm: Warm? = null

    /**
     * Reads what Home shows first as soon as the process starts: [first]'s row, then Continue Watching
     * for [packageNames]. All of it is on this TV already, so it can be ready as the first tiles are
     * drawn, where waiting for Home to settle left the stage empty for the first second or two.
     */
    suspend fun warmUp(first: String?, packageNames: List<String>, scope: CoroutineScope) {
        if (first != null) warm = Warm(first, scope.launch { load(first) })
        refreshContinueWatching(packageNames)
    }

    /** Returns once a row that [warmUp] began for [packageName] is in the cache; at once when there's none. */
    suspend fun awaitWarmUp(packageName: String) {
        warm?.takeIf { it.packageName == packageName }?.read?.join()
    }

    suspend fun prefetch(packageName: String) {
        if (previewKnown(packageName)) return
        reads.getOrPut(packageName) { Mutex() }.withLock {
            if (!previewKnown(packageName)) readShelf(packageName, previewOnly = true)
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
            observers.value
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
                loaded.art?.heading == previous?.heading && loaded.art?.recommendations == previous?.recommendations -> previous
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
            cache.put(packageName, Entry(art, staleAt, complete, loaded?.preview ?: previewOnly), stamp)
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
    suspend fun refreshContinueWatching(packageNames: List<String>): Boolean =
        continuingRead.withLock { withContext(Dispatchers.IO) { readContinueWatching(packageNames) } }

    private suspend fun readContinueWatching(packageNames: List<String>): Boolean {
        if (!hasPermission) {
            continuing.value = emptyList()
            return false
        }
        observers.value
        val previous = continuing.value
        var complete = true
        val programs = reader.continuing(packageNames, MAX_UP_NEXT, removedPrograms) { pkg ->
            // A vendor may fail for just one app. Only retain that app's old
            // programs, never those of a hidden app or a successful empty read.
            complete = false
            previous.filter { it.packageName == pkg }.map { it.program }
        }.take(MAX_CONTINUING)
        if (previous.size == programs.size && previous.indices.all { i ->
                previous[i].packageName == programs[i].first && previous[i].program == programs[i].second
            }
        ) return complete
        val items = artwork.load(programs, previous, large = false)
        // A removal during a download always wins.
        return continuing.compareAndSet(previous, items.filterNotNull()) && complete &&
            items.indices.all { items[it]?.program == programs[it].second }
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

    private suspend fun query(packageName: String, previewOnly: Boolean): Loaded {
        val watchNext = reader.watchNext(packageName, MAX_UP_NEXT, removedPrograms)
        val preview = reader.previews(packageName, MAX_ROW)
        Log.d(TAG, "$packageName publishes ${watchNext.size} Watch Next and ${preview.size} preview programs")
        // What the user is in the middle of first, as tvOS's Up Next does, then what the app suggests.
        val all = (watchNext + preview).distinctBy { it.title }.take(MAX_ROW)
        val programs = shelfPrograms(all, previewOnly)
        val partial = programs.size < all.size
        val previous = cache[packageName]?.art?.recommendations.orEmpty()
        val items = artwork.load(programs.map { packageName to it }, previous, large = true)
        val recommendations = items.filterNotNull()
        val heading = if (watchNext.any { program -> recommendations.any { it.title == program.title } }) "Up Next" else "Recommended"
        val art = recommendations.takeIf { it.isNotEmpty() }?.let { ShelfArt(packageName, it, heading) }
        return Loaded(art, items.indices.all { items[it]?.program == programs[it] }, partial)
    }

    companion object {
        /** Not in the public SDK's Manifest.permission, but an ordinary runtime permission. */
        const val PERMISSION = "android.permission.READ_TV_LISTINGS"

        private const val TAG = "TopShelf"
        private const val MAX_UP_NEXT = 8
        /** About what fits across the screen twice, as tvOS's rows hold. */
        private const val MAX_ROW = 10
        private const val MAX_CONTINUING = 12
        private const val CACHE_MS = 15 * 60_000L
        private const val RETRY_MS = 30_000L
    }
}
