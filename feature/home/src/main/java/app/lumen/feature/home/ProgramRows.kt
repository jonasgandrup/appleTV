package app.lumen.feature.home

import app.lumen.core.apps.ProgramSource
import app.lumen.core.apps.ShelfArt
import app.lumen.core.apps.ShelfKey
import app.lumen.core.apps.UpNextItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Decides when the home screen's rows of programs are read, and holds what was read: the row of the app
 * on the stage, and Continue Watching. They're read when there's something new, as the TV provider says,
 * rather than on a timer, and never while the home screen is away. See [readWhenTold].
 *
 * The screen only says what it's doing, in [stageApp], [onScreen] and the rest, and shows what comes
 * back. When to read is decided here alone, so it runs, and can be tried out, without a screen.
 */
internal class ProgramRows(
    private val source: ProgramSource,
    scope: CoroutineScope,
    /** The app whose row the stage shows, or null when it shows none, as with the stage's colors turned off. */
    stageApp: Flow<String?>,
    /** Top-row apps whose rows are read before focus gets to them, so they show at once. Empty for none. */
    readAhead: Flow<List<String>>,
    /** The apps whose Watch Next makes up Continue Watching. */
    watchNextApps: Flow<List<String>>,
    /** Whether the home screen is in front. Nothing is read while it isn't. */
    private val onScreen: Flow<Boolean>,
    upNextOnly: Flow<Boolean>,
) {
    private val stageRow = MutableStateFlow<ShelfArt?>(null)
    private val continuing = MutableStateFlow<List<UpNextItem>>(emptyList())

    /**
     * The stage's row: the last one read for the app on the stage, until something better replaces it. For a
     * moment after the stage moves on it can still be the last app's, so check its package before showing it.
     */
    val shelfArt: StateFlow<ShelfArt?> = stageRow.asStateFlow()

    /** What the user is in the middle of across their apps, most recently watched first. */
    val continueWatching: StateFlow<List<UpNextItem>> = continuing.asStateFlow()

    init {
        scope.launch {
            combine(stageApp, upNextOnly) { app, only -> app?.let { ShelfKey(it, only) } }
                .distinctUntilChanged().collectLatest { keepStageRow(it) }
        }
        scope.launch {
            combine(stageApp, readAhead, upNextOnly) { focused, apps, only ->
                nearbyApps(focused, apps, source.shelfLimit).map { ShelfKey(it, only) }
            }.distinctUntilChanged().collectLatest { readAhead(it) }
        }
        scope.launch { watchNextApps.distinctUntilChanged().collectLatest { keepContinueWatching(it) } }
    }

    /**
     * Takes [item] out of Continue Watching at once. The source counts the removal as a change, so its
     * app's row and Continue Watching are read again as for any other.
     */
    fun remove(item: UpNextItem) {
        continuing.update { row -> row.filterNot { it.id == item.id } }
        source.removeProgram(item)
    }

    /**
     * [app]'s row, for the stage. What's known of it shows at once; it's read once focus has rested on the
     * app a moment, so gliding along the top row doesn't read every app passed; and from then on, read
     * again whenever an app changes what it publishes.
     */
    private suspend fun keepStageRow(app: ShelfKey?) {
        stageRow.value = app?.let(source::peek)
        if (app == null) return
        delay(STAGE_ROW_SETTLE_MS)
        onScreen.first { it }
        // Taken before reading, so a change that lands during the read is read again.
        val changes = if (app.upNextOnly) source.watchNextChanges else source.programChanges
        val readAt = changes.value
        stageRow.value = source.load(app)
        // A picture that wouldn't download is tried again a few times: the provider can't say when the network's back.
        var retries = STAGE_ROW_RETRIES
        while (retries-- > 0 && source.isIncomplete(app)) {
            // A real update takes precedence over waiting for the next artwork retry.
            val changed = withTimeoutOrNull(STAGE_ROW_RETRY_MS) { changes.first { it != readAt } }
            if (changed != null) break
            onScreen.first { it }
            if (changes.value != readAt) break
            stageRow.value = source.refresh(app)
        }
        readWhenTold(
            onScreen,
            changes,
            { source.trustsChanges(app.upNextOnly) },
            STAGE_ROW_RECHECK_MS,
            readAt = if (source.hasPermission) readAt else NOTHING_READ,
        ) {
            // Until the provider's word can be relied on, any app's row may be out of date by now.
            if (!source.trustsChanges(app.upNextOnly)) source.expireAll()
            stageRow.value = source.refresh(app)
            source.hasPermission
        }
    }

    /**
     * Reads the rows of [apps] that haven't been read yet, one at a time, a little after the home screen
     * comes up. A row is otherwise read only when focus first rests on its app, which makes it appear a
     * moment late, with its pictures decoded while the top row is still moving. Rows already read aren't
     * touched: they show at once on arrival and keep themselves current from there.
     */
    private suspend fun readAhead(apps: List<ShelfKey>) {
        if (apps.isEmpty()) return
        onScreen.distinctUntilChanged().collectLatest { shown ->
            if (!shown) return@collectLatest
            delay(READ_AHEAD_DELAY_MS)
            for (app in apps) if (source.peek(app) == null) source.load(app)
        }
    }

    /** Continue Watching across [apps]: read at first, then whenever an app says its Watch Next changed. */
    private suspend fun keepContinueWatching(apps: List<String>) {
        // A hidden or uninstalled app leaves immediately, even when it was the last TV app.
        continuing.update { row -> row.filter { it.packageName in apps } }
        if (apps.isEmpty()) return
        readWhenTold(onScreen, source.watchNextChanges, { source.trustsChanges(upNextOnly = true) }, CONTINUE_RECHECK_MS) {
            val previous = continuing.value
            val row = source.continueWatching(apps, previous)
            // A removal during the read wins. Its notification will start a fresh read.
            continuing.compareAndSet(previous, row) && source.hasPermission
        }
    }
}

/** Reserve a slot for focus and warm its closest neighbors, starting to the right. */
private fun nearbyApps(focused: String?, apps: List<String>, limit: Int): List<String> {
    if (focused == null) return apps.take(limit)
    val index = apps.indexOf(focused)
    if (index < 0) return apps.take(limit - 1)
    return buildList {
        for (step in 1 until apps.size) {
            if (size >= limit - 1) break
            apps.getOrNull(index + step)?.let { add(it) }
            if (size >= limit - 1) break
            apps.getOrNull(index - step)?.let { add(it) }
        }
    }
}

/**
 * Calls [read] when there's something new to read, instead of checking on a timer: as soon as the TV
 * provider says [changes] moved while the home screen is in front ([onScreen]), and on coming back only
 * if they moved while it was away. A change made while an app has the screen costs nothing until then,
 * and a return with nothing changed reads nothing. [readAt] is what [changes] stood at for the caller's
 * own last read. [read] says whether what it read can stand; if not, as without permission, the next
 * return reads again.
 *
 * Until the provider has been heard from ([trusted]), its word may never come, so coming back reads
 * anyway, and once more after [recheckMs], as apps can take a moment to publish what was just watched.
 */
internal suspend fun readWhenTold(
    onScreen: Flow<Boolean>,
    changes: StateFlow<Int>,
    trusted: () -> Boolean,
    recheckMs: Long,
    readAt: Int = NOTHING_READ,
    read: suspend () -> Boolean,
) {
    var lastRead = readAt
    var away = false
    onScreen.distinctUntilChanged().collectLatest { shown ->
        if (!shown) {
            away = true
            return@collectLatest
        }
        val returned = away
        away = false
        // Waking the TV, Google TV's own home can take the screen several times over; work starts
        // only once Atrium has kept it a moment, rather than again on every return.
        val pending = returned && lastRead != NOTHING_READ && changes.value != lastRead && trusted()
        delay(if (pending) UPDATED_RETURN_MS else RESUME_SETTLE_MS)
        var heard = false
        // Each change cancels whatever the last one started, so a burst of them ends in one read.
        changes.collectLatest { count ->
            // The count stands when first heard; only a move from there is the provider telling of a change.
            val told = heard
            heard = true
            val due = lastRead == NOTHING_READ || count != lastRead || (!told && returned && !trusted())
            if (!due) return@collectLatest
            if (told) delay(CHANGE_SETTLE_MS)
            if (read()) lastRead = count
            // Not yet heard from, the provider may never say when an app publishes late, so look once more.
            if (!told && !trusted()) {
                delay(recheckMs)
                // Only a second look: what was read stands as of the first.
                val _ = read()
            }
        }
    }
}

/** For a [readWhenTold] whose caller hasn't read anything yet. */
internal const val NOTHING_READ = -1
/** A known change while away needs only a short pause for focus to settle. */
internal const val UPDATED_RETURN_MS = 250L
/** First show and fallback checks wait for the TV to finish waking up. */
internal const val RESUME_SETTLE_MS = 1_000L
/** Apps write several programs in one go: they're read once, after the last. */
internal const val CHANGE_SETTLE_MS = 1_000L
/** How long focus rests on an app before its row is read. */
internal const val STAGE_ROW_SETTLE_MS = 250L
internal const val STAGE_ROW_RETRIES = 3
internal const val STAGE_ROW_RETRY_MS = 10_000L
internal const val STAGE_ROW_RECHECK_MS = 20_000L
internal const val CONTINUE_RECHECK_MS = 20_000L
/** Long enough for the home screen to settle and the row of the app in focus to be read first. */
internal const val READ_AHEAD_DELAY_MS = 1_500L
