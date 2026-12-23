package app.lumen.core.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Opt-in, with native graphics: stored tiles must come back pixel for pixel. Run with the artwork bench. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class TileStoreBench {
    @get:Rule val folder = TemporaryFolder()

    private val banners = List(26) { index ->
        val random = Random(index)
        val hue = IntArray(3) { random.nextInt(60, 230) }
        val pixels = IntArray(W * H) { i ->
            val light = 1f - (i % W / W.toFloat() + i / W / H.toFloat()) * 0.4f
            // Some real banners have transparent parts, which must survive premultiplied.
            val alpha = if (index % 5 == 0 && i % W < 40) i % 256 else 255
            Color.argb(alpha, (hue[0] * light).toInt() + random.nextInt(6), (hue[1] * light).toInt(), (hue[2] * light).toInt())
        }
        ByteArrayOutputStream().also {
            Bitmap.createBitmap(pixels, W, H, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
    }

    private fun draw(png: ByteArray): Bitmap {
        val icon = BitmapDrawable(null, BitmapFactory.decodeByteArray(png, 0, png.size))
        val banner = BitmapDrawable(null, BitmapFactory.decodeByteArray(png, 0, png.size))
        return Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            .also { TileArt.render(banner, icon, IconSampler().sample(icon), it) }
    }

    private fun apps() = banners.mapIndexed { i, png ->
        AppInfo("app.$i", "app.$i.Main", "App $i", draw(png), i, AppCategory.entries[i % AppCategory.entries.size], i % 2 == 0)
    }

    private fun stamps(apps: List<AppInfo>) = apps.associate { it.packageName to "stamp ${it.packageName}" }

    @Test fun restoredTilesMatchFreshOnesExactly() {
        val file = File(folder.root, "tiles")
        // Two apps with one card keep sharing it.
        val apps = apps().let { it + it[3].copy(packageName = "app.twin") }
        TileStore(file).write("key", apps, stamps(apps))
        val restored = checkNotNull(TileStore(file).read("key", W, H))
        assertEquals(apps.map { it.copy(art = apps[0].art) }, restored.map { it.app.copy(art = apps[0].art) })
        for ((old, new) in apps.zip(restored)) {
            assertTrue(old.packageName, old.art.sameAs(new.app.art))
            assertEquals(old.art.hasAlpha(), new.app.art.hasAlpha())
            assertEquals("stamp ${old.packageName}", new.stamp)
        }
        assertSame(restored[3].app.art, restored.last().app.art)
        assertEquals(26L * W * H * 4, file.length() - file.length() % (W * H * 4))
    }

    @Test fun anotherLanguageShortFilesAndNoiseAllMeanAFreshScan() {
        val file = File(folder.root, "tiles")
        val apps = apps().take(3)
        assertNull(TileStore(file).read("key", W, H))
        TileStore(file).write("key", apps, stamps(apps))
        assertNull(TileStore(file).read("other key", W, H))
        val whole = file.readBytes()
        for (bytes in listOf(whole.copyOf(whole.size - 1), whole.copyOf(40), whole + 1, Random(1).nextBytes(5000), ByteArray(0))) {
            file.writeBytes(bytes)
            assertNull(TileStore(file).read("key", W, H))
            assertFalse("A damaged store must not be tried again", file.exists())
        }
    }

    @Test fun timing() {
        val file = File(folder.root, "tiles")
        val apps = apps()
        TileStore(file).write("key", apps, stamps(apps))
        val drawn = mutableListOf<Long>()
        val read = mutableListOf<Long>()
        repeat(20) { pass ->
            val a = System.nanoTime()
            banners.forEach(::draw)
            val b = System.nanoTime()
            checkNotNull(TileStore(file).read("key", W, H))
            val c = System.nanoTime()
            if (pass >= 5) {
                drawn.add(b - a)
                read.add(c - b)
            }
        }
        println("26 tiles, median us: draw ${drawn.sorted()[7] / 1000}, read ${read.sorted()[7] / 1000}")
    }

    private companion object {
        const val W = 320
        const val H = 180
    }
}
