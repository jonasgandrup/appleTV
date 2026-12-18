package app.lumen.core.system

import android.graphics.Bitmap
import android.media.MediaMetadata

/** One validated snapshot per metadata callback. A title can arrive after playback starts. */
internal class MediaDetails(val title: String, val artist: String?, val art: Bitmap?, val durationMs: Long)

internal fun MediaMetadata.details(): MediaDetails? {
    fun text(key: String) = runCatching { getText(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() } }.getOrNull()
    fun image(key: String) = runCatching { getBitmap(key)?.takeUnless { it.isRecycled } }.getOrNull()
    val title = text(MediaMetadata.METADATA_KEY_TITLE)
        ?: text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        ?: return null
    val artist = text(MediaMetadata.METADATA_KEY_ARTIST)
        ?: text(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        ?: text(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        ?: text(MediaMetadata.METADATA_KEY_ALBUM)
    val cover = image(MediaMetadata.METADATA_KEY_ALBUM_ART)
        ?: image(MediaMetadata.METADATA_KEY_ART)
        ?: image(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
    val duration = runCatching { getLong(MediaMetadata.METADATA_KEY_DURATION) }.getOrDefault(0L)
    return MediaDetails(title, artist, cover, duration.coerceAtLeast(0L))
}
