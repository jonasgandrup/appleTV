package app.lumen.core.apps

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineDispatcher

class ArtworkPipelineTest {
    @Test fun coalescesSharedUrlsAcrossBatchesAndRetainsOrder() = runBlocking {
        val pipeline = ArtworkPipeline(1, coroutineContext[ContinuationInterceptor] as CoroutineDispatcher)
        val reads = mutableListOf<Int>()
        val results = pipeline.load(listOf(listOf(3, 5), emptyList(), listOf(5, 6), listOf(3)), {
            reads.add(it)
            if (it == 6) null else byteArrayOf(it.toByte())
        }) { _, images -> images.map { it[0].toInt() } }
        assertEquals(listOf(3, 5, 6), reads)
        assertEquals(listOf(listOf(3, 5), emptyList(), listOf(5), listOf(3)), results)
    }

    @Test fun limitsReadThroughDecodeAcrossRowsAndReleasesSlotsOnCancellation() = runBlocking {
        val pipeline = ArtworkPipeline(2, coroutineContext[ContinuationInterceptor] as CoroutineDispatcher)
        val busy = CompletableDeferred<Unit>()
        var reads = 0
        val rows = List(3) {
            async {
                pipeline.load(List(10) { listOf(it) }, { reads++; byteArrayOf() }) { _, _ ->
                    if (reads == 2) busy.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
            }
        }
        withTimeout(2000) { busy.await() }
        yield()
        assertEquals(2, reads)
        rows.forEach { it.cancelAndJoin() }
        val restored = withTimeout(2000) {
            pipeline.load(listOf(listOf(1)), { byteArrayOf(1) }) { _, images -> images.size }
        }
        assertEquals(listOf(1), restored)
    }
}
