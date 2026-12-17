package app.lumen.core.apps

import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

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
class TopShelfRepository(
    context: Context,
    /** Lives as long as this does: it keeps the programs the user removed saved. */
    scope: CoroutineScope,
    removals: RemovedProgramsStore,
) : ProgramSource {

    private val context = context.applicationContext
    private val cache = ConcurrentHashMap<String, Entry>()
    // Few at a time, so a row being read doesn't compete with the animation on screen for this device's four cores.
    private val downloading = Dispatchers.IO.limitedParallelism(MAX_DOWNLOADS)
    private val decoding = Dispatchers.Default.limitedParallelism(MAX_DECODES)
    /** Replaced whole, by [continueWatching], which runs one at a time, and by [removeProgram]. */
    @Volatile
    private var continuing: List<UpNextItem> = emptyList()
    private var continuingSignature: String? = null

    /** Programs the user removed. See [removeProgram]. */
    private val removed = RemovedPrograms(removals, scope)

    private val watchNextChanged = MutableStateFlow(0)
    private val anythingChanged = MutableStateFlow(0)
    /** Every change the provider has told of, so a read can tell whether one came while it was under way. */
    private val changeCount = AtomicInteger()

    /**
     * Goes up each time the TV provider says an app changed its Watch Next, which is all Continue Watching
     * shows. Read again when this moves, rather than on a timer or just in case.
     */
    override val watchNextChanges: StateFlow<Int> = watchNextChanged.asStateFlow()

    /** Goes up each time an app changes anything it publishes, Watch Next or preview channels: what an app's own row shows. */
    override val programChanges: StateFlow<Int> = anythingChanged.asStateFlow()

    /**
     * Whether [watchNextChanges] and [programChanges] can be relied on alone. True from the first time the
     * provider is heard from, which shows its word reaches this app. Until then, rows are also read on
     * coming back from an app, as they always were.
     */
    @Volatile
    override var trustsChanges: Boolean = false
        private set

    /**
     * Told by the provider whenever an app adds, changes or removes a program, on one of the provider's
     * threads. It only counts and marks what's cached out of date: reading waits until the home screen
     * is in front and wants it, so an app busy writing while the user watches something costs nothing.
     */
    private inner class Changes(private val watchNext: Boolean) : ContentObserver(null) {
        override fun onChange(selfChange: Boolean) {
            trustsChanges = true
            // Counted before anything is expired, which [refresh] relies on to catch a change that lands mid-read.
            changeCount.incrementAndGet()
            expireAll()
            announce(watchNext)
        }
    }

    /** Tells whoever reads rows that something changed, so they read again. */
    private fun announce(watchNext: Boolean) {
        if (watchNext) watchNextChanged.update { it + 1 }
        anythingChanged.update { it + 1 }
    }

    init {
        // Kept for the life of the process: until the provider has something to say, it costs nothing.
        runCatching {
            context.contentResolver.registerContentObserver(ProgramTable.WatchNext.uri, true, Changes(watchNext = true))
            context.contentResolver.registerContentObserver(ProgramTable.Preview.uri, true, Changes(watchNext = false))
        }.onFailure { Log.w(TAG, "The TV provider won't say when programs change; rows are read on coming back instead", it) }
    }

    /** [source] says what the app published for this, so a reread that finds the same can stop there. */
    private class Entry(val art: ShelfArt?, val staleAt: Long, val complete: Boolean, val source: String?)

    /** What a read found, and whether everything it asked for arrived. */
    private class Loaded(val art: ShelfArt?, val complete: Boolean, val source: String)

    override val hasPermission: Boolean
        get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** The cached art for [packageName] without loading anything, or null. Safe on the main thread. */
    override fun peek(packageName: String): ShelfArt? = cache[packageName]?.art

    override suspend fun load(packageName: String): ShelfArt? {
        cache[packageName]?.takeIf { SystemClock.elapsedRealtime() < it.staleAt }?.let { return it.art }
        return refresh(packageName)
    }

    /** Reads [packageName]'s art again whatever the cache says. Hands back what was already there if nothing changed, or if the read failed. */
    override suspend fun refresh(packageName: String): ShelfArt? {
        if (!hasPermission) return null
        removed.awaitRead()
        return withContext(Dispatchers.IO) {
            val readFrom = changeCount.get()
            val loaded = try {
                query(packageName)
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
            cache[packageName] = Entry(art, staleAt, complete, loaded?.source)
            // An app may have published something while this was being read, which could be missing from
            // it. That change's expiry may have come before the line above and been overwritten by it, so
            // it's done again here. Checked after writing, as the change is counted before it expires
            // anything: either the expiry comes after the write, or the count shows here.
            if (changeCount.get() != readFrom) expire(packageName)
            art
        }
    }

    /** True when the last read of [packageName] came up short, so another try is worthwhile. */
    override fun isIncomplete(packageName: String): Boolean = cache[packageName]?.complete == false

    /** Everything is reread the next time it's asked for, while still showing what's known until then. */
    override fun expireAll() {
        cache.replaceAll { _, entry -> Entry(entry.art, 0L, entry.complete, entry.source) }
    }

    /** [packageName]'s row is reread the next time it's asked for, still showing until then. */
    private fun expire(packageName: String) {
        cache.computeIfPresent(packageName) { _, entry -> Entry(entry.art, 0L, entry.complete, entry.source) }
    }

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
    override suspend fun continueWatching(packageNames: List<String>): List<UpNextItem> {
        if (!hasPermission) return emptyList()
        removed.awaitRead()
        return withContext(Dispatchers.IO) {
            val programs = packageNames.flatMap { packageName ->
                val watchNext = runCatching { watchNext(packageName) }.getOrDefault(emptyList())
                if (watchNext.isNotEmpty()) Log.d(TAG, "$packageName Watch Next types: ${watchNext.map { it.watchNextType }}")
                watchNext.map { packageName to it }
            }.let { pickContinuing(it, MAX_CONTINUING) }
            val signature = programs.joinToString("|") { (packageName, it) -> "$packageName${it.title}${it.detail}${it.badge}${it.progress}${it.intentUri}" }
            if (signature == continuingSignature) return@withContext continuing
            coroutineScope {
                val known = continuing.associateBy { it.key }
                val items = programs.map { (packageName, program) ->
                    async {
                        known[program.key] ?: run {
                            val bytes = withContext(downloading) { download(program.art.first()) } ?: return@async null
                            withContext(decoding) { programTile(packageName, program, bytes) }
                        }
                    }
                }.awaitAll().filterNotNull()
                // A download that failed gets another try next time, with the fuller row staying up until then.
                if (items.size < continuing.size && items.size < programs.size) return@coroutineScope continuing
                if (items.size == programs.size) continuingSignature = signature
                continuing = items
                items
            }
        }
    }

    /**
     * Hides [item] from Continue Watching, the stage and full screen. Apps' own lists can't be changed
     * from here, so it comes back only once where the user is in it changes, meaning they've watched
     * it, or once a new episode is out. Returns what's left of Continue Watching at once; anything that
     * reads rows hears of it as of any other change, and reads its app's row and Continue Watching again.
     */
    override fun removeProgram(item: UpNextItem): List<UpNextItem> {
        removed.add(item.packageName, item.title, item.place)
        // Counted like a change from the provider, so a read already under way can't put it back.
        changeCount.incrementAndGet()
        expire(item.packageName)
        continuing = continuing.filterNot { it.packageName == item.packageName && it.title == item.title }
        announce(watchNext = true)
        return continuing
    }

    /** Whether a read that came up short lost something, rather than the app having dropped it. */
    private fun ShelfArt?.isWorseThan(previous: ShelfArt): Boolean =
        this == null || recommendations.size < previous.recommendations.size

    private suspend fun query(packageName: String): Loaded = coroutineScope {
        val watchNext = watchNext(packageName)
        val preview = context.contentResolver.readPrograms(ProgramTable.Preview, packageName, MAX_ROW)
        Log.d(TAG, "$packageName publishes ${watchNext.size} Watch Next and ${preview.size} preview programs")
        // A program's poster and thumbnail can be the same image, so each is fetched once.
        val downloads = HashMap<Uri, Deferred<ByteArray?>>()
        fun fetch(uri: Uri) = downloads.getOrPut(uri) {
            async(downloading) { download(uri) }
        }
        // What the user is in the middle of first, as tvOS's Up Next does, then what the app suggests.
        val programs = (watchNext + preview).distinctBy { it.title }.take(MAX_ROW)
        val source = programs.joinToString("\n") { it.key }
        // Nothing has changed since last time, so there's nothing to fetch.
        val previous = cache[packageName]
        if (previous?.complete == true && previous.source == source) return@coroutineScope Loaded(previous.art, true, source)
        val known = previous?.art?.recommendations.orEmpty().associateBy { it.key }
        // Only what's new is fetched: usually just the program the user was watching.
        val art = programs.map { program -> if (program.key in known) emptyList() else program.art.map(::fetch) }
        val recommendations = programs.indices.map { i ->
            async {
                known[programs[i].key] ?: run {
                    // The sharper of its poster and thumbnail, as the tile is large.
                    val bytes = art[i].awaitAll().filterNotNull().maxByOrNull { landscapeWidth(it) ?: 0 }
                    bytes?.let { withContext(decoding) { programTile(packageName, programs[i], it, large = true) } }
                }
            }
        }.awaitAll().filterNotNull()
        // A program's other picture can stand in for one that won't load, so that alone isn't worth another try.
        val complete = programs.indices.all { i -> programs[i].key in known || art[i].any { it.await() != null } }
        val signature = recommendations.joinToString("\n") { it.key }
        val heading = if (watchNext.any { program -> recommendations.any { it.title == program.title } }) "Up Next" else "Recommended"
        Loaded(recommendations.takeIf { it.isNotEmpty() }?.let { ShelfArt(packageName, it, heading, signature) }, complete, source)
    }

    /** Up to [MAX_UP_NEXT] of what the user is in the middle of in [packageName], leaving out what they removed. */
    private fun watchNext(packageName: String): List<Program> =
        context.contentResolver.readPrograms(ProgramTable.WatchNext, packageName, MAX_UP_NEXT) { title, place ->
            removed.hides(packageName, title, place)
        }

    /** The art at [uri], or null if it can't be had. */
    private fun download(uri: Uri): ByteArray? =
        runCatching { context.contentResolver.openArt(uri).use(InputStream::readBytes) }.getOrNull()

    companion object {
        /** Not in the public SDK's Manifest.permission, but an ordinary runtime permission. */
        const val PERMISSION = "android.permission.READ_TV_LISTINGS"

        private const val TAG = "TopShelf"
        private const val MAX_UP_NEXT = 8
        /** About what fits across the screen twice, as tvOS's rows hold. */
        private const val MAX_ROW = 10
        private const val MAX_DOWNLOADS = 4
        private const val MAX_DECODES = 2
        private const val MAX_CONTINUING = 12
        private const val CACHE_MS = 15 * 60_000L
        private const val RETRY_MS = 30_000L
    }
}
