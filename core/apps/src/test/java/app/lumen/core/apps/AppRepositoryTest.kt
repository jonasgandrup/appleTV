package app.lumen.core.apps

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Which apps the home screen is offered, and that it hears when one is installed, changed or removed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class AppRepositoryTest {
    private val context = RuntimeEnvironment.getApplication()
    private val packages = shadowOf(context.packageManager)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        // Before Android 13, androidx keeps a receiver to this app with a permission of the app's own, which
        // core-ktx adds to the app's manifest. A library's tests have no such manifest, so it's granted here.
        shadowOf(context).grantPermissions(context.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
    }

    @After
    fun stop() = scope.cancel()

    @Test
    fun `lists TV and phone apps, in alphabetical order whatever the case`() {
        install(tv = true, "com.example.bravo", "Bravo")
        install(tv = false, "com.example.alpha", "alpha")
        install(tv = true, "com.example.charlie", "Charlie")
        val apps = AppRepository(context, scope).loaded()
        assertEquals(listOf("alpha", "Bravo", "Charlie"), apps.map { it.label })
        assertEquals(listOf(false, true, true), apps.map { it.isTvApp })
    }

    @Test
    fun `an app with a TV activity is listed once, by it`() {
        install(tv = false, "com.example.video", "Video", activity = "Phone")
        install(tv = true, "com.example.video", "Video", activity = "Tv")
        val apps = AppRepository(context, scope).loaded()
        assertEquals(1, apps.size)
        assertEquals("com.example.video.Tv", apps.single().activityName)
        assertEquals(true, apps.single().isTvApp)
    }

    @Test
    fun `leaves itself out`() {
        install(tv = true, context.packageName, "Atrium")
        install(tv = true, "com.example.video", "Video")
        assertEquals(listOf("com.example.video"), AppRepository(context, scope).loaded().map { it.packageName })
    }

    @Test
    fun `labels are trimmed`() {
        install(tv = true, "com.example.video", "  Video ")
        assertEquals("Video", AppRepository(context, scope).loaded().single().label)
    }

    @Test
    fun `an app installed later joins the list`() {
        install(tv = true, "com.example.bravo", "Bravo")
        val repository = AppRepository(context, scope)
        repository.loaded()
        install(tv = true, "com.example.alpha", "Alpha")
        announce(Intent.ACTION_PACKAGE_ADDED, "com.example.alpha")
        assertEquals(listOf("Alpha", "Bravo"), repository.loaded { it.size == 2 }.map { it.label })
    }

    @Test
    fun `an app that changes is read again, not kept as it was`() {
        install(tv = true, "com.example.video", "Video")
        val repository = AppRepository(context, scope)
        repository.loaded()
        uninstall(tv = true, "com.example.video")
        install(tv = true, "com.example.video", "Video Plus")
        announce(Intent.ACTION_PACKAGE_CHANGED, "com.example.video")
        assertEquals("Video Plus", repository.loaded { it.single().label != "Video" }.single().label)
    }

    @Test
    fun `an app removed leaves the list`() {
        install(tv = true, "com.example.alpha", "Alpha")
        install(tv = true, "com.example.bravo", "Bravo")
        val repository = AppRepository(context, scope)
        repository.loaded()
        uninstall(tv = true, "com.example.alpha")
        announce(Intent.ACTION_PACKAGE_REMOVED, "com.example.alpha")
        assertEquals(listOf("Bravo"), repository.loaded { it.size == 1 }.map { it.label })
    }

    /** The list once it's read and matches [until]. */
    private fun AppRepository.loaded(until: (List<AppInfo>) -> Boolean = { true }): List<AppInfo> = runBlocking {
        withTimeout(5_000) { apps.first { it != null && until(it) }!! }
    }

    private fun install(tv: Boolean, packageName: String, label: String, activity: String = "Main") {
        val info = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                this.packageName = packageName
                name = "$packageName.$activity"
                applicationInfo = ApplicationInfo().apply { this.packageName = packageName }
            }
            nonLocalizedLabel = label
        }
        packages.addResolveInfoForIntent(launcherIntent(tv), info)
    }

    private fun uninstall(tv: Boolean, packageName: String) = packages.removeResolveInfosForIntent(launcherIntent(tv), packageName)

    private fun launcherIntent(tv: Boolean) =
        Intent(Intent.ACTION_MAIN).addCategory(if (tv) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)

    /** What Android tells every app when a package changes, delivered. */
    private fun announce(action: String, packageName: String) {
        context.sendBroadcast(Intent(action, Uri.fromParts("package", packageName, null)))
        shadowOf(Looper.getMainLooper()).idle()
    }
}
