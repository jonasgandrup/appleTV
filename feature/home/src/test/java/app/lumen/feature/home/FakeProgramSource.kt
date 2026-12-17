package app.lumen.feature.home

import app.lumen.core.apps.ProgramSource
import app.lumen.core.apps.ShelfArt
import app.lumen.core.apps.UpNextItem
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A TV provider whose rows are made up on the spot, keeping count of every read, so tests can see when
 * the home screen reads and when it doesn't.
 */
internal class FakeProgramSource : ProgramSource {
    override var hasPermission = true
    override var trustsChanges = true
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

    private val known = mutableMapOf<String, ShelfArt>()
    private val stale = mutableSetOf<String>()

    /** Makes [packageName]'s row known, as if read earlier; [fresh] says whether it still stands. */
    fun know(packageName: String, heading: String, fresh: Boolean = true) {
        known[packageName] = art(packageName, heading)
        if (fresh) stale -= packageName else stale += packageName
    }

    override fun peek(packageName: String): ShelfArt? = known[packageName]

    override suspend fun load(packageName: String): ShelfArt? =
        known[packageName]?.takeIf { packageName !in stale } ?: refresh(packageName)

    override suspend fun refresh(packageName: String): ShelfArt {
        reads += packageName
        duringRead(packageName)
        stale -= packageName
        return art(packageName, "read ${reads.size}").also { known[packageName] = it }
    }

    override fun isIncomplete(packageName: String) = packageName in incomplete

    override fun expireAll() {
        expiredAll++
        stale += known.keys
    }

    override suspend fun continueWatching(packageNames: List<String>): List<UpNextItem> {
        continueWatchingReads++
        return emptyList()
    }

    override fun removeProgram(item: UpNextItem): List<UpNextItem> = emptyList()

    private fun art(packageName: String, heading: String) = ShelfArt(packageName, emptyList(), heading, heading)
}
