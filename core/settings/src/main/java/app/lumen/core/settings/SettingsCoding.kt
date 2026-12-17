package app.lumen.core.settings

import app.lumen.core.wallpaper.GradientPreset
import app.lumen.core.wallpaper.Wallpaper
import org.json.JSONArray
import org.json.JSONObject

/*
 * How settings are written down in the settings store. Whatever was written by an earlier version has to
 * keep reading back the same, so change these only alongside a test of the old form. A value that can't
 * be read back gives what's there when nothing was saved, rather than failing: the settings are read on
 * every start, so one bad value would otherwise keep the launcher from starting at all.
 */

/** How many removed programs are remembered; the oldest are forgotten first. */
internal const val MAX_REMOVED_PROGRAMS = 200

// Package names never contain newlines, so a newline-joined string keeps order cheaply.
internal fun String?.decodeList(): List<String> = this?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
internal fun List<String>.encodeList(): String = joinToString("\n")

// Newest last, so the oldest are the ones dropped once there are too many to be worth keeping. That
// order survives being read back because Android's JSONObject keeps its keys in the order they were put.
internal fun Map<String, String>.encodeRemoved(): String = JSONObject().also { json ->
    entries.toList().takeLast(MAX_REMOVED_PROGRAMS).forEach { (key, place) -> json.put(key, place) }
}.toString()

internal fun String?.decodeRemoved(): Map<String, String> {
    if (this == null) return emptyMap()
    val json = runCatching { JSONObject(this) }.getOrNull() ?: return emptyMap()
    return buildMap { json.keys().forEach { key -> (json.opt(key) as? String)?.let { put(key, it) } } }
}

// JSON, since a folder's name can hold any character.
internal fun List<AppFolder>.encodeFolders(): String = JSONArray().also { array ->
    forEach { folder ->
        array.put(
            JSONObject()
                .put("id", folder.id)
                .put("name", folder.name)
                .put("apps", JSONArray(folder.apps)),
        )
    }
}.toString()

/** A folder that can't be read is left out, rather than losing the others with it. */
internal fun String?.decodeFolders(): List<AppFolder> {
    if (this == null) return emptyList()
    val array = runCatching { JSONArray(this) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { i ->
        runCatching {
            val folder = array.getJSONObject(i)
            val apps = folder.getJSONArray("apps")
            AppFolder(folder.getString("id"), folder.getString("name"), List(apps.length()) { apps.getString(it) })
        }.getOrNull()
    }
}

private const val GRADIENT = "gradient:"
private const val IMAGE = "image:"

internal fun String?.decodeWallpaper(): Wallpaper = when {
    this == null -> Wallpaper.Default
    startsWith(GRADIENT) ->
        GradientPreset.entries.find { it.name == removePrefix(GRADIENT) }?.let { Wallpaper.Gradient(it) } ?: Wallpaper.Default
    startsWith(IMAGE) -> Wallpaper.Image(removePrefix(IMAGE))
    else -> Wallpaper.Default
}

internal fun Wallpaper.encode(): String = when (this) {
    is Wallpaper.Gradient -> GRADIENT + preset.name
    is Wallpaper.Image -> IMAGE + path
}
