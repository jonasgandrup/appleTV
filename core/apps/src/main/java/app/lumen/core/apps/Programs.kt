package app.lumen.core.apps

import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri

/*
 * What's decided about the programs apps publish, once they've been read from the TV provider: which make
 * up Continue Watching, which the user removed, and what their tiles say. Kept apart from the reading,
 * so it can be tried out without a TV.
 */

/** A program as read from the TV provider. */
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
    /** Where the user is in it, as [placeOf] gives it. */
    val place: String,
) {
    /** Differs whenever anything drawn on this program's tile would. */
    val key: String get() = "$title|$detail|$badge|$progress|$intentUri|$art"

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

/** Which program this is, for telling programs apart and for remembering ones the user removed. */
internal fun programKey(packageName: String, title: String?) = "$packageName|$title"

/**
 * Continue Watching, from what each app has in Watch Next, by app: what the user is in the middle of,
 * most recently watched first, at most [limit].
 */
internal fun pickContinuing(found: List<Pair<String, Program>>, limit: Int): List<Pair<String, Program>> =
    found.filter { (_, program) -> program.isContinuing }
        .sortedByDescending { (_, program) -> program.rank }
        // An app can list one show twice, as both the episode underway and the next one. Only the most
        // recent stays, as the row tells its tiles apart by app and title.
        .distinctBy { (packageName, program) -> programKey(packageName, program.title) }
        .take(limit)

/**
 * Where the user is in a program: which episode, and how far into it. It moves on once they've watched
 * more, or a new episode is out, which is when a program they removed comes back.
 */
internal fun placeOf(episode: String?, position: Long) = "$episode@$position"

/** Whether a program is one of these the user removed, and they're still where they were in it then. */
internal fun Map<String, String>.hides(packageName: String, title: String?, place: String): Boolean =
    this[programKey(packageName, title)] == place

/** What a program's tile says under its title, and the badge it carries before focus gets to it. */
internal data class Caption(val detail: String?, val badge: String?)

/** [type] is why it's in Watch Next, if it is; [episode] as [episodeLabel] gives it. */
internal fun caption(type: Int?, position: Long, duration: Long, episode: String?): Caption {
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
    return Caption(detail, badge)
}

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
    val minutes = ((ms + 59_999) / 60_000).toInt()
    val hours = minutes / 60
    return when {
        hours == 0 -> "$minutes min"
        minutes % 60 == 0 -> "$hours hr"
        else -> "$hours hr ${minutes % 60} min"
    }
}

private const val NEW_EPISODE = "New Episode"
private const val NEXT_EPISODE = "Next Episode"
