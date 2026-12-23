package app.lumen.feature.home

import android.app.Application
import android.graphics.Bitmap
import app.lumen.core.apps.AppCategory
import app.lumen.core.apps.AppInfo
import app.lumen.core.apps.AppLauncher
import app.lumen.core.apps.TopShelfRepository
import app.lumen.core.settings.AppFolder
import app.lumen.core.settings.HomeLayout
import app.lumen.core.settings.LauncherSettings
import app.lumen.core.settings.SettingsRepository
import app.lumen.core.settings.WallpaperLibrary
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeLayoutTest {
    private val art = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    private fun app(name: String, category: AppCategory = AppCategory.Other) = AppInfo(name, "Main", name, art, 0, category, true)
    private val apps = ('a'..'j').map { app(it.toString()) }
    private val saved = LauncherSettings(
        favorites = listOf("a", "b", "c", "d", "e", "f"), favoritesInitialized = true,
        gridOrder = listOf("g", "folder:1", "h", "i"), folders = listOf(AppFolder("1", "One", listOf("j"))),
    )

    private fun move(name: String, target: MoveTarget, from: LauncherSettings = saved) =
        arrangeHome(apps, from).moving(apps.first { it.packageName == name }, target, "new")

    @Test fun aFullTopRowGivesUpItsLastApp() {
        val home = move("h", MoveTarget.TopRow)
        assertEquals(listOf("a", "b", "c", "d", "e", "h"), home.favorites)
        assertEquals(listOf("f", "g", "folder:1", "i"), home.grid)
    }

    @Test fun leavingTheTopRowGoesToTheEndOfTheGrid() {
        val home = move("a", MoveTarget.HomeScreen)
        assertEquals(listOf("b", "c", "d", "e", "f"), home.favorites)
        assertEquals(listOf("g", "folder:1", "h", "i", "a"), home.grid)
    }

    @Test fun aNewFolderTakesTheAppsPlaceAndIsNamedAfterIt() {
        val home = move("h", MoveTarget.NewFolder)
        assertEquals(listOf("g", "folder:1", "folder:new", "i"), home.grid)
        assertEquals(AppFolder("new", "New Folder", listOf("h")), home.folders.last())
        val game = arrangeHome(listOf(app("x", AppCategory.Game)), LauncherSettings(favoritesInitialized = true))
        assertEquals("Games", game.moving(app("x", AppCategory.Game), MoveTarget.NewFolder, "n").folders.single().name)
    }

    @Test fun anEmptiedFolderGoesAway() {
        assertEquals(
            HomeLayout(saved.favorites, listOf("g", "h", "i", "j"), emptyList()),
            move("j", MoveTarget.HomeScreen),
        )
        val home = move("g", MoveTarget.Folder("1", "One"))
        assertEquals(listOf("folder:1", "h", "i"), home.grid)
        assertEquals(listOf("j", "g"), home.folders.single().apps)
    }

    /** The screen's state never changes here, as when the second choice comes before the first is saved. */
    @Test fun quickChangesDoNotUndoEachOther() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val settings = SettingsRepository(File(context.filesDir, "test.preferences_pb"), CoroutineScope(Dispatchers.IO))
        settings.updateHome { HomeLayout(saved.favorites, saved.gridOrder, saved.folders) }
        val model = HomeViewModel(
            MutableStateFlow(arrangeHome(apps, saved)), AppLauncher(context), settings, WallpaperLibrary(context), TopShelfRepository(context),
        )
        assertNull(model.moveApp(apps[0], MoveTarget.HomeScreen))
        assertNull(model.moveApp(apps[6], MoveTarget.Folder("1", "One")))
        model.renameFolder("1", "Renamed")
        assertNull(model.moveApp(apps[7], MoveTarget.TopRow))
        val done = withTimeout(10_000) {
            // The view model saves on the main thread, which is this one.
            var now = settings.settings.first()
            while ("h" !in now.favorites) {
                shadowOf(context.mainLooper).idle()
                delay(10)
                now = settings.settings.first()
            }
            now
        }
        assertEquals(listOf("b", "c", "d", "e", "f", "h"), done.favorites)
        assertEquals(listOf("folder:1", "i", "a"), done.gridOrder)
        assertEquals(listOf(AppFolder("1", "Renamed", listOf("j", "g"))), done.folders)
    }
}
