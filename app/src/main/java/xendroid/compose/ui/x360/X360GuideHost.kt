package xendroid.compose.ui.x360

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xendroid.compose.R
import xendroid.compose.ui.library.GameLibraryViewModel
import xendroid.compose.ui.library.LibraryData
import xendroid.compose.ui.library.LibraryUiState

/**
 * The Xbox Guide up over a screen that is not the dashboard (Settings, controls, diagnostics and the rest the tiles open): the
 * same Guide, in place. Its lines that lead to another screen go there; the ones that only the dashboard can do (a game to
 * start, "my games & apps", who plays, the box art search, home) take the player back to it and ask it, by [X360GuideRequest].
 */
@Composable
internal fun X360GuideHost(
    library: GameLibraryViewModel,
    gamertag: String?,
    picture: Any?,
    links: X360Links,
    /** Back to the dashboard (the library's entry); the Guide has closed by then. */
    toDashboard: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val state by library.state.collectAsStateWithLifecycle()
    val favorites by library.favorites.collectAsStateWithLifecycle()
    val activity by library.activity.collectAsStateWithLifecycle()
    val profilePlay by library.profilePlay.collectAsStateWithLifecycle()
    val compat by library.compat.collectAsStateWithLifecycle()
    val collections by library.collections.collectAsStateWithLifecycle()
    val sort by library.sort.collectAsStateWithLifecycle()
    val player by library.activePlayer.collectAsStateWithLifecycle()
    val games = (state as? LibraryUiState.Loaded)?.games.orEmpty()
    // As the dashboard counts it: what was played and when is the library's, how long is the signed-in player's own.
    val ownActivity = remember(activity, profilePlay, player?.xuid) {
        val mine = player?.xuid?.uppercase()?.let { profilePlay[it] }.orEmpty()
        activity.mapValues { (title, a) -> a.copy(playedMs = mine[title] ?: 0L) }
    }
    val data = remember(games, favorites, ownActivity, compat, collections, sort) {
        LibraryData(games, favorites, ownActivity, compat, collections, sort)
    }
    val soundsOn = rememberX360Sounds()
    // The screens' own player (ProvideSettingsMove): the opening sound the dashboard plays as its Guide opens.
    val sound = LocalX360Sound.current
    LaunchedEffect(Unit) { sound(X360Sound.OPEN) }
    val ask: (X360GuideAsk) -> Unit = { X360GuideRequest.ask = it; toDashboard() }
    val actions = X360PageActions(
        play = { ask(X360GuideAsk.Play(it.stableId)) },
        details = {},
        pin = {},
        openView = { filter, query -> ask(X360GuideAsk.OpenView(filter.key, query)) },
        search = {},
        addGames = {},
        retry = {},
        userData = {},
        soundsOn = soundsOn,
        toggleSounds = {},
        turnOff = { context.findActivity()?.finish() },
        signInOrOut = { ask(X360GuideAsk.SignInOrOut) },
        links = links,
    )
    val tabs = x360GuideTabs(
        data = data,
        soundsOn = soundsOn,
        actions = actions,
        home = { ask(X360GuideAsk.Home) },
        findAllArt = { ask(X360GuideAsk.FindAllArt) },
    )
    val profileName = gamertag?.ifBlank { null } ?: stringResource(R.string.x360_player)
    val profileLine = x360ProfileLine(context.resources, data)
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
        val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
        X360Guide(m, profileName, profileLine, tabs, onClose = onClose, profilePicture = picture)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Select is bound to nothing in the Xbox 360 Experience. A Select no screen takes reaches the app as a Back press from the pad (Android's
 * fallback for it), which a screen would take for going back (Settings went back to its list of sections) or the Guide for its key.
 * The navigation host sets [selectIsNothing] while the experience is on; [xendroid.compose.MainActivity] then drops that Back.
 */
internal object X360PadKeys {
    @Volatile
    var selectIsNothing: Boolean = false
}
