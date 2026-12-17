package app.lumen.feature.home

import app.lumen.core.settings.AppFolder
import app.lumen.core.settings.HomeLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeArrangementTest {

    /** Apps a to z are shown in that order unless said otherwise; [hidden] ones are installed but not shown. */
    private fun arrangement(
        favorites: List<String> = emptyList(),
        gridOrder: List<String> = emptyList(),
        folders: List<AppFolder> = emptyList(),
        shown: List<String> = emptyList(),
        hidden: List<String> = emptyList(),
    ) = HomeArrangement(HomeLayout(favorites, gridOrder, folders), shown, (shown + hidden).toSet())

    private fun HomeLayout.arranged(shown: List<String>, hidden: List<String> = emptyList()) =
        HomeArrangement(this, shown, (shown + hidden).toSet())

    private val sixApps = listOf("a", "b", "c", "d", "e", "f")

    // What's on screen

    @Test
    fun `the top row is the pinned apps that are shown, in order`() {
        val home = arrangement(favorites = listOf("c", "h", "a"), shown = listOf("a", "b", "c"), hidden = listOf("h"))
        assertEquals(listOf("c", "a"), home.dock)
        assertEquals(listOf("b"), home.grid)
    }

    @Test
    fun `the grid follows the saved order, then what it doesn't name in the order shown`() {
        val home = arrangement(
            gridOrder = listOf("c", folderKey("f1"), "a"),
            folders = listOf(AppFolder("f1", "Games", listOf("x")), AppFolder("f2", "Music", listOf("y"))),
            shown = listOf("a", "b", "c", "d", "x", "y"),
        )
        assertEquals(listOf("c", folderKey("f1"), "a", "b", "d", folderKey("f2")), home.grid)
    }

    @Test
    fun `a folder shows only its apps that are shown, and not at all with none`() {
        val home = arrangement(
            folders = listOf(AppFolder("f1", "Games", listOf("x", "h")), AppFolder("f2", "Hidden", listOf("h"))),
            shown = listOf("x"),
            hidden = listOf("h"),
        )
        assertEquals(listOf(folderKey("f1")), home.grid)
        assertEquals(listOf("x"), home.folders.getValue(folderKey("f1")).apps)
    }

    @Test
    fun `each app is in one place, the top row first, then the first folder holding it`() {
        val home = arrangement(
            favorites = listOf("a", "a"),
            folders = listOf(AppFolder("f1", "One", listOf("a", "b")), AppFolder("f2", "Two", listOf("b", "c"))),
            shown = listOf("a", "b", "c"),
        )
        assertEquals(listOf("a"), home.dock)
        assertEquals(listOf("b"), home.folders.getValue(folderKey("f1")).apps)
        assertEquals(listOf("c"), home.folders.getValue(folderKey("f2")).apps)
    }

    @Test
    fun `pinned apps the top row has no room for lead the grid`() {
        val home = arrangement(favorites = sixApps + "g", gridOrder = listOf("z"), shown = sixApps + listOf("g", "z"))
        assertEquals(sixApps, home.dock)
        assertEquals(listOf("g", "z"), home.grid)
    }

    // Move to

    @Test
    fun `moving to the top row puts the app at its end and takes it out of the grid`() {
        val saved = arrangement(favorites = listOf("a"), gridOrder = listOf("b", "c"), shown = listOf("a", "b", "c"))
            .moved("c", MoveTarget.TopRow)
        assertEquals(listOf("a", "c"), saved.favorites)
        assertEquals(listOf("b"), saved.gridOrder)
    }

    @Test
    fun `a full top row hands its last app to the front of the grid`() {
        val saved = arrangement(favorites = sixApps, gridOrder = listOf("g", "z"), shown = sixApps + listOf("g", "z"))
            .moved("z", MoveTarget.TopRow)
        assertEquals(listOf("a", "b", "c", "d", "e", "z"), saved.favorites)
        assertEquals(listOf("f", "g"), saved.gridOrder)
    }

    @Test
    fun `a hidden app doesn't take room in the top row, and keeps its place there`() {
        val saved = arrangement(favorites = listOf("a", "h", "b"), shown = listOf("a", "b", "z"), hidden = listOf("h"))
            .moved("z", MoveTarget.TopRow)
        assertEquals(listOf("a", "h", "b", "z"), saved.favorites)
        // Shown again, it's back where it was.
        assertEquals(listOf("a", "h", "b", "z"), saved.arranged(listOf("a", "b", "h", "z")).dock)
    }

    @Test
    fun `moving to the home screen puts the app at the very end of the grid`() {
        // b and c aren't in the saved order, so the grid shows them after a; the moved app goes after them too.
        val saved = arrangement(favorites = listOf("z"), gridOrder = listOf("a"), shown = listOf("a", "b", "c", "z"))
            .moved("z", MoveTarget.HomeScreen)
        assertEquals(emptyList<String>(), saved.favorites)
        assertEquals(listOf("a", "b", "c", "z"), saved.arranged(listOf("a", "b", "c", "z")).grid)
    }

    @Test
    fun `a new folder takes the app's place in the grid`() {
        val folder = AppFolder("new", "Games", emptyList())
        val saved = arrangement(gridOrder = listOf("a", "b", "c"), shown = listOf("a", "b", "c"))
            .moved("b", MoveTarget.NewFolder, folder)
        assertEquals(listOf("a", folderKey("new"), "c"), saved.gridOrder)
        assertEquals(listOf(folder.copy(apps = listOf("b"))), saved.folders)
    }

    @Test
    fun `a new folder made from the top row goes at the end of the grid`() {
        val saved = arrangement(favorites = listOf("a"), gridOrder = listOf("b"), shown = listOf("a", "b"))
            .moved("a", MoveTarget.NewFolder, AppFolder("new", "Games", emptyList()))
        assertEquals(emptyList<String>(), saved.favorites)
        assertEquals(listOf("b", folderKey("new")), saved.gridOrder)
    }

    @Test
    fun `moving into a folder adds the app at its end`() {
        val saved = arrangement(
            favorites = listOf("a"),
            folders = listOf(AppFolder("f1", "Games", listOf("x"))),
            shown = listOf("a", "x"),
        ).moved("a", MoveTarget.Folder("f1", "Games"))
        assertEquals(emptyList<String>(), saved.favorites)
        assertEquals(listOf(AppFolder("f1", "Games", listOf("x", "a"))), saved.folders)
    }

    @Test
    fun `moving the last app out of a folder lets the folder go`() {
        val saved = arrangement(
            gridOrder = listOf(folderKey("f1"), "b"),
            folders = listOf(AppFolder("f1", "Games", listOf("a"))),
            shown = listOf("a", "b"),
        ).moved("a", MoveTarget.HomeScreen)
        assertEquals(emptyList<AppFolder>(), saved.folders)
        assertEquals(listOf("b", "a"), saved.gridOrder)
    }

    @Test
    fun `a folder holding a hidden app stays when its last shown app leaves`() {
        val saved = arrangement(
            folders = listOf(AppFolder("f1", "Games", listOf("a", "h"))),
            shown = listOf("a"),
            hidden = listOf("h"),
        ).moved("a", MoveTarget.TopRow)
        assertEquals(listOf(AppFolder("f1", "Games", listOf("h"))), saved.folders)
    }

    @Test
    fun `apps not shown keep their places in the grid through a move`() {
        val saved = arrangement(gridOrder = listOf("a", "h", "b", "c"), shown = listOf("a", "b", "c"), hidden = listOf("h"))
            .moved("c", MoveTarget.TopRow)
        assertEquals(listOf("a", "h", "b"), saved.gridOrder)
    }

    @Test
    fun `apps no longer installed are let go of, and a folder left with none of its apps goes`() {
        val saved = arrangement(
            favorites = listOf("a", "gone"),
            gridOrder = listOf("gone", folderKey("f1"), "b", folderKey("f2")),
            folders = listOf(AppFolder("f1", "Old", listOf("gone")), AppFolder("f2", "Games", listOf("x", "gone"))),
            shown = listOf("a", "b", "x"),
        ).moved("b", MoveTarget.TopRow)
        assertEquals(listOf("a", "b"), saved.favorites)
        assertEquals(listOf(folderKey("f2")), saved.gridOrder)
        assertEquals(listOf(AppFolder("f2", "Games", listOf("x"))), saved.folders)
    }

    @Test
    fun `moves one after another each build on the last`() {
        val shown = listOf("a", "b", "c")
        val first = arrangement(gridOrder = shown, shown = shown).moved("a", MoveTarget.TopRow)
        val second = first.arranged(shown).moved("b", MoveTarget.TopRow)
        assertEquals(listOf("a", "b"), second.favorites)
        assertEquals(listOf("c"), second.gridOrder)
    }

    // Edit Home Screen

    @Test
    fun `a rearrangement is saved as left, with hidden apps keeping their places`() {
        val saved = arrangement(
            favorites = listOf("a", "h", "b"),
            gridOrder = listOf("c", "d"),
            shown = listOf("a", "b", "c", "d"),
            hidden = listOf("h"),
        ).rearranged(dock = listOf("b", "d", "a"), grid = listOf("c"))
        assertEquals(listOf("b", "h", "d", "a"), saved.favorites)
        assertEquals(listOf("c"), saved.gridOrder)
    }

    @Test
    fun `what came or went while rearranging takes its usual place, or none`() {
        // "gone" was uninstalled while the app was lifted, and "new" installed.
        val saved = arrangement(favorites = listOf("a"), gridOrder = listOf("b"), shown = listOf("a", "b", "new"))
            .rearranged(dock = listOf("a", "gone"), grid = listOf("b"))
        assertEquals(listOf("a"), saved.favorites)
        assertEquals(listOf("a"), saved.arranged(listOf("a", "b", "new")).dock)
        assertEquals(listOf("b", "new"), saved.arranged(listOf("a", "b", "new")).grid)
    }

    @Test
    fun `renaming a folder changes only its name`() {
        val home = arrangement(
            favorites = listOf("a"),
            gridOrder = listOf(folderKey("f1"), "b"),
            folders = listOf(AppFolder("f1", "Games", listOf("x"))),
            shown = listOf("a", "b", "x"),
        )
        val saved = home.renamed("f1", "Play")
        assertEquals(listOf(AppFolder("f1", "Play", listOf("x"))), saved.folders)
        assertEquals(listOf("a"), saved.favorites)
        assertEquals(listOf(folderKey("f1"), "b"), saved.gridOrder)
    }

    @Test
    fun `saving what's on screen unchanged shows the same screen`() {
        val home = arrangement(
            favorites = listOf("a", "h"),
            gridOrder = listOf("c", folderKey("f1")),
            folders = listOf(AppFolder("f1", "Games", listOf("x", "h2"))),
            shown = listOf("a", "b", "c", "x"),
            hidden = listOf("h", "h2"),
        )
        val again = home.rearranged(home.dock, home.grid).arranged(listOf("a", "b", "c", "x"), listOf("h", "h2"))
        assertEquals(home.dock, again.dock)
        assertEquals(home.grid, again.grid)
        assertTrue(folderKey("f1") in again.folders)
        assertFalse("h2" in again.folders.getValue(folderKey("f1")).apps)
    }
}
