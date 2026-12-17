package app.lumen.feature.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lumen.core.designsystem.LumenColors
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType
import app.lumen.core.designsystem.MenuRow

@Composable
internal fun HiddenAppsPage(viewModel: SettingsViewModel) {
    val context = LocalContext.current
    val hidden by viewModel.hiddenApps.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val first = rememberInitialFocus(list)

    if (hidden.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            LumenText("No hidden apps.", LumenType.Headline, color = LumenColors.TextSecondary)
        }
        return
    }
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = ListPadding,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(hidden, key = { it.packageName }) { app ->
            // Read here rather than kept for every installed app, as this short list is the only place that shows it.
            val icon = remember(app.packageName) {
                runCatching { context.packageManager.getActivityIcon(app.component).toBitmap(HIDDEN_APP_ICON_PX, HIDDEN_APP_ICON_PX).asImageBitmap() }.getOrNull()
            }
            MenuRow(
                title = app.label,
                value = "Show",
                onClick = { viewModel.unhide(app) },
                leading = { icon?.let { Image(it, null, Modifier.size(26.dp), filterQuality = FilterQuality.High) } },
                modifier = if (app == hidden.first()) Modifier.focusRequester(first) else Modifier,
            )
        }
    }
}

private const val HIDDEN_APP_ICON_PX = 64
