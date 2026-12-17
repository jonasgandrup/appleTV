package app.lumen.feature.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType
import app.lumen.core.designsystem.MenuRow
import app.lumen.core.designsystem.SectionTitle
import app.lumen.core.settings.LauncherSettings
import app.lumen.core.wallpaper.GradientPreset
import app.lumen.core.wallpaper.Wallpaper

@Composable
internal fun WallpaperPage(settings: LauncherSettings, viewModel: SettingsViewModel, onPreview: (Wallpaper) -> Unit) {
    val context = LocalContext.current
    val custom by viewModel.customWallpapers.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refreshWallpapers() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importWallpaper(uri)
    }
    // Many TV builds ship without a document picker, so only offer import when one exists.
    val canPick = remember {
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
            .resolveActivity(context.packageManager) != null
    }

    val presets = GradientPreset.entries.map { Wallpaper.Gradient(it) }
    val images = custom.map { Wallpaper.Image(it.absolutePath) }
    val firstFocusIndex = (presets + images).indexOf(settings.wallpaper).coerceAtLeast(0)
    val list = rememberLazyListState()
    val first = rememberInitialFocus(list)

    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = ListPadding,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { SectionTitle("Gradients", inset = 0.dp) }
        item {
            SwatchGrid(presets, offset = 0, settings.wallpaper, first, firstFocusIndex, viewModel::setWallpaper, onPreview)
        }
        item { SectionTitle("Your Photos", inset = 0.dp) }
        if (images.isNotEmpty()) {
            item {
                SwatchGrid(images, offset = presets.size, settings.wallpaper, first, firstFocusIndex, viewModel::setWallpaper, onPreview)
            }
        }
        if (canPick) {
            item {
                MenuRow("Import from Device…", {
                    // Checked for already, but a picker can still be turned off or removed.
                    try { picker.launch(arrayOf("image/*")) } catch (e: ActivityNotFoundException) { }
                })
            }
        }
        item {
            LumenText(
                "Add photos from your computer over Wi-Fi:\nadb push photo.jpg ${viewModel.wallpaperDirectory}/",
                LumenType.Caption,
                color = LumenColors.TextTertiary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun SwatchGrid(
    wallpapers: List<Wallpaper>,
    offset: Int,
    selected: Wallpaper,
    firstFocus: FocusRequester,
    firstFocusIndex: Int,
    onSelect: (Wallpaper) -> Unit,
    onPreview: (Wallpaper) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        wallpapers.chunked(3).forEachIndexed { rowIndex, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                row.forEachIndexed { columnIndex, wallpaper ->
                    val index = offset + rowIndex * 3 + columnIndex
                    WallpaperSwatch(
                        wallpaper = wallpaper,
                        selected = wallpaper == selected,
                        onClick = { onSelect(wallpaper) },
                        onFocused = { onPreview(wallpaper) },
                        modifier = if (index == firstFocusIndex) Modifier.focusRequester(firstFocus) else Modifier,
                    )
                }
            }
        }
    }
}
