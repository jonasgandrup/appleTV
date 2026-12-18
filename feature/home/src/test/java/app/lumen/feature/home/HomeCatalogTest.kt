package app.lumen.feature.home

import org.junit.Assert.*
import org.junit.Test

class HomeCatalogTest {
    @Test fun firstRunPinsInstalledFavoritesAndFillsRemainingSlotsInOrder() {
        val installed = listOf("other", "com.netflix.ninja", "com.google.android.youtube.tv", "other", "com.android.tv.settings")
        assertEquals(listOf("com.google.android.youtube.tv", "com.netflix.ninja", "other"), initialFavorites(installed))
    }

    @Test fun firstRunNeverExceedsTheDock() {
        val installed = (1..15).map { "app.$it" }
        assertEquals(installed.take(6), initialFavorites(installed))
        assertTrue(initialFavorites(emptyList()).isEmpty())
    }

    @Test fun missingAppsAndDuplicatePreferencesDoNotReorderNewApps() {
        val grid = listOf("new1", "a", "new2", "folder:x", "b")
        val saved = listOf("gone", "b", "folder:x", "b", "a")
        assertEquals(listOf("b", "folder:x", "a", "new1", "new2"), grid.inSavedOrder(saved) { it })
        assertEquals(grid, grid.inSavedOrder(emptyList()) { it })
    }
}
