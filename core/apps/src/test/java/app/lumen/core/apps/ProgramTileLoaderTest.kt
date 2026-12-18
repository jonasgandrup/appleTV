package app.lumen.core.apps

import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ProgramTileLoaderTest {
    private val poster = Uri.parse("content://art/poster")
    private val thumbnail = Uri.parse("content://art/thumbnail")
    private val downloads = ConcurrentLinkedQueue<Uri>()
    private val renders = AtomicInteger()
    private val bitmap = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888)
    private val loader = ProgramTileLoader(
        download = { uri ->
            downloads.add(uri)
            byteArrayOf(1)
        },
        render = { app, program, _, _ ->
            renders.incrementAndGet()
            program.tile(app, bitmap, bitmap)
        },
    )

    @Test
    fun lowMemoryBudgetCoversDownloadsThroughRenderingAcrossBothRows() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val bounded = ProgramTileLoader(
            download = {
                peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                byteArrayOf(1)
            },
            render = { app, program, _, _ ->
                active.decrementAndGet()
                program.tile(app, bitmap, null)
            },
            maxActiveTiles = 2,
        )
        val programs = List(12) { "app.$it" to show(art = listOf(Uri.parse("content://poster/$it"))) }
        val shelf = async { bounded.load(programs.take(10), emptyList(), large = true) }
        val continuing = bounded.load(programs, emptyList(), large = false)
        assertEquals(10, shelf.await().items.size)
        assertEquals(12, continuing.items.size)
        assertEquals(0, active.get())
        assertTrue(peak.get() in 1..2)
    }

    @Test
    fun twelveProgressUpdatesNeedNoNewArtworkEvenOffline() = runBlocking {
        val apps = (1..12).map { "tv.$it" }
        fun programs(progress: Float?) = apps.map { app ->
            app to show(art = listOf(Uri.parse("content://art/$app")), progress = progress)
        }
        val row = loader.load(programs(null), emptyList(), large = false).items
        val offline = ProgramTileLoader(download = { error("unexpected download") })
        val updated = offline.load(programs(0.75f), row, large = false)
        assertTrue(updated.complete)
        assertEquals(12, updated.items.size)
        assertEquals(12, renders.get())
        assertEquals(12, downloads.size)
        updated.items.forEachIndexed { index, item ->
            assertSame(row[index].thumbnail, item.thumbnail)
            assertEquals(0.75f, item.progress)
        }
        val cleared = offline.load(programs(null), updated.items, large = false)
        assertTrue(cleared.items.all { it.progress == null })
    }

    @Test
    fun `same show from two apps shares the download but keeps its own app after a reorder`() = runBlocking {
        val programs = listOf("a" to show(), "b" to show())
        val first = loader.load(programs, emptyList(), large = false).items
        assertSame(first, loader.load(programs, first, large = false).items)
        val second = loader.load(programs.reversed(), first, large = false).items

        assertEquals(listOf(poster), downloads.toList())
        assertEquals(2, renders.get())
        assertEquals(listOf("b", "a"), second.map { it.packageName })
        assertSame(first[0], second[1])
        assertSame(first[1], second[0])
    }

    @Test
    fun `a different app cannot inherit a cached tile`() = runBlocking {
        val first = loader.load(listOf("a" to show()), emptyList(), large = false).items
        val next = loader.load(listOf("b" to show()), first, large = false).items
        assertEquals("b", next.single().packageName)
    }

    @Test
    fun `changed artwork redraws one tile and progress reuses both pictures`() = runBlocking {
        val other = "b" to show(art = listOf(thumbnail))
        suspend fun row(program: Program, old: List<UpNextItem>) =
            loader.load(listOf("a" to program, other), old, large = true).items

        val first = row(show(), emptyList())
        val updated = row(show(art = listOf(thumbnail)), first)
        val watched = row(show(art = listOf(thumbnail), progress = 0.6f), updated)
        assertNotSame(first[0], updated[0])
        assertNotSame(updated[0], watched[0])
        assertSame(first[1], watched[1])
        assertEquals(0.6f, watched[0].progress)
        assertSame(updated[0].thumbnail, watched[0].thumbnail)
        assertSame(updated[0].glow, watched[0].glow)
        assertEquals(3, renders.get())
        assertEquals(3, downloads.size)
    }

    @Test
    fun `new link and playback position use the existing bitmaps`() = runBlocking {
        val first = loader.load(listOf("a" to show()), emptyList(), large = false).items
        val changed = show(link = "new", place = "E2@1100")
        val item = loader.load(listOf("a" to changed), first, large = false).items.single()
        assertEquals("new", item.intentUri)
        assertEquals("E2@1100", item.place)
        assertEquals(1, renders.get())
        assertEquals(listOf(poster), downloads.toList())
    }

    @Test
    fun `small tiles try the thumbnail only if the poster cannot be used`() = runBlocking {
        val program = show(art = listOf(poster, thumbnail))
        val row = listOf("a" to program)
        assertEquals(1, loader.load(row, emptyList(), large = false).items.size)
        assertEquals(listOf(poster), downloads.toList())

        downloads.clear()
        val fallback = ProgramTileLoader(
            download = { uri ->
                downloads.add(uri)
                if (uri == poster) null else byteArrayOf(1)
            },
            render = { app, source, _, _ -> source.tile(app, bitmap, bitmap) },
        )
        assertEquals(1, fallback.load(row, emptyList(), large = false).items.size)
        assertEquals(listOf(poster, thumbnail), downloads.toList())
    }

    @Test
    fun `a failed tile retains only its own previous version and gets another try`() = runBlocking {
        val first = loader.load(listOf("a" to show(), "b" to show()), emptyList(), large = false)
        val changed = listOf("b" to show(art = listOf(thumbnail)))
        val offline = ProgramTileLoader(download = { null })
        val partial = offline.load(changed, first.items, large = false)
        assertFalse(partial.complete)
        assertSame(first.items[1], partial.items.single())
        val retried = loader.load(changed, partial.items, large = false)
        assertNotSame(first.items[1], retried.items.single())
        assertEquals(listOf(poster, thumbnail), downloads.toList())
    }

    @Test
    fun `missing art for a new episode cannot launch the old one`() = runBlocking {
        val first = loader.load(listOf("a" to show(link = "episode-2")), emptyList(), large = false)
        val next = show(art = listOf(thumbnail), link = "episode-3", place = "E3@0")
        val offline = ProgramTileLoader(download = { null })
        val row = offline.load(listOf("a" to next), first.items, large = false)
        assertFalse(row.complete)
        assertTrue(row.items.isEmpty())
    }

    @Test
    fun `only the top shelf keeps a readable bitmap for the backdrop`() {
        val small = show().finishTile("a", bitmap, large = false)
        assertNull(small.glow)
        assertFalse(small.thumbnail.isRecycled)

        val exactSize = Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888)
        val large = show().finishTile("a", exactSize, large = true)
        val glow = requireNotNull(large.glow)
        assertFalse(glow.isRecycled)
        assertEquals(192, glow.width)
        assertEquals(108, glow.height)
    }

    private fun show(
        art: List<Uri> = listOf(poster),
        progress: Float? = null,
        link: String? = null,
        place: String = "E2@1000",
    ) = Program("Show", art, 0, link, progress, detail = null, badge = null, watchNextType = null, place)
}
