package app.lumen.core.designsystem

import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester

/**
 * Moves focus to what this requester is attached to. False if it couldn't: the requester isn't attached to
 * anything on screen, as when its row is gone or its dialog closed, or the move was cancelled.
 */
fun FocusRequester.tryRequestFocus(): Boolean = requestFocus(FocusDirection.Enter)
