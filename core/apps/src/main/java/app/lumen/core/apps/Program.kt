package app.lumen.core.apps

import android.media.tv.TvContract.WatchNextPrograms
import android.net.Uri

internal data class Program(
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
    val contentId: String? = null,
    val episode: String? = null,
) {
    /** Differs whenever anything drawn on this program's tile would. */
    val key = "$title|$detail|$badge|$progress|$intentUri|$art|$place|$contentId"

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

private val seasonNumber = Regex("""(?:s(?:eason)?[. ]*)?0*([0-9]+)""", RegexOption.IGNORE_CASE)
private val episodeNumber = Regex("""(?:e(?:p(?:isode)?)?[. ]*)?0*([0-9]+)""", RegexOption.IGNORE_CASE)

/** Keep specials and localized descriptions intact. Use a named episode when no number is given. */
internal fun episodeLabel(season: String?, episode: String?, name: String? = null): String? {
    fun part(prefix: String, number: Regex, value: String?) = value?.trim()?.takeIf(String::isNotEmpty)?.let {
        number.matchEntire(it)?.let { match -> prefix + match.groupValues[1] } ?: it
    }
    val s = part("S", seasonNumber, season)
    val e = part("E", episodeNumber, episode) ?: name?.trim()?.takeIf(String::isNotEmpty)
    return listOfNotNull(s, e).distinct().joinToString(", ").ifEmpty { null }
}

/** Keep matching removals written by versions that used the raw display numbers. */
internal fun legacyPlace(season: String?, episode: String?, position: Long): String {
    fun part(prefix: String, value: String?) = value?.trim()?.takeIf(String::isNotEmpty)?.let {
        if (it.all(Char::isDigit)) "$prefix$it" else it
    }
    val label = listOfNotNull(part("S", season), part("E", episode)).joinToString(", ").ifEmpty { null }
    return "$label@$position"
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
