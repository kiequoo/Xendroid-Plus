package xendroid.compose.ui.x360

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit

/**
 * Whether the Xbox 360 Experience is on (Settings → Interface): the library shown as the console's
 * 2012 dashboard. Off by default; kept with the app's other looks (interface mode, size) in
 * "ui_look", so the choice holds from one session to the next.
 */
object X360ExperienceStore {
    private const val PREFS = "ui_look"
    /** Whether the experience is on (left out of a backup of its customizations). */
    internal const val KEY = "x360_experience"
    private const val SOUNDS = "x360_sounds"
    private const val IN_GAME_GUIDE = "x360_ingame_guide"

    /** The startup sequence plays once per app start, and again each time the experience is turned on. */
    @Volatile
    var startupPending: Boolean = true

    /** The profile picker shows once per app start after the startup (before the notice), and again each time the experience is turned on. */
    @Volatile
    var profilePickPending: Boolean = true

    /** The sign-in notice shows once per app start after the startup (and the picker), and again each time the experience is turned on. */
    @Volatile
    var signInPending: Boolean = true

    /**
     * The visit on the home page has been played (or the player has been past it): it does not come again, however
     * often the dashboard is left (a settings screen, a game) and come back to, until a player signs in or the
     * experience is turned on again.
     */
    @Volatile
    var homeVisitDone: Boolean = false

    /** The social page's figure has run in: it is simply there from then on, until a player signs in again. */
    @Volatile
    var socialEntranceDone: Boolean = false

    fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY, false)
    fun setEnabled(context: Context, enabled: Boolean) {
        if (enabled) {
            startupPending = true; profilePickPending = true; signInPending = true
            homeVisitDone = false; socialEntranceDone = false
        }
        prefs(context).edit { putBoolean(KEY, enabled) }
        // Every screen takes the 2012 look with it (colours, words, corners, frames).
        xendroid.compose.ui.design.XdSkin.x360 = enabled
    }
    fun isKey(key: String?): Boolean = key == KEY

    /** The dashboard's sounds (on by default); they follow the media volume. */
    fun soundsEnabled(context: Context): Boolean = prefs(context).getBoolean(SOUNDS, true)
    fun setSoundsEnabled(context: Context, enabled: Boolean) = prefs(context).edit { putBoolean(SOUNDS, enabled) }
    fun isSoundsKey(key: String?): Boolean = key == SOUNDS

    /** The in-game menu drawn as the console's Guide (off by default: the side bar); it holds from one game to the next. */
    fun inGameGuide(context: Context): Boolean = prefs(context).getBoolean(IN_GAME_GUIDE, false)
    fun setInGameGuide(context: Context, on: Boolean) = prefs(context).edit { putBoolean(IN_GAME_GUIDE, on) }
}

/** The choice, followed as it changes (the side bar's switch, the dashboard's own tile). */
@Composable
fun rememberX360Experience(): Boolean {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(X360ExperienceStore.enabled(context)) }
    DisposableEffect(context) {
        val prefs = X360ExperienceStore.prefs(context)
        // Held here: SharedPreferences keeps only a weak reference to its listeners.
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            // A null key: the whole file was cleared.
            if (key == null || X360ExperienceStore.isKey(key)) enabled = X360ExperienceStore.enabled(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        enabled = X360ExperienceStore.enabled(context)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return enabled
}

/** Whether the dashboard's sounds play, followed as it changes. */
@Composable
fun rememberX360Sounds(): Boolean {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(X360ExperienceStore.soundsEnabled(context)) }
    DisposableEffect(context) {
        val prefs = X360ExperienceStore.prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || X360ExperienceStore.isSoundsKey(key)) enabled = X360ExperienceStore.soundsEnabled(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        enabled = X360ExperienceStore.soundsEnabled(context)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return enabled
}
