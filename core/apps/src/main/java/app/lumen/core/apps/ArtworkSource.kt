package app.lumen.core.apps

import android.content.Context
import android.net.Uri
import android.net.http.HttpResponseCache
import android.util.Log
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/** Reads original image bytes on the bounded artwork IO dispatcher. */
internal class ArtworkSource(private val context: Context) {
    // Android's HTTP cache owns expiration, revalidation, eviction and atomic writes.
    // Install once on the first network read, never while creating the application.
    private val cache by lazy {
        try {
            HttpResponseCache.getInstalled()
                ?: HttpResponseCache.install(File(context.cacheDir, "artwork-http"), CACHE_BYTES)
        } catch (e: IOException) {
            Log.w(TAG, "Artwork cache unavailable", e)
            null
        }
    }
    private val reportedHit = AtomicBoolean()

    fun read(uri: Uri): ByteArray? = try {
        when (uri.scheme) {
            "http", "https" -> download(uri)
            // Content providers own permissions and freshness. Reopen their URIs
            // rather than making a persistent copy of access-controlled artwork.
            else -> context.contentResolver.openInputStream(uri)?.use { it.readArtwork() }
        }
    } catch (_: IOException) {
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: RuntimeException) {
        // A remote content provider can throw when its package is updating.
        Log.w(TAG, "Cannot read artwork from ${uri.scheme} provider", failure)
        null
    }

    private fun download(uri: Uri): ByteArray? {
        val disk = cache
        val connection = URL(uri.toString()).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = NETWORK_TIMEOUT_MS
            connection.readTimeout = NETWORK_TIMEOUT_MS
            connection.useCaches = true
            // Apps publish a new address for a new picture. One already on this TV is shown
            // without asking the network again, which right after a boot isn't up yet anyway.
            connection.setRequestProperty("Cache-Control", "max-stale=$MAX_STALE_SECONDS")
            val bytes = connection.inputStream.use { it.readArtwork() } ?: return null
            if (!reportedHit.get() && disk != null && disk.hitCount > 0 && reportedHit.compareAndSet(false, true)) {
                Log.d(TAG, "First cache hit after ${disk.networkCount} network requests")
            }
            bytes
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TAG = "ArtworkSource"
        const val CACHE_BYTES = 24L * 1024 * 1024
        const val NETWORK_TIMEOUT_MS = 4_000
        const val MAX_STALE_SECONDS = 7 * 24 * 60 * 60
    }
}
