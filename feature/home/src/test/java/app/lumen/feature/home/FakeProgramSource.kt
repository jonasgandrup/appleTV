package app.lumen.feature.home

import android.graphics.Bitmap
import app.lumen.core.apps.ProgramSource
import app.lumen.core.apps.ShelfArt
import app.lumen.core.apps.ShelfKey
import app.lumen.core.apps.UpNextItem
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A TV provider whose rows are made up on the spot, keeping count of every read, so tests can see when
 * the home screen reads and when it doesn't.
 */
internal class FakeProgramSource : ProgramSource {
    override var shelfLimit = 6
    override var hasPermission = true
    var trustsChanges = true
    override fun trustsChanges(upNextOnly: Boolean) = trustsChanges
    override val watchNextChanges = MutableStateFlow(0)
    override val programChanges = MutableStateFlow(0)

    /** Every row read from the provider, by app, in order. Rows served from what's known aren't counted. */
    val reads = mutableListOf<String>()
    var continueWatchingReads = 0
    var expiredAll = 0

    /** Apps whose rows come up short, as when a picture won't download. */
    val incomplete = mutableSetOf<String>()

    /** Runs during each read of a row, as an app could publish while it's being read. */
    var duringRead: (String) -> Unit = {}

    private val known = mutableMapOf<ShelfKey, ShelfArt>()
    private val stale = mutableSetOf<ShelfKey>()

    /** Makes [packageName]'s row known, as if read earlier; [fresh] says whether it still stands. */
    fun know(packageName: String, heading: String, fresh: Boolean = true) {
        val key = ShelfKey(packageName)
        known[key] = art(key, heading)
        if (fresh) stale -= key else stale += key
    }

    override fun peek(key: ShelfKey): ShelfArt? = known[key]

    override suspend fun load(key: ShelfKey): ShelfArt? =
        known[key]?.takeIf { key !in stale } ?: refresh(key)

    override suspend fun refresh(key: ShelfKey): ShelfArt {
        val packageName = key.packageName
        reads += packageName
        duringRead(packageName)
        stale -= key
        return art(key, "read ${reads.size}").also { known[key] = it }
    }

    override fun isIncomplete(key: ShelfKey) = key.packageName in incomplete

    override fun expireAll() {
        expiredAll++
        stale += known.keys
    }

    /** What Continue Watching holds, across every app. */
    var watching = emptyList<UpNextItem>()
    var duringContinueWatchingRead: () -> Unit = {}

    override suspend fun continueWatching(packageNames: List<String>, previous: List<UpNextItem>): List<UpNextItem> {
        continueWatchingReads++
        val result = watching.filter { it.packageName in packageNames }
        duringContinueWatchingRead()
        return result
    }

    override fun removeProgram(item: UpNextItem) {
        watching = watching.filterNot { it.id == item.id }
        watchNextChanges.value++
        programChanges.value++
    }

    private fun art(key: ShelfKey, heading: String) = ShelfArt(key, emptyList(), heading)
}

/** A program in [packageName] called [title], with blank art. */
internal fun program(packageName: String, title: String, progress: Float? = null): UpNextItem {
    val art = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888)
    return UpNextItem(packageName, title, art, art, detail = null, badge = null, intentUri = null, place = "", art = emptyList(), progress = progress)
}
