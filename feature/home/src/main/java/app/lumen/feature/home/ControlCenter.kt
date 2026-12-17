package app.lumen.feature.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.lumen.core.designsystem.Avatar
import app.lumen.core.designsystem.GlassOverlay
import app.lumen.core.designsystem.LocalOverlayClose
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenDimens
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType
import app.lumen.core.designsystem.rememberClockText
import app.lumen.core.designsystem.tryRequestFocus
import app.lumen.core.system.DeviceStatus
import app.lumen.core.system.NetworkStatus
import app.lumen.core.system.NowPlaying

internal class ControlCenterActions(
    val onSleep: () -> Unit,
    val onScreensaver: () -> Unit,
    val onNetwork: () -> Unit,
    val onSound: () -> Unit,
    val onProfile: () -> Unit,
    val onSearch: () -> Unit,
    val onAccessibility: () -> Unit,
)

/** What Control Center shows of the device right now. */
internal class ControlCenterStatus(
    val network: NetworkStatus?,
    val headphones: String?,
    val nowPlaying: NowPlaying?,
    val nowPlayingApp: String?,
    val sleepEndsAt: Long?,
    val clickSounds: Boolean,
    val device: DeviceStatus,
)

private enum class ControlPage { Main, Sound, Network, SleepTimer }

/** The tabs along the top, as on tvOS, which come and go with what's active. */
private enum class ControlTab { NowPlaying, General }

private const val CONTROL_CENTER_DIM = 0.55f
private val ColumnGap = 8.dp
private val PanelWidth = TileWidth * 2 + ColumnGap
/** For what needs room for words: what's playing, and the panels behind the tiles. */
private val WidePanelWidth = 264.dp

/**
 * tvOS's Control Center: loose glass tiles in the top-right corner, with no panel behind them, the
 * screen still in view around them. A row along the top has the time, status icons and tabs. It opens
 * on the general tab with focus on the tab itself, so a click right after opening does nothing drastic,
 * and Left and Right move between tabs, with Now Playing there only while something is. Sound, Wi-Fi
 * and the Sleep Timer open their own glass panels in place, and Back returns from them. [sleepReady]
 * says whether Sleep can act yet, or has to lead to setting up the Home Button service.
 */
@Composable
internal fun ControlCenter(
    actions: ControlCenterActions,
    profileName: String,
    profilePicture: ImageBitmap?,
    sleepReady: Boolean,
    status: ControlCenterStatus,
    onClickSounds: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var page by remember { mutableStateOf(ControlPage.Main) }
    var chosenTab by remember { mutableStateOf(ControlTab.General) }
    // Its session can end while the tab is showing.
    val tab = if (status.nowPlaying == null) ControlTab.General else chosenTab
    val context = LocalContext.current
    GlassOverlay(
        onDismiss = onDismiss,
        alignment = Alignment.TopEnd,
        // Its tiles float loose, so whatever's behind shows between them and has to stay back.
        dim = CONTROL_CENTER_DIM,
        // Back returns from a panel to the tiles first, and only then closes Control Center.
        onBack = { (page != ControlPage.Main).also { if (it) page = ControlPage.Main } },
        // Out of the corner the clock sits in, and back into it.
        pivot = TransformOrigin(1f, 0f),
    ) { _, first ->
        val run = rememberRun(onDismiss)
        val close = LocalOverlayClose.current
        // The buttons are replaced when moving between pages, so focus has to follow. They're in place by the
        // time this runs, after the change that swapped them.
        LaunchedEffect(page) { first.tryRequestFocus() }
        Column(
            Modifier
                .padding(horizontal = LumenDimens.SafeHorizontal, vertical = LumenDimens.SafeVertical)
                .width(if (page == ControlPage.Main && tab == ControlTab.General) PanelWidth else WidePanelWidth),
            verticalArrangement = Arrangement.spacedBy(ColumnGap),
        ) {
            val minutesLeft = rememberMinutesLeft(status.sleepEndsAt)
            Row(
                Modifier.fillMaxWidth().padding(bottom = 2.dp).height(TabSize),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LumenText(rememberClockText().first, LumenType.Caption)
                if (status.network?.hasInternet == false) StatusGlyph("No internet", R.drawable.ic_status_no_internet)
                if (status.sleepEndsAt != null) StatusGlyph("Sleep Timer", R.drawable.ic_cc_timer)
                if (status.headphones != null) StatusGlyph("Headphones", R.drawable.ic_status_headphones)
                Spacer(Modifier.weight(1f))
                if (page == ControlPage.Main) {
                    if (status.nowPlaying != null) {
                        TabButton(selected = tab == ControlTab.NowPlaying, onFocused = { chosenTab = ControlTab.NowPlaying }, onClick = {}) { color ->
                            Image(painterResource(R.drawable.ic_status_music), "Now Playing", Modifier.size(15.dp), colorFilter = ColorFilter.tint(color))
                        }
                    }
                    TabButton(
                        selected = tab == ControlTab.General,
                        onFocused = { chosenTab = ControlTab.General },
                        onClick = {},
                        modifier = Modifier.focusRequester(first),
                    ) { color ->
                        Image(painterResource(R.drawable.ic_cc_tune), "Controls", Modifier.size(15.dp), colorFilter = ColorFilter.tint(color))
                    }
                    TabButton(selected = false, onFocused = {}, onClick = run(actions.onProfile)) {
                        Avatar(profileName, picture = profilePicture, size = TabSize - 4.dp)
                    }
                }
            }
            when (page) {
                ControlPage.Main -> when (tab) {
                    ControlTab.NowPlaying -> status.nowPlaying?.let { NowPlayingTile(it, status.nowPlayingApp, run { it.open(context) }) }
                    ControlTab.General -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(ColumnGap)) {
                            ControlTile(
                                title = "Sleep",
                                icon = R.drawable.ic_cc_power,
                                onClick = run(actions.onSleep),
                                height = TileHeight * 2 + ColumnGap,
                                large = true,
                                caption = "Set Up".takeUnless { sleepReady },
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(ColumnGap)) {
                                ControlTile(
                                    if (status.network?.kind == NetworkStatus.Kind.Ethernet) "Ethernet" else "Wi-Fi",
                                    R.drawable.ic_cc_wifi,
                                    { page = ControlPage.Network },
                                    caption = connectionLabel(status.network),
                                )
                                ControlTile("Screen Saver", R.drawable.ic_cc_screensaver, run(actions.onScreensaver))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(ColumnGap)) {
                            ControlTile("Sound", R.drawable.ic_cc_volume, { page = ControlPage.Sound }, caption = status.headphones ?: "TV")
                            ControlTile(
                                title = "Sleep Timer",
                                icon = R.drawable.ic_cc_timer,
                                onClick = if (sleepReady) ({ page = ControlPage.SleepTimer }) else run(actions.onSleep),
                                caption = minutesLeft?.let { "$it min left" },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(ColumnGap), verticalAlignment = Alignment.CenterVertically) {
                            RoundButton(run(actions.onSearch)) { color -> RoundGlyph("Search", R.drawable.ic_cc_search, color) }
                            RoundButton(run(actions.onAccessibility)) { color -> RoundGlyph("Accessibility", R.drawable.ic_cc_accessibility, color) }
                        }
                    }
                }
                ControlPage.Sound -> SoundPanel(status, onClickSounds, run(actions.onSound), first)
                ControlPage.Network -> NetworkPanel(status.network, run(actions.onNetwork), first)
                ControlPage.SleepTimer -> SleepTimerPanel(status.sleepEndsAt, { close(onDismiss) }, first)
            }
        }
    }
}

/** A small status icon by the time. */
@Composable
private fun StatusGlyph(description: String, @DrawableRes icon: Int) {
    Image(painterResource(icon), description, Modifier.size(14.dp), colorFilter = ColorFilter.tint(LumenColors.TextPrimary))
}

private fun connectionLabel(network: NetworkStatus?): String = when {
    network == null || network.kind == NetworkStatus.Kind.None -> "Off"
    network.hasInternet -> "Connected"
    else -> "No Internet"
}
