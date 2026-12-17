package app.lumen.core.apps

import kotlinx.coroutines.flow.StateFlow

/**
 * What apps publish to the TV provider, as the home screen reads it: each app's row of programs and
 * Continue Watching across them, with word of when either changes. [TopShelfRepository] reads the real
 * provider; whatever decides when to read needs only this, so it can be tried against a stand-in.
 */
interface ProgramSource {
    /** Whether programs can be read at all; a read without this found nothing and should be done again. */
    val hasPermission: Boolean

    /**
     * Whether [watchNextChanges] and [programChanges] can be relied on alone. Until then, rows are also
     * read on coming back from an app, in case the provider never says.
     */
    val trustsChanges: Boolean

    /** Goes up each time an app changes its Watch Next, which is all Continue Watching shows. */
    val watchNextChanges: StateFlow<Int>

    /** Goes up each time an app changes anything it publishes: what an app's own row shows. */
    val programChanges: StateFlow<Int>

    /** The row last read for [packageName], without reading anything, or null. */
    fun peek(packageName: String): ShelfArt?

    /** [packageName]'s row: as last read while that still stands, otherwise read again. */
    suspend fun load(packageName: String): ShelfArt?

    /** [packageName]'s row, read again whatever was read before. */
    suspend fun refresh(packageName: String): ShelfArt?

    /** True when the last read of [packageName] came up short, so another try is worthwhile. */
    fun isIncomplete(packageName: String): Boolean

    /** Everything is read again the next time it's asked for. */
    fun expireAll()

    /** What the user is in the middle of across [packageNames], most recent first. */
    suspend fun continueWatching(packageNames: List<String>): List<UpNextItem>

    /** Hides [item] from Continue Watching and its app's row; returns what's left of Continue Watching. */
    fun removeProgram(item: UpNextItem): List<UpNextItem>
}
