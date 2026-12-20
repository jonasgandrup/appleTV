package app.lumen.feature.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.lumen.core.apps.AppInfo
import app.lumen.core.apps.UpNextItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private const val ART_RETRY_MS = 10_000L
private const val CONTINUE_RECHECK_MS = 20_000L
/** Apps write several programs in one go: they're read once, after the last. */
private const val CHANGE_SETTLE_MS = 1_000L
/** For a [readWhenTold] whose caller hasn't read anything yet. */
internal const val NOTHING_READ = -1
internal const val RESUME_SETTLE_MS = 1_000L
private const val SETTLE_TIMEOUT_MS = 1_000L
private const val PENDING_FOCUS_TRIES = 20
private const val PENDING_FOCUS_RETRY_MS = 50L
internal const val SETTINGS_FOCUS_KEY = "settings"

/** Reads Continue Watching when an app says its Watch Next changed, and at first. See [readWhenTold]. */
@Composable
internal fun ContinueWatchingRefresh(
    viewModel: HomeViewModel,
    allApps: List<AppInfo>,
    removedPrograms: Map<String, String>,
    ui: HomeScreenState,
) {
    val tvAppPackages = remember(allApps) { allApps.filter { it.isTvApp }.map { it.packageName } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(tvAppPackages, removedPrograms, ui) {
        readWhenTold(lifecycle, viewModel.watchNextChanges, { viewModel.trustsWatchNext }, CONTINUE_RECHECK_MS) {
            ui.awaitIdleForRefresh()
            viewModel.refreshContinueWatching(tvAppPackages)
        }
    }
}

/**
 * Calls [read] when there's something new to read, instead of checking on a timer: as soon as the TV
 * provider says [changes] moved while the home screen is in front, and on coming back only if they
 * moved while it was hidden. A change made while an app has the screen costs nothing until then, and a
 * return with nothing changed reads nothing. [readAt] is what [changes] stood at for the caller's own
 * last read. [read] says whether what it read can stand; if not, as without permission, the next
 * return reads again.
 *
 * Until the provider has been heard from ([trusted]), its word may never come, so coming back reads
 * anyway, and once more after [recheckMs], as apps can take a moment to publish what was just watched.
 */
internal suspend fun readWhenTold(
    lifecycle: Lifecycle,
    changes: StateFlow<Int>,
    trusted: () -> Boolean,
    recheckMs: Long,
    readAt: Int = NOTHING_READ,
    incomplete: Boolean = false,
    read: suspend () -> Boolean,
) {
    var lastRead = if (incomplete) NOTHING_READ else readAt
    var retryInitial = incomplete
    var away = false
    lifecycle.currentStateFlow
        .map { it.isAtLeast(Lifecycle.State.RESUMED) }
        .distinctUntilChanged()
        .collectLatest { resumed ->
            if (!resumed) {
                away = true
                return@collectLatest
            }
            val returned = away
            away = false
            // Waking the TV, Google TV's own home can take the screen several times over; work starts
            // only once Atrium has kept it a moment, rather than again on every return.
            delay(RESUME_SETTLE_MS)
            var onScreen = false
            // Each change cancels whatever the last one started, so a burst of them ends in one read.
            changes.collectLatest { count ->
                val told = onScreen
                onScreen = true
                val retry = retryInitial && count == readAt && !returned
                retryInitial = false
                val due = lastRead == NOTHING_READ || count != lastRead || (!told && returned && !trusted())
                if (!due) return@collectLatest
                // Keep retries inside collectLatest. A real update must never
                // wait behind a failed poster's network backoff.
                if (retry) delay(ART_RETRY_MS) else if (told) delay(CHANGE_SETTLE_MS)
                val complete = read()
                lastRead = if (complete) count else NOTHING_READ
                // A failed cursor or download may recover without a provider notification.
                // Retry once while visible. A new change or leaving Home cancels the wait.
                if (!complete || (!told && !trusted())) {
                    delay(recheckMs)
                    lastRead = if (read()) count else NOTHING_READ
                }
            }
        }
}

/**
 * Where focus goes when the screen changes under it: at start, after an app moves or a program leaves a
 * row, into full screen, back to the dock, and on Home. Also opens Control Center when Home is held.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@Composable
internal fun HomeFocusEffects(
    ui: HomeScreenState,
    state: HomeUiState,
    viewModel: HomeViewModel,
    shelfDock: List<HomeItem>,
    folderIsOpen: Boolean,
    continueWatching: List<UpNextItem>,
    homePresses: Flow<Unit>,
    panelRequests: MutableSharedFlow<HomePanel>,
    drop: () -> Unit,
) {
    val windowInfo = LocalWindowInfo.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    // Independent of the optional profiler. No callbacks while idle or
    // asleep. The gap across separate movements is not a missed frame.
    LaunchedEffect(lifecycle, view, ui) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val pressure = MotionPressure()
            try {
                snapshotFlow { ui.motion.running || ui.scroll.state.isScrollInProgress || ui.liveFrost.previous != null }
                    .collectLatest { moving ->
                        if (!moving) return@collectLatest
                        val budget = smoothFrameBudgetNs(view.display?.refreshRate ?: 60f)
                        var last = withFrameNanos { it }
                        while (true) {
                            val frame = withFrameNanos { it }
                            pressure.sample(frame - last, budget)
                            ui.liveFrost.compactLens = pressure.compact
                            last = frame
                        }
                    }
            } finally {
                // A sleep or switching apps may swallow the key-up event.
                ui.resetRemote()
                ui.liveFrost.compactLens = false
            }
        }
    }
    // If the last program goes while focus is on it, focus needs somewhere to land.
    LaunchedEffect(continueWatching.isEmpty()) {
        if (continueWatching.isEmpty() && ui.continueHasFocus) runCatching { ui.firstFocus.requestFocus() }
    }
    LaunchedEffect(ui.removedIndex, continueWatching) {
        val removed = ui.removedIndex ?: return@LaunchedEffect
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
        withFrameNanos { }
        val index = minOf(removed, continueWatching.lastIndex)
        if (index < 0 || runCatching { ui.continueTile(index).requestFocus() }.isFailure) {
            ui.returnToDock()
        }
        ui.removedIndex = null
    }

    val editor = ui.editor
    // Focus follows the lifted app wherever it lands, even onto another row.
    LaunchedEffect(editor.lifted, editor.dock, editor.grid) {
        val item = editor.lifted ?: return@LaunchedEffect
        withFrameNanos { }
        runCatching { ui.focusFor(item.key).requestFocus() }
    }
    // Hand back to the saved arrangement once it matches what was dropped; give up after a moment
    // in case it never will (an app was uninstalled meanwhile, say).
    LaunchedEffect(editor.settling, shelfDock, state.grid) {
        if (!editor.settling) return@LaunchedEffect
        if (editor.matches(shelfDock, state.grid)) editor.settled() else {
            delay(SETTLE_TIMEOUT_MS)
            editor.settled()
        }
    }

    // Initial focus once tiles exist: back where the user left off, as on returning from Settings; otherwise the first tile.
    LaunchedEffect(state.loading) {
        if (state.loading || ui.initialFocusDone) return@LaunchedEffect
        withFrameNanos { }
        val returning = when (val key = viewModel.lastFocusKey) {
            null -> null
            SETTINGS_FOCUS_KEY -> ui.settingsFocus
            else -> ui.knownFocus(key)
        }
        val restored = returning != null && runCatching { returning.requestFocus() }.isSuccess
        ui.initialFocusDone = restored || runCatching {
            if (state.allApps.isEmpty()) ui.settingsFocus.requestFocus() else ui.firstFocus.requestFocus()
        }.isSuccess
    }

    // The arrangement a moved app lands in arrives a moment later, so this tries again as it changes.
    // It waits for an open folder to close, whose window would otherwise take focus back.
    LaunchedEffect(ui.pendingFocus, shelfDock, state.grid, folderIsOpen) {
        val key = ui.pendingFocus?.takeUnless { folderIsOpen } ?: return@LaunchedEffect
        val inDock = shelfDock.any { it.key == key }
        repeat(PENDING_FOCUS_TRIES) {
            withFrameNanos { }
            if (runCatching { ui.focusFor(key).requestFocus() }.isSuccess) {
                // Held for a moment, as this can land on the old tile with the new arrangement yet to arrive.
                delay(SETTLE_TIMEOUT_MS)
                ui.pendingFocus = null
                return@LaunchedEffect
            }
            // Scrolled far enough away, the dock has to come back to take focus.
            if (inDock) ui.browsingBelow = false
            delay(PENDING_FOCUS_RETRY_MS)
        }
        ui.pendingFocus = null
        ui.returnToDock()
    }

    // An app uninstalled, or removed some other way, takes focus with it if focus was on its tile.
    val itemKeys = remember(shelfDock, state.grid) { (shelfDock + state.grid).mapTo(HashSet()) { it.key } }
    LaunchedEffect(itemKeys, state.allApps) {
        ui.retainFocusTargets(itemKeys, state.appByPackage.keys)
        val key = viewModel.lastFocusKey ?: return@LaunchedEffect
        if (state.loading || key == SETTINGS_FOCUS_KEY || key in itemKeys || ui.pendingFocus != null || editor.active) return@LaunchedEffect
        withFrameNanos { }
        ui.returnToDock()
    }

    // Home pressed while already home: back to the top, like tvOS. Anything open closes first, as each has
    // a window of its own. On the fallback route through Google TV, wait for Android to restore
    // window focus before moving to the first tile.
    LaunchedEffect(homePresses) {
        homePresses.collect {
            if (ui.closeForHome(drop)) return@collect
            snapshotFlow { windowInfo.isWindowFocused }.first { it }
            withFrameNanos { }
            ui.focusFirstApp()
        }
    }

    // A cold start can receive a remote shortcut before the catalog is ready.
    LaunchedEffect(panelRequests) {
        panelRequests.collect { panel ->
            ui.closeOverlays()
            when (panel) {
                HomePanel.ControlCenter -> ui.controlCenterOpen = true
                is HomePanel.SwitchApps -> ui.switchApps = panel
            }
            panelRequests.resetReplayCache()
        }
    }

    LaunchedEffect(ui.browsingBelow) {
        if (ui.browsingBelow) return@LaunchedEffect
        // In step with the rows sliding down, where it can be: a scroll of its own pace would have the dock overshoot and settle.
        ui.scroll.toTop()
        val owed = ui.dockFocusOwed ?: return@LaunchedEffect
        ui.dockFocusOwed = null
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
        withFrameNanos { }
        when (owed) {
            DockFocus.FirstApp -> ui.focusFirstApp()
            DockFocus.LastApp -> ui.focusDock()
        }
    }
}

/** Give the visible shelf a head start. Stop speculative work when focus moves or the TV sleeps. */
@Composable
internal fun ShelfPrefetch(viewModel: HomeViewModel, ui: HomeScreenState, apps: List<AppInfo>, enabled: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    LaunchedEffect(apps, enabled, lifecycle, ui, view) {
        if (!enabled || apps.size < 2) return@LaunchedEffect
        lifecycle.currentStateFlow
            .map { it.isAtLeast(Lifecycle.State.RESUMED) }
            .distinctUntilChanged()
            .collectLatest { resumed ->
                if (!resumed) return@collectLatest
                var previous = -1
                var direction = 1
                snapshotFlow {
                    if (ui.dockHasFocus && !ui.editor.active && !ui.controlCenterOpen) {
                        ui.focusedApp.value?.packageName
                    } else null
                }.collectLatest focus@ { pkg ->
                    val index = apps.indexOfFirst { it.packageName == pkg }
                    if (index < 0) return@focus
                    val moved = previous >= 0 && previous != index
                    if (moved) direction = index.compareTo(previous)
                    previous = index
                    delay(if (moved) 430L else 900L)
                    // Leave room for the visible row in the artwork cache.
                    for (next in shelfOrder(apps.size, index, direction).take(viewModel.previewNeighbors)) {
                        val app = apps[next]
                        if (viewModel.cachedShelfArt(app) != null) continue
                        awaitHomeFrames(view.display?.refreshRate ?: 60f)
                        ui.awaitIdleForRefresh()
                        viewModel.prefetchShelf(app)
                    }
                }
            }
    }
}
