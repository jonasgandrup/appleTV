package app.lumen.core.wallpaper

/** What's behind the home screen: one of the built-in gradients, or a picture from the [WallpaperLibrary]. */
sealed interface Wallpaper {
    data class Gradient(val preset: GradientPreset) : Wallpaper
    data class Image(val path: String) : Wallpaper

    companion object {
        val Default: Wallpaper = Gradient(GradientPreset.Lagoon)
    }
}

enum class GradientPreset(val displayName: String, val stops: List<Long>, val glow: Long, val accent: Long) {
    Lagoon("Lagoon", listOf(0xFF071230, 0xFF0C2C63, 0xFF0B0E2E), 0xFF2F9BFF, 0xFF7B3FF2),
    Midnight("Midnight", listOf(0xFF05070D, 0xFF0E1526, 0xFF05060A), 0xFF2A3B6B, 0xFF1B2A5C),
    Aurora("Aurora", listOf(0xFF03100F, 0xFF0B2E33, 0xFF120C24), 0xFF1F9A8E, 0xFF5B2A86),
    Dusk("Dusk", listOf(0xFF0D0714, 0xFF2A1438, 0xFF1A0A12), 0xFFB04A86, 0xFFC8603C),
    Ember("Ember", listOf(0xFF0E0606, 0xFF2E120C, 0xFF0A0505), 0xFFC4582A, 0xFF8E1F2E),
    Ocean("Ocean", listOf(0xFF020A14, 0xFF07264A, 0xFF030A14), 0xFF1E6FC8, 0xFF0F8FA8),
    Graphite("Graphite", listOf(0xFF0A0A0B, 0xFF1C1C1F, 0xFF080809), 0xFF55555E, 0xFF35353C),
}
