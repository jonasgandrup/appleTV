package app.lumen.core.settings

import app.lumen.core.wallpaper.GradientPreset
import app.lumen.core.wallpaper.Wallpaper
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Settings are read back on every start from what earlier versions wrote, so these pin down the written
 * form as well as the round trip. Runs against the reference org.json, which, unlike Android's, doesn't
 * keep an object's keys in order: nothing here depends on that order.
 */
class SettingsCodingTest {

    @Test
    fun listsKeepTheirOrder() {
        val apps = listOf("com.netflix.ninja", "com.google.android.youtube.tv", "com.plexapp.android")
        assertEquals(apps, apps.encodeList().decodeList())
    }

    @Test
    fun listsAreWrittenOnePerLine() {
        assertEquals("a\nb", listOf("a", "b").encodeList())
        assertEquals(listOf("a", "b"), "a\n\nb\n".decodeList())
    }

    @Test
    fun nothingSavedIsAnEmptyList() {
        assertEquals(emptyList<String>(), null.decodeList())
        assertEquals(emptyList<String>(), "".decodeList())
    }

    @Test
    fun removedProgramsReadBackAsWritten() {
        val removed = mapOf("com.netflix.ninja\u0000Wednesday" to "S1, E3", "com.plexapp.android\u0000Alien" to "")
        assertEquals(removed, removed.encodeRemoved().decodeRemoved())
    }

    @Test
    fun onlyTheNewestRemovedProgramsAreKept() {
        val removed = (1..MAX_REMOVED_PROGRAMS + 50).associate { "program $it" to "" }
        val kept = removed.encodeRemoved().decodeRemoved().keys
        assertEquals(removed.keys.toList().takeLast(MAX_REMOVED_PROGRAMS).toSet(), kept)
    }

    @Test
    fun unreadableRemovedProgramsAreForgotten() {
        assertEquals(emptyMap<String, String>(), null.decodeRemoved())
        assertEquals(emptyMap<String, String>(), "not json".decodeRemoved())
        assertEquals(emptyMap<String, String>(), "[1, 2]".decodeRemoved())
    }

    @Test
    fun foldersReadBackAsWritten() {
        val folders = listOf(
            AppFolder("f1", "Kids' \"stuff\"\nand more \\ 🎬", listOf("a", "b")),
            AppFolder("f2", "", emptyList()),
        )
        assertEquals(folders, folders.encodeFolders().decodeFolders())
    }

    @Test
    fun foldersSavedEarlierStillRead() {
        val saved = """[{"id":"f1","name":"Sport","apps":["com.dazn","com.eurosport"]}]"""
        assertEquals(listOf(AppFolder("f1", "Sport", listOf("com.dazn", "com.eurosport"))), saved.decodeFolders())
    }

    @Test
    fun aFolderThatCannotBeReadDoesNotTakeTheOthersWithIt() {
        val saved = """[{"id":"f1","name":"Sport","apps":["a"]},{"id":"f2"},"junk",{"id":"f3","name":"Kids","apps":[]}]"""
        assertEquals(listOf(AppFolder("f1", "Sport", listOf("a")), AppFolder("f3", "Kids", emptyList())), saved.decodeFolders())
    }

    @Test
    fun unreadableFoldersAreNoFolders() {
        assertEquals(emptyList<AppFolder>(), null.decodeFolders())
        assertEquals(emptyList<AppFolder>(), "{".decodeFolders())
        assertEquals(emptyList<AppFolder>(), "{}".decodeFolders())
    }

    @Test
    fun everyWallpaperReadsBackAsWritten() {
        val wallpapers = GradientPreset.entries.map { Wallpaper.Gradient(it) } +
            Wallpaper.Image("/sdcard/Android/data/app.lumen.launcher/files/wallpapers/a: b.jpg")
        for (wallpaper in wallpapers) assertEquals(wallpaper, wallpaper.encode().decodeWallpaper())
    }

    @Test
    fun wallpapersAreWrittenAsBefore() {
        assertEquals("gradient:Lagoon", Wallpaper.Gradient(GradientPreset.Lagoon).encode())
        assertEquals("image:/x.jpg", Wallpaper.Image("/x.jpg").encode())
    }

    @Test
    fun anUnknownWallpaperIsTheDefault() {
        assertEquals(Wallpaper.Default, null.decodeWallpaper())
        assertEquals(Wallpaper.Default, "gradient:Removed".decodeWallpaper())
        assertEquals(Wallpaper.Default, "video:/x.mp4".decodeWallpaper())
    }
}
