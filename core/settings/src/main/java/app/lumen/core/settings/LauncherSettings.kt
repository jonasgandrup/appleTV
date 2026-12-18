package app.lumen.core.settings

import app.lumen.core.wallpaper.Wallpaper

/** A folder of apps on the home screen, as on tvOS. [apps] are package names, in order. */
data class AppFolder(val id: String, val name: String, val apps: List<String>)

/** The home screen's arrangement as saved: the top row, the grid's order, and the folders. See [LauncherSettings]. */
data class HomeLayout(
    val favorites: List<String>,
    val gridOrder: List<String>,
    val folders: List<AppFolder>,
)

data class LauncherSettings(
    /** Ordered package names pinned to the Top Shelf. */
    val favorites: List<String> = emptyList(),
    val favoritesInitialized: Boolean = false,
    /** The order of the grid below the Top Shelf, as arranged by the user: package names and folder keys. Apps missing from it follow, in their usual order. */
    val gridOrder: List<String> = emptyList(),
    val folders: List<AppFolder> = emptyList(),
    /** The user's name, whose initial stands in for tvOS's profile picture. Blank shows a generic person. */
    val profileName: String = "",
    val hidden: Set<String> = emptySet(),
    val wallpaper: Wallpaper = Wallpaper.Default,
    /** Tint the background with the focused app's artwork. */
    val ambientBackdrop: Boolean = true,
    /** Restrict the top shelf to shows in progress and next or new episodes. */
    val upNextOnly: Boolean = false,
    val showClock: Boolean = true,
    /** Include apps without a TV (leanback) launcher activity. */
    val showPhoneApps: Boolean = false,
    /** Redirect the stock Google TV home to Lumen (needs the accessibility service). */
    val homeOverride: Boolean = true,
    /** Soft ticks when moving focus and selecting, like tvOS. */
    val navigationSounds: Boolean = true,
) {
    val home: HomeLayout get() = HomeLayout(favorites, gridOrder, folders)
}
