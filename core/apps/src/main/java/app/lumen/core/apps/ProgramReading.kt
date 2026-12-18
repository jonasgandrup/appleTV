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
    val cursor = query(uri, table.projection(), null, null, null) ?: error("No cursor for $table")
    return cursor.use { it.bestPrograms(table, limit, continuingOnly, hidden) }
}

private fun ProgramTable.projection() = arrayOf(
    TITLE, POSTER_URI, POSTER_ASPECT, THUMBNAIL_URI, THUMBNAIL_ASPECT, INTENT_URI, POSITION, DURATION,
    SEASON, EPISODE, rankColumn,
) + if (this == ProgramTable.WatchNext) arrayOf(WATCH_NEXT_TYPE) else emptyArray()

/** One provider round trip for all visible TV apps. Ignore other packages before reading their titles or art. */
internal fun ContentResolver.readContinuing(
    apps: List<String>,
    perApp: Int,
    hidden: (String, String, String) -> Boolean,
): List<Pair<String, Program>> {
    val table = ProgramTable.WatchNext
    val columns = table.projection() + WatchNextPrograms.COLUMN_PACKAGE_NAME
    val cursor = query(table.uri, columns, null, null, null) ?: error("No Watch Next cursor")
    return cursor.use { it.continuingByApp(apps, perApp, hidden) }
}

internal fun Cursor.continuingByApp(
    apps: List<String>,
    perApp: Int,
    hidden: (String, String, String) -> Boolean,
): List<Pair<String, Program>> {
    val owner = getColumnIndexOrThrow(WatchNextPrograms.COLUMN_PACKAGE_NAME)
    if (count == 0 || perApp == 0) return emptyList()
    val rows = apps.associateWith { app ->
        ProgramRow(perApp) { title, place -> hidden(app, title, place) }
    }
    collectPrograms(ProgramTable.WatchNext, perApp, continuingOnly = true) {
        val app = getString(owner)
        // Some TV providers omit ownership. Fall back to package-specific queries on those devices.
        check(!app.isNullOrBlank()) { "Watch Next omitted package name" }
        rows[app]
    }
    // Preserve app order for equal timestamps, even when the provider interleaves their entries.
    return rows.flatMap { (app, row) -> row.best.map { app to it } }
}

/** Keep only the best few rows. Equal ranks stay in provider order, including at the cutoff. */
internal fun Cursor.bestPrograms(
    table: ProgramTable,
    limit: Int,
    continuingOnly: Boolean = false,
    hidden: (String, String) -> Boolean,
): List<Program> {
    if (limit == 0 || count == 0) return emptyList()
    val row = ProgramRow(limit, hidden)
    collectPrograms(table, limit, continuingOnly) { row }
    return row.best
}

private class ProgramRow(limit: Int, val hidden: (String, String) -> Boolean) {
    val best = ArrayList<Program>(limit)
}

/** The common case after a row fills only reads one number per remaining program. */
private inline fun Cursor.collectPrograms(
    table: ProgramTable,
    limit: Int,
    continuingOnly: Boolean,
    destination: () -> ProgramRow?,
) {
    val reader = ProgramCursor(this, table)
    val rankIndex = getColumnIndex(table.rankColumn)
    while (moveToNext()) {
        val row = destination() ?: continue
        val best = row.best
        val rank = if (rankIndex < 0 || isNull(rankIndex)) 0L else getLong(rankIndex)
        if (best.size == limit && rank <= best.last().rank) continue
        val program = reader.read(rank, row.hidden) ?: continue
        if (continuingOnly && !program.isContinuing) continue
        if (best.size == limit) best.removeAt(best.lastIndex)
        val before = best.indexOfFirst { it.rank < rank }
        best.add(if (before < 0) best.size else before, program)
    }
}

/** Resolve column names once per cursor. Some providers omit optional columns. */
private class ProgramCursor(private val cursor: Cursor, table: ProgramTable) {
    private val titleIndex = cursor.getColumnIndex(TITLE)
    private val poster = cursor.getColumnIndex(POSTER_URI)
    private val posterAspect = cursor.getColumnIndex(POSTER_ASPECT)
    private val thumbnail = cursor.getColumnIndex(THUMBNAIL_URI)
    private val thumbnailAspect = cursor.getColumnIndex(THUMBNAIL_ASPECT)
    private val intent = cursor.getColumnIndex(INTENT_URI)
    private val positionIndex = cursor.getColumnIndex(POSITION)
    private val durationIndex = cursor.getColumnIndex(DURATION)
    private val season = cursor.getColumnIndex(SEASON)
    private val episodeIndex = cursor.getColumnIndex(EPISODE)
    private val typeIndex = if (table == ProgramTable.WatchNext) cursor.getColumnIndex(WATCH_NEXT_TYPE) else -1

    fun read(rank: Long, hidden: (String, String) -> Boolean): Program? {
        val title = stringOrNull(titleIndex)?.takeIf(String::isNotBlank) ?: return null
        val cover = landscapeArt(poster, posterAspect)
        val preview = landscapeArt(thumbnail, thumbnailAspect)
        val art = when {
            cover == null -> listOf(preview ?: return null)
            preview == null || preview == cover -> listOf(cover)
            else -> listOf(cover, preview)
        }
        val position = longOrZero(positionIndex)
        val episode = episodeLabel(stringOrNull(season), stringOrNull(episodeIndex))
        val place = placeOf(episode, position)
        if (hidden(title, place)) return null
        val duration = longOrZero(durationIndex)
        val progress = if (position > 0 && duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else null
        val type = intOrNull(typeIndex)
        val caption = caption(type, position, duration, episode)
        return Program(title, art, rank, stringOrNull(intent), progress, caption.detail, caption.badge, type, place)
    }

    private fun landscapeArt(uriColumn: Int, aspectColumn: Int): Uri? {
        val uri = stringOrNull(uriColumn)?.takeIf(String::isNotBlank) ?: return null
        val aspect = intOrNull(aspectColumn)
        return if (aspect == null || aspect in LANDSCAPE_ASPECTS) uri.toUri() else null
    }

    private fun present(index: Int) = index >= 0 && !cursor.isNull(index)
    private fun stringOrNull(index: Int) = if (present(index)) cursor.getString(index) else null
    private fun intOrNull(index: Int) = if (present(index)) cursor.getInt(index) else null
    private fun longOrZero(index: Int) = if (present(index)) cursor.getLong(index) else 0L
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
