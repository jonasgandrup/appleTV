package app.lumen.core.apps

import android.content.ContentResolver
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Keep earlier tiles only for apps whose own query failed. An empty successful query clears them. */
internal data class WatchNextResult(
    val candidates: List<Pair<String, Program>>,
    val failed: Set<String> = emptySet(),
)

/** Reads the provider on the caller's IO dispatcher, isolating compatibility handling from artwork. */
internal class WatchNextReader(
    private val resolver: ContentResolver,
    private val hidden: (String, String, String) -> Boolean,
) {
    fun forApp(app: String, continuingOnly: Boolean): List<Program> =
        resolver.readPrograms(ProgramTable.WatchNext, app, PER_APP, continuingOnly) { title, place ->
            hidden(app, title, place)
        }

    suspend fun across(apps: List<String>): WatchNextResult {
        if (apps.size > 1) {
            try {
                return WatchNextResult(resolver.readContinuing(apps, PER_APP, hidden))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Combined Watch Next unavailable, reading apps separately", e)
            }
        }
        val failed = mutableSetOf<String>()
        val candidates = apps.flatMap { app ->
            currentCoroutineContext().ensureActive()
            try {
                forApp(app, continuingOnly = true).map { app to it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cannot read Watch Next for $app", e)
                failed += app
                emptyList()
            }
        }
        return WatchNextResult(candidates, failed)
    }

    private companion object {
        const val PER_APP = 8
        const val TAG = "WatchNext"
    }
}
