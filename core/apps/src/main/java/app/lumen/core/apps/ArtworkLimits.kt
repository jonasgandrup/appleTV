package app.lumen.core.apps

import java.io.ByteArrayOutputStream
import java.io.InputStream

// Four concurrent tiles can each have a poster and a thumbnail. Don't size
// allocations from a remote Content-Length or a provider's available().
internal const val MAX_ART_BYTES = 3 * 1024 * 1024

internal fun InputStream.readArtwork(limit: Int = MAX_ART_BYTES): ByteArray? {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    val result = ByteArrayOutputStream(DEFAULT_BUFFER_SIZE)
    while (true) {
        val remaining = limit - result.size()
        val count = read(buffer, 0, minOf(buffer.size, remaining + 1))
        if (count < 0) return if (result.size() == 0) null else result.toByteArray()
        if (count == 0 || count > remaining) return null
        result.write(buffer, 0, count)
    }
}

// Limit the intermediate bitmap too. Sampling by crop width alone can
// decode an enormous panorama only to discard nearly all of it.
internal fun artworkSample(w: Int, h: Int, width: Int, height: Int): Int {
    var sample = 1
    while (w / sample / 2 >= width && h / sample / 2 >= height) sample *= 2
    while ((w - 1L) / sample >= 4096 || (h - 1L) / sample >= 4096 ||
        ((w - 1L) / sample + 1) * ((h - 1L) / sample + 1) > 2_500_000L
    ) sample *= 2
    return sample
}
