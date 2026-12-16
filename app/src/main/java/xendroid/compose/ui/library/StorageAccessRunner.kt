package xendroid.compose.ui.library

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import xendroid.compose.core.AllFilesAccess

/**
 * Returns an action runner that ensures real-path storage access before executing [action].
 * On API 29, launches the runtime permission prompt and runs the pending action automatically
 * once granted; if permanently denied, opens App Info settings via [AllFilesAccess.requestAccess].
 * On API 30+, delegates directly to [AllFilesAccess.requestAccess].
 */
@Composable
internal fun rememberStorageAccessRunner(
    onPermissionResult: (Boolean) -> Unit = {},
): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        val granted = AllFilesAccess.isGranted(context)
        onPermissionResult(granted)
        val action = pendingAction
        pendingAction = null
        if (granted) {
            action?.invoke()
        } else {
            val activity = context.findActivity()
            val permanentlyDenied = activity != null && AllFilesAccess.legacyPermissions.none {
                ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
            }
            if (permanentlyDenied) {
                AllFilesAccess.requestAccess(context)
            }
        }
    }
    return { action ->
        when {
            AllFilesAccess.isGranted(context) -> action()
            AllFilesAccess.usesRuntimeStoragePermissions -> {
                pendingAction = action
                launcher.launch(AllFilesAccess.legacyPermissions)
            }
            else -> AllFilesAccess.requestAccess(context)
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
