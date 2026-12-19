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
): List<Pair<String, Program>> {
    if (packages.isEmpty()) return emptyList()
    val grouped = providerRead(readAll)?.groupBy({ it.first }, { it.second })
    return packages.flatMap { name ->
        val programs = if (grouped == null) providerRead { readPackage(name) }.orEmpty()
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
