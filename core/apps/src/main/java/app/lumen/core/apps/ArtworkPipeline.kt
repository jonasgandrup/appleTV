package app.lumen.core.apps

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Bound work from the first download through the last bitmap upload across
 * visible and speculative rows. Dispatcher limits alone still let every
 * compressed image in every row accumulate while the decoder is busy.
 */
internal class ArtworkPipeline(parallelism: Int, private val io: CoroutineDispatcher) {
    private val slots = Semaphore(parallelism)

    suspend fun <K, T> load(
        requests: List<List<K>>,
        read: (K) -> ByteArray?,
        consume: suspend (Int, List<ByteArray>) -> T,
    ): List<T> = coroutineScope {
        val uses = requests.flatten().groupingBy { it }.eachCount().toMutableMap()
        val pending = mutableMapOf<K, kotlinx.coroutines.Deferred<ByteArray?>>()
        requests.mapIndexed { index, keys ->
            async {
                slots.withPermit {
                    val downloads = synchronized(pending) {
                        keys.map { key ->
                            val download = pending.getOrPut(key) { this@coroutineScope.async(io) { read(key) } }
                            val left = uses.getValue(key) - 1
                            uses[key] = left
                            // Only keep the shared handle until the last consumer takes it.
                            if (left == 0) pending.remove(key)
                            download
                        }
                    }
                    consume(index, downloads.awaitAll().filterNotNull())
                }
            }
        }.awaitAll()
    }
}
