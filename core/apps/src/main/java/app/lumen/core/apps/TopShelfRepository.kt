package app.lumen.core.apps

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.InputStream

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
    override val shelfLimit: Int = context.getSystemService(ActivityManager::class.java)?.let { manager ->
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        shelfCapacity(manager.isLowRamDevice, manager.memoryClass, memory.totalMem)
    } ?: 2
    private val cache = ShelfCache(shelfLimit)
    private val tiles = ProgramTileLoader(::download)

    /** Programs the user removed. See [removeProgram]. */
    private val removed = RemovedPrograms(removals, scope)

    private val watchNextChanged = MutableStateFlow(0)
    private val anythingChanged = MutableStateFlow(0)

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
            cache.expireAll(includeUpNextOnly = watchNext)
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

    override val hasPermission: Boolean
        get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** The cached art for [key] without loading anything, or null. Safe on the main thread. */
    override fun peek(key: ShelfKey): ShelfArt? = cache.peek(key)

    override suspend fun load(key: ShelfKey): ShelfArt? = readRow(key, force = false)

    override suspend fun refresh(key: ShelfKey): ShelfArt? = readRow(key, force = true)

    private suspend fun readRow(key: ShelfKey, force: Boolean): ShelfArt? =
        cache.read(key, force, trustsChanges) { previous ->
            if (!hasPermission) return@read null
            removed.awaitRead()
            try {
                withContext(Dispatchers.IO) { query(key, previous) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "No shelf art for $key", e)
                ShelfRead(previous, complete = false)
            }
        }

    override fun isIncomplete(key: ShelfKey) = cache.isIncomplete(key)

    override fun expireAll() = cache.expireAll()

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
    override suspend fun continueWatching(packageNames: List<String>, previous: List<UpNextItem>): List<UpNextItem> {
        if (!hasPermission) return emptyList()
        removed.awaitRead()
        return withContext(Dispatchers.IO) {
            val failed = mutableSetOf<String>()
            val found = packageNames.flatMap { app ->
                val programs = try {
                    watchNext(app, continuingOnly = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Cannot read Watch Next for $app", e)
                    failed += app
                    emptyList()
                }
                programs.map { app to it }
            }
            val programs = pickContinuing(found, MAX_CONTINUING)
            val items = tiles.load(programs, previous, large = false).items
            // No new ranking for apps whose query failed. Keep their old tiles after the fresh ones.
            if (failed.isEmpty()) items else (items + previous.filter { it.packageName in failed }).take(MAX_CONTINUING)
        }
    }

    /**
     * Hides [item] from Continue Watching, the stage and full screen. Apps' own lists can't be changed
     * from here, so it comes back only once where the user is in it changes, meaning they've watched
     * it, or once a new episode is out. Both rows hear of it as of any other change.
     */
    override fun removeProgram(item: UpNextItem) {
        removed.add(item.packageName, item.title, item.place)
        cache.expire(item.packageName)
        announce(watchNext = true)
    }

    private suspend fun query(key: ShelfKey, previous: ShelfArt?): ShelfRead {
        val packageName = key.packageName
        val watchNext = watchNext(packageName, continuingOnly = key.upNextOnly)
        val preview = if (key.upNextOnly) emptyList() else {
            context.contentResolver.readPrograms(ProgramTable.Preview, packageName, MAX_ROW)
        }
        val programs = (watchNext + preview).distinctBy { it.title }.take(MAX_ROW)
        val row = tiles.load(programs.map { packageName to it }, previous?.recommendations.orEmpty(), large = true)
        val recommendations = row.items
        val heading = if (watchNext.any { program -> recommendations.any { it.title == program.title } }) "Up Next" else "Recommended"
        val art = when {
            recommendations.isEmpty() -> null
            previous?.heading == heading && previous.recommendations == recommendations -> previous
            else -> ShelfArt(key, recommendations, heading)
        }
        return ShelfRead(art, row.complete)
    }

    /** Up to [MAX_UP_NEXT] of what the user is in the middle of in [packageName], leaving out what they removed. */
    private fun watchNext(packageName: String, continuingOnly: Boolean): List<Program> =
        context.contentResolver.readPrograms(ProgramTable.WatchNext, packageName, MAX_UP_NEXT, continuingOnly) { title, place ->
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
        private const val MAX_CONTINUING = 12
    }
}

/** A full row can hold about 14 MiB of pixels. Budget for physical RAM as well as the app heap. */
internal fun shelfCapacity(lowRam: Boolean, heapMb: Int, totalBytes: Long): Int = when {
    lowRam || heapMb in 1..128 || totalBytes in 1..(1536L shl 20) -> 2
    heapMb in 1..256 || totalBytes in 1..(2048L shl 20) -> 3
    else -> 6
}
