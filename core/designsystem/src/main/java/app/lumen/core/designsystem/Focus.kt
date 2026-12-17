package app.lumen.core.designsystem

import androidx.compose.ui.focus.FocusRequester

/**
 * Moves focus to what this requester is attached to, or does nothing if it isn't attached to anything on
 * screen, as when its row is gone or its dialog closed. [FocusRequester.requestFocus] throws then instead.
 * True if the request was made.
 */
fun FocusRequester.tryRequestFocus(): Boolean =
    try {
        requestFocus()
        true
    } catch (e: IllegalStateException) {
        false
    }
