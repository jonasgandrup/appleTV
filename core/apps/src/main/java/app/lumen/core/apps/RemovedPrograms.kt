package app.lumen.core.apps

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the programs the user removed are kept between runs. See [RemovedPrograms]. */
interface RemovedProgramsStore {
    /** Where the user was in each removed program when they removed it, by program, the oldest removal first. */
    suspend fun load(): Map<String, String>

    suspend fun save(removed: Map<String, String>)
}

/**
 * The programs the user removed from Continue Watching, and where they were in each then. Apps' own lists
 * can't be changed from here, so a removed program is hidden until that place changes: see [hides].
 *
 * Read from [store] once, at start, and saved to it after each removal, one save at a time, so the latest
 * is the one that stays.
 */
internal class RemovedPrograms(
    private val store: RemovedProgramsStore,
    scope: CoroutineScope,
    private val log: (String, Throwable) -> Unit = { message, e -> Log.w(TAG, message, e) },
) {
    private val removed = MutableStateFlow<Map<String, String>>(emptyMap())
    private val read = CompletableDeferred<Unit>()

    init {
        scope.launch {
            try {
                val saved = loadSaved()
                // Anything removed while that was being read is newer, so it goes after.
                removed.update { meanwhile -> saved - meanwhile.keys + meanwhile }
                read.complete(Unit)
                saveChanges(saved)
            } finally {
                // Reads wait for this, so it's done however this ends, rather than leaving them waiting.
                read.complete(Unit)
            }
        }
    }

    private suspend fun loadSaved(): Map<String, String> = try {
        store.load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("Couldn't read the programs removed before, so they can show again", e)
        emptyMap()
    }

    /** Saves each change from [saved] on, one at a time. One that comes during a save waits, and only the latest is saved. */
    private suspend fun saveChanges(saved: Map<String, String>) {
        var stored = saved
        removed.collect { latest ->
            if (latest == stored) return@collect
            try {
                store.save(latest)
                stored = latest
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Couldn't save the programs removed, so they'll show again after a restart", e)
            }
        }
    }

    /** Returns once what was removed before is known, so a read can't show any of it. */
    suspend fun awaitRead() = read.await()

    /** Whether the user removed this program while it was at [place], so it stays hidden. */
    fun hides(packageName: String, title: String?, place: String): Boolean =
        removed.value.hides(packageName, title, place)

    /** Hides the program until where the user is in it moves on from [place]. */
    fun add(packageName: String, title: String?, place: String) {
        val key = programKey(packageName, title)
        // Taken out first, so the newest removal goes last and is the last to be forgotten.
        removed.update { it - key + (key to place) }
    }

    private companion object {
        const val TAG = "RemovedPrograms"
    }
}
