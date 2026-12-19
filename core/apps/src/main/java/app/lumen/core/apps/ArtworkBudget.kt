package app.lumen.core.apps

/** One budget for the shelf cache, in-flight work and retained Compose previews.
 * A full row of ten 782x440 posters plus glows costs about 14 MiB. Keep
 * room for the visible row and one adjacent preview on small TVs. */
internal enum class ArtworkBudget(
    val bytes: Long,
    val loadSlots: Int,
    val decodeSlots: Int,
    val neighbors: Int,
) {
    Compact(24L * 1024 * 1024, 2, 1, 1),
    Normal(48L * 1024 * 1024, 4, 2, 2);

    companion object {
        fun forDevice(lowRam: Boolean, memoryClassMb: Int): ArtworkBudget =
            if (lowRam || memoryClassMb in 1..128) Compact else Normal
    }
}
