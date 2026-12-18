package app.lumen.core.apps

import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.flow.StateFlow

/** Never serve a cached row of recommendations to someone who has just switched them off. */
data class ShelfKey(val packageName: String, val upNextOnly: Boolean = false)

/**
 * What apps publish to the TV provider, as the home screen reads it: each app's row of programs and
 * Continue Watching across them, with word of when either changes. [TopShelfRepository] reads the real
 * provider; whatever decides when to read needs only this, so it can be tried against a stand-in.
 */
interface ProgramSource {
    /** Includes the focused app. Read-ahead must fit in the remaining slots. */
    val shelfLimit: Int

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

    /** The row last read for [key], without reading anything, or null. */
    fun peek(key: ShelfKey): ShelfArt?

    /** [key]'s row: as last read while that still stands, otherwise read again. */
    suspend fun load(key: ShelfKey): ShelfArt?

    /** [key]'s row, read again whatever was read before. */
    suspend fun refresh(key: ShelfKey): ShelfArt?

    /** True when the last read of [key] came up short, so another try is worthwhile. */
    fun isIncomplete(key: ShelfKey): Boolean

    /** Everything is read again the next time it's asked for. */
    fun expireAll()

    /** Most recent first across [packageNames], reusing unchanged tiles from [previous]. */
    suspend fun continueWatching(packageNames: List<String>, previous: List<UpNextItem>): List<UpNextItem>

    /** Hides [item] from subsequent reads and announces the change. */
    fun removeProgram(item: UpNextItem)
}

/**
 * What an app shows above the top row, as a Top Shelf's row of tiles does on tvOS: what the user is in
 * the middle of in it, then what it recommends.
 */
class ShelfArt(
    val key: ShelfKey,
    val recommendations: List<UpNextItem>,
    /** "Up Next" when the row starts with what the user is watching, else "Recommended". */
    val heading: String,
) {
    val packageName get() = key.packageName
}

/** A program shown as a tile, in Continue Watching or in an app's recommendations. */
class UpNextItem(
    val packageName: String,
    val title: String,
    /**
     * Tile art with the progress bar drawn in: 16:9, sized for the row it's shown in. Kept on the graphics
     * chip where it can be, so its pixels may be unreadable.
     */
    val thumbnail: Bitmap,
    /** Only the top shelf lights the stage. Continue Watching needs no second copy. */
    val glow: Bitmap?,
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
    /** The inputs baked into the two bitmaps. Other changes can reuse the pixels. */
    internal val art: List<Uri>,
    internal val progress: Float?,
) {
    /**
     * Which program this is, staying the same as the user watches it, so a row can follow it as it moves.
     * No two in a row share one.
     */
    val id: String = programKey(packageName, title)
}
