package xendroid.compose.ui.x360

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex

/*
 * The player's avatar, going from page to page as the console's did. On the home page it fades in at the right,
 * beside the next channel's tiles that peek in at the edge, waves, and runs off stage right as soon as it has. As it
 * runs off, it runs in from the left on the social page (out of sight), so a player who goes there at once finds it
 * already on its way; it stops where it stands there and lives its own life. This keeps what has already happened (so a page does not do it twice) and where the pages
 * have got to; the pictures themselves are the avatar view's (see AvatarRole).
 */

/**
 * What has happened on stage and where the pages are. The visit and the entrance are remembered beyond the dashboard
 * itself ([persist]; see [X360ExperienceStore.homeVisitDone]): a screen opened from it and closed again brings the
 * dashboard back as it was left, not to wave and run in once more.
 */
internal class X360StageState(private val persist: Boolean = true) {
    /** The channel the pages have come to rest on; -1 while they slide. */
    var settled by mutableIntStateOf(-1)

    /** The dashboard is up and its tiles have flown in: nothing else (the startup, the profile page) has the screen. */
    var ready by mutableStateOf(false)

    /** The visitor on the home page has come on. */
    var homeStarted by mutableStateOf(false)

    private var homeSpentNow by mutableStateOf(persist && X360ExperienceStore.homeVisitDone)

    /** The visitor on the home page has run off, or the player has left the page: it is not seen there again. */
    var homeSpent: Boolean
        get() = homeSpentNow
        set(value) {
            homeSpentNow = value
            if (persist) X360ExperienceStore.homeVisitDone = value
        }

    /** The visitor on the home page has begun to run off right: the social page's resident runs in from that moment. */
    var homeLeaving by mutableStateOf(false)

    private var socialEnteredNow by mutableStateOf(persist && X360ExperienceStore.socialEntranceDone)

    /** The resident of the social page has run in (or the player has been there), so it is simply there from then on. */
    var socialEntered: Boolean
        get() = socialEnteredNow
        set(value) {
            socialEnteredNow = value
            if (persist) X360ExperienceStore.socialEntranceDone = value
        }

    /** A new session on stage, for a player signing in: the visit on the home page and the entrance on the social page happen again. */
    fun reset() {
        homeStarted = false
        homeSpent = false
        homeLeaving = false
        socialEntered = false
    }

    /** The home page's visitor is on stage: the player is on the page, the screen is the dashboard's, and it has not been. */
    val homePresent: Boolean get() = ready && !homeSpent && settled == X360Channel.HOME.ordinal

    /**
     * The social page's resident is on stage: the player has come to the page or has been, or the visitor on the home
     * page has run off to the right, which is the way to the social page. It runs in then, out of sight, so a player
     * who goes there at once finds it already on its way (or standing in its place) and does not wait for it.
     */
    val socialPresent: Boolean get() = socialEntered || homeLeaving || (ready && settled == X360Channel.SOCIAL.ordinal)
}

/** The stage the pages share; where there is none (a page shown on its own) the figures are simply there. */
internal val LocalX360Stage = compositionLocalOf {
    X360StageState(persist = false).also {
        it.ready = true
        it.socialEntered = true
        it.homeSpent = true
    }
}

/**
 * The home page's visitor: the player's avatar standing at the right of the page, between the tiles and the next
 * channel's that peek in (see [X360Metrics.pagePitch]), with its feet a little above the foot of the tiles. Only an
 * avatar of the player's own comes here, not the plain figure. It sits in the page's layer, so it slides away with it.
 */
@Composable
internal fun BoxScope.X360HomeAvatar(m: X360Metrics) {
    // The page lies on its side in portrait, with no room beside the tiles.
    if (m.portrait) return
    val stage = LocalX360Stage.current
    if (stage.homeSpent) return
    val xuid = LocalX360PlayerXuid.current
    val context = LocalContext.current
    val revision = X360Custom.revision
    val has = remember(revision, xuid) { X360Custom.avatar(context, xuid) != null }
    if (!has) return
    LaunchedEffect(stage.homePresent) { if (stage.homePresent) stage.homeStarted = true }
    val feet = m.canvasY + m.px(HOME_FEET_Y)
    val head = feet - m.px(HOME_HEIGHT)
    val centre = m.canvasX + m.px(HOME_CENTRE_X)
    // Off stage right is the edge of the screen, which is the page's edge unless the screen is wider than the picture.
    val screenRight = m.canvasX * 2f + m.canvasW
    // In front of every tile, a selected one too (those are lifted above the rest): the visitor waves and runs past them.
    Box(Modifier.fillMaxSize().zIndex(3f)) {
        X360StandingAvatar(
            xuid, centre, head, feet, { 0f },
            cast = AvatarCast(AvatarRole.HOME, stage.homePresent, fadeMillis = HOME_FADE_MILLIS) { e ->
                when (e) {
                    AvatarEvent.LEAVING -> stage.homeLeaving = true
                    AvatarEvent.GONE -> stage.homeSpent = true
                    else -> Unit
                }
            },
            reachRight = screenRight - centre + m.px(160f),
        )
    }
}

/** How long the visitor takes to fade in: the length of the greeting's run-up, so the wave starts as it is all there. */
private const val HOME_FADE_MILLIS = 650

/** Where the visitor stands on the home page, in the 1280 by 720 picture: its feet, its height, and across. */
private const val HOME_FEET_Y = 632f
private const val HOME_HEIGHT = 330f
private const val HOME_CENTRE_X = 1156f
