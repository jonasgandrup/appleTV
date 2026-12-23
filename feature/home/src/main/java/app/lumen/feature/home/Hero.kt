package app.lumen.feature.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy as LayerCompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.lumen.core.apps.AppInfo
import app.lumen.core.apps.ShelfArt
import app.lumen.core.apps.UpNextItem
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.designsystem.WallpaperBackground
import app.lumen.core.designsystem.backgroundFrosted
import app.lumen.core.designsystem.prepareFrostShader
import app.lumen.core.designsystem.renderGradient
import app.lumen.core.designsystem.tonedBlur
import app.lumen.core.settings.GradientPreset
import app.lumen.core.settings.Wallpaper
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * What sits on the stage above the dock: the focused app's row of programs, as tvOS's Top Shelf
 * shows a row of tiles for an app that has one. Up moves into it from the dock and Select plays. The
 * focused tile already says which app it belongs to, so nothing here repeats its name.
 */
@Composable
internal fun Hero(
    focused: State<AppInfo?>,
    shelfArt: State<ShelfArt?>,
    previewNeighbors: Int,
    onProgramOptions: (UpNextItem, Rect) -> Unit,
    onRecommendationFocused: (UpNextItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    // A cached switch changes only the fading rows. Reading the requested
    // shelf in composition would also rebuild the hero on the input frame.
    val previews = remember { ShelfPreviews<ShelfArt>() }
    var rows by remember { mutableStateOf(emptyList<ShelfArt>()) }
    var shown by remember { mutableStateOf<String?>(null) }
    var cleared by remember { mutableStateOf(true) }
    LaunchedEffect(shelfArt, previewNeighbors) {
        snapshotFlow { shelfArt.value?.takeIf { it.recommendations.isNotEmpty() } }
            .collectLatest { wanted ->
                val next = wanted?.packageName
                if (shown != next) {
                    shown = null
                    delay(90)
                }
                rows = previews.show(next, wanted, previewNeighbors)
                cleared = wanted == null
                shown = next
            }
    }
    Box(modifier) {
        for (target in rows) key(target.packageName) {
            val pkg = target.packageName
            val opacity = remember { mutableFloatStateOf(0f) }
            LaunchedEffect(pkg) {
                snapshotFlow {
                    when {
                        cleared -> ShelfVisibility.Hidden
                        shown == pkg -> ShelfVisibility.Arriving
                        else -> ShelfVisibility.Departing
                    }
                }.collectLatest { visibility ->
                    val from = opacity.floatValue
                    val to = if (visibility == ShelfVisibility.Arriving) 1f else 0f
                    if (visibility == ShelfVisibility.Hidden) {
                        opacity.floatValue = 0f
                    } else if (from != to) {
                        transitionFraction(if (to == 1f) 175 else 90) { t ->
                            opacity.floatValue = from + (to - from) * t
                        }
                    }
                }
            }
            val first = remember { FocusRequester() }
            val placed = remember { derivedStateOf { !cleared && opacity.floatValue > 0f } }
            UpNextRow(
                items = target.recommendations,
                heading = target.heading,
                firstTile = first,
                onOptions = onProgramOptions,
                onItemFocused = {
                    previews.visited = pkg
                    onRecommendationFocused(it)
                },
                canFocus = { !cleared && pkg == focused.value?.packageName },
                tileWidth = LumenDimens.ShelfRowTileWidth,
                tileHeight = LumenDimens.ShelfRowTileHeight,
                focusScale = SHELF_ROW_FOCUS_SCALE,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .offset(y = LumenDimens.SafeVertical - 6.dp)
                    .stageVisibility(opacity, placed),
            )
        }
    }
}

/** Large tiles grow less, so they stay clear of their neighbors. */
private const val SHELF_ROW_FOCUS_SCALE = 1.05f

/**
 * The [hero]'s own row of programs from its TV channels, once focus has rested on it for a moment, so
 * gliding along the dock doesn't fetch tiles for every app passed. A row already loaded shows at
 * once. Holds the last row until the next arrives; check its package before using it.
 *
 * What's shown stays until something better replaces it. It's read again when the TV provider says an
 * app changed what it publishes (see [readWhenTold]), and on a change in [removedPrograms], which can
 * change what's on the stage.
 */
@Composable
internal fun rememberShelfArt(
    hero: State<AppInfo?>,
    enabled: Boolean,
    removedPrograms: Map<String, String>,
    viewModel: HomeViewModel,
    ui: HomeScreenState,
): State<ShelfArt?> {
    val art = remember { mutableStateOf<ShelfArt?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(enabled, removedPrograms, ui) {
        var first = art.value == null
        snapshotFlow { hero.value?.takeIf { enabled } }
            .distinctUntilChangedBy { it?.packageName }
            .collectLatest { app ->
                art.value = app?.let(viewModel::cachedShelfArt)
                if (app == null) return@collectLatest
                // The wait is for gliding past apps. A cold start is waiting for this row instead,
                // so it's read as soon as the first tiles are drawn, leaving that frame the CPU.
                if (first) snapshotFlow { ui.initialFocusDone }.first { it } else delay(SHELF_ART_SETTLE_MS)
                first = false
                lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                if (art.value != null) ui.awaitIdleForRefresh()
                // Taken before reading, so a change that lands during the read is read again.
                val readAt = viewModel.programChanges.value
                if (art.value == null) {
                    // The tiles that fit on the screen first, then the rest of the row.
                    viewModel.prefetchShelf(app)
                    art.value = viewModel.cachedShelfArt(app)
                }
                art.value = viewModel.shelfArt(app)
                val readable = viewModel.canReadPrograms()
                readWhenTold(
                    lifecycle,
                    viewModel.programChanges,
                    { viewModel.trustsProgramChanges },
                    SHELF_ART_RECHECK_MS,
                    readAt = if (readable) readAt else NOTHING_READ,
                    incomplete = viewModel.shelfArtIncomplete(app),
                ) {
                    ui.awaitIdleForRefresh()
                    // Until the provider's word can be relied on, any app's row may be out of date by now.
                    if (!viewModel.trustsProgramChanges) viewModel.expireShelfArt()
                    art.value = viewModel.refreshShelfArt(app)
                    viewModel.canReadPrograms() && !viewModel.shelfArtIncomplete(app)
                }
            }
    }
    return art
}

private const val SHELF_ART_SETTLE_MS = 280L
private const val SHELF_ART_RECHECK_MS = 20_000L

/**
 * The stage behind everything: a deep blur of the focused program in the app's row ([glow]), or of
 * the app's own tile, as Apple's apps tint the screen behind what's in focus, plus scrims that keep
 * text legible. With neither, the wallpaper. While browsing [below] the Top Shelf it melts into a
 * frosted copy of itself, as tvOS's does.
 *
 * All of it is baked into one small bitmap per app, off the main thread. Every extra full-screen
 * layer is another pass for the Chromecast's GPU: drawn separately, these held it to 20 fps.
 * A photo wallpaper is too detailed to bake that small, so it stays underneath, untinted.
 *
 * Also keeps [frost] matched to the stage, so the glass above it frosts what's really behind it.
 */
@Composable
internal fun Backdrop(
    wallpaper: Wallpaper,
    hero: State<AppInfo?>,
    ambient: Boolean,
    /** A thumbnail whose color lights the stage. */
    glow: State<Bitmap?>,
    below: State<Float>,
    ui: HomeScreenState,
) {
    val frost = ui.liveFrost
    val preset = (wallpaper as? Wallpaper.Gradient)?.preset
    var current by remember { mutableStateOf<ImageBitmap?>(null) }
    var previous by remember { mutableStateOf<ImageBitmap?>(null) }
    // True while an opaque bake hides a photo wallpaper completely, so it needn't be drawn.
    var coversWallpaper by remember { mutableStateOf(false) }
    // Going back to an app shows the stage it had, rather than blurring its picture all over again.
    val recent = remember { RecentStages() }
    // Deliver a cache hit to the animator without waiting for another
    // composition. A miss can load while the previous fade finishes.
    val ready = remember { MutableStateFlow<StageTransition?>(null) }
    // Observe the key outside composition. Rapid presses can supersede a
    // pending bake without recomposing the backdrop or interrupting its fade.
    LaunchedEffect(preset, ambient, hero, glow, ui) {
        snapshotFlow {
            val app = if (ambient) hero.value else null
            StageKey(preset, app?.art, if (ambient) glow.value else null, app?.accentColor)
        }.collectLatest { key ->
            val cached = recent[key]
            if (cached != null) {
                // While crossing the dock, give the lift and outgoing shelf the
                // first frames. A new target cancels the wait, not the current
                // blend. A program selection within the shelf still fades at once.
                val dockChange = current != null && current !== cached.image &&
                    ui.dockHasFocus && !ui.browsingBelow
                if (dockChange) delay(DOCK_FADE_SETTLE_MS)
                ready.value = StageTransition(cached, if (dockChange) DOCK_FADE_MS else CACHED_FADE_MS)
                return@collectLatest
            }
            // Keep the longer debounce for CPU work on a new app or program.
            if (current != null) delay(BACKDROP_SETTLE_MS)
            val result = withContext(Dispatchers.Default) {
                val art = key.art
                val washedOut = key.glow == null && art != null && isWashedOut(art)
                val baked = bakeBackdrop(
                    preset, key.glow ?: art.takeUnless { washedOut },
                    if (washedOut) key.accent?.let(::accentWash) else null,
                )
                val background = baked.takeUnless { it.hasAlpha() }?.backgroundFrosted()
                if (background != null) prepareFrostShader()
                baked.prepareToDraw()
                background?.prepareToDraw()
                StageImages(baked.asImageBitmap(), background?.asImageBitmap())
            }
            recent[key] = result
            ready.value = StageTransition(result, BACKDROP_FADE_MS)
        }
    }

    LaunchedEffect(ready, frost) {
        ready.filterNotNull().distinctUntilChangedBy { it.images }.collectLatest { (images, duration) ->
            val next = images.image
            val opaque = !next.hasAlpha
            val outgoing = current
            if (next === outgoing) return@collectLatest
            // At a fast second press start from the visible blend instead of
            // jumping to the first target. The snapshot outlives the rotating buffers.
            val old = previous
            val from = if (old != null && outgoing != null && frost.fade < 1f &&
                !old.hasAlpha && !outgoing.hasAlpha && outgoing.width == STAGE_BLUR_WIDTH &&
                outgoing.height == STAGE_BLUR_HEIGHT
            ) {
                snapshotStage(old, outgoing, frost.fade)
            } else outgoing
            coversWallpaper = coversWallpaper && opaque
            previous = from
            current = next
            frost.previous = from?.takeUnless { it.hasAlpha }
            frost.image = next.takeIf { opaque }
            frost.background = images.background
            if (from != null) {
                frost.fade = 0f
                // The glass and backdrop sample one value, including on interruption.
                transitionFraction(duration) { frost.fade = it }
            } else {
                frost.fade = 1f
            }
            previous = null
            frost.previous = null
            coversWallpaper = opaque
        }
    }

    // Crossfade the small blurred images at source resolution. Only the result needs
    // to cover the screen. A full-size photo wallpaper stays outside this layer.
    val view = LocalView.current
    val stage = rememberGraphicsLayer()
    val blend = remember { StageBlend() }
    val mesh = remember { lazy(LazyThreadSafetyMode.NONE) { StageMesh() } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, ui, blend) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow {
                (ui.browsingBelow && frost.background != null) || (frost.previous != null && frost.image != null)
            }.first { it }
            blend.prepareFrames()
        }
    }
    // Keep the visible images for instant wake. Release off-screen stages
    // and scratch buffers when another activity owns the screen.
    LifecycleStartEffect(recent) {
        onStopOrDispose {
            recent.clear()
            blend.clear()
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (wallpaper is Wallpaper.Image && !coversWallpaper) WallpaperBackground(wallpaper, Modifier.fillMaxSize())
        Spacer(
            // Isolate live backdrop draws from the display list for the rows.
            // No alpha, clipping or effect, so this needs no screen-sized texture.
            Modifier.fillMaxSize().graphicsLayer().drawBehind {
                val frosted = frost.background
                val blur = if (frosted == null) 0f else below.value
                val stretched = IntSize(size.width.roundToInt(), size.height.roundToInt())
                // A backdrop fade finishing behind the grid cannot change
                // the fully frosted image. Avoid subscribing to its clock.
                if (blur == 1f && frosted != null) {
                    if (ui.scroll.state.isScrollInProgress && ui.motionPressure.compact && !frosted.hasAlpha) {
                        mesh.value.draw(this, frosted)
                    } else {
                        drawImage(frosted, dstSize = stretched)
                    }
                    return@drawBehind
                }
                val image = current
                if (image == null) {
                    if (wallpaper !is Wallpaper.Image) drawRect(LumenColors.Background)
                    return@drawBehind
                }
                val mix = frost.fade
                val outgoing = if (mix < 1f) previous else null
                // During horizontal fades the glass can reuse one display
                // list. Sample the stage on the same TVs as the moving lens.
                // Repeated timestamps in one traversal count only once.
                if (blur == 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ui.motionPressure.onDraw(if (outgoing != null) view.drawingTime * 1_000_000L else 0L)
                }
                if (mix == 0f && blur == 0f && outgoing != null) {
                    // A zero-weight blend is still the outgoing frame.
                    drawImage(outgoing, dstSize = stretched)
                } else if (mix == 1f && blur == 0f) {
                    drawImage(image, dstSize = stretched)
                } else if (!image.hasAlpha && image.width == STAGE_BLUR_WIDTH && image.height == STAGE_BLUR_HEIGHT &&
                    (mix == 1f || outgoing?.hasAlpha == false)
                ) {
                    // Moving the full grid is already fill-rate intensive. Use the existing
                    // interpolated blur during travel and the exact texture at both endpoints.
                    if (ui.motionPressure.compact || (blur > 0f && Build.VERSION.SDK_INT >= 33)) {
                        mesh.value.draw(this, image, outgoing, mix, frosted, blur)
                    } else {
                        drawImage(blend.frame(outgoing, image, mix, frosted, blur), dstSize = stretched)
                    }
                } else {
                    val small = IntSize(image.width, image.height)
                    stage.compositingStrategy = LayerCompositingStrategy.Offscreen
                    stage.pivotOffset = Offset.Zero
                    stage.scaleX = size.width / small.width
                    stage.scaleY = size.height / small.height
                    stage.record(Density(density, fontScale), layoutDirection, small) {
                        outgoing?.let {
                            drawImage(it, dstSize = small, alpha = if (image.hasAlpha) 1f - mix else 1f)
                        }
                        drawImage(image, dstSize = small, alpha = mix)
                        if (blur > 0f && frosted != null) drawImage(frosted, dstSize = small, alpha = blur)
                    }
                    drawLayer(stage)
                }
            },
        )
    }
}

/**
 * Opaque over a blur of [source], over [wash], or over [preset]; transparent over a photo wallpaper
 * when there's none of them. Blocking.
 */
private fun bakeBackdrop(preset: GradientPreset?, source: Bitmap?, wash: Bitmap? = null): Bitmap {
    val bitmap = source?.let(::stageBlur)
        ?: wash
        ?: preset?.let(::renderGradient)
        ?: Bitmap.createBitmap(PHOTO_OVERLAY_WIDTH, PHOTO_OVERLAY_HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val width = bitmap.width.toFloat()
    val height = bitmap.height.toFloat()
    // A darkening toward the bottom and the left, where the text and tiles sit.
    val scrim = Paint().apply { isDither = true }
    scrim.shader = LinearGradient(
        0f, 0f, 0f, height,
        intArrayOf(0x00000000, 0x0D000000, 0x66000000),
        floatArrayOf(0f, 0.55f, 1f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, width, height, scrim)
    scrim.shader = LinearGradient(
        0f, 0f, width, 0f,
        intArrayOf(0x40000000, 0x00000000),
        floatArrayOf(0f, 0.5f),
        Shader.TileMode.CLAMP,
    )
    canvas.drawRect(0f, 0f, width, height, scrim)
    if (source != null || wash != null || preset != null) bitmap.setHasAlpha(false)
    return bitmap
}

/**
 * The stage in an app's own color, for an app with no program in focus whose tile is mostly white or
 * grey, as a logo on a white card is: blurred, such a tile leaves the whole screen a flat grey. Deep
 * and lit from the top left, as the wallpapers are, and painted at that depth rather than brought to
 * the brightness a blurred picture gets, which turns a red or a blue garish. Null when the color is
 * itself a grey, which would do no better than the tile: the wallpaper shows instead. Blocking.
 */
private fun accentWash(accent: Int): Bitmap? {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(accent, hsv)
    if (hsv[1] < ACCENT_MIN_SATURATION) return null
    fun shade(saturation: Float, value: Float) = AndroidColor.HSVToColor(floatArrayOf(hsv[0], hsv[1] * saturation, value))
    val wash = Bitmap.createBitmap(STAGE_BLUR_WIDTH, STAGE_BLUR_HEIGHT, Bitmap.Config.ARGB_8888)
    val paint = Paint().apply {
        isDither = true
        shader = LinearGradient(
            0f, 0f, STAGE_BLUR_WIDTH.toFloat(), STAGE_BLUR_HEIGHT.toFloat(),
            intArrayOf(shade(0.75f, 0.5f), shade(0.85f, 0.32f), shade(0.9f, 0.13f)),
            null,
            Shader.TileMode.CLAMP,
        )
    }
    Canvas(wash).drawRect(0f, 0f, STAGE_BLUR_WIDTH.toFloat(), STAGE_BLUR_HEIGHT.toFloat(), paint)
    return wash
}

/** Bright and nearly colorless overall. A dark tile blurs to a dark stage, which is fine as it is. */
private fun isWashedOut(art: Bitmap): Boolean {
    val small = Bitmap.createScaledBitmap(art, WASH_SAMPLE_WIDTH, WASH_SAMPLE_HEIGHT, true)
    val pixels = IntArray(WASH_SAMPLE_WIDTH * WASH_SAMPLE_HEIGHT).also { small.getPixels(it, 0, WASH_SAMPLE_WIDTH, 0, 0, WASH_SAMPLE_WIDTH, WASH_SAMPLE_HEIGHT) }
    val hsv = FloatArray(3)
    var saturation = 0f
    var brightness = 0f
    for (pixel in pixels) {
        AndroidColor.colorToHSV(pixel, hsv)
        saturation += hsv[1] * hsv[2]
        brightness += hsv[2]
    }
    return brightness / pixels.size > WASH_MIN_BRIGHTNESS && saturation / pixels.size < WASH_MAX_SATURATION
}

private const val WASH_SAMPLE_WIDTH = 32
private const val WASH_SAMPLE_HEIGHT = 18
private const val WASH_MIN_BRIGHTNESS = 0.5f
private const val WASH_MAX_SATURATION = 0.25f
/** Below this an app's color is a grey, or the mud that an icon of many colors averages to, and would light the stage no better than its tile did. */
private const val ACCENT_MIN_SATURATION = 0.45f

/**
 * [source] blurred until no shape is left, only its colors, then evened out: richer in color, and
 * brought to one brightness whether the picture was dark or bright, so white text and tiles read on
 * it and a dim picture doesn't leave the screen black. Small, as the screen draws it stretched and
 * smooth. Blocking.
 */
private fun stageBlur(source: Bitmap): Bitmap =
    Bitmap.createScaledBitmap(source, STAGE_BLUR_WIDTH, STAGE_BLUR_HEIGHT, true).tonedBlur(
        radius = STAGE_BLUR_RADIUS, saturation = STAGE_SATURATION,
        targetLuminance = STAGE_LUMINANCE, minGain = STAGE_MIN_GAIN, maxGain = STAGE_MAX_GAIN,
    )

private const val STAGE_BLUR_RADIUS = 9
private const val STAGE_SATURATION = 1.35f
/** About as bright as a deep blue, so white text reads over any of them. */
private const val STAGE_LUMINANCE = 0.2f
/** A near-black picture stays dark rather than being lifted into grey noise, and a bright one is held well down. */
private const val STAGE_MIN_GAIN = 0.35f
private const val STAGE_MAX_GAIN = 1.8f
private const val PHOTO_OVERLAY_WIDTH = 240
private const val PHOTO_OVERLAY_HEIGHT = 135
/** Finish near the end of the focus spring so the full scene can settle together. */
private const val CACHED_FADE_MS = 110
// Let the outgoing shelf (90 ms) and its replacement layout settle.
// Finish with the incoming row so the next tap needn't queue behind the fade.
private const val DOCK_FADE_SETTLE_MS = 145L
private const val DOCK_FADE_MS = 145
private const val BACKDROP_FADE_MS = 200

private data class StageTransition(val images: StageImages, val durationMs: Int)

private class StageImages(val image: ImageBitmap, val background: ImageBitmap?)

/** Compare art by bitmap identity. */
private data class StageKey(val preset: GradientPreset?, val art: Bitmap?, val glow: Bitmap?, val accent: Int?)

/**
 * The last few stages baked, least recently shown first out. Each is a sharp and a frosted copy a few
 * hundred pixels across; with the small thumbnails they were made from, a full set is about a megabyte.
 * Nothing recycles them, so one can be shown again at any time.
 */
private class RecentStages : LinkedHashMap<StageKey, StageImages>(MAX_RECENT_STAGES, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<StageKey, StageImages>?): Boolean =
        size > MAX_RECENT_STAGES
}

/** A top row of six, and a couple more. */
private const val MAX_RECENT_STAGES = 8
// Let the row finish swapping before recording new glass layers.
private const val BACKDROP_SETTLE_MS = 165L
