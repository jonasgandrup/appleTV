package app.lumen.core.apps

import java.io.InputStream

// Four concurrent tiles can each have a poster and a thumbnail. Don't size
// allocations from a remote Content-Length or a provider's available().
internal const val MAX_ART_BYTES = 3 * 1024 * 1024

internal fun InputStream.readArtwork(limit: Int = MAX_ART_BYTES): ByteArray? {
    // Fill chunks directly. Growing a single output stream repeatedly copies
    // all earlier bytes, and can reserve 4 MiB for a 3 MiB poster.
    val chunks = ArrayList<ByteArray>()
    var total = 0
    var buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var used = 0
    while (true) {
        val remaining = limit - total
        val count = read(buffer, used, minOf(buffer.size - used, remaining + 1))
        if (count < 0) break
        if (count == 0 || count > remaining) return null
        total += count
        used += count
        if (used == buffer.size) {
            chunks.add(buffer)
            buffer = ByteArray(minOf(buffer.size * 2, 64 * 1024, limit - total + 1))
            used = 0
        }
    }
    if (total == 0) return null
    if (chunks.isEmpty()) return buffer.copyOf(used)
    if (chunks.size == 1 && used == 0) return chunks.first()
    val result = ByteArray(total)
    var offset = 0
    for (chunk in chunks) {
        chunk.copyInto(result, offset)
        offset += chunk.size
    }
    buffer.copyInto(result, offset, endIndex = used)
    return result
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
