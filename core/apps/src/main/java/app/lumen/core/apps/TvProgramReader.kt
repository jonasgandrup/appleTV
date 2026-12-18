package app.lumen.core.apps

import android.content.ContentResolver
import android.database.Cursor
import android.media.tv.TvContract.PreviewPrograms
import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri

/** TV provider access only. All queries run on the repository's IO dispatcher. */
internal class TvProgramReader(private val resolver: ContentResolver) {
    fun watchNext(packageName: String, limit: Int, removedPrograms: Map<String, String>): List<Program> =
        programs(WATCH_NEXT_URI, packageName, LAST_ENGAGEMENT, limit, removedPrograms)

    fun previews(packageName: String, limit: Int): List<Program> =
        programs(PREVIEW_URI, packageName, WEIGHT, limit, emptyMap())

    /** Up to [limit] programs with landscape art, best first: most recently watched, or highest weighted. */
    private fun programs(
        base: Uri,
        packageName: String,
        rankColumn: String,
        limit: Int,
        removedPrograms: Map<String, String>,
    ): List<Program> {
        // The provider rejects selections from apps without full EPG access; it filters by this parameter instead.
        val uri = base.buildUpon().appendQueryParameter("package", packageName).build()
        val isWatchNext = base == WATCH_NEXT_URI
        val projection = arrayOf(
            TITLE, POSTER_URI, POSTER_ASPECT, THUMBNAIL_URI, THUMBNAIL_ASPECT, INTENT_URI, POSITION, DURATION,
            SEASON, EPISODE, rankColumn,
        ) + if (isWatchNext) arrayOf(WATCH_NEXT_TYPE) else emptyArray()
        val cursor = resolver.query(uri, projection, null, null, null) ?: return emptyList()
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val art = landscapeArt(c)
                    if (art.isEmpty()) continue
                    val position = c.longOrZero(POSITION)
                    val duration = c.longOrZero(DURATION)
                    val progress = if (position > 0 && duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else null
                    val episode = episodeLabel(c.stringOrNull(SEASON), c.stringOrNull(EPISODE))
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
                    val title = c.stringOrNull(TITLE)
                    val place = "$episode@$position"
                    if (isWatchNext && removedPrograms[programKey(packageName, title)] == place) continue
                    add(Program(title, art, c.longOrZero(rankColumn), c.stringOrNull(INTENT_URI), progress, detail, badge, type, place))
                }
            }.sortedByDescending { it.rank }.take(limit)
        }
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
        private const val LAST_ENGAGEMENT = WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS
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
