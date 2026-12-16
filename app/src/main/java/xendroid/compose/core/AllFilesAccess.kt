package xendroid.compose.core

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Storage access helper for real-path library mode.
 *
 * The user grants file access and the library scans/boots from a real filesystem path
 * (no content:// uris, no /proc/self/fd open that breaks .zar).
 *
 * On API 30+ (R), this uses MANAGE_EXTERNAL_STORAGE via [Environment.isExternalStorageManager]
 * (re-checked on ON_START after returning from Settings). On API 29 (Q), this uses legacy
 * READ/WRITE_EXTERNAL_STORAGE runtime permissions with `requestLegacyExternalStorage="true"`.
 */
object AllFilesAccess {

    internal fun isSupportedForSdk(sdkInt: Int): Boolean = sdkInt >= Build.VERSION_CODES.Q

    internal fun usesLegacyStoragePermissions(sdkInt: Int): Boolean = sdkInt < Build.VERSION_CODES.R

    /** True on API 29+ (Q), where either runtime legacy storage or MANAGE_EXTERNAL_STORAGE exists. */
    val isSupported: Boolean
        get() = isSupportedForSdk(Build.VERSION.SDK_INT)

    /** True on API < 30, where runtime storage permissions are used instead of Settings. */
    val usesRuntimeStoragePermissions: Boolean
        get() = usesLegacyStoragePermissions(Build.VERSION.SDK_INT)

    val legacyPermissions = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )

    /** Whether this app currently holds real-path storage access. Always false below API 29. */
    fun isGranted(context: Context): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Environment.isExternalStorageManager()
        Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> legacyPermissions.all { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
        else -> false
    }

    /**
     * Launch the system settings screen to grant storage access for this app.
     * On API 30+, opens "All files access" (with global fallback). On API < 30, opens
     * App Info so Android 10 users can grant Storage permission if permanently denied.
     * Grant is observed by re-checking [isGranted] on ON_START.
     */
    fun requestAccess(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(appDetails) }
            return
        }
        // Per-app page (lands directly on our toggle). Constructed inline so lint can trace
        // the API-30 guard above through to the API-30 Settings constant.
        val appPage = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(appPage)
        } catch (e: ActivityNotFoundException) {
            // Some devices don't expose the per-app page; fall back to the global list.
            val globalPage = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                .apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            runCatching { context.startActivity(globalPage) }
        }
    }
}
