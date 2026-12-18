package app.lumen.core.apps

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfCacheTest {
    private var time = 0L
    private val cache = ShelfCache { time }
    private val art = ShelfArt("a", emptyList(), "Up Next")
    private var reads = 0

    private suspend fun read(app: String = "a", force: Boolean = false, load: suspend () -> ShelfArt? = { art }) =
        cache.read(app, force, trustsChanges = true) {
            reads++
            ShelfRead(load(), complete = true)
        }

    @Test
    fun focusSharesAnInFlightReadWithReadAhead() = runTest {
        val ready = CompletableDeferred<Unit>()
        val ahead = async(start = CoroutineStart.UNDISPATCHED) {
            read {
                ready.await()
                art
            }
        }
        val focused = async(start = CoroutineStart.UNDISPATCHED) { read() }
        // Another app can still be read, including a row with nothing to show.
        assertNull(read("b") { null })
        assertNull(read("b"))
        ready.complete(Unit)
        assertSame(art, ahead.await())
        assertSame(art, focused.await())
        assertEquals(2, reads)
    }

    @Test
    fun aChangeDuringAReadKeepsTheResultVisibleButStale() = runTest {
        read {
            cache.expireAll()
            art
        }
        assertSame(art, cache.peek("a"))
        read()
        read()
        assertEquals(2, reads)
    }

    @Test
    fun removingAProgramExpiresOnlyItsApp() = runTest {
        read()
        read("b") { null }
        cache.expire("a")
        read()
        assertNull(read("b"))
        assertEquals(3, reads)
    }

    @Test
    fun releasingRowsDuringAReadDoesNotRefillTheCache() = runTest {
        read {
            cache.clear()
            art
        }
        assertNull(cache.peek("a"))
        read()
        assertEquals(2, reads)
    }

    @Test
    fun partialReadsExpireEvenWhenTheProviderIsTrusted() = runTest {
        cache.read("a", force = false, trustsChanges = true) { ShelfRead(art, complete = false) }
        assertTrue(cache.isIncomplete("a"))
        assertSame(art, read())
        assertEquals(0, reads)
        time += 30_000L
        read()
        time += 3_600_000L
        read()
        assertEquals(1, reads)
        read(force = true)
        assertEquals(2, reads)
    }
}
