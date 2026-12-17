package app.lumen.feature.home

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType
import app.lumen.core.designsystem.MenuRow
import app.lumen.core.designsystem.liquidGlass
import app.lumen.core.system.NetworkStatus
import app.lumen.core.system.SleepTimer
import kotlinx.coroutines.delay

/*
 * The panels Control Center opens in its own place: Sound, the network and the Sleep Timer.
 */

/** Minutes offered by the Sleep Timer. */
private val SleepTimerOptions = listOf(15, 30, 60, 90, 120)

/**
 * Sound. The remote sets a TV's volume directly and an app can't reach it over HDMI, so the volume
 * buttons here are only for headphones, whose volume is the device's own.
 */
@Composable
internal fun SoundPanel(status: ControlCenterStatus, onClickSounds: (Boolean) -> Unit, onSettings: () -> Unit, first: FocusRequester) {
    val headphones = status.headphones
    ControlPanel("Sound") {
        PanelText("Playing on ${headphones ?: "TV"}")
        if (headphones != null) {
            var volume by remember { mutableFloatStateOf(status.device.headphoneVolume()) }
            // Follows the remote's volume keys too, and other headphones taking over.
            LaunchedEffect(headphones) { status.device.headphoneVolumeChanges.collect { volume = it } }
            fun change(up: Boolean) {
                status.device.adjustVolume(up)
                volume = status.device.headphoneVolume()
            }
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RoundButton({ change(false) }, Modifier.focusRequester(first), SmallRoundButtonSize) { color -> RoundGlyph("Volume down", R.drawable.ic_cc_minus, color) }
                Box(Modifier.weight(1f).height(6.dp).background(LumenColors.Surface, CircleShape)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(volume).background(LumenColors.TextPrimary, CircleShape))
                }
                RoundButton({ change(true) }, size = SmallRoundButtonSize) { color -> RoundGlyph("Volume up", R.drawable.ic_cc_plus, color) }
            }
        } else {
            PanelText("Use your remote's volume buttons to change the TV's volume.", LumenColors.TextSecondary)
        }
        MenuRow(
            "Click Sounds",
            { onClickSounds(!status.clickSounds) },
            if (headphones == null) Modifier.focusRequester(first) else Modifier,
            value = if (status.clickSounds) "On" else "Off",
        )
        MenuRow("Sound Settings", onSettings, chevron = true)
    }
}

/** What Android lets an app see of the connection. The network's name would take the location permission, so it's left out. */
@Composable
internal fun NetworkPanel(network: NetworkStatus?, onSettings: () -> Unit, first: FocusRequester) {
    val title = when (network?.kind) {
        NetworkStatus.Kind.Ethernet -> "Ethernet"
        NetworkStatus.Kind.Other -> "Network"
        else -> "Wi-Fi"
    }
    ControlPanel(title) {
        PanelValue(
            "Status",
            when {
                network == null || network.kind == NetworkStatus.Kind.None -> "Not Connected"
                network.hasInternet -> "Connected"
                else -> "No Internet"
            },
        )
        network?.signalBars?.let { bars ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                LumenText("Signal", LumenType.Body, Modifier.weight(1f), color = LumenColors.TextSecondary)
                SignalBars(bars)
            }
        }
        network?.ipAddress?.let { PanelValue("IP Address", it) }
        MenuRow("Network Settings", onSettings, Modifier.focusRequester(first), chevron = true)
    }
}

@Composable
internal fun SleepTimerPanel(endsAt: Long?, onDismiss: () -> Unit, first: FocusRequester) {
    val minutesLeft = rememberMinutesLeft(endsAt)
    ControlPanel("Sleep Timer") {
        if (minutesLeft != null) {
            PanelText("Turning off in $minutesLeft min", LumenColors.TextSecondary)
            MenuRow(
                "Cancel Timer",
                {
                    SleepTimer.cancel()
                    onDismiss()
                },
                Modifier.focusRequester(first),
            )
        }
        SleepTimerOptions.forEachIndexed { index, minutes ->
            MenuRow(
                durationLabel(minutes),
                {
                    SleepTimer.start(minutes)
                    onDismiss()
                },
                if (index == 0 && minutesLeft == null) Modifier.focusRequester(first) else Modifier,
            )
        }
    }
}

/** Whole minutes until [endsAt], rounded up, kept current while on screen; null when there's no timer. */
@Composable
internal fun rememberMinutesLeft(endsAt: Long?): Int? {
    val minutes by produceState<Int?>(null, endsAt) {
        while (endsAt != null) {
            val left = endsAt - SystemClock.elapsedRealtime()
            value = ((left + 59_999) / 60_000).toInt().coerceAtLeast(1)
            delay(left.mod(60_000L) + 1)
        }
        value = null
    }
    return minutes
}

/** A sheet of glass in Control Center's place, for one of its panels. */
@Composable
private fun ControlPanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .liquidGlass(TileCorner, tint = ControlTint)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LumenText(title, LumenType.Headline, Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp), maxLines = 1)
        content()
    }
}

@Composable
private fun SignalBars(bars: Int) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        (1..4).forEach { bar ->
            Box(
                Modifier
                    .size(width = 5.dp, height = (bar * 4).dp)
                    .background(if (bar <= bars) LumenColors.TextPrimary else LumenColors.Surface, CircleShape),
            )
        }
    }
}

private fun durationLabel(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    fun unit(count: Int, name: String) = if (count == 1) "1 $name" else "$count ${name}s"
    return when {
        hours == 0 -> unit(rest, "Minute")
        rest == 0 -> unit(hours, "Hour")
        else -> "${unit(hours, "Hour")} ${unit(rest, "Minute")}"
    }
}

@Composable
private fun PanelText(text: String, color: Color = LumenColors.TextPrimary) {
    LumenText(text, LumenType.Body, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), color = color)
}

@Composable
private fun PanelValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        LumenText(label, LumenType.Body, Modifier.weight(1f), color = LumenColors.TextSecondary, maxLines = 1)
        LumenText(value, LumenType.Body, maxLines = 1)
    }
}
