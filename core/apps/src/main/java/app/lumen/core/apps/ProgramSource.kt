package app.lumen.core.apps

import android.graphics.Bitmap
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
) {
    /**
     * Which program this is, staying the same as the user watches it, so a row can follow it as it moves.
     * No two in a row share one.
     */
    val id: String get() = programKey(packageName, title)
}
