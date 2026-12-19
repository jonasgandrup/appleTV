package app.lumen.core.apps

/** Coalesce broadcasts without dropping package names. Drain before querying
 * so a change during icon rendering is still pending for the next scan. */
internal class PackageChanges {
    private val pending = linkedSetOf<String>()
    private var initial = true

    @Synchronized fun mark(name: String) {
        pending.add(name)
    }

    /** Null requests the initial full scan. An empty set needs no query. */
    @Synchronized fun drain(): Set<String>? {
        val batch = if (initial) null else pending.toSet()
        initial = false
        pending.clear()
        return batch
    }
}
