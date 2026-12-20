package app.lumen.feature.home

import android.content.Context
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumen.core.designsystem.Clock
import app.lumen.core.designsystem.TextEntryDialog
import app.lumen.core.system.DeviceStatus
import app.lumen.core.system.HomeOverride
import app.lumen.core.system.NetworkStatus
import app.lumen.core.system.NowPlaying
import app.lumen.core.system.SleepTimer
import app.lumen.core.system.SystemActions
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onStart

/** What the device is doing right now, for the clock's status icons and Control Center. */
internal class DeviceSnapshot(
    val device: DeviceStatus,
    network: State<NetworkStatus?>,
    headphones: State<String?>,
    nowPlaying: State<NowPlaying?>,
    sleepEndsAt: State<Long?>,
) {
    // Defer observation to the clock or open Control Center. Playback and
    // connection changes must not invalidate the home screen and its grid.
    val network by network
    val headphones by headphones
    val nowPlaying by nowPlaying
    val sleepEndsAt by sleepEndsAt
}

// Resubscribing to Android's media, network and audio services makes synchronous
// binder calls. Let the cached home draw and accept input first on every resume.
@Composable
private fun <T> Flow<T>.afterHomeFrame(frames: Int): State<T?> {
    val view = LocalView.current
    return remember(this, view, frames) {
        onStart { awaitHomeFrames(view.display?.refreshRate ?: 60f, frames) }
    }.collectAsStateWithLifecycle(null)
}

@Composable
internal fun rememberDeviceSnapshot(context: Context): DeviceSnapshot {
    val device = remember { DeviceStatus(context) }
    val network = device.network.afterHomeFrame(1)
    val headphones = device.headphones.afterHomeFrame(2)
    val nowPlaying = device.nowPlaying.afterHomeFrame(3)
    val sleepEndsAt = SleepTimer.endsAt.collectAsStateWithLifecycle()
    return remember(device, network, headphones, nowPlaying, sleepEndsAt) {
        DeviceSnapshot(device, network, headphones, nowPlaying, sleepEndsAt)
    }
}

/** The clock in the top-right corner, with tvOS's small status icons before the time. Opens Control Center. */
@Composable
internal fun HomeClock(device: DeviceSnapshot, onClick: () -> Unit) {
    Clock(
        onClick = onClick,
        status = { color ->
            if (device.network?.hasInternet == false) StatusIcon("No internet", R.drawable.ic_status_no_internet, color)
            if (device.sleepEndsAt != null) StatusIcon("Sleep Timer", R.drawable.ic_cc_timer, color)
            if (device.nowPlaying?.isPlaying == true) StatusIcon("Now Playing", R.drawable.ic_status_music, color)
            if (device.headphones != null) StatusIcon("Headphones", R.drawable.ic_status_headphones, color)
        },
    )
}

/** One of tvOS's small status icons beside the clock. */
@Composable
private fun StatusIcon(description: String, @DrawableRes icon: Int, color: Color) {
    Image(painterResource(icon), description, Modifier.size(16.dp), colorFilter = ColorFilter.tint(color))
}

/** Whatever is open over the home screen: Control Center, a folder, a held tile's menu, or naming a folder. */
@Composable
internal fun HomeOverlays(
    ui: HomeScreenState,
    state: HomeUiState,
    viewModel: HomeViewModel,
    device: DeviceSnapshot,
    openFolder: HomeItem.Folder?,
    folderActions: TileActions,
    shelfDock: List<HomeItem>,
) {
    val context = LocalContext.current

    ui.switchApps?.let { request ->
        AppSwitcher(request, state, viewModel, onDismiss = { ui.switchApps = null })
    }

    if (ui.controlCenterOpen) {
        val profilePicture by produceState<ImageBitmap?>(null) {
            value = viewModel.profilePicture()?.asImageBitmap()
        }
        // Read once each time Control Center opens, rather than from the system's settings on every recomposition.
        val sleepReady = remember { HomeOverride.isServiceEnabled(context) }
        ControlCenter(
            profileName = state.settings.profileName,
            profilePicture = profilePicture,
            sleepReady = sleepReady,
            status = ControlCenterStatus(
                network = device.network,
                headphones = device.headphones,
                nowPlaying = device.nowPlaying,
                nowPlayingApp = device.nowPlaying?.let { state.appByPackage[it.packageName]?.label },
                sleepEndsAt = device.sleepEndsAt,
                clickSounds = state.settings.navigationSounds,
                device = device.device,
            ),
            onClickSounds = viewModel::setClickSounds,
            actions = ControlCenterActions(
                // Sleep goes through the Home Button service; without it, this leads to where it's turned on.
                onSleep = { if (!SystemActions.sleep()) SystemActions.openAccessibilitySettings(context) },
                onScreensaver = {
                    if (!SystemActions.startScreenSaver(context)) {
                        Toast.makeText(context, "Screen saver unavailable on this TV", Toast.LENGTH_SHORT).show()
                    }
                },
                onNetwork = { SystemActions.openNetworkSettings(context) },
                onSound = { SystemActions.openSoundSettings(context) },
                onProfile = { SystemActions.openAccounts(context) },
                onSearch = { SystemActions.openSearch(context) },
                onAccessibility = { SystemActions.openAccessibilitySettings(context) },
            ),
            onDismiss = { ui.controlCenterOpen = false },
        )
    }

    openFolder?.let { folder ->
        FolderView(
            folder = folder,
            actions = folderActions,
            onRename = { ui.renaming = folder.folder },
            onDismiss = {
                ui.openFolderId = null
                ui.pendingFocus = folder.key
            },
        )
    }

    ui.optionsFor?.let { (app, bounds) ->
        // Asked of the package manager once per app, not on every recomposition while the menu is open.
        val canUninstall = remember(app.packageName) { SystemActions.canUninstall(context, app.packageName) }
        val ownFolder = state.folderOf(app)
        val inTopRow = state.favorites.any { it.packageName == app.packageName }
        AppOptionsDialog(
            anchor = bounds,
            onDismiss = { ui.optionsFor = null },
            options = AppOptions(
                onEditHomeScreen = if (ownFolder != null) null else {
                    { ui.editor.start(HomeItem.App(app), shelfDock, state.grid) }
                },
                moveTargets = buildList {
                    if (!inTopRow) add(MoveTarget.TopRow)
                    if (inTopRow || ownFolder != null) add(MoveTarget.HomeScreen)
                    add(MoveTarget.NewFolder)
                    state.grid.filterIsInstance<HomeItem.Folder>()
                        .filter { it !== ownFolder }
                        .forEach { add(MoveTarget.Folder(it.folder.id, it.folder.name)) }
                },
                // A new folder opens right away, as on tvOS, so it can be named.
                onMove = { target ->
                    val created = viewModel.moveApp(app, target)
                    if (created != null) ui.openFolderId = created
                    ui.pendingFocus = when (target) {
                        MoveTarget.TopRow, MoveTarget.HomeScreen -> app.packageName
                        MoveTarget.NewFolder -> created?.let(::folderKey)
                        is MoveTarget.Folder -> folderKey(target.id)
                    }
                },
                onHide = {
                    viewModel.hide(app)
                    ui.pendingFocus = state.favorites.firstOrNull { it.packageName != app.packageName }?.packageName
                },
                onDelete = if (canUninstall) {
                    { SystemActions.requestUninstall(context, app.packageName) }
                } else {
                    null
                },
                onAppInfo = { SystemActions.openAppInfo(context, app.packageName) },
            ),
        )
    }

    ui.programOptionsFor?.let { options ->
        val app = state.appByPackage[options.item.packageName]
        ProgramOptionsDialog(
            anchor = options.bounds,
            onRemove = if (options.removable) {
                {
                    val index = viewModel.continueWatching.value.indexOf(options.item)
                    if (index >= 0) ui.removedIndex = index
                    viewModel.removeProgram(options.item)
                }
            } else {
                null
            },
            appLabel = app?.label,
            onOpenApp = { app?.let { viewModel.launch(it) } },
            onDismiss = { ui.programOptionsFor = null },
        )
    }

    ui.folderOptionsFor?.let { (folder, bounds) ->
        FolderOptionsDialog(
            anchor = bounds,
            onEditHomeScreen = { ui.editor.start(folder, shelfDock, state.grid) },
            onRename = { ui.renaming = folder.folder },
            onDismiss = { ui.folderOptionsFor = null },
        )
    }

    ui.renaming?.let { folder ->
        TextEntryDialog(
            title = "Folder Name",
            initial = folder.name,
            onDone = { viewModel.renameFolder(folder.id, it) },
            onDismiss = { ui.renaming = null },
        )
    }
}
