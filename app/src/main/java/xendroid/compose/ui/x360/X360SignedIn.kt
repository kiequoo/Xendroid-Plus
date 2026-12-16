package xendroid.compose.ui.x360

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xendroid.compose.core.ContentPaths
import xendroid.compose.core.EmulatorRuntime
import xendroid.compose.data.ProfileSlots
import xendroid.compose.settings.ConfigStore

/** A profile's id and gamertag. */
internal data class X360SignedIn(val xuid: String, val gamertag: String)

/**
 * Who is signed in as P1 now (the profile the console starts games as), read from the settings and the profile list;
 * null when nobody is, or the profiles cannot be read. For the screens that have no library view model to ask.
 */
internal suspend fun x360SignedIn(context: Context): X360SignedIn? = withContext(Dispatchers.IO) {
    runCatching {
        EmulatorRuntime.ensureLoaded()
        val handle = ConfigStore(context.applicationContext).openLiveSnapshot()
        val xuid = try {
            ProfileSlots.normalize(List(ProfileSlots.COUNT) { slot -> handle.getString(ProfileSlots.SECTION, ProfileSlots.key(slot)) })[0]
        } finally { handle.closeDiscard() }
        EmulatorRuntime.emulator
            ?.list_profiles(ContentPaths.contentRoot().absolutePath)
            ?.toList().orEmpty()
            .firstOrNull { it.xuid.equals(xuid, ignoreCase = true) }
            ?.let { X360SignedIn(it.xuid, it.gamertag.orEmpty()) }
    }.onFailure { Log.w("X360SignedIn", "Reading who is signed in failed", it) }.getOrNull()
}
