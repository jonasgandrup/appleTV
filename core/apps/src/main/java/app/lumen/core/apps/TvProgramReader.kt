package app.lumen.core.apps

import android.content.ContentResolver
import android.database.Cursor
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri

/** TV provider access only. All queries run on the repository's IO dispatcher. */
internal class TvProgramReader(private val resolver: ContentResolver) {
    fun watchNext(packageName: String, limit: Int, removedPrograms: Map<String, String>): List<Program> =
        rows(WATCH_NEXT_URI, packageName, LAST_ENGAGEMENT, removedPrograms)
            ?.map { it.second }?.sortedByDescending { it.rank }?.take(limit) ?: error("TV provider returned no cursor")

    fun previews(packageName: String, limit: Int): List<Program> =
        rows(PREVIEW_URI, packageName, WEIGHT, emptyMap())
            ?.map { it.second }?.sortedByDescending { it.rank }?.take(limit) ?: error("TV provider returned no cursor")

    fun continuing(
        packages: List<String>,
        limit: Int,
        removed: Map<String, String>,
        onFailure: (String) -> List<Program>,
    ): List<Pair<String, Program>> =
        continuingPrograms(packages, limit,
            readAll = { rows(WATCH_NEXT_URI, null, LAST_ENGAGEMENT, removed, packages.toHashSet()) },
            onFailure = onFailure,
            readPackage = { watchNext(it, limit, removed) },
        )

    /** A null package requests all visible providers in one cursor. */
    private fun rows(
        base: Uri,
        packageName: String?,
        rankColumn: String,
        removedPrograms: Map<String, String>,
        allowed: Set<String>? = null,
    ): List<Pair<String, Program>>? {
        val uri = if (packageName == null) base else base.buildUpon().appendQueryParameter("package", packageName).build()
        val isWatchNext = base == WATCH_NEXT_URI
        val projection = arrayOf(
            TITLE, POSTER_URI, POSTER_ASPECT, THUMBNAIL_URI, THUMBNAIL_ASPECT, INTENT_URI, POSITION, DURATION,
            SEASON, EPISODE, rankColumn,
        ) + (if (isWatchNext) arrayOf(WATCH_NEXT_TYPE) else emptyArray()) +
            (if (packageName == null) arrayOf(PACKAGE) else emptyArray())
        // Some TV providers reject optional columns. Retain the original query on those devices.
        val extended = if (isWatchNext) try {
            resolver.query(uri, projection + arrayOf(EPISODE_TITLE, CONTENT_ID), null, null, null)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: android.database.sqlite.SQLiteException) {
            null
        } else null
        val cursor = extended ?: resolver.query(uri, projection, null, null, null) ?: return null
        val rows = cursor.use { c ->
            val ownerColumn = if (packageName == null) c.getColumnIndexOrThrow(PACKAGE) else -1
            buildList {
                while (c.moveToNext()) {
                    val owner = packageName ?: c.getString(ownerColumn) ?: return null
                    if (allowed != null && owner !in allowed) continue
                    val art = landscapeArt(c)
                    if (art.isEmpty()) continue
                    val position = c.longOrZero(POSITION)
                    val duration = c.longOrZero(DURATION)
                    val progress = if (position > 0 && duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else null
                    val title = c.stringOrNull(TITLE)?.takeIf(String::isNotBlank) ?: continue
                    val season = c.stringOrNull(SEASON)
                    val number = c.stringOrNull(EPISODE)
                    val name = c.stringOrNull(EPISODE_TITLE)?.takeUnless { it.trim().equals(title.trim(), ignoreCase = true) }
                    val episode = episodeLabel(season, number, name)
                    val type = if (isWatchNext) c.getColumnIndex(WATCH_NEXT_TYPE).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getInt) else null
                    // An episode not yet started has no progress to show, so it says why it's here instead.
                    val status = when (type) {
                        WatchNextPrograms.WATCH_NEXT_TYPE_NEW -> NEW_EPISODE
                        WatchNextPrograms.WATCH_NEXT_TYPE_NEXT -> NEXT_EPISODE
                        else -> null
                    }?.takeIf { position <= 0 }
                    // Only a new episode is worth calling out before focus arrives; the next one is just the show going on.
                    val badge = status.takeIf { it == NEW_EPISODE }
                    // How much is left once started, or how long it is before then.
                    val time = timeLeft(position, duration) ?: duration.takeIf { position <= 0 }?.let(::lengthLabel)
                    // Kept short enough to fit under a tile after the app's name, so an episode's status leaves out its length.
                    val detail = (if (status != null) listOfNotNull(status, episode) else listOfNotNull(episode, time)).joinToString(" · ").ifEmpty { null }
                    val removed = removedPrograms[programKey(owner, title)]
                    val place = if (removed != null && removed == legacyPlace(season, number, position)) removed else "$episode@$position"
                    add(owner to Program(
                        title, art, c.longOrZero(rankColumn), c.stringOrNull(INTENT_URI)?.takeIf(String::isNotBlank),
                        progress, detail, badge, type, place, c.stringOrNull(CONTENT_ID)?.takeIf(String::isNotBlank),
                        episode.takeUnless { number.isNullOrBlank() && name.isNullOrBlank() },
                    ))
                }
            }
        }
        return if (isWatchNext) uniquePrograms(rows, removedPrograms) else rows
    }

    /** The poster and thumbnail, each if it's landscape. Portrait art would be cropped to a sliver in a wide tile. */
    private fun landscapeArt(c: Cursor): List<Uri> {
        fun art(uriColumn: String, aspectColumn: String): Uri? {
            val uri = c.stringOrNull(uriColumn)?.takeIf { it.isNotBlank() } ?: return null
            val aspect = c.getColumnIndex(aspectColumn).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getInt)
            return Uri.parse(uri).takeIf { aspect == null || aspect in LANDSCAPE_ASPECTS }
        }
        return listOfNotNull(art(POSTER_URI, POSTER_ASPECT), art(THUMBNAIL_URI, THUMBNAIL_ASPECT)).distinct()
    }

    private fun Cursor.stringOrNull(column: String): String? =
        getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getString)

    private fun Cursor.longOrZero(column: String): Long =
        getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }?.let(::getLong) ?: 0L

    private companion object {
        private const val NEW_EPISODE = "New Episode"
        private const val NEXT_EPISODE = "Next Episode"
        private val WATCH_NEXT_URI = WatchNextPrograms.CONTENT_URI
        private val PREVIEW_URI = PreviewPrograms.CONTENT_URI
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
        private const val EPISODE_TITLE = PreviewPrograms.COLUMN_EPISODE_TITLE
        private const val CONTENT_ID = PreviewPrograms.COLUMN_CONTENT_ID
        private const val LAST_ENGAGEMENT = WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS
        private const val PACKAGE = WatchNextPrograms.COLUMN_PACKAGE_NAME
        private const val WATCH_NEXT_TYPE = WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE
        private const val WEIGHT = PreviewPrograms.COLUMN_WEIGHT
        /** 16:9, 3:2 and 4:3. Square and portrait art would be cropped to a sliver. */
        private val LANDSCAPE_ASPECTS = setOf(
            PreviewPrograms.ASPECT_RATIO_16_9,
            PreviewPrograms.ASPECT_RATIO_3_2,
            PreviewPrograms.ASPECT_RATIO_4_3,
        )
    }
}
