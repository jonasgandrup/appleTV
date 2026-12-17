package app.lumen.core.system

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Bitmap
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.os.HandlerCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.net.Inet4Address
import kotlin.math.abs

data class NetworkStatus(
    val kind: Kind,
    /** Actually reaches the internet, rather than only being connected to something. */
    val hasInternet: Boolean,
    /** 1..4 bars on Wi-Fi; null when unknown or not on Wi-Fi. */
    val signalBars: Int?,
    val ipAddress: String?,
) {
    enum class Kind { None, WiFi, Ethernet, Other }
}

private const val TAG = "DeviceStatus"

/** What's playing in another app, and its transport controls. */
class NowPlaying internal constructor(
    val packageName: String,
    val title: String,
    val artist: String?,
    val art: Bitmap?,
    val isPlaying: Boolean,
    /** The track's length; 0 for a live stream or when the app didn't say. */
    val durationMs: Long,
    private val state: PlaybackState?,
    private val controller: MediaController,
    private val controls: MediaController.TransportControls = controller.transportControls,
) {
    /** How far along the track is right now, worked out from what the app last reported. */
    fun positionMs(): Long {
        val state = state ?: return 0
        if (state.position < 0) return 0
        // An app that never said when it reported can't be counted on from then.
        val elapsed = if (isPlaying && state.lastPositionUpdateTime > 0) SystemClock.elapsedRealtime() - state.lastPositionUpdateTime else 0
        return (state.position + (elapsed * state.playbackSpeed).toLong()).coerceIn(0, durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
    }

    /**
     * Whether [other] would look and act the same: the same session, song, cover and state, and much the
     * same place in the song. Some players report where they are every second; when that's where it was
     * already worked out to be, nothing on screen needs to change.
     */
    internal fun matches(other: NowPlaying): Boolean =
        controller.sessionToken == other.controller.sessionToken &&
            title == other.title &&
            artist == other.artist &&
            art === other.art &&
            isPlaying == other.isPlaying &&
            durationMs == other.durationMs &&
            state?.state == other.state?.state &&
            state?.playbackSpeed == other.state?.playbackSpeed &&
            abs(positionMs() - other.positionMs()) < POSITION_SLACK_MS

    /** Opens the app that's playing, on its own player screen when it says where that is. */
    fun open(context: Context) {
        val options = ActivityOptions.makeBasic()
        // Atrium is on screen when this is asked for, which is all the newer mode allows for.
        if (Build.VERSION.SDK_INT >= 36) {
            options.pendingIntentBackgroundActivityStartMode = ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
        } else if (Build.VERSION.SDK_INT >= 34) {
            @Suppress("DEPRECATION")
            options.pendingIntentBackgroundActivityStartMode = ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
        val opened = runCatching {
            checkNotNull(controller.sessionActivity).send(context, 0, null, null, null, null, options.toBundle())
        }.isSuccess
        if (!opened) {
            val pm = context.packageManager
            (pm.getLeanbackLaunchIntentForPackage(packageName) ?: pm.getLaunchIntentForPackage(packageName))?.let { intent ->
                runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Log.w(TAG, "Couldn't open $packageName", it) }
            }
        }
    }

    fun playPause() = if (isPlaying) controls.pause() else controls.play()
    fun next() = controls.skipToNext()
    fun previous() = controls.skipToPrevious()

    private companion object {
        /** Under the timeline's one-second step, so a seek always shows. */
        const val POSITION_SLACK_MS = 900L
    }
}

/**
 * One app's media session, holding what it last said about itself, so working out what's playing needs no
 * calls back to the app: those cross into its process, and the metadata brings the album cover with it.
 */
private class Session(val controller: MediaController, private val onChange: () -> Unit) : MediaController.Callback() {
    var state: PlaybackState? = controller.playbackState
        private set
    /** Replaced only when the song changes, so its cover stays the same picture until then. */
    var metadata: MediaMetadata? = controller.metadata
        private set
    /** When it was paused, on [SystemClock.elapsedRealtime]'s clock; null while it isn't paused. */
    var pausedSince: Long? = state?.pausedAt()
        private set

    override fun onPlaybackStateChanged(state: PlaybackState?) {
        // Kept from the moment it paused, as an app can say it's paused again and again while it stays so.
        pausedSince = if (state?.state == PlaybackState.STATE_PAUSED) pausedSince ?: state.pausedAt() else null
        this.state = state
        onChange()
    }

    override fun onMetadataChanged(metadata: MediaMetadata?) {
        this.metadata = metadata
        onChange()
    }

    /** Gone, so nothing it last said is shown, even before the list of sessions catches up. */
    override fun onSessionDestroyed() {
        state = null
        metadata = null
        pausedSince = null
        onChange()
    }
}

/** When a paused state was set, if the app said; otherwise now, when it's first heard of. */
private fun PlaybackState.pausedAt(): Long? = if (state != PlaybackState.STATE_PAUSED) {
    null
} else {
    lastPositionUpdateTime.takeIf { it > 0 } ?: SystemClock.elapsedRealtime()
}

/** Live state of the device, for the status icons by the clock and Control Center. */
class DeviceStatus(context: Context) {

    private val context = context.applicationContext
    private val connectivity = this.context.getSystemService(ConnectivityManager::class.java)
    private val audio = this.context.getSystemService(AudioManager::class.java)

    val network: Flow<NetworkStatus> = callbackFlow {
        var capabilities = connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)
        var links = connectivity.activeNetwork?.let(connectivity::getLinkProperties)
        fun publish() = trySend(networkStatus(capabilities, links))
        publish()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                capabilities = networkCapabilities
                publish()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                links = linkProperties
                publish()
            }

            override fun onLost(network: Network) {
                capabilities = null
                links = null
                publish()
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    /** The name of the connected headphones, or null when sound goes to the TV. */
    val headphones: Flow<String?> = callbackFlow {
        fun publish() = trySend(connectedHeadphones())
        publish()
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) { publish() }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) { publish() }
        }
        audio.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        awaitClose { audio.unregisterAudioDeviceCallback(callback) }
    }.distinctUntilChanged()

    /**
     * What's playing, preferring what's actually audible. Stays null without notification access. Told by
     * each app as it changes, and passed on only when something shown would change. Something paused is
     * shown for [PAUSED_SHOWN_MS], as on Apple TV, since apps such as Spotify keep their last song paused
     * long after it was played. One timer is set for when the soonest of those runs out, replaced each
     * time an app says something new.
     */
    val nowPlaying: Flow<NowPlaying?> = callbackFlow {
        val handler = Handler(Looper.getMainLooper())
        val pausedRunsOut = Any()
        var sessions = emptyList<Session>()
        fun publish() {
            handler.removeCallbacksAndMessages(pausedRunsOut)
            val now = SystemClock.elapsedRealtime()
            trySend(pickNowPlaying(sessions, now))
            val untilHidden = sessions.mapNotNull { it.pausedSince?.plus(PAUSED_SHOWN_MS)?.minus(now) }.filter { it > 0 }.minOrNull()
            if (untilHidden != null) HandlerCompat.postDelayed(handler, { publish() }, pausedRunsOut, untilHidden)
        }
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { active ->
            sessions.forEach { it.controller.unregisterCallback(it) }
            sessions = active.orEmpty().map { controller -> Session(controller) { publish() } }
            sessions.forEach { it.controller.registerCallback(it, handler) }
            publish()
        }
        val manager = this@DeviceStatus.context.getSystemService(MediaSessionManager::class.java)
        val component = ComponentName(this@DeviceStatus.context, MediaAccessService::class.java)
        val allowed = hasMediaAccess(this@DeviceStatus.context) && runCatching {
            manager.addOnActiveSessionsChangedListener(listener, component, handler)
            listener.onActiveSessionsChanged(manager.getActiveSessions(component))
        }.isSuccess
        if (!allowed) trySend(null)
        awaitClose {
            handler.removeCallbacksAndMessages(pausedRunsOut)
            if (allowed) manager.removeOnActiveSessionsChangedListener(listener)
            sessions.forEach { it.controller.unregisterCallback(it) }
        }
    }.distinctUntilChanged { old, new -> old === new || (old != null && new != null && old.matches(new)) }

    /**
     * [headphoneVolume] now, then again each time the volume changes, whether from here or from the
     * remote's volume keys.
     */
    val headphoneVolumeChanges: Flow<Float> = callbackFlow {
        fun publish() = trySend(headphoneVolume())
        val main = Handler(Looper.getMainLooper())
        // Android says so at once, though this broadcast isn't in the public SDK. It also writes the new
        // volume to the system settings a moment later, which is watched too, in case the broadcast ever stops.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { publish() }
        }
        val saved = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) { publish() }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(VOLUME_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, saved)
        publish()
        awaitClose {
            context.unregisterReceiver(receiver)
            context.contentResolver.unregisterContentObserver(saved)
        }
    }.distinctUntilChanged()

    /** The volume of what's connected, 0..1, for headphones; the TV's own volume is out of an app's reach. */
    fun headphoneVolume(): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    fun adjustVolume(up: Boolean) {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
    }

    private fun connectedHeadphones(): String? =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in HEADPHONE_TYPES }?.let { device ->
            device.productName?.toString()?.takeIf(String::isNotBlank) ?: "Headphones"
        }

    private fun networkStatus(capabilities: NetworkCapabilities?, links: LinkProperties?): NetworkStatus {
        val kind = when {
            capabilities == null -> NetworkStatus.Kind.None
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkStatus.Kind.WiFi
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkStatus.Kind.Ethernet
            else -> NetworkStatus.Kind.Other
        }
        val signal = if (kind == NetworkStatus.Kind.WiFi && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            capabilities?.signalStrength?.takeIf { it != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED }
        } else {
            null
        }
        return NetworkStatus(
            kind = kind,
            hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            signalBars = signal?.let {
                when {
                    it >= -55 -> 4
                    it >= -66 -> 3
                    it >= -77 -> 2
                    else -> 1
                }
            },
            ipAddress = links?.linkAddresses?.map(LinkAddress::getAddress)?.firstOrNull { it is Inet4Address }?.hostAddress,
        )
    }

    /** From what each session last said, so it asks none of them anything. */
    private fun pickNowPlaying(sessions: List<Session>, now: Long): NowPlaying? {
        val candidates = sessions.filter { session ->
            session.state?.state in SHOWN_STATES &&
                !session.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() &&
                session.pausedSince.let { it == null || now - it < PAUSED_SHOWN_MS }
        }
        val session = candidates.firstOrNull { it.state?.state in AUDIBLE_STATES } ?: candidates.firstOrNull() ?: return null
        val controller = session.controller
        val metadata = checkNotNull(session.metadata)
        val state = session.state
        return NowPlaying(
            packageName = controller.packageName,
            // Never empty: only sessions with a title are candidates.
            title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
            artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf(String::isNotBlank)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)?.takeIf(String::isNotBlank),
            art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
            isPlaying = state?.state in AUDIBLE_STATES,
            durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
            state = state,
            controller = controller,
        )
    }

    companion object {
        /** Whether the Now Playing setting has been turned on in Android's notification access. */
        fun hasMediaAccess(context: Context): Boolean =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        private val HEADPHONE_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        /** AudioManager.VOLUME_CHANGED_ACTION, which the public SDK leaves out. */
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private val AUDIBLE_STATES = setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING)
        private val SHOWN_STATES = AUDIBLE_STATES + PlaybackState.STATE_PAUSED
        /** How long something paused stays in Now Playing. */
        private const val PAUSED_SHOWN_MS = 10 * 60_000L
    }
}
