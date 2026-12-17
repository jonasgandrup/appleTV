package app.lumen.core.designsystem

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The small glass pill in the corner of the home screen, as on tvOS: just the time, with status icons
 * before it. The user's picture is in Control Center, where tvOS keeps who's watching. Press Up to
 * reach it; it opens Control Center.
 */
@Composable
fun Clock(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Status icons before the time, as on tvOS, given the color to draw them in. */
    status: @Composable (Color) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val scale by animatePressableScale(focused, pressed, 1.12f, "clockScale")
    val content by animateColorAsState(if (focused) LumenColors.OnFocused else LumenColors.TextPrimary, tween(160), label = "clockText")
    Row(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onPressedChange = { pressed = it }, onClick = onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .liquidGlass(LumenDimens.CapsuleCorner, tint = if (focused) LumenColors.GlassFocused else LumenColors.GlassTintDim)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        status(content)
        LumenText(rememberClockText().first, LumenType.Body, color = content)
    }
}

/** The current time and date, updated on the minute. */
@Composable
fun rememberClockText(): Pair<String, String> {
    val context = LocalContext.current
    // Android says when the minute turns, rather than this counting to it: a timer's clock stops while the
    // TV sleeps, which left the time from before for up to a minute after waking. Read again on every return.
    val ticks = remember(context) { minuteTicks(context.applicationContext) }
    val now by ticks.collectAsStateWithLifecycle(System.currentTimeMillis())
    val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
    val time = remember(now, pattern) { SimpleDateFormat(pattern, Locale.getDefault()).format(Date(now)) }
    val date = remember(now) {
        SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), Locale.getDefault()).format(Date(now))
    }
    return time to date
}

/**
 * The time now, then again each time the minute turns, the time is set, or the time zone changes. A
 * minute that turned while the TV slept is told on waking.
 */
private fun minuteTicks(context: Context): Flow<Long> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(System.currentTimeMillis())
        }
    }
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_TIME_TICK)
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
    }
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    // After registering, so no turn of the minute can fall between the two.
    trySend(System.currentTimeMillis())
    awaitClose { context.unregisterReceiver(receiver) }
}
