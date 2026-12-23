package app.lumen.core.settings

import app.lumen.core.settings.Wallpaper.Companion.encode
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WallpaperTest {
    @get:Rule val folder = TemporaryFolder()
    private val target by lazy { File(folder.root, "imported-1.jpg") }
    private val picture = ByteArray(100_000) { it.toByte() }

    private fun files() = folder.root.list().orEmpty().toList()

    @Test fun everyChoiceSurvivesBeingSavedAndAnUnknownOneIsTheDefault() {
        val all = GradientPreset.entries.map { Wallpaper.Gradient(it) } + Wallpaper.Image("/a: b.jpg")
        for (wallpaper in all) assertEquals(wallpaper, Wallpaper.decode(wallpaper.encode()))
        for (raw in listOf(null, "", "gradient:Gone", "video:x")) assertEquals(Wallpaper.Default, Wallpaper.decode(raw))
    }

    @Test fun aWholePictureIsKept() {
        File(folder.root, "imported-0.jpg.partial").writeText("from a run that was closed")
        assertEquals(target, WallpaperLibrary.saveWhole(ByteArrayInputStream(picture), target) { it.length() == 100_000L })
        assertArrayEquals(picture, target.readBytes())
        assertEquals(listOf(target.name), files())
    }

    @Test fun aCopyCutShortLeavesNothingBehind() {
        val cut = object : InputStream() {
            var left = 50_000
            override fun read() = if (left-- > 0) 1 else throw IOException("connection lost")
        }
        assertNull(WallpaperLibrary.saveWhole(cut, target) { true })
        assertEquals(emptyList<String>(), files())
    }

    @Test fun aFileThatIsNotAPictureLeavesNothingBehind() {
        assertNull(WallpaperLibrary.saveWhole(ByteArrayInputStream(picture), target) { false })
        assertEquals(emptyList<String>(), files())
    }
}
