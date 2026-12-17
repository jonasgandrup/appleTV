package app.lumen.core.apps

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemovedProgramsTest {

    /** Holds what was saved; [load] and [save] wait on the gates when they're set. */
    private class FakeStore(var saved: Map<String, String> = emptyMap()) : RemovedProgramsStore {
        var loadGate: CompletableDeferred<Unit>? = null
        var saveGate: CompletableDeferred<Unit>? = null
        var failLoad = false
        var failSaves = 0
        val saves = mutableListOf<Map<String, String>>()

        override suspend fun load(): Map<String, String> {
            loadGate?.await()
            if (failLoad) error("unreadable")
            return saved
        }

        override suspend fun save(removed: Map<String, String>) {
            saveGate?.await()
            if (failSaves > 0) {
                failSaves--
                error("disk full")
            }
            saves += removed
            saved = removed
        }
    }

    private val logged = mutableListOf<String>()

    private fun TestScope.removedPrograms(store: FakeStore) =
        RemovedPrograms(store, backgroundScope, log = { message, _ -> logged += message })

    private val key = programKey("tv.app", "Show")

    @Test
    fun `a program removed before stays hidden until where the user is in it moves on`() = runTest {
        val removed = removedPrograms(FakeStore(mapOf(key to "S1E2")))
        removed.awaitRead()
        assertTrue(removed.hides("tv.app", "Show", "S1E2"))
        assertFalse(removed.hides("tv.app", "Show", "S1E3"))
        assertFalse(removed.hides("tv.app", "Other", "S1E2"))
    }

    @Test
    fun `reads wait until what was removed before is known`() = runTest {
        val store = FakeStore(mapOf(key to "S1E2")).apply { loadGate = CompletableDeferred() }
        val removed = removedPrograms(store)
        val read = async { removed.awaitRead() }
        runCurrent()
        assertFalse(read.isCompleted)
        store.loadGate!!.complete(Unit)
        read.await()
        assertTrue(removed.hides("tv.app", "Show", "S1E2"))
    }

    @Test
    fun `a removal is saved after the ones before it`() = runTest {
        val store = FakeStore(mapOf("old" to "1"))
        val removed = removedPrograms(store)
        removed.awaitRead()
        removed.add("tv.app", "Show", "S1E2")
        runCurrent()
        assertEquals(listOf("old" to "1", key to "S1E2"), store.saved.toList())
    }

    @Test
    fun `removing a program again moves it to the newest`() = runTest {
        val store = FakeStore(mapOf(key to "S1E1", "old" to "1"))
        val removed = removedPrograms(store)
        removed.awaitRead()
        removed.add("tv.app", "Show", "S1E2")
        runCurrent()
        assertEquals(listOf("old" to "1", key to "S1E2"), store.saved.toList())
    }

    @Test
    fun `a removal while the saved ones are being read isn't lost`() = runTest {
        val store = FakeStore(mapOf("old" to "1")).apply { loadGate = CompletableDeferred() }
        val removed = removedPrograms(store)
        runCurrent()
        removed.add("tv.app", "Show", "S1E2")
        store.loadGate!!.complete(Unit)
        removed.awaitRead()
        runCurrent()
        assertTrue(removed.hides("tv.app", "Show", "S1E2"))
        assertEquals(listOf("old" to "1", key to "S1E2"), store.saved.toList())
    }

    @Test
    fun `nothing is saved at start, and removals during a save end with the latest saved`() = runTest {
        val store = FakeStore(mapOf("old" to "1"))
        val removed = removedPrograms(store)
        removed.awaitRead()
        runCurrent()
        assertEquals(emptyList<Map<String, String>>(), store.saves)

        store.saveGate = CompletableDeferred()
        removed.add("tv.app", "A", "1")
        runCurrent()
        removed.add("tv.app", "B", "1")
        removed.add("tv.app", "C", "1")
        store.saveGate!!.complete(Unit)
        runCurrent()
        // The first save, then only the latest of what came during it.
        assertEquals(2, store.saves.size)
        assertEquals(4, store.saved.size)
    }

    @Test
    fun `reads go ahead when what was removed before can't be read`() = runTest {
        val removed = removedPrograms(FakeStore().apply { failLoad = true })
        removed.awaitRead()
        assertFalse(removed.hides("tv.app", "Show", "S1E2"))
        assertEquals(1, logged.size)
    }

    @Test
    fun `a save that fails is said, and the next removal saves everything`() = runTest {
        val store = FakeStore().apply { failSaves = 1 }
        val removed = removedPrograms(store)
        removed.awaitRead()
        removed.add("tv.app", "A", "1")
        runCurrent()
        assertEquals(1, logged.size)
        removed.add("tv.app", "B", "1")
        runCurrent()
        assertEquals(2, store.saved.size)
    }
}
