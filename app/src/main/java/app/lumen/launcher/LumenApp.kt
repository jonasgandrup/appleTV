package app.lumen.launcher

import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.lumen.core.designsystem.LocalUiSounds
import app.lumen.feature.home.HomePanel
import app.lumen.feature.home.HomeScreen
import app.lumen.feature.home.HomeViewModel
import app.lumen.feature.settings.SettingsScreen
import app.lumen.feature.settings.SettingsViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first

private enum class Destination { Home, Settings }

@Composable
fun LumenApp(
    container: AppContainer,
    homePresses: Flow<Boolean>,
    panelRequests: MutableSharedFlow<HomePanel>,
    window: Window,
    initialScan: Boolean,
) {
    // Keep the launcher mark visible during cold discovery. No timer or partial
    // app list. Home's ReportDrawnWhen still waits for the real focus request.
    var scanning by remember { mutableStateOf(initialScan) }
    if (scanning) {
        // The icon is a single ring. Match ic_launcher_foreground at its
        // intrinsic size without parsing a vector or allocating its cache.
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color.Black)
            drawCircle(Color.White, radius = 17.dp.toPx(), style = Stroke(5.dp.toPx()))
        }
        LaunchedEffect(container) {
            withFrameNanos { }
            container.home.first { !it.loading }
            scanning = false
        }
        return
    }
    var destination by rememberSaveable { mutableStateOf(Destination.Home) }
    val report by container.profiler.report.collectAsStateWithLifecycle()
    val record = destination == Destination.Home && report?.enabled == true
    LifecycleResumeEffect(record, window) {
        val stop = if (record) container.profiler.start(window) else null
        onPauseOrDispose { stop?.invoke() }
    }
    // Re-broadcast Home presses to the home screen only once it's showing. Coming back from an app
    // isn't one: focus stays on the tile the app was opened from, as on tvOS.
    val homeScreenPresses = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }

    LaunchedEffect(homePresses) {
        homePresses.collect { fromApp ->
            when {
                destination != Destination.Home -> destination = Destination.Home
                !fromApp -> homeScreenPresses.tryEmit(Unit)
            }
        }
    }

    // Both remote shortcuts open panels on the home screen, even from Settings.
    LaunchedEffect(panelRequests) {
        panelRequests.collect { destination = Destination.Home }
    }

    val sounds by container.sounds.collectAsStateWithLifecycle()
    // Keeps the home screen's scroll position while Settings is open, so coming back lands where it left off.
    val saved = rememberSaveableStateHolder()
    // Where the Settings tile was when it was selected, as a place on the screen, so Settings can grow
    // out of it and shrink back into it, the way apps do from their tiles.
    var screen by remember { mutableStateOf(IntSize.Zero) }
    var settingsOrigin by remember { mutableStateOf(TransformOrigin.Center) }

    // A launcher has nowhere to go back to: Back on home does nothing.
    BackHandler(enabled = true) {
        if (destination != Destination.Home) destination = Destination.Home
    }

    // Only touched with click sounds on, so they're never set up, nor their sounds made, for someone who turned them off.
    CompositionLocalProvider(LocalUiSounds provides sounds) {
        val transition = updateTransition(destination, label = "destination")
        transition.AnimatedContent(
            transitionSpec = {
                val grow = tween<Float>(SETTINGS_ZOOM_MS, easing = FastOutSlowInEasing)
                if (targetState == Destination.Settings) {
                    // Home stays lit behind Settings until it's covered, so Settings never grows over black.
                    (fadeIn(tween(SETTINGS_FADE_MS)) + scaleIn(grow, initialScale = SETTINGS_TILE_SCALE, transformOrigin = settingsOrigin)) togetherWith
                        fadeOut(snap(delayMillis = SETTINGS_ZOOM_MS))
                } else {
                    // Settings stays in front as it leaves, so it's seen going back into its tile.
                    (fadeIn(tween(SETTINGS_FADE_MS)) togetherWith
                        (fadeOut(tween(SETTINGS_FADE_MS, delayMillis = SETTINGS_ZOOM_MS - SETTINGS_FADE_MS)) +
                            scaleOut(grow, targetScale = SETTINGS_TILE_SCALE, transformOrigin = settingsOrigin)))
                        .apply { targetContentZIndex = -1f }
                }
            },
            modifier = Modifier.fillMaxSize()
                .onPreviewKeyEvent { event ->
                    // Observe the same dispatch as the focused tile without consuming it.
                    if (record) container.profiler.onKey(event.nativeKeyEvent)
                    false
                }
                .onSizeChanged { screen = it }
                .drawBehind {
                    // Both screens can be translucent while Settings shrinks back into its tile.
                    if (transition.isRunning || transition.currentState != transition.targetState) drawRect(Color.Black)
                },
        ) { target ->
            saved.SaveableStateProvider(target.name) {
                when (target) {
                    Destination.Home -> HomeScreen(
                        viewModel = viewModel(factory = HomeViewModel.factory(container.home, container.launcher, container.settings, container.wallpapers, container.topShelf)),
                        homePresses = homeScreenPresses,
                        panelRequests = panelRequests,
                        onOpenSettings = { tile ->
                            settingsOrigin = if (tile.isEmpty || screen == IntSize.Zero) {
                                TransformOrigin.Center
                            } else {
                                TransformOrigin(
                                    (tile.center.x / screen.width).coerceIn(0f, 1f),
                                    (tile.center.y / screen.height).coerceIn(0f, 1f),
                                )
                            }
                            destination = Destination.Settings
                        },
                    )
                    Destination.Settings -> SettingsScreen(
                        profiler = container.profiler,
                        viewModel = viewModel(factory = SettingsViewModel.factory(container.settings, container.apps, container.wallpapers)),
                    )
                }
            }
        }
    }
}

/** About a tile's share of the screen, so Settings starts at the size of the tile it grows from. */
private const val SETTINGS_TILE_SCALE = 0.16f
private const val SETTINGS_ZOOM_MS = 380
private const val SETTINGS_FADE_MS = 220
