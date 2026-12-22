package app.lumen.core.apps

import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Metadata can change every time playback pauses. The poster and its glow rarely do. */
class UpNextItem internal constructor(
    val packageName: String,
    internal val program: Program,
    val thumbnail: Bitmap,
    /** Only the Top Shelf lights the stage. */
    val glow: Bitmap?,
) {
    val title get() = program.title
    val detail get() = program.detail
    val badge get() = program.badge
    val progress get() = program.progress
    val intentUri get() = program.intentUri
    internal val place get() = program.place
}

/** Each caller supplies a single row, so cached bitmaps always have the requested size. */
internal class ProgramArtwork(private val source: ArtworkSource, budget: ArtworkBudget) {
    private val downloading = Dispatchers.IO.limitedParallelism(budget.loadSlots)
    private val pipeline = ArtworkPipeline(budget.loadSlots, downloading)
    private val decoding = Dispatchers.Default.limitedParallelism(budget.decodeSlots)

    suspend fun load(
        programs: List<Pair<String, Program>>,
        previous: List<UpNextItem>,
        large: Boolean,
    ): List<UpNextItem?> = programRow(
        programs,
        previous.map { it.packageName to it.program },
        reuse = { index, program ->
            val old = previous[index]
            if (old.program == program) old else UpNextItem(old.packageName, program, old.thumbnail, old.glow)
        },
    ) { missing ->
        val images = loadDistinctArtwork(missing.map { it.second.art }) { candidates ->
            loadPosters(candidates, large)
        }
        missing.mapIndexed { index, (pkg, program) ->
            images[index]?.let { UpNextItem(pkg, program, it.thumbnail, it.glow) }
        }
    }

    private suspend fun loadPosters(candidates: List<List<Uri>>, large: Boolean): List<Poster?> {
        val requests = if (large) candidates else candidates.map { it.take(1) }
        return pipeline.load(requests, source::read) { index, images ->
            val poster = if (images.isEmpty()) null else withContext(decoding) {
                decodePoster(images, large)
            }
            // Continue Watching usually needs only the poster. Try the thumbnail
            // inside the same pipeline slot if that poster was unavailable or invalid.
            if (poster != null || large) return@load poster
            val uri = candidates[index].getOrNull(1) ?: return@load null
            val bytes = withContext(downloading) { source.read(uri) } ?: return@load null
            withContext(decoding) { decodePoster(listOf(bytes), large = false) }
        }
    }
}

internal class Poster(val thumbnail: Bitmap, val glow: Bitmap?)

internal fun decodePoster(images: List<ByteArray>, large: Boolean): Poster? {
    val thumbnail = if (large) {
        decodeArt(images, 782, 440, upscale = false, minWidth = 200)
    } else {
        decodeArt(images, 448, 252, upscale = true, minWidth = 200)
    } ?: return null
    // Continue Watching displays the thumbnail alone. Only shelf items need
    // a software copy for the backdrop. Scaling can return its input.
    val glow = if (large) Bitmap.createScaledBitmap(thumbnail, 192, 108, true) else null
    val hardware = runCatching { thumbnail.copy(Bitmap.Config.HARDWARE, false) }.getOrNull()
    if (hardware != null && glow !== thumbnail) thumbnail.recycle()
    return Poster(hardware ?: thumbnail, glow)
}
