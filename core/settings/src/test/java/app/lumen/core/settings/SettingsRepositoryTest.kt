package app.lumen.core.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repository by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("settings.preferences_pb") })
    }

    @Test
    fun `up next only is opt in and survives top shelf changes`() = runBlocking {
        assertEquals(false, repository.settings.first().upNextOnly)
        repository.setUpNextOnly(true)
        repository.setAmbientBackdrop(false)
        repository.setAmbientBackdrop(true)
        assertEquals(true, repository.settings.first().upNextOnly)
        repository.setUpNextOnly(false)
        assertEquals(false, repository.settings.first().upNextOnly)
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `home edits made at once all land, each building on the one before`() = runBlocking {
        val apps = (1..50).map { "app$it" }
        apps.map { app ->
            async(Dispatchers.Default) {
                repository.editHome { saved -> saved.home.copy(favorites = saved.favorites + app) }
            }
        }.awaitAll()
        val saved = repository.settings.first()
        assertEquals(apps.toSet(), saved.favorites.toSet())
        assertEquals(apps.size, saved.favorites.size)
    }

    @Test
    fun `an edit saves the whole arrangement and marks the top row as set up`() = runBlocking {
        val layout = HomeLayout(listOf("a"), listOf("folder:f", "b"), listOf(AppFolder("f", "Games", listOf("c"))))
        repository.editHome { layout }
        val saved = repository.settings.first()
        assertEquals(layout, saved.home)
        assertEquals(true, saved.favoritesInitialized)
    }

    @Test
    fun `the first run's top row is set only once`() = runBlocking {
        repository.initializeFavorites(listOf("a", "b"))
        repository.initializeFavorites(listOf("c"))
        assertEquals(listOf("a", "b"), repository.settings.first().favorites)
    }

    @Test
    fun `the top row a user arranged isn't replaced by a late first-run seed`() = runBlocking {
        repository.editHome { HomeLayout(listOf("mine"), emptyList(), emptyList()) }
        repository.initializeFavorites(listOf("seed"))
        assertEquals(listOf("mine"), repository.settings.first().favorites)
    }
}
