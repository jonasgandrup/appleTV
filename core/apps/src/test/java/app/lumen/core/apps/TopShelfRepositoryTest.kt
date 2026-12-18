package app.lumen.core.apps

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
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
    @Test
    fun upNextOnlyNeverQueriesPreviewChannelsEvenWhenWatchNextIsEmpty() = runTest {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(TopShelfRepository.PERMISSION)
        val watch = ProgramTable.WatchNext.uri
        val preview = ProgramTable.Preview.uri
        val provider = Robolectric.setupContentProvider(RecordingProvider::class.java, watch.authority!!)
        val source = TopShelfRepository(context, backgroundScope, object : RemovedProgramsStore {
            override suspend fun load() = emptyMap<String, String>()
            override suspend fun save(removed: Map<String, String>) = Unit
        })
        source.load(ShelfKey("example", upNextOnly = true))
        assertEquals(listOf(watch.path), provider.queries)
        source.load(ShelfKey("example"))
        assertEquals(listOf(watch.path, watch.path, preview.path), provider.queries)
    }

    class RecordingProvider : ContentProvider() {
        val queries = mutableListOf<String?>()
        override fun onCreate() = true
        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): MatrixCursor {
            queries += uri.path
            return MatrixCursor(requireNotNull(projection))
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?) = error("read only")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = error("read only")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) =
            error("read only")
    }
}
