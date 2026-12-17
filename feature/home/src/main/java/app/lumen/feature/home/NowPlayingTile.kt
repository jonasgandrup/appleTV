package app.lumen.feature.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType
import app.lumen.core.designsystem.liquidGlass
import app.lumen.core.designsystem.tvClickable
import app.lumen.core.system.NowPlaying
import kotlinx.coroutines.delay

/**
 * What's playing, from any app that shares it, on top of Control Center, while it's playing or
 * paused. As on tvOS, selecting the song opens its player, and the controls work from here.
 */
@Composable
internal fun NowPlayingTile(playing: NowPlaying, appName: String?, onOpen: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .liquidGlass(TileCorner, tint = ControlTint)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val look = rememberFocusLook()
        val shape = RoundedCornerShape(16.dp)
        Row(
            Modifier
                .fillMaxWidth()
                .onFocusChanged { look.onFocus(it.isFocused) }
                .tvClickable(onClick = onOpen)
                .background(if (look.focused) LumenColors.GlassFocused else Color.Transparent, shape)
                .padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val art = remember(playing.art) { playing.art?.asImageBitmap() }
            if (art != null) {
                Image(art, null, Modifier.size(46.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop, filterQuality = FilterQuality.High)
            }
            Column(Modifier.weight(1f)) {
                LumenText(playing.title, LumenType.Body, color = look.content, maxLines = 1)
                (playing.artist ?: appName)?.let { LumenText(it, LumenType.Caption, color = look.content.copy(alpha = 0.65f), maxLines = 1) }
            }
        }
        if (playing.durationMs > 0) Timeline(playing, Modifier.padding(horizontal = 6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
            RoundButton(playing::previous, size = SmallRoundButtonSize) { color -> RoundGlyph("Previous", R.drawable.ic_cc_previous, color) }
            RoundButton(playing::playPause, size = SmallRoundButtonSize) { color ->
                if (playing.isPlaying) RoundGlyph("Pause", R.drawable.ic_cc_pause, color) else RoundGlyph("Play", R.drawable.ic_play, color)
            }
            RoundButton(playing::next, size = SmallRoundButtonSize) { color -> RoundGlyph("Next", R.drawable.ic_cc_next, color) }
        }
    }
}

/** tvOS's timeline: elapsed time, a thin bar, and the time remaining. */
@Composable
private fun Timeline(playing: NowPlaying, modifier: Modifier = Modifier) {
    val position by produceState(playing.positionMs(), playing) {
        while (true) {
            value = playing.positionMs()
            if (!playing.isPlaying) break
            delay(1_000L - value % 1_000L)
        }
    }
    val fraction = (position.toFloat() / playing.durationMs).coerceIn(0f, 1f)
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LumenText(trackTime(position), TimelineTime, color = LumenColors.TextSecondary, maxLines = 1)
        Box(Modifier.weight(1f).height(4.dp).background(LumenColors.Surface, CircleShape)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(LumenColors.TextPrimary, CircleShape))
        }
        LumenText("-" + trackTime(playing.durationMs - position), TimelineTime, color = LumenColors.TextSecondary, maxLines = 1)
    }
}

/** Figures of one width, so the bar between the two times doesn't change length as the seconds tick. */
private val TimelineTime = LumenType.Caption.copy(fontFeatureSettings = "tnum")

private fun trackTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    val minutes = seconds / 60
    return if (minutes >= 60) {
        "%d:%02d:%02d".format(minutes / 60, minutes % 60, seconds % 60)
    } else {
        "%d:%02d".format(minutes, seconds % 60)
    }
}
