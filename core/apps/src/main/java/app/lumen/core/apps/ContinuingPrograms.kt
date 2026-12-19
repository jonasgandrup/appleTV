package app.lumen.core.apps

import kotlinx.coroutines.CancellationException

/**
 * Preserve each app's limit before filtering watchlist items, and use the installed
 * app order to break ties. Some vendor providers only allow a package-qualified URI.
 */
internal fun continuingPrograms(
    packages: List<String>,
    limit: Int,
    readAll: () -> List<Pair<String, Program>>?,
    readPackage: (String) -> List<Program>,
    onFailure: (String) -> List<Program> = { emptyList() },
): List<Pair<String, Program>> {
    if (packages.isEmpty()) return emptyList()
    val grouped = providerRead(readAll)?.groupBy({ it.first }, { it.second })
    return packages.flatMap { name ->
        val programs = if (grouped == null) providerRead { readPackage(name) } ?: onFailure(name)
        else grouped[name].orEmpty().sortedByDescending { it.rank }.take(limit)
        programs.filter { it.isContinuing }.map { name to it }
    }.sortedByDescending { it.second.rank }
}

private inline fun <T> providerRead(read: () -> T): T? = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: RuntimeException) {
    null
}

private val spaces = Regex("""\s+""")

/** Collapse copies within one provider before limiting or applying removals, so stale copies stay hidden. */
internal fun uniquePrograms(rows: List<Pair<String, Program>>, removed: Map<String, String>): List<Pair<String, Program>> {
    val result = mutableListOf<Pair<String, Program>>()
    val seen = mutableMapOf<Triple<String, String, String?>, Int>()
    for ((owner, item) in rows.sortedByDescending { it.second.rank }) {
        val title = item.title.trim().lowercase().replace(spaces, " ")
        val identity = when {
            !item.isContinuing -> null
            item.contentId != null -> "id:" + item.contentId
            title.isNotEmpty() && item.episode != null -> "show:$title"
            title.isNotEmpty() && item.intentUri != null -> "link:$title|" + item.intentUri
            else -> null
        }
        val index = identity?.let { seen.putIfAbsent(Triple(owner, it, item.episode?.lowercase()), result.size) }
        if (index == null) {
            result.add(owner to item)
        } else {
            // Keep the latest progress. Only borrow a missing playback link with a matching provider ID.
            val newest = result[index].second
            if (newest.intentUri == null && item.intentUri != null && item.contentId != null) {
                result[index] = owner to newest.copy(intentUri = item.intentUri)
            }
        }
    }
    return result.filterNot { (owner, item) -> removed[programKey(owner, item.title)] == item.place }
}
