package app.lumen.core.apps

import android.net.Uri
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

internal class LoadedTiles(val items: List<UpNextItem>, val complete: Boolean)

/** Loads either size of program row. Only tiles from the same row (and thus the same size) are reused. */
internal class ProgramTileLoader(
    private val download: (Uri) -> ByteArray?,
    private val render: (String, Program, ByteArray, Boolean) -> UpNextItem? = ::programTile,
) {
    // Shared by both rows, so loading ahead doesn't compete with the animation for all four cores.
    private val downloading = Dispatchers.IO.limitedParallelism(4)
    private val decoding = Dispatchers.Default.limitedParallelism(2)

    suspend fun load(
        programs: List<Pair<String, Program>>,
        previous: List<UpNextItem>,
        large: Boolean,
    ): LoadedTiles {
        // A notification can concern another app. Skip the lookup and all work for an unchanged row.
        val unchanged = programs.size == previous.size && programs.indices.all { i ->
            val (app, program) = programs[i]
            val item = previous[i]
            item.packageName == app && item.title == program.title && item.samePicture(program) && item.sameMetadata(program)
        }
        if (unchanged) return LoadedTiles(previous, complete = true)

        val known = previous.associateBy { it.id }
        // Keep provider order, even when pictures arrive out of order. Launch work only for missing art.
        val tiles = arrayOfNulls<UpNextItem>(programs.size)
        coroutineScope {
            val downloads = ConcurrentHashMap<Uri, Deferred<ByteArray?>>()
            fun fetch(uri: Uri) = downloads.computeIfAbsent(uri) {
                async(downloading) { download(uri) }
            }

            programs.forEachIndexed { index, (app, program) ->
                val old = known[programKey(app, program.title)]
                if (old != null && old.samePicture(program)) {
                    // A new playback link or episode label doesn't change the pixels.
                    tiles[index] = if (old.sameMetadata(program)) old else program.tile(app, old.thumbnail, old.glow)
                } else {
                    launch { tiles[index] = loadTile(app, program, large, ::fetch) }
                }
            }
        }
        // A failed download can keep its own old tile until the next read. Never bring back
        // unrelated programs the provider has dropped or the user has removed.
        val complete = tiles.none { it == null }
        if (!complete) {
            programs.forEachIndexed { index, (app, program) ->
                if (tiles[index] == null) {
                    val old = known[programKey(app, program.title)]
                    tiles[index] = old?.takeIf { it.place == program.place && it.intentUri == program.intentUri }
                }
            }
        }
        return LoadedTiles(tiles.filterNotNull(), complete)
    }

    private fun UpNextItem.samePicture(program: Program) = art == program.art && progress == program.progress

    private fun UpNextItem.sameMetadata(program: Program) =
        detail == program.detail && badge == program.badge && intentUri == program.intentUri && place == program.place

    private suspend fun loadTile(
        app: String,
        program: Program,
        large: Boolean,
        fetch: (Uri) -> Deferred<ByteArray?>,
    ): UpNextItem? {
        suspend fun decode(bytes: ByteArray) = withContext(decoding) { render(app, program, bytes, large) }

        // The large row wants the sharpest image. For small tiles fetch a second only if needed.
        if (large && program.art.size > 1) {
            val images = program.art.map(fetch).awaitAll().filterNotNull()
            return images.sortedByDescending { landscapeWidth(it) ?: 0 }.firstNotNullOfOrNull { decode(it) }
        }
        return program.art.firstNotNullOfOrNull { uri -> fetch(uri).await()?.let { decode(it) } }
    }
}
