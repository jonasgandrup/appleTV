package app.lumen.core.apps

/** Only the missing posters enter the bounded pipeline. A cached row stays
 * responsive even when every download slot is busy on another shelf. */
internal suspend fun <T : Any> programRow(
    programs: List<Pair<String, Program>>,
    previous: List<Pair<String, Program>>,
    reuse: (Int, Program) -> T,
    fetch: suspend (List<Pair<String, Program>>) -> List<T?>,
): List<T?> {
    if (programs.isEmpty()) return emptyList()
    if (previous.isEmpty()) return fetch(programs)
    val missing = mutableListOf<Pair<String, Program>>()
    val result = programs.mapTo(ArrayList(programs.size)) { entry ->
        val (pkg, program) = entry
        val index = previous.indexOfFirst { (owner, old) ->
            pkg == owner && old.title == program.title && old.episode == program.episode &&
                old.contentId == program.contentId && old.art == program.art
        }
        if (index >= 0) reuse(index, program) else {
            missing.add(entry)
            null
        }
    }
    if (missing.isNotEmpty()) {
        val replacements = fetch(missing).iterator()
        for (i in result.indices) {
            if (result[i] != null) continue
            result[i] = replacements.next()
            if (result[i] != null) continue
            // A signed image link may expire. Keep the last known poster
            // only with a matching program, and keep its URI so we retry.
            val (pkg, program) = programs[i]
            val fallback = previous.indexOfFirst { (owner, old) ->
                owner == pkg && old.title == program.title && old.episode == program.episode &&
                    old.contentId == program.contentId && (old.contentId != null ||
                    old.episode != null || old.intentUri != null && old.intentUri == program.intentUri)
            }
            if (fallback >= 0) {
                result[i] = reuse(fallback, program.copy(art = previous[fallback].second.art))
            }
        }
    }
    return result
}

/**
 * Loads the [visible] start of a new row and shows it before starting on the rest, which is off the edge
 * of the screen. Otherwise one slow poster nobody can see yet holds back the whole row. [show] says
 * whether the row still wants them; null when it doesn't.
 */
internal suspend fun <P, T : Any> visibleFirst(
    programs: List<P>,
    visible: Int,
    show: (List<T>) -> Boolean,
    load: suspend (List<P>) -> List<T?>,
): List<T?>? {
    if (programs.size <= visible) return load(programs)
    val first = load(programs.take(visible))
    if (!show(first.filterNotNull())) return null
    return first + load(programs.drop(visible))
}

/** Episodes can share the same series artwork. Decode and upload each
 * distinct set of candidates once, then restore the provider's order. */
internal suspend fun <K, T> loadDistinctArtwork(keys: List<K>, load: suspend (List<K>) -> List<T>): List<T> {
    val unique = keys.distinct()
    if (unique.size == keys.size) return load(keys)
    val images = load(unique)
    val byKey = unique.zip(images).toMap()
    return keys.map { byKey.getValue(it) }
}
