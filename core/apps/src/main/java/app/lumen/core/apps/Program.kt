package app.lumen.core.apps

import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri

internal class Program(
    val title: String?,
    /** Its landscape art, poster first, then thumbnail. Never empty. */
    val art: List<Uri>,
    val rank: Long,
    val intentUri: String?,
    /** 0..1 through the program, or null if it hasn't been started. */
    val progress: Float?,
    val detail: String?,
    val badge: String?,
    /** Why it's in Watch Next; null for a preview program, or when the app didn't say. */
    val watchNextType: Int?,
    val place: String,
) {
    /** Differs whenever anything drawn on this program's tile would. */
    val key = "$title|$detail|$badge|$progress|$intentUri|$art"

    /**
     * Started, the next episode of something that was, or a new episode of a show the user had caught
     * up on. A program with no stated type counts only if it's been started.
     */
    val isContinuing: Boolean
        get() = when (watchNextType) {
            WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE,
            WatchNextPrograms.WATCH_NEXT_TYPE_NEXT,
            WatchNextPrograms.WATCH_NEXT_TYPE_NEW,
            -> true
            null -> progress != null
            else -> false
        }
}

internal fun programKey(packageName: String, title: String?) = "$packageName|$title"

/** "S3, E4" as Apple TV writes it, or whichever half the app gave. Display numbers may be words. */
internal fun episodeLabel(season: String?, episode: String?): String? {
    fun part(prefix: String, value: String?) = value?.trim()?.takeIf(String::isNotEmpty)?.let { if (it.all(Char::isDigit)) "$prefix$it" else it }
    return listOfNotNull(part("S", season), part("E", episode)).joinToString(", ").ifEmpty { null }
}

/** "23 min left", "1 hr 5 min left"; null for a program not started or already finished. */
internal fun timeLeft(position: Long, duration: Long): String? {
    if (position <= 0 || duration <= position) return null
    return "${lengthLabel(duration - position)} left"
}

/** "23 min", "2 hr", "1 hr 5 min"; null when there's no length to tell. */
internal fun lengthLabel(ms: Long): String? {
    if (ms <= 0) return null
    val minutes = 1L + (ms - 1L) / 60_000L
    val hours = minutes / 60
    return when {
        hours == 0L -> "$minutes min"
        minutes % 60 == 0L -> "$hours hr"
        else -> "$hours hr ${minutes % 60} min"
    }
}
