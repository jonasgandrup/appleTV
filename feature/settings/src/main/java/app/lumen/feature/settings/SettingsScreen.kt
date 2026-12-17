package app.lumen.feature.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumen.core.designsystem.LocalGlassBackdrop
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType
import app.lumen.core.designsystem.WallpaperBackground
import app.lumen.core.designsystem.rememberFrostedWallpaper
import app.lumen.core.wallpaper.Wallpaper

/** Where a page sits in the tree, what it's for, and the picture beside its list. */
internal enum class SettingsPage(val title: String, val parent: SettingsPage?, @DrawableRes val glyph: Int, val description: String) {
    Main("Settings", null, R.drawable.ic_settings_glyph, "Make Atrium yours. Changes apply instantly."),
    Appearance("Appearance", Main, R.drawable.ic_settings_appearance, "How the home screen looks."),
    Wallpaper("Wallpaper", Appearance, R.drawable.ic_settings_appearance, "Pick a background for the home screen. Focus one to preview it."),
    Apps("Apps", Main, R.drawable.ic_settings_apps, "Which apps show on the home screen."),
    HiddenApps("Hidden Apps", Apps, R.drawable.ic_settings_apps, "Apps you've hidden from the home screen. Select one to bring it back."),
    Sound("Sound", Main, R.drawable.ic_settings_sound, "Interface sounds, and what's playing."),
    HomeButton("Remote and Home Button", Main, R.drawable.ic_settings_remote, "What the remote's Home button does."),
    System("System", Main, R.drawable.ic_settings_info, "This TV, and Atrium."),
}

/** What the column beside the list shows: tvOS keeps a large picture and the focused row's explanation there. */
internal data class SettingsVisual(@DrawableRes val glyph: Int, val text: String)

/**
 * Laid out as tvOS Settings is: a short list of topics, each leading to a page of its own, with a
 * large picture and the focused row's explanation beside it. Pages push in from the side they lead
 * to and go back the way they came. Always opens at the top, whatever was open last.
 */
@Composable
fun SettingsScreen(viewModel: SettingsViewModel) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf(SettingsPage.Main) }
    // The row each page was opened from, which takes focus again on the way back.
    var openedFrom by remember { mutableStateOf(emptyMap<SettingsPage, String>()) }
    var preview by remember { mutableStateOf<Wallpaper?>(null) }
    var visual by remember { mutableStateOf(SettingsVisual(page.glyph, page.description)) }

    fun open(target: SettingsPage, fromRow: String) {
        openedFrom = openedFrom + (page to fromRow)
        page = target
        visual = SettingsVisual(target.glyph, target.description)
    }

    BackHandler(enabled = page != SettingsPage.Main) {
        if (page == SettingsPage.Wallpaper) preview = null
        page = page.parent ?: SettingsPage.Main
    }

    // Lifted on the Wallpaper page, so what's being previewed can be judged.
    val dim by animateFloatAsState(if (page == SettingsPage.Wallpaper) WALLPAPER_PAGE_DIM else SETTINGS_DIM, tween(400), label = "settingsDim")
    Box(Modifier.fillMaxSize().background(LumenColors.Background)) {
        WallpaperBackground(preview ?: settings.wallpaper, Modifier.fillMaxSize())
        // Dark and even, as tvOS Settings is: the wallpaper only tints it, and the list needs no glass to stay readable.
        Spacer(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = dim) })

        // The page's name, small and centered at the top, like tvOS.
        AnimatedContent(
            targetState = page,
            transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(150)) },
            modifier = Modifier.align(Alignment.TopCenter).padding(top = LumenDimens.SafeVertical),
            label = "settingsHeading",
        ) { p -> LumenText(p.title, LumenType.Section, color = LumenColors.TextSecondary) }

        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = LumenDimens.SafeHorizontal, vertical = LumenDimens.SafeVertical)
                .padding(top = 28.dp),
        ) {
            Column(
                Modifier.weight(0.44f).fillMaxHeight(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // On the Wallpaper page the picture is the home screen itself, wearing whichever wallpaper is in focus.
                PageGlyph(visual.glyph, (preview ?: settings.wallpaper).takeIf { page == SettingsPage.Wallpaper })
                Spacer(Modifier.height(22.dp))
                // Holds its height, so the picture doesn't shift as descriptions of different lengths come and go.
                AnimatedContent(
                    targetState = visual.text,
                    transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(100)) },
                    modifier = Modifier.height(HintHeight),
                    contentAlignment = Alignment.TopCenter,
                    label = "settingsHint",
                ) { text ->
                    LumenText(
                        text,
                        LumenType.Caption,
                        color = LumenColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 280.dp),
                    )
                }
            }
            Spacer(Modifier.width(24.dp))
            // A plain list, no sheet behind it, as in tvOS Settings. Swatches still frost their own glass.
            CompositionLocalProvider(LocalGlassBackdrop provides rememberFrostedWallpaper(preview ?: settings.wallpaper)) {
                AnimatedContent(
                    targetState = page,
                    transitionSpec = {
                        // In from the side it leads to, and back the way it came.
                        val direction = if (targetState.parent == initialState) 1 else -1
                        val slide = tween<IntOffset>(320, easing = FastOutSlowInEasing)
                        (fadeIn(tween(260, delayMillis = 60)) + slideInHorizontally(slide) { direction * it / 10 }) togetherWith
                            (fadeOut(tween(140)) + slideOutHorizontally(slide) { -direction * it / 14 })
                    },
                    modifier = Modifier
                        .weight(0.56f)
                        .fillMaxHeight()
                        // Rows fade out at the edges as they scroll, rather than being cut off under the heading.
                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                        .drawWithContent {
                            drawContent()
                            val edge = ListFadeEdge.toPx() / size.height
                            drawRect(
                                Brush.verticalGradient(0f to Color.Transparent, edge to Color.Black, 1f - edge to Color.Black, 1f to Color.Transparent),
                                blendMode = BlendMode.DstIn,
                            )
                        },
                    label = "settingsPage",
                ) { p ->
                    val rows = SettingsRows(focusRow = openedFrom[p], glyph = p.glyph, onVisual = { visual = it })
                    when (p) {
                        SettingsPage.Main -> MainPage(rows, ::open)
                        SettingsPage.Appearance -> AppearancePage(rows, settings, viewModel, ::open)
                        SettingsPage.Wallpaper -> WallpaperPage(settings, viewModel, onPreview = { preview = it })
                        SettingsPage.Apps -> AppsPage(rows, settings, viewModel, ::open)
                        SettingsPage.HiddenApps -> HiddenAppsPage(viewModel)
                        SettingsPage.Sound -> SoundPage(rows, settings, viewModel)
                        SettingsPage.HomeButton -> HomeButtonPage(rows, settings, viewModel)
                        SettingsPage.System -> SystemPage(rows)
                    }
                }
            }
        }
    }
}

private const val SETTINGS_DIM = 0.72f
private const val WALLPAPER_PAGE_DIM = 0.35f
private val HintHeight = 84.dp
private val ListFadeEdge = 20.dp
internal val ListPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp)
