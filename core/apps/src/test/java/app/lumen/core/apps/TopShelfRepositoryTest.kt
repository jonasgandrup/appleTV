package app.lumen.core.apps

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class TopShelfRepositoryTest {
    private fun TestScope.repository(): Pair<TopShelfRepository, RecordingProvider> {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(TopShelfRepository.PERMISSION)
        val watch = ProgramTable.WatchNext.uri
        val provider = Robolectric.setupContentProvider(RecordingProvider::class.java, watch.authority!!)
        val source = TopShelfRepository(context, backgroundScope, object : RemovedProgramsStore {
            override suspend fun load() = emptyMap<String, String>()
            override suspend fun save(removed: Map<String, String>) = Unit
        })
        return source to provider
    }

    @Test
    fun previewsAloneDoNotDisablePlaybackChecksOnReturn() = runTest {
        val (source, _) = repository()
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        resolver.notifyChange(ProgramTable.Preview.uri, null)
        assertEquals(1, source.programChanges.value)
        assertEquals(false, source.trustsChanges(upNextOnly = true))
        assertEquals(false, source.trustsChanges(upNextOnly = false))
        resolver.notifyChange(ProgramTable.WatchNext.uri, null)
        assertEquals(true, source.trustsChanges(upNextOnly = true))
        assertEquals(true, source.trustsChanges(upNextOnly = false))
    }

    @Test
    fun upNextOnlyCanTrustPlaybackWithoutWaitingForPreviews() = runTest {
        val (source, _) = repository()
        RuntimeEnvironment.getApplication().contentResolver.notifyChange(ProgramTable.WatchNext.uri, null)
        assertEquals(true, source.trustsChanges(upNextOnly = true))
        assertEquals(false, source.trustsChanges(upNextOnly = false))
    }

    @Test
    fun twentyFourAppsUseOneWatchNextQuery() = runTest {
        val (source, provider) = repository()
        source.continueWatching(List(24) { "tv.$it" }, emptyList())
        assertEquals(listOf(ProgramTable.WatchNext.uri.path), provider.queries)
        assertEquals(listOf<String?>(null), provider.packages)
    }

    @Test
    fun providersWithoutPackageNamesUseTheOriginalPackageFilter() = runTest {
        val (source, provider) = repository()
        provider.omitOwner = true
        source.continueWatching(listOf("a", "b"), emptyList())
        assertEquals(listOf(null, "a", "b"), provider.packages)
    }

    @Test
    fun upNextOnlyNeverQueriesPreviewChannelsEvenWhenWatchNextIsEmpty() = runTest {
        val (source, provider) = repository()
        val watch = ProgramTable.WatchNext.uri
        val preview = ProgramTable.Preview.uri
        source.load(ShelfKey("example", upNextOnly = true))
        assertEquals(listOf(watch.path), provider.queries)
        source.load(ShelfKey("example"))
        assertEquals(listOf(watch.path, watch.path, preview.path), provider.queries)
    }

    class RecordingProvider : ContentProvider() {
        val queries = mutableListOf<String?>()
        val packages = mutableListOf<String?>()
        var omitOwner = false
        override fun onCreate() = true
        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): MatrixCursor {
            queries += uri.path
            packages += uri.getQueryParameter("package")
            return MatrixCursor(requireNotNull(projection).filterNot {
                omitOwner && it == android.media.tv.TvContract.WatchNextPrograms.COLUMN_PACKAGE_NAME
            }.toTypedArray())
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?) = error("read only")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = error("read only")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) =
            error("read only")
    }
}
