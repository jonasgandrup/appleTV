package app.lumen.core.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.text.Collator
import java.util.concurrent.ConcurrentHashMap

/**
 * Discovers launchable apps and keeps the list current as packages are installed,
 * updated or removed. Icons and banners are rasterized once per version of each package: the
 * finished tiles are stored, so a cold start shows them at once and only then checks them against
 * what's installed.
 */
class AppRepository(context: Context, private val scope: CoroutineScope) {

    private val context = context.applicationContext
    private val pm = this.context.packageManager
    private val changes = PackageChanges()
    // Only the sequential IO collector touches this cache.
    private val cache = linkedMapOf<String, AppInfo>()
    private val stamps = mutableMapOf<String, String>()
    private val store = TileStore(File(this.context.cacheDir, "tiles"))
    private val storing = Dispatchers.IO.limitedParallelism(1)
    private var save: Job? = null
    private val accents by lazy { IconSampler() }

    /** `null` until the stored tiles are read or, without any, the first scan completes. */
    val apps: StateFlow<List<AppInfo>?> = flow {
        restore()?.let { emit(it) }
        // The scan reuses the same objects for apps that haven't changed, so
        // confirming what's already on screen emits an equal list and redraws nothing.
        emitAll(packageChanges().conflate().map { queryApps() })
    }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.Eagerly, null)

    private fun restore(): List<AppInfo>? {
        val start = SystemClock.elapsedRealtime()
        val tiles = store.read(environment(), BANNER_WIDTH_PX, BANNER_HEIGHT_PX) ?: return null
        for (tile in tiles) {
            cache[tile.app.packageName] = tile.app
            stamps[tile.app.packageName] = tile.stamp
        }
        Log.i(TAG, "Restored ${tiles.size} tiles in ${SystemClock.elapsedRealtime() - start} ms")
        return cache.values.toList()
    }

    /** What every tile depends on besides its own package. A system update can change built-in apps in place. */
    private fun environment(): String {
        val config = context.resources.configuration
        return listOf(
            Build.FINGERPRINT,
            context.applicationInfo.sourceDir, // This version's drawing code.
            config.locales.toLanguageTags(),
            config.densityDpi,
            config.uiMode and Configuration.UI_MODE_NIGHT_MASK,
        ).joinToString("|")
    }

    /**
     * Android installs every version of a package to a new path, so this needs no further calls to the
     * package manager. The rest covers apps that switch their launcher entry without an update.
     */
    private fun stamp(info: ResolveInfo): String {
        val activity = info.activityInfo
        return listOf(
            activity.applicationInfo.sourceDir, activity.iconResource, activity.bannerResource,
            info.labelRes, activity.labelRes, activity.applicationInfo.category,
        ).joinToString("|")
    }

    /** Written once things settle, since a burst of updates changes the list several times over. */
    private fun storeSoon(apps: List<AppInfo>) {
        val stamps = stamps.toMap()
        save?.cancel()
        save = scope.launch(storing) {
            delay(STORE_AFTER_MS)
            store.write(environment(), apps, stamps)
        }
    }

    private fun packageChanges(): Flow<Unit> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // An upgrade sends removed, added and replaced. Keep the old
                // tile and its focus until the new package is ready.
                if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false) &&
                    intent.action != Intent.ACTION_PACKAGE_REPLACED
                ) return
                val name = intent.data?.schemeSpecificPart ?: return
                if (name == context.packageName) return
                changes.mark(name)
                trySend(Unit)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        trySend(Unit) // Register first, so even the initial scan cannot miss an update.
        awaitClose { context.unregisterReceiver(receiver) }
    }

    private suspend fun queryApps(): List<AppInfo> {
        val start = SystemClock.elapsedRealtime()
        val changed = changes.drain()
        var stale = false
        if (changed == null || changed.isNotEmpty()) {
            // A single install only needs the changed package. A burst uses
            // two queries total, even when many apps update at once.
            val target = changed?.singleOrNull()
            val entries = linkedMapOf<String, Pair<ResolveInfo, Boolean>>()
            fun collect(category: String, isTv: Boolean) {
                for (info in resolve(category, target)) {
                    val name = info.activityInfo.packageName
                    if (name != context.packageName && (changed == null || name in changed)) {
                        entries.putIfAbsent(name, info to isTv)
                    }
                }
            }
            collect(Intent.CATEGORY_LEANBACK_LAUNCHER, true)
            if (target == null || target !in entries) collect(Intent.CATEGORY_LAUNCHER, false)
            // Without a list of changes everything is looked at, but a tile
            // restored from an unchanged package needn't be drawn again.
            val gone = (changed ?: cache.keys.toSet()).filter { it !in entries && cache.remove(it) != null }
            stamps.keys.retainAll(cache.keys)
            if (changed == null) entries.values.removeAll { (info, isTv) -> isCurrent(info, isTv) }
            // The cold scan waits on package resources as well as rasterization.
            // Overlap two batches on IO without sharing mutable drawing state or
            // publishing a partial list. Incremental scans remain serial.
            val pending = entries.values.toList()
            // Scope the index to this query. It never keeps removed apps alive.
            val artwork = SharedArtwork<Bitmap>(Bitmap::sameAs)
            for (app in cache.values) artwork.seed(app.accentColor, app.art)
            val loaded = if (changed == null && pending.size > 1) coroutineScope {
                val split = pending.size / 2
                val second = async { render(pending.subList(split, pending.size), IconSampler(), artwork) }
                render(pending.subList(0, split), accents, artwork) + second.await()
            } else {
                render(pending, accents, artwork)
            }
            for (app in loaded) {
                cache[app.packageName] = app
                stamps[app.packageName] = stamp(entries.getValue(app.packageName).first)
            }
            stale = loaded.isNotEmpty() || gone.isNotEmpty()
            Log.i(TAG, "Drew ${loaded.size} of ${cache.size} tiles in ${SystemClock.elapsedRealtime() - start} ms")
        }
        val apps = cache.values.sortedWith(compareBy(Collator.getInstance()) { it.label })
        if (stale) storeSoon(apps)
        return apps
    }

    private fun isCurrent(info: ResolveInfo, isTv: Boolean): Boolean {
        val name = info.activityInfo.packageName
        val app = cache[name] ?: return false
        return app.activityName == info.activityInfo.name && app.isTvApp == isTv && stamps[name] == stamp(info)
    }

    private fun resolve(category: String, target: String?): List<ResolveInfo> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(target)
        return if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
    }

    private fun render(
        entries: List<Pair<ResolveInfo, Boolean>>,
        sampler: IconSampler,
        artwork: SharedArtwork<Bitmap>,
    ): List<AppInfo> {
        // Only a private working bitmap can be reused. Published artwork is
        // read-only, even if a package disappears during rendering.
        var spare: Bitmap? = null
        return entries.mapNotNull { (info, isTv) ->
            // One package can disappear while its resources are being read.
            runCatching {
                val bitmap = spare ?: Bitmap.createBitmap(BANNER_WIDTH_PX, BANNER_HEIGHT_PX, Bitmap.Config.ARGB_8888)
                if (spare != null) bitmap.eraseColor(0)
                spare = null
                val app = load(info, isTv, sampler, bitmap, artwork)
                if (app.art !== bitmap) spare = bitmap
                app
            }.getOrNull()
        }
    }

    private fun load(
        info: ResolveInfo, isTv: Boolean, sampler: IconSampler, bitmap: Bitmap, artwork: SharedArtwork<Bitmap>,
    ): AppInfo {
        val activity = info.activityInfo
        val iconDrawable = activity.loadIcon(pm)
        val accent = sampler.sample(iconDrawable)
        val banner = if (isTv) activity.loadBanner(pm) else null
        TileArt.render(banner, iconDrawable, accent, bitmap)
        return AppInfo(
            packageName = activity.packageName,
            activityName = activity.name,
            label = info.loadLabel(pm).toString().trim(),
            art = artwork.share(accent, bitmap),
            accentColor = accent,
            category = AppCategory.from(activity.applicationInfo.category),
            isTvApp = isTv,
        )
    }

    private companion object {
        // Tile art is kept for every installed app, so it's only as large as a focused tile is drawn: 291 px wide.
        const val BANNER_WIDTH_PX = 320
        const val BANNER_HEIGHT_PX = 180
        const val STORE_AFTER_MS = 2_000L
        const val TAG = "AppRepository"
    }
}


/** Apps from the same vendor can have identical launcher cards. Use the
 * accent only to find a candidate, then compare the entire rendered image.
 * One comparison per app even for a directory of monochrome icons. */
internal class SharedArtwork<T : Any>(private val same: (T, T) -> Boolean) {
    private val byAccent = ConcurrentHashMap<Int, T>()

    fun seed(accent: Int, image: T) {
        byAccent.putIfAbsent(accent, image)
    }

    fun share(accent: Int, image: T): T {
        val existing = byAccent.putIfAbsent(accent, image) ?: return image
        return if (same(existing, image)) existing else image
    }
}
