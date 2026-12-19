package app.lumen.core.apps

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import java.net.URISyntaxException

/**
 * Opens [item] where the user left off, through the intent its app published. A web link is kept
 * inside the app rather than handed to a browser. If the app gave no intent, or it no longer
 * resolves, the app opens at its start screen instead. Returns false when neither works.
 */
fun openUpNext(context: Context, item: UpNextItem, options: Bundle? = null): Boolean =
    openProgram(context, item.packageName, item.intentUri, options)

private fun openProgram(context: Context, packageName: String, intentUri: String?, options: Bundle?): Boolean {
    val deepLink = intentUri?.let { uri ->
        try {
            Intent.parseUri(uri, Intent.URI_INTENT_SCHEME).apply {
                // An app's row only opens that app: never another app, nor Atrium itself.
                if (component?.packageName != packageName) component = null
                selector = null
                setPackage(packageName)
                flags = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION).inv()
            }
        } catch (e: URISyntaxException) {
            Log.w(TAG, "Bad intent URI from $packageName")
            null
        }
    }
    fun launch(intent: Intent): Boolean {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options)
            return true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Unable to open program in $packageName")
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to open program in $packageName")
        }
        return false
    }
    // Avoid two package-manager round trips on the UI thread when the link works.
    if (deepLink != null) {
        if (launch(deepLink)) return true
        // An update can replace the published component. Retry the same content URI
        // through the provider's current handler before falling back to its home screen.
        val data = deepLink.data
        if (data != null && (deepLink.component != null || deepLink.action != Intent.ACTION_VIEW)) {
            if (launch(Intent(Intent.ACTION_VIEW, data).setPackage(packageName))) return true
        }
    }
    val pm = context.packageManager
    val fallback = pm.getLeanbackLaunchIntentForPackage(packageName) ?: pm.getLaunchIntentForPackage(packageName)
    return fallback != null && launch(fallback)
}

private const val TAG = "UpNext"
