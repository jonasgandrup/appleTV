package app.lumen.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "settings.preferences_pb") }

    /** Opens the file as a new process would, then closes it. */
    private fun <T> open(block: suspend (SettingsRepository, DataStore<Preferences>) -> T): T = runBlocking {
        val job = Job()
        val store = PreferenceDataStoreFactory.create(startOver, scope = CoroutineScope(Dispatchers.IO + job)) { file }
        try {
            block(SettingsRepository(store), store)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun everythingSurvivesARestart() {
        val folders = listOf(AppFolder("f1", "Film \"&\"\n日本 📺", listOf("c", "d")))
        open { settings, _ ->
            settings.updateHome { HomeLayout(listOf("a", "b"), listOf("folder:f1", "e"), folders) }
            settings.setHidden("h", true)
            settings.setRemovedPrograms(mapOf("app|Title" to "12"))
            settings.recordLaunch("a")
            settings.recordLaunch("b")
            settings.recordLaunch("a")
            settings.setWallpaper(Wallpaper.Image("/w/my photo.jpg"))
            settings.setPerformanceMode(true)
            settings.setAmbientBackdrop(false)
            settings.setShowClock(false)
            settings.setShowPhoneApps(true)
            settings.setHomeOverride(false)
            settings.setNavigationSounds(false)
            settings.setProfileName("Ada")
        }
        val expected = LauncherSettings(
            favorites = listOf("a", "b"), favoritesInitialized = true, gridOrder = listOf("folder:f1", "e"), folders = folders,
            profileName = "Ada", hidden = setOf("h"), removedPrograms = mapOf("app|Title" to "12"), recents = listOf("a", "b"),
            wallpaper = Wallpaper.Image("/w/my photo.jpg"), ambientBackdrop = false, performanceMode = true, showClock = false,
            showPhoneApps = true, homeOverride = false, navigationSounds = false,
        )
        assertEquals(expected, open { settings, _ -> settings.settings.first() })
    }

    @Test fun aDamagedFileStartsOverAndCanBeSavedAgain() {
        file.writeBytes(ByteArray(64) { 0xFF.toByte() })
        open { settings, _ ->
            assertEquals(LauncherSettings(), settings.settings.first())
            assertTrue(settings.initializeFavorites(listOf("a")))
        }
        assertEquals(listOf("a"), open { settings, _ -> settings.settings.first() }.favorites)
    }

    @Test fun oneDamagedFolderDoesNotTakeTheOthersWithIt() {
        val good = """{"id":"1","name":"Games","apps":["a"]}"""
        for ((saved, count) in listOf("""[$good,{"id":"2"},7]""" to 1, "[$good" to 0, "{}" to 0, "" to 0)) {
            open { settings, store ->
                store.edit { it[stringPreferencesKey("folders")] = saved }
                assertEquals(saved, count, settings.settings.first().folders.size)
            }
        }
    }

    @Test fun removedProgramsThatCannotBeReadAreForgotten() = open { settings, store ->
        store.edit { it[stringPreferencesKey("removed_programs")] = "not json" }
        assertTrue(settings.settings.first().removedPrograms.isEmpty())
        store.edit { it[stringPreferencesKey("removed_programs")] = """{"a|b":7}""" }
        assertEquals(mapOf("a|b" to "7"), settings.settings.first().removedPrograms)
    }

    @Test fun firstRunFavoritesNeverReplaceAnArrangement() = open { settings, _ ->
        settings.saveArrangement(listOf("mine"), emptyList())
        settings.initializeFavorites(listOf("theirs"))
        assertEquals(listOf("mine"), settings.settings.first().favorites)
    }

    @Test fun changesMadeAtOnceAllCount() = open { settings, _ ->
        settings.updateHome { HomeLayout(emptyList(), emptyList(), listOf(AppFolder("f", "Old", listOf("x")))) }
        val rename = CoroutineScope(Dispatchers.Default).launch { settings.renameFolder("f", "New") }
        val moves = List(20) { i ->
            CoroutineScope(Dispatchers.Default).launch {
                settings.updateHome { HomeLayout(it.favorites + "app$i", it.gridOrder, it.folders) }
            }
        }
        (moves + rename).forEach { it.join() }
        val saved = settings.settings.first()
        assertEquals((0 until 20).map { "app$it" }.toSet(), saved.favorites.toSet())
        assertEquals(listOf(AppFolder("f", "New", listOf("x"))), saved.folders)
    }

    @Test fun aDiskThatFailsForAWhileLosesOnlyThatChange() = runTest {
        val saved = mutablePreferencesOf(booleanPreferencesKey("show_clock") to false)
        var reads = 0
        val settings = SettingsRepository(object : DataStore<Preferences> {
            override val data = flow { if (reads++ < 3) throw IOException("busy") else emit(saved) }
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = throw IOException("full")
        })
        settings.setShowClock(true)
        assertFalse(settings.initializeFavorites(listOf("a")))
        assertEquals(listOf(true, false), settings.settings.take(2).toList().map { it.showClock })
    }
}
