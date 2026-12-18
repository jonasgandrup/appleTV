package app.lumen.core.apps

import android.content.ContentResolver
import android.database.Cursor
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri
import androidx.core.net.toUri
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/*
 * Reading what apps publish to the system TV provider, and the art it points to. What's made of it is
 * decided in Programs.kt.
 */

/** The two lists the provider keeps of each app's programs, and what each is ranked by. */
internal enum class ProgramTable(val uri: Uri, val rankColumn: String) {
    /** What the user is in the middle of, most recently watched first. */
    WatchNext(WatchNextPrograms.CONTENT_URI, WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS),

    /** What the app suggests, highest weighted first. */
    Preview(PreviewPrograms.CONTENT_URI, PreviewPrograms.COLUMN_WEIGHT),
}

/**
 * Up to [limit] of [packageName]'s programs in [table] that have landscape art, best first. [hidden] leaves
 * out a program by its title and where the user is in it, before the best are picked.
 */
internal fun ContentResolver.readPrograms(
    table: ProgramTable,
    packageName: String,
    limit: Int,
    continuingOnly: Boolean = false,
    hidden: (title: String, place: String) -> Boolean = { _, _ -> false },
): List<Program> {
    // The provider rejects selections from apps without full EPG access; it filters by this parameter instead.
    val uri = table.uri.buildUpon().appendQueryParameter("package", packageName).build()
    val isWatchNext = table == ProgramTable.WatchNext
    val projection = arrayOf(
        TITLE, POSTER_URI, POSTER_ASPECT, THUMBNAIL_URI, THUMBNAIL_ASPECT, INTENT_URI, POSITION, DURATION,
        SEASON, EPISODE, table.rankColumn,
    ) + if (isWatchNext) arrayOf(WATCH_NEXT_TYPE) else emptyArray()
    val cursor = query(uri, projection, null, null, null) ?: error("No cursor for $table")
    return cursor.use { it.bestPrograms(table, limit, continuingOnly, hidden) }
}

/** Keep only the best few rows. Equal ranks stay in provider order, including at the cutoff. */
internal fun Cursor.bestPrograms(
    table: ProgramTable,
    limit: Int,
    continuingOnly: Boolean = false,
    hidden: (String, String) -> Boolean,
): List<Program> {
    if (limit == 0) return emptyList()
    val best = ArrayList<Program>(limit)
    val rankIndex = getColumnIndex(table.rankColumn)
    while (moveToNext()) {
        val rank = if (rankIndex < 0 || isNull(rankIndex)) 0L else getLong(rankIndex)
        // Once the row fills, most programs need no URI parsing, captions or other column reads.
        if (best.size == limit && rank <= best.last().rank) continue
        val program = readProgram(table, rank, hidden) ?: continue
        if (continuingOnly && !program.isContinuing) continue
        if (best.size == limit) best.removeAt(best.lastIndex)
        val before = best.indexOfFirst { it.rank < rank }
        best.add(if (before < 0) best.size else before, program)
    }
    return best
}

private fun Cursor.readProgram(table: ProgramTable, rank: Long, hidden: (String, String) -> Boolean): Program? {
    val title = stringOrNull(TITLE)?.takeIf(String::isNotBlank) ?: return null
    val art = landscapeArt(this)
    if (art.isEmpty()) return null
    val position = longOrZero(POSITION)
    val episode = episodeLabel(stringOrNull(SEASON), stringOrNull(EPISODE))
    val place = placeOf(episode, position)
    if (hidden(title, place)) return null
    val duration = longOrZero(DURATION)
    val progress = if (position > 0 && duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else null
    val type = if (table == ProgramTable.WatchNext) intOrNull(WATCH_NEXT_TYPE) else null
    val caption = caption(type, position, duration, episode)
    return Program(title, art, rank, stringOrNull(INTENT_URI), progress, caption.detail, caption.badge, type, place)
}

/** The art at [uri], from the web or from the app that published it. */
internal fun ContentResolver.openArt(uri: Uri): InputStream = when (uri.scheme) {
    "http", "https" -> (URL(uri.toString()).openConnection() as HttpURLConnection).run {
        connectTimeout = NETWORK_TIMEOUT_MS
        readTimeout = NETWORK_TIMEOUT_MS
        inputStream.buffered()
    }
    else -> openInputStream(uri) ?: error("Can't open $uri")
}

/** The poster and thumbnail, each if it's landscape. Portrait art would be cropped to a sliver in a wide tile. */
private fun landscapeArt(c: Cursor): List<Uri> {
    fun art(uriColumn: String, aspectColumn: String): Uri? {
        val uri = c.stringOrNull(uriColumn)?.takeIf { it.isNotBlank() } ?: return null
        val aspect = c.intOrNull(aspectColumn)
        return uri.toUri().takeIf { aspect == null || aspect in LANDSCAPE_ASPECTS }
    }
    return listOfNotNull(art(POSTER_URI, POSTER_ASPECT), art(THUMBNAIL_URI, THUMBNAIL_ASPECT)).distinct()
}

private fun Cursor.stringOrNull(column: String): String? =
    getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getString)

private fun Cursor.intOrNull(column: String): Int? =
    getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getInt)

private fun Cursor.longOrZero(column: String): Long =
    getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong) ?: 0L

private const val TITLE = PreviewPrograms.COLUMN_TITLE
private const val POSTER_URI = PreviewPrograms.COLUMN_POSTER_ART_URI
private const val POSTER_ASPECT = PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO
private const val THUMBNAIL_URI = PreviewPrograms.COLUMN_THUMBNAIL_URI
private const val THUMBNAIL_ASPECT = PreviewPrograms.COLUMN_THUMBNAIL_ASPECT_RATIO
private const val INTENT_URI = PreviewPrograms.COLUMN_INTENT_URI
private const val POSITION = PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS
private const val DURATION = PreviewPrograms.COLUMN_DURATION_MILLIS
private const val SEASON = PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER
private const val EPISODE = PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER
private const val WATCH_NEXT_TYPE = WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE

/** 16:9, 3:2 and 4:3. Square and portrait art would be cropped to a sliver. */
private val LANDSCAPE_ASPECTS = setOf(
    PreviewPrograms.ASPECT_RATIO_16_9,
    PreviewPrograms.ASPECT_RATIO_3_2,
    PreviewPrograms.ASPECT_RATIO_4_3,
)

private const val NETWORK_TIMEOUT_MS = 4_000
