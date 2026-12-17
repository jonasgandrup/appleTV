package app.lumen.feature.settings

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.lumen.core.designsystem.GradientFill
import app.lumen.core.designsystem.drawGlassRim
import app.lumen.core.designsystem.rememberWallpaperImage
import app.lumen.core.wallpaper.Wallpaper

/**
 * The large picture beside the list, drawn as one of tvOS's graphite Settings tiles. With a
 * [wallpaper], it's a small home screen in that wallpaper instead, so a choice can be judged as it
 * will look rather than through the page's dim.
 */
@Composable
internal fun PageGlyph(@DrawableRes glyph: Int, wallpaper: Wallpaper? = null) {
    val shape = RoundedCornerShape(GlyphCorner)
    Box(
        Modifier
            .size(GlyphWidth, GlyphHeight)
            .clip(shape)
            .background(Brush.verticalGradient(0f to GlyphTop, 1f to GlyphBottom))
            .drawWithContent {
                drawContent()
                drawGlassRim(GlyphCorner, strength = 0.5f)
            },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(targetState = wallpaper ?: glyph, animationSpec = tween(200), label = "pageGlyph") { shown ->
            when (shown) {
                is Wallpaper -> MiniHomeScreen(shown)
                is Int -> Image(painterResource(shown), null, Modifier.size(GlyphIconSize))
            }
        }
    }
}

/** The home screen in miniature: [wallpaper] with the top row's glass and tiles sketched over it. */
@Composable
private fun MiniHomeScreen(wallpaper: Wallpaper) {
    Box(Modifier.fillMaxSize()) {
        when (wallpaper) {
            is Wallpaper.Gradient -> GradientFill(wallpaper.preset, Modifier.fillMaxSize())
            is Wallpaper.Image -> rememberWallpaperImage(wallpaper.path, maxWidth = MINI_HOME_DECODE_WIDTH)?.let {
                Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                val inset = size.width * 0.06f
                val dockHeight = size.height * 0.2f
                val dockTop = size.height * 0.68f
                drawRoundRect(
                    Color.White.copy(alpha = 0.16f),
                    topLeft = Offset(inset, dockTop),
                    size = Size(size.width - inset * 2, dockHeight),
                    cornerRadius = CornerRadius(dockHeight * 0.36f),
                )
                val gap = dockHeight * 0.16f
                val tileWidth = (size.width - inset * 2 - gap * (MINI_HOME_TILES + 1)) / MINI_HOME_TILES
                val tileHeight = dockHeight - gap * 2
                repeat(MINI_HOME_TILES) { i ->
                    drawRoundRect(
                        // The first stands a little brighter, as the tile in focus does.
                        Color.White.copy(alpha = if (i == 0) 0.92f else 0.5f),
                        topLeft = Offset(inset + gap + i * (tileWidth + gap), dockTop + gap),
                        size = Size(tileWidth, tileHeight),
                        cornerRadius = CornerRadius(tileHeight * 0.24f),
                    )
                }
            },
        )
    }
}

private const val MINI_HOME_TILES = 6
private const val MINI_HOME_DECODE_WIDTH = 500

private val GlyphWidth = 250.dp
private val GlyphHeight = 150.dp
private val GlyphCorner = 26.dp
private val GlyphIconSize = 76.dp
private val GlyphTop = Color(0xFF77777C)
private val GlyphBottom = Color(0xFF39393C)
