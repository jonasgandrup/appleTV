package app.lumen.feature.home

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.lumen.core.designsystem.AppTile
import app.lumen.core.designsystem.GlassDialog
import app.lumen.core.designsystem.LumenText
import app.lumen.core.designsystem.LumenType

sealed interface HomePanel {
    data object ControlCenter : HomePanel
    data class SwitchApps(val returnedFrom: List<String>) : HomePanel
}

@Composable
internal fun AppSwitcher(request: HomePanel.SwitchApps, state: HomeUiState, viewModel: HomeViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val history by produceState<List<String>?>(null, request) {
        value = request.returnedFrom + viewModel.recentPackages()
    }
    val recent = history?.distinct()?.mapNotNull(state.appByPackage::get) ?: return
    val apps = (recent + state.favorites + state.allApps).distinctBy { it.packageName }.take(5)
    if (apps.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    GlassDialog(onDismiss, Alignment.Center, Modifier) { first ->
        LumenText(if (recent.size >= apps.size) "Recent Apps" else "Switch Apps", LumenType.Section)
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            apps.forEachIndexed { index, app ->
                AppTile(
                    label = app.label,
                    art = remember(app.art) { app.art.asImageBitmap() },
                    width = 126.dp,
                    height = 71.dp,
                    tileModifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                    onClick = {
                        if (viewModel.switchTo(app)) onDismiss()
                        else Toast.makeText(context, "Couldn’t open ${app.label}", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }
}
