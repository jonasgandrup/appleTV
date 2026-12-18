package app.lumen.feature.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.lumen.core.designsystem.MenuRow
import app.lumen.core.designsystem.TextEntryDialog
import app.lumen.core.designsystem.tryRequestFocus
import app.lumen.core.settings.LauncherSettings
import app.lumen.core.system.DeviceStatus
import app.lumen.core.system.HomeOverride
import app.lumen.core.system.SystemActions
import app.lumen.core.wallpaper.Wallpaper
import kotlinx.coroutines.flow.first

/*
 * The pages of rows, one per topic, and what their rows share.
 */

/** What every row of a page shares: which one takes focus first, and what to show beside the list. */
internal class SettingsRows(val focusRow: String?, val glyph: Int, val onVisual: (SettingsVisual) -> Unit)

/** A page of [SettingsRow]s, with focus starting on the first unless it's coming back to one. */
@Composable
private fun RowsPage(content: LazyListScope.(FocusRequester) -> Unit) {
    val list = rememberLazyListState()
    val initial = rememberInitialFocus(list)
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = ListPadding,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        content(initial)
    }
}

/** One row of a page: the same height throughout, as tvOS's are, with its explanation beside the list. */
@Composable
private fun SettingsRow(
    rows: SettingsRows,
    initial: FocusRequester,
    title: String,
    hint: String,
    first: Boolean = false,
    value: String? = null,
    chevron: Boolean = false,
    @DrawableRes glyph: Int = rows.glyph,
    onClick: () -> Unit,
) {
    val takesFocus = if (rows.focusRow != null) title == rows.focusRow else first
    MenuRow(
        title = title,
        onClick = onClick,
        value = value,
        chevron = chevron,
        onFocused = { rows.onVisual(SettingsVisual(glyph, hint)) },
        modifier = if (takesFocus) Modifier.focusRequester(initial) else Modifier,
    )
}

/** Only topics, as on tvOS's first page. */
@Composable
internal fun MainPage(rows: SettingsRows, onOpen: (SettingsPage, String) -> Unit) {
    val topics = listOf(
        SettingsPage.Appearance to "Wallpaper, the Top Shelf, the clock and your name.",
        SettingsPage.Apps to "Phone apps, and apps you've hidden.",
        SettingsPage.Sound to "Click sounds, and Now Playing in Control Center.",
        SettingsPage.HomeButton to "Make the remote's Home button open Atrium.",
        SettingsPage.System to "Android Settings, Google TV and About.",
    )
    RowsPage { initial ->
        items(topics, key = { it.first.name }) { (topic, hint) ->
            SettingsRow(
                rows,
                initial,
                title = topic.title,
                hint = hint,
                first = topic == topics.first().first,
                chevron = true,
                glyph = topic.glyph,
                onClick = { onOpen(topic, topic.title) },
            )
        }
    }
}

@Composable
internal fun AppearancePage(rows: SettingsRows, settings: LauncherSettings, viewModel: SettingsViewModel, onOpen: (SettingsPage, String) -> Unit) {
    var editingName by remember { mutableStateOf(false) }
    if (editingName) {
        TextEntryDialog(
            title = "Your Name",
            initial = settings.profileName,
            onDone = viewModel::setProfileName,
            onDismiss = { editingName = false },
            allowBlank = true,
        )
    }
    RowsPage { initial ->
        item {
            SettingsRow(
                rows,
                initial,
                title = SettingsPage.Wallpaper.title,
                hint = "The background of the home screen.",
                first = true,
                value = when (val w = settings.wallpaper) {
                    is Wallpaper.Gradient -> w.preset.displayName
                    is Wallpaper.Image -> "Photo"
                },
                chevron = true,
                onClick = { onOpen(SettingsPage.Wallpaper, SettingsPage.Wallpaper.title) },
            )
        }
        item {
            SettingsRow(
                rows,
                initial,
                title = "Top Shelf",
                hint = "Show the focused app's programs above the top row, lit in their colors.",
                value = onOff(settings.ambientBackdrop),
                onClick = { viewModel.setAmbientBackdrop(!settings.ambientBackdrop) },
            )
        }
        item {
            SettingsRow(
                rows,
                initial,
                title = "Up Next Only",
                hint = "Keep shows you’ve started and new or next episodes on the Top Shelf. Hide app recommendations and watchlists.",
                value = onOff(settings.upNextOnly),
                onClick = { viewModel.setUpNextOnly(!settings.upNextOnly) },
            )
        }
        item {
            SettingsRow(
                rows,
                initial,
                title = "Clock",
                hint = "Show the time in the corner of the home screen. It also opens Control Center.",
                value = onOff(settings.showClock),
                onClick = { viewModel.setShowClock(!settings.showClock) },
            )
        }
        item {
            SettingsRow(
                rows,
                initial,
                title = "Your Name",
                hint = "Your initial becomes your picture in Control Center.",
                value = settings.profileName.ifBlank { "None" },
                chevron = true,
                onClick = { editingName = true },
            )
        }
    }
}

@Composable
internal fun AppsPage(rows: SettingsRows, settings: LauncherSettings, viewModel: SettingsViewModel, onOpen: (SettingsPage, String) -> Unit) {
    val hiddenCount = settings.hidden.size
    RowsPage { initial ->
        item {
            SettingsRow(
                rows,
                initial,
                title = "Show Non-TV Apps",
                hint = "Include phone apps that aren't designed for a remote.",
                first = true,
                value = onOff(settings.showPhoneApps),
                onClick = { viewModel.setShowPhoneApps(!settings.showPhoneApps) },
            )
        }
        item {
            SettingsRow(
                rows,
                initial,
                title = SettingsPage.HiddenApps.title,
                hint = SettingsPage.HiddenApps.description,
                value = if (hiddenCount == 0) "None" else hiddenCount.toString(),
                chevron = true,
                onClick = { onOpen(SettingsPage.HiddenApps, SettingsPage.HiddenApps.title) },
            )
        }
    }
}

@Composable
internal fun SoundPage(rows: SettingsRows, settings: LauncherSettings, viewModel: SettingsViewModel) {
    val context = LocalContext.current
    var mediaAccess by remember { mutableStateOf(DeviceStatus.hasMediaAccess(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { mediaAccess = DeviceStatus.hasMediaAccess(context) }
    RowsPage { initial ->
        item {
            SettingsRow(
                rows,
                initial,
                title = "Click Sounds",
                hint = "A soft click as you move around and select.",
                first = true,
                value = onOff(settings.navigationSounds),
                onClick = { viewModel.setNavigationSounds(!settings.navigationSounds) },
            )
        }
        item {
            SettingsRow(
                rows,
                initial,
                title = "Now Playing",
                hint = if (mediaAccess) {
                    "Shows what's playing in Control Center, with its controls, and an icon by the clock."
                } else {
                    "Show what's playing in Control Center. Turn on \"Atrium Now Playing\" in Notification Access; Android asks for that to share what's playing, and Atrium doesn't read your notifications."
                },
                value = if (mediaAccess) "On" else "Set Up",
                chevron = true,
                onClick = { SystemActions.openNotificationAccess(context) },
            )
        }
    }
}

@Composable
internal fun HomeButtonPage(rows: SettingsRows, settings: LauncherSettings, viewModel: SettingsViewModel) {
    val context = LocalContext.current
    var serviceEnabled by remember { mutableStateOf(HomeOverride.isServiceEnabled(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { serviceEnabled = HomeOverride.isServiceEnabled(context) }
    RowsPage { initial ->
        item {
            SettingsRow(
                rows,
                initial,
                title = "Open Atrium with Home",
                hint = "Replace the Google TV home screen when you press Home.",
                first = true,
                value = onOff(settings.homeOverride),
                onClick = { viewModel.setHomeOverride(!settings.homeOverride) },
            )
        }
        item {
            SettingsRow(
                rows,
                initial,
                title = "Home Button Service",
                hint = if (serviceEnabled) {
                    "Enabled in Accessibility."
                } else {
                    "Needed for the Home button, holding it for Control Center, and Sleep. Turn on \"Atrium Home Button\" in Accessibility."
                },
                value = if (serviceEnabled) "On" else "Set Up",
                chevron = true,
                onClick = { SystemActions.openAccessibilitySettings(context) },
            )
        }
    }
}

@Composable
internal fun SystemPage(rows: SettingsRows) {
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    RowsPage { initial ->
        item {
            SettingsRow(
                rows,
                initial,
                title = "Android Settings",
                hint = "Network, accounts, display and everything else on this TV.",
                first = true,
                chevron = true,
                onClick = { SystemActions.openAndroidSettings(context) },
            )
        }
        item {
            SettingsRow(
                rows,
                initial,
                title = "Open Google TV Home",
                hint = "Visit the original home screen. Atrium returns after you open another app.",
                chevron = true,
                onClick = { SystemActions.openStockHome(context) },
            )
        }
        item {
            SettingsRow(
                rows,
                initial,
                title = "About Atrium",
                hint = "A home screen for your TV, modeled on Apple TV's. Select to see its permissions and storage in Android.",
                value = "Version $version",
                chevron = true,
                onClick = { SystemActions.openAppInfo(context, context.packageName) },
            )
        }
    }
}

/**
 * Focus for a page's first row, or the one it's coming back to, taken once [list] has laid out its rows. A lazy
 * list composes them only as it's measured, which comes after this starts, and some pages' rows arrive later still.
 */
@Composable
internal fun rememberInitialFocus(list: LazyListState): FocusRequester {
    val requester = remember { FocusRequester() }
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
        requester.tryRequestFocus()
    }
    return requester
}

private fun onOff(value: Boolean) = if (value) "On" else "Off"
