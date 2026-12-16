package xendroid.compose.ui.x360

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xendroid.compose.PadBack
import xendroid.compose.R
import xendroid.compose.core.AllFilesAccess
import xendroid.compose.data.Game
import xendroid.compose.gamepad.NavRepeat
import xendroid.compose.ui.compress.GameCompressViewModel
import xendroid.compose.ui.design.CGuide
import xendroid.compose.ui.design.LocalSwapConfirm
import xendroid.compose.ui.design.LocalXdToast
import xendroid.compose.ui.design.PadButton
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.padButtonOf
import xendroid.compose.ui.library.CoverArt
import xendroid.compose.ui.library.GameActionDialogs
import xendroid.compose.ui.library.GameLibraryViewModel
import xendroid.compose.ui.library.LibraryData
import xendroid.compose.ui.library.LibraryFilter
import xendroid.compose.ui.library.LibraryUiState
import xendroid.compose.ui.library.NoVulkanScreen
import xendroid.compose.ui.library.rememberGameActions
import xendroid.compose.ui.userdata.openUserData
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where the dashboard's tiles lead: the app's own screens, by route (see AppNavHost). */
class X360Links(
    /** A game's own screen, opened on its settings. */
    val onOpenGameSettings: (Game) -> Unit,
    val onOpenSettings: () -> Unit,
    val onOpenSettingsSection: (String) -> Unit,
    val onOpenProfiles: () -> Unit,
    val onOpenControls: () -> Unit,
    val onOpenDrivers: () -> Unit,
    val onOpenContent: () -> Unit,
    val onOpenInstallContent: () -> Unit,
    val onOpenGameFolders: () -> Unit,
    val onOpenDiagnostics: () -> Unit,
    val onOpenBenchmark: () -> Unit,
    val onOpenPhoneController: () -> Unit,
    val onOpenControllerTest: () -> Unit,
    val onOpenTouchEditor: () -> Unit,
    val onOpenUpdates: () -> Unit,
    val onOpenAbout: () -> Unit,
    val onInstallFromDisc: (String) -> Unit,
    /** Turns the experience off: the standard library takes its place. */
    val onExitExperience: () -> Unit,
)

/**
 * The Xbox 360 Experience: the library as the console's 2012 dashboard. Channels across the top
 * (LB/RB, the stick past a channel's edge, a swipe or a tap on a name), a grid of tiles under them
 * (the stick or the d-pad; A opens, X shows a game's sheet, Y pins it), and "my games & apps" to
 * drill into. Games come from the library's own view model and start through its own launch flow
 * (who plays, multi-XEX picks, content still on the disc), with the same dialogs.
 */
@Composable
fun X360Dashboard(viewModel: GameLibraryViewModel, compressVm: GameCompressViewModel, links: X360Links) {
    val context = LocalContext.current
    val toast = LocalXdToast.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (state == LibraryUiState.NoVulkan) {
        NoVulkanScreen(onQuit = { context.findActivity()?.finish() })
        return
    }
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val activity by viewModel.activity.collectAsStateWithLifecycle()
    val profilePlay by viewModel.profilePlay.collectAsStateWithLifecycle()
    val compat by viewModel.compat.collectAsStateWithLifecycle()
    val collections by viewModel.collections.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val coverRevision by viewModel.coverRevision.collectAsStateWithLifecycle()
    val gamertag by viewModel.activeProfile.collectAsStateWithLifecycle()
    val player by viewModel.activePlayer.collectAsStateWithLifecycle()
    // The player's picture as the profile screen saved it; its stamp changes with the file, so a new one replaces the old at once.
    val profilePicture: Any? = remember(player) {
        player?.takeIf { it.hasAvatar }?.let { p ->
            val file = xendroid.compose.core.ProfilePaths.tile64Path(p.xuid)
            coil.request.ImageRequest.Builder(context).data(file).memoryCacheKey("x360-gamerpic:${file.path}:${p.avatarStamp}").build()
        }
    }
    val actions = rememberGameActions(viewModel, compressVm, links.onInstallFromDisc)

    // Select + Start held together, as the guide's chord on pads without a guide button.
    val held = remember { HashSet<Int>() }

    // As the library does: a return to the app looks for games added meanwhile.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        var firstStart = true
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                if (firstStart) firstStart = false else viewModel.refresh()
            }
            // Who plays is read again each time the dashboard is back in front: the profile may
            // have been renamed or given a picture in its own screen meanwhile.
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshPlayer()
            // A button let go while the app was away is never seen let go: forget what was held, or
            // the next lone press would look like the second half of the chord.
            if (event == Lifecycle.Event.ON_PAUSE) held.clear()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val games = (state as? LibraryUiState.Loaded)?.games.orEmpty()
    // What was played and when is the library's; how long is the signed-in player's own (another profile's time on a
    // game is not theirs, and a game they have not played shows none).
    val ownActivity = remember(activity, profilePlay, player?.xuid) {
        val mine = player?.xuid?.uppercase()?.let { profilePlay[it] }.orEmpty()
        activity.mapValues { (title, a) -> a.copy(playedMs = mine[title] ?: 0L) }
    }
    val data = remember(games, favorites, ownActivity, compat, collections, sort) {
        LibraryData(games, favorites, ownActivity, compat, collections, sort)
    }
    val cachedArt = remember(coverRevision, games) { HashMap<String, CoverArt>() }
    val art: (Game) -> CoverArt = { g ->
        cachedArt.getOrPut(g.stableId) { CoverArt(viewModel.iconFileOrFallback(g), !viewModel.hasCustomCover(g)) }
    }

    var channel by rememberSaveable { mutableIntStateOf(X360Channel.HOME.ordinal) }
    var headerFocused by rememberSaveable { mutableStateOf(false) }
    val picks = remember { mutableStateMapOf<X360Channel, String>() }
    // The drilled-in view ("my games & apps"): its filter's key, and the search it shows if any.
    var view by rememberSaveable { mutableStateOf<String?>(null) }
    var viewQuery by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    // The Guide (the device's Back key, Select then Start, the Xbox / Home button, or the player in the corner).
    var guideOpen by remember { mutableStateOf(false) }
    // The Guide has begun to slide away: the legend along the foot can start coming back under it.
    var guideClosing by remember { mutableStateOf(false) }
    // The Start menu, the blade of the screens' own (Start, or its hint along the foot); it has begun to slide away when [startClosing].
    var startMenu by remember { mutableStateOf(false) }
    var startClosing by remember { mutableStateOf(false) }
    // The tile being customized (its own picture and name): X or a long press on an app's tile.
    var customizing by remember { mutableStateOf<X360TileSpec?>(null) }
    // The game whose page is open (X, or a long press, on a game): its hero, tiles and details.
    var gameMenu by remember { mutableStateOf<Game?>(null) }
    // The tile the game's page starts on.
    var gameMenuTile by remember { mutableIntStateOf(0) }
    // The game whose box art is being picked from what was found online.
    var artPicker by remember { mutableStateOf<Game?>(null) }
    // The art page has begun to slide away: the game's page under it can start bringing its legend back.
    var artClosing by remember { mutableStateOf(false) }
    // Box art being looked up for the whole library.
    var findingAll by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pagePos = remember { Animatable(channel.toFloat()) }
    val soundsOn = rememberX360Sounds()
    val sound = rememberX360SoundPlayer(soundsOn)
    // The startup sequence when the experience opens (once per app start, and when turned on).
    var booting by remember { mutableStateOf(X360ExperienceStore.startupPending) }
    // The dashboard is built late, behind something that hides it, not while something moves: built while the startup's
    // streaks crossed, it made them stutter. With no profile page to come, it is built once the startup has gone quiet
    // (its mark is in, and only a glow moves); with one, when a profile is chosen (the page's "signing in" runs meanwhile)
    // or the page is left. A startup left early builds it at once.
    var warm by remember { mutableStateOf(!X360ExperienceStore.startupPending) }
    // Then who plays, once per app start: the profiles stand in a row and one is signed in (the page the console
    // showed when it had started). The profiles are read as it comes; with none, it is left out.
    var picking by remember { mutableStateOf(X360ExperienceStore.profilePickPending) }
    var pickers by remember { mutableStateOf<List<GameLibraryViewModel.ActivePlayer>?>(null) }
    // The page that follows the startup holds its floor under the startup (and whole when it comes), so the dashboard is
    // not seen between the two. The page opened from the Guide later fades in over the dashboard, as it did.
    var afterStartup by remember { mutableStateOf(picking) }
    // Read while the startup plays, so the page has its profiles the moment the startup is over.
    LaunchedEffect(picking) {
        if (picking && pickers == null) {
            val list = viewModel.x360Players()
            if (list.isEmpty()) {
                X360ExperienceStore.profilePickPending = false
                picking = false
            } else pickers = list
        }
    }
    // The avatar this build once kept for everyone goes to the profile signed in when it is first seen.
    LaunchedEffect(player?.xuid) { player?.xuid?.let { X360Custom.adoptSharedAvatar(context, it) } }
    // Then the sign-in notice, once per app start: the player's name rising from the bottom edge.
    var signedIn by remember { mutableStateOf(false) }
    // The first sign-in of an app start also opens the dashboard with the launch sound.
    var launchSound by remember { mutableStateOf(false) }
    LaunchedEffect(booting, picking, gamertag) {
        if (!booting && !picking && gamertag != null && X360ExperienceStore.signInPending) {
            X360ExperienceStore.signInPending = false
            signedIn = true
            launchSound = true
        }
    }
    LaunchedEffect(launchSound) {
        if (!launchSound) return@LaunchedEffect
        // The sound loads while the startup plays; a start too quick for it tries again for a moment.
        repeat(15) {
            if (sound(X360Sound.LAUNCH)) return@LaunchedEffect
            delay(100)
        }
    }
    // The tiles fly in from the right, column after column, whenever the dashboard comes back.
    val entry = remember { Animatable(0f) }
    LaunchedEffect(booting, picking) {
        if (!booting && !picking) {
            // Nothing left to wait behind: built now if it is not yet, and the tiles fly in once it stands.
            if (!warm) { warm = true; withFrameNanos { }; withFrameNanos { } }
            entry.animateTo(1f, tween(X360_ENTRY_MS, easing = LinearEasing))
        }
    }

    val goTo: (Int) -> Unit = { target ->
        val t = target.coerceIn(0, X360Channel.entries.lastIndex)
        if (t != channel) sound(if (t > channel) X360Sound.CHANNEL_NEXT else X360Sound.CHANNEL_PREV)
        channel = t
        scope.launch { pagePos.animateTo(t.toFloat(), tween(X360_CHANNEL_MS, easing = X360Ease)) }
    }
    val runWithStorageAccess = xendroid.compose.ui.library.rememberStorageAccessRunner { granted ->
        if (granted) viewModel.refresh()
    }
    val pageActions = X360PageActions(
        play = { actions.play(it) },
        details = { gameMenuTile = 0; gameMenu = it },
        pin = { g ->
            val was = data.favorite(g)
            sound(if (was) X360Sound.UNPIN else X360Sound.PIN)
            actions.toggleFavorite(g)
            toast.show(context.getString(if (was) R.string.x360_unpinned else R.string.x360_pinned, g.name))
        },
        openView = { filter, q -> viewQuery = q; view = filter.key },
        search = {
            headerFocused = false
            picks[X360Channel.SEARCH] = SEARCH_BOX
            goTo(X360Channel.SEARCH.ordinal)
            editing = true
        },
        addGames = {
            if (!AllFilesAccess.isSupported) links.onOpenGameFolders()
            else runWithStorageAccess { links.onOpenGameFolders() }
        },
        retry = { viewModel.refresh() },
        userData = { openUserData(context) },
        soundsOn = soundsOn,
        toggleSounds = { X360ExperienceStore.setSoundsEnabled(context, !soundsOn) },
        turnOff = { context.findActivity()?.finish() },
        signInOrOut = { pickers = null; afterStartup = false; picking = true },
        links = links,
    )
    val pages = x360Pages(data, state, art, gamertag?.ifBlank { null }, query, pageActions)
    // News: the library's games arriving (the first scan finding them, or games added since).
    var gamesKnown by remember { mutableStateOf(games.size) }
    LaunchedEffect(games.size, booting) {
        if (!booting && games.size > gamesKnown) sound(X360Sound.NOTIFY)
        gamesKnown = games.size
    }
    val profileName = gamertag?.ifBlank { null } ?: stringResource(R.string.x360_player)
    val profileLine = x360ProfileLine(context.resources, data)
    // What the sign-in page writes under each name: the library's games, and the time that profile has played (counted
    // over the same titles as the header's line, so the signed-in profile's reads the same in both places).
    val pickerLines = remember(pickers, profilePlay, activity, games.size) {
        pickers.orEmpty().associate { p ->
            val own = profilePlay[p.xuid.uppercase()].orEmpty()
            p.xuid.uppercase() to x360ProfileLine(context.resources, games.size, activity.keys.sumOf { own[it] ?: 0L })
        }
    }
    val tabLabels = X360Channel.entries.map { stringResource(it.label) }
    // Home also leaves the pages the Guide may be up over (a game's page, a games list).
    val goHome: () -> Unit = { gameMenu = null; view = null; viewQuery = ""; headerFocused = false; goTo(X360Channel.HOME.ordinal) }
    val findAllArt: () -> Unit = {
        if (!findingAll) {
            findingAll = true
            toast.show(context.getString(R.string.x360_boxart_all_start))
            scope.launch {
                val sweep = viewModel.findAllBoxArt(games)
                findingAll = false
                // Nothing looked for (every game has a cover of yours, or none has an id) is said
                // as that, not as "0 of 0 found".
                toast.show(
                    when {
                        sweep.looked == 0 && sweep.hadOne == 0 && sweep.noId > 0 -> context.getString(R.string.x360_boxart_all_noid)
                        sweep.looked == 0 -> context.getString(R.string.x360_boxart_all_have)
                        sweep.found == 0 -> context.getString(R.string.x360_boxart_all_none, sweep.looked)
                        else -> context.getString(R.string.x360_boxart_all_done, sweep.found, sweep.looked)
                    },
                )
            }
        }
    }
    val guideTabs = x360GuideTabs(
        data = data,
        soundsOn = soundsOn,
        actions = pageActions,
        home = goHome,
        findAllArt = findAllArt,
    )
    fun openGuide() {
        if (guideOpen || startMenu || booting || picking || editing || artPicker != null) return
        sound(X360Sound.OPEN)
        guideOpen = true
    }
    fun openStartMenu() {
        if (startMenu || guideOpen || booting || picking || editing || artPicker != null || customizing != null || gameMenu != null) return
        sound(X360Sound.SELECT)
        startMenu = true
    }
    // The Guide opened over Settings (or another screen the tiles open) sends what only the dashboard can do, once it is up.
    val ask = X360GuideRequest.ask
    LaunchedEffect(ask, booting, picking) {
        if (ask != null && !booting && !picking) {
            delay(160)
            X360GuideRequest.ask = null
            when (ask) {
                is X360GuideAsk.Play -> games.firstOrNull { it.stableId == ask.stableId }?.let { actions.play(it) }
                is X360GuideAsk.OpenView -> { viewQuery = ask.query; view = ask.filterKey }
                X360GuideAsk.SignInOrOut -> pageActions.signInOrOut()
                X360GuideAsk.FindAllArt -> findAllArt()
                X360GuideAsk.Home -> goHome()
            }
        }
    }
    ConsoleImmersive()
    ConsoleVolumeButtons()
    // Back opens the Guide, as it opens a game's menu. B, which is what goes back here, takes the way it always did:
    // to home (from another channel, or from the channel names); on home the app's own "press again to leave" stays.
    DashboardBack(
        enabled = view == null && !editing && !booting && !picking && !guideOpen,
        guideFree = customizing == null && gameMenu == null && artPicker == null,
        bHasWay = headerFocused || channel != X360Channel.HOME.ordinal,
        onGuide = { openGuide() },
        onHome = {
            sound(X360Sound.BACK)
            headerFocused = false
            goTo(X360Channel.HOME.ordinal)
        },
    )

    // Counts the buttons pressed while the startup plays; any of them skips it.
    var skipSignal by remember { mutableIntStateOf(0) }

    // Where the pages have come to rest and whether the dashboard has the screen: what the avatar's comings and goings
    // (on the home page, then the social page) wait for.
    val stage = remember { X360StageState() }
    // Gone from the dashboard in the middle of the visit (a screen opened over it): the visit counts as made.
    DisposableEffect(stage) { onDispose { if (stage.homeStarted) stage.homeSpent = true } }
    // The floor that stays over the dashboard from the moment another profile is chosen until the dashboard has been
    // made ready for it (at home, with the new player's name), so the old page is not seen between the two.
    var covering by remember { mutableStateOf(false) }
    val cover = remember { Animatable(0f) }
    LaunchedEffect(pagePos) {
        snapshotFlow { pagePos.value }.collect { v ->
            val r = v.roundToInt()
            stage.settled = if (abs(v - r) < 0.002f) r else -1
        }
    }
    LaunchedEffect(booting, picking, view) {
        if (!booting && !picking && view == null) snapshotFlow { entry.value >= 1f }.collect { stage.ready = it }
        else stage.ready = false
    }
    // The visitor on the home page is not seen there again once the player has gone on to another channel, whether or
    // not it had come on yet: a player who goes straight to the social page finds the avatar running in there, and it
    // must not turn up on the home page afterwards to wave and run off again.
    LaunchedEffect(stage.settled) {
        if (stage.settled != -1 && stage.settled != X360Channel.HOME.ordinal) stage.homeSpent = true
    }

    CompositionLocalProvider(LocalX360Sound provides sound, LocalX360PlayerXuid provides player?.xuid, LocalX360Stage provides stage) {
        Box(Modifier.fillMaxSize().onPreviewKeyEvent { e ->
            val code = e.nativeKeyEvent.keyCode
            if (booting) {
                // Any button skips the startup (Back has its own way, the volume keys stay the system's).
                if (code == AndroidKeyEvent.KEYCODE_BACK || code == AndroidKeyEvent.KEYCODE_VOLUME_UP ||
                    code == AndroidKeyEvent.KEYCODE_VOLUME_DOWN || code == AndroidKeyEvent.KEYCODE_VOLUME_MUTE ||
                    code == AndroidKeyEvent.KEYCODE_POWER) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) skipSignal++
                return@onPreviewKeyEvent true
            }
            when (code) {
                AndroidKeyEvent.KEYCODE_BUTTON_SELECT, AndroidKeyEvent.KEYCODE_BUTTON_START -> {
                    if (e.type == KeyEventType.KeyDown) {
                        held += code
                        if (AndroidKeyEvent.KEYCODE_BUTTON_SELECT in held && AndroidKeyEvent.KEYCODE_BUTTON_START in held &&
                            e.nativeKeyEvent.repeatCount == 0) {
                            if (guideOpen) { sound(X360Sound.CLOSE); guideOpen = false } else openGuide()
                            return@onPreviewKeyEvent true
                        }
                    } else if (e.type == KeyEventType.KeyUp) held -= code
                    // Whichever of the two goes down first is taken here, never left for Android: it
                    // turns a gamepad button nobody handled into a confirm press, which launched the
                    // game under the cursor when Start came before Select. A dialog or the search
                    // keyboard keeps its own use of Start.
                    val free = !(editing || customizing != null || gameMenu != null || artPicker != null)
                    // Start, pressed alone, opens the Start menu, as it does on the screens the tiles open.
                    if (free && code == AndroidKeyEvent.KEYCODE_BUTTON_START && e.type == KeyEventType.KeyDown &&
                        e.nativeKeyEvent.repeatCount == 0 && !guideOpen && !startMenu) openStartMenu()
                    free
                }
                AndroidKeyEvent.KEYCODE_BUTTON_MODE -> {
                    if (!guideOpen && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) { openGuide(); true } else false
                }
                else -> false
            }
        }) {
            X360Background()
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
                val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
                AnimatedContent(
                    targetState = view,
                    transitionSpec = {
                        // Drilling in zooms through the tile; coming back settles the dashboard behind it.
                        if (targetState != null) {
                            (fadeIn(tween(240)) + scaleIn(tween(360, easing = X360Ease), initialScale = 1.06f)) togetherWith
                                (fadeOut(tween(180)) + scaleOut(tween(360, easing = X360Ease), targetScale = 0.94f))
                        } else {
                            (fadeIn(tween(240)) + scaleIn(tween(360, easing = X360Ease), initialScale = 0.94f)) togetherWith
                                (fadeOut(tween(180)) + scaleOut(tween(360, easing = X360Ease), targetScale = 1.06f))
                        }
                    },
                    label = "x360-view",
                ) { shown ->
                    if (shown == null) {
                        if (warm) X360Channels(
                            m = m,
                            pages = pages,
                            tabLabels = tabLabels,
                            channel = channel,
                            headerFocused = headerFocused,
                            picks = picks,
                            pagePos = pagePos,
                            entry = entry,
                            profileName = profileName,
                            profileLine = profileLine,
                            profilePicture = profilePicture,
                            paused = editing || booting || picking || guideOpen || startMenu || customizing != null || gameMenu != null || artPicker != null,
                            legendHidden = { (guideOpen && !guideClosing) || (startMenu && !startClosing) },
                            onChannel = goTo,
                            onHeaderFocused = { headerFocused = it },
                            onProfile = { openGuide() },
                            onCustomize = { spec ->
                                if (spec.look is X360Look.Action) { sound(X360Sound.OPEN); customizing = spec }
                            },
                        )
                    } else {
                        X360GamesView(
                            m = m,
                            data = data,
                            art = art,
                            filter = LibraryFilter.parse(shown),
                            query = viewQuery,
                            profileName = profileName,
                            profileLine = profileLine,
                            onFilter = { view = it.key },
                            onPlay = pageActions.play,
                            onDetails = pageActions.details,
                            onPin = pageActions.pin,
                            onBack = { sound(X360Sound.CLOSE); view = null; viewQuery = "" },
                            paused = guideOpen || startMenu,
                            onOpenGuide = { openGuide() },
                        )
                    }
                }
            }
            if (editing) X360Keyboard(query, { typed ->
                sound(X360Sound.KEY)
                query = typed
            }, onClose = {
                sound(X360Sound.CLOSE)
                editing = false
            })
            gameMenu?.let { g ->
                X360GameDetail(
                    game = g,
                    art = art(g),
                    pinned = data.favorite(g),
                    played = data.played(g),
                    paused = artPicker != null || guideOpen || startMenu,
                    legendHidden = (artPicker != null && !artClosing) || (guideOpen && !guideClosing),
                    onOpenGuide = { openGuide() },
                    startTile = gameMenuTile,
                    onPlay = { actions.play(g) },
                    onPin = { pageActions.pin(g) },
                    onSettings = { links.onOpenGameSettings(g) },
                    onArt = { artPicker = g },
                    onDismiss = { gameMenu = null },
                )
            }
            // The Guide, over the pages (the dashboard, a games list, a game's page); the art page opens from a game's page and is not
            // up with it.
            if (guideOpen) BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
                val m = remember(maxWidth, maxHeight) { X360Metrics.of(maxWidth, maxHeight) }
                X360Guide(
                    m, profileName, profileLine, guideTabs,
                    onClosing = { guideClosing = true },
                    onClose = { guideOpen = false; guideClosing = false },
                    profilePicture = profilePicture,
                )
            }
            // The Start menu's blade, over the pages (a window of its own, with its own shade).
            if (startMenu) CGuide(onDismiss = { startMenu = false; startClosing = false }, library = false, onClosing = { startClosing = true })
            artPicker?.let { g ->
                X360GameArt(
                    game = g,
                    art = art(g),
                    boxArt = remember(g.identityKey, coverRevision) {
                        if (viewModel.hasCustomCover(g)) viewModel.iconFileOrFallback(g) else null
                    },
                    useBoxArt = { viewModel.useBoxArt(g, it) },
                    onBoxArtFile = { actions.pickCover(g) },
                    onClearBoxArt = { actions.ownIcon(g) },
                    // The game's page is still up under it, with the new picture behind it.
                    onClosing = { artClosing = true },
                    onDismiss = { artPicker = null; artClosing = false },
                )
            }
            customizing?.let { spec ->
                X360TileSheet(spec, onDismiss = { sound(X360Sound.CLOSE); customizing = null }, onOpenGuide = { openGuide() })
            }
            if (actions.preparing) {
                CircularProgressIndicator(Modifier.align(Alignment.BottomEnd).padding(28.dp).size(30.dp), color = X360Colors.green, strokeWidth = 3.dp)
            }
            if (booting && picking) X360PickerBackdrop()
            if (booting) X360Startup(soundsOn = soundsOn, skipSignal = skipSignal, onQuiet = { if (!picking) warm = true }, onDone = {
                X360ExperienceStore.startupPending = false
                booting = false
            })
            if (covering) Box(Modifier.fillMaxSize().graphicsLayer { alpha = cover.value }) { X360PickerBackdrop() }
            if (picking && !booting) X360ProfilePicker(
                players = pickers,
                profileLines = pickerLines,
                holdFloor = afterStartup,
                activeXuid = player?.xuid,
                // Chosen (its "signing in" is on the page now) or left: the dashboard is built behind the page.
                onLeave = { warm = true },
                onChoose = { xuid ->
                    if (!xuid.equals(player?.xuid, ignoreCase = true)) {
                        // A different player starts at home, as a new session does, with the avatar's visit there and
                        // its entrance on the social page to come; and all of it behind the floor, which is whole
                        // before the page fades.
                        covering = true
                        stage.reset()
                        channel = X360Channel.HOME.ordinal
                        scope.launch {
                            cover.snapTo(1f)
                            pagePos.snapTo(X360Channel.HOME.ordinal.toFloat())
                        }
                    }
                },
                onSignIn = { xuid ->
                    scope.launch {
                        val changed = !xuid.equals(player?.xuid, ignoreCase = true)
                        if (changed) {
                            runCatching { viewModel.playAs(xuid, false) }
                                .onFailure { android.util.Log.w("X360Dashboard", "Signing the profile in failed", it) }
                        }
                        X360ExperienceStore.profilePickPending = false
                        picking = false
                        afterStartup = false
                        // At the start the notice follows by itself; signing in later has its own.
                        if (changed && !X360ExperienceStore.signInPending) signedIn = true
                        if (covering) {
                            // The dashboard is ready for the new player: the floor lifts, and home is there under it.
                            delay(120)
                            cover.animateTo(0f, tween(350))
                            covering = false
                        }
                    }
                },
                onBack = {
                    X360ExperienceStore.profilePickPending = false
                    picking = false
                    afterStartup = false
                },
            )
            if (signedIn) X360SignIn(profileName, onDone = { signedIn = false })
        }
    }
    GameActionDialogs(actions)
}

/** The channels: names and the player on top, the tiles of each channel side by side under them. */
@Composable
private fun X360Channels(
    m: X360Metrics,
    pages: List<X360Page>,
    tabLabels: List<String>,
    channel: Int,
    headerFocused: Boolean,
    picks: MutableMap<X360Channel, String>,
    pagePos: Animatable<Float, AnimationVector1D>,
    entry: Animatable<Float, AnimationVector1D>,
    profileName: String,
    profileLine: String,
    profilePicture: Any?,
    /** The search keyboard or the startup has the keys; the channels take them back after. */
    paused: Boolean,
    /** The Guide is up (and not yet sliding away): it has its own button hints, so the legend along the foot steps aside. */
    legendHidden: () -> Boolean,
    onChannel: (Int) -> Unit,
    onHeaderFocused: (Boolean) -> Unit,
    onProfile: () -> Unit,
    /** X or a long press on a tile without details: its own picture and name. */
    onCustomize: (X360TileSpec) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // The pages sit a little less than a screen apart, so the next one's first column peeks in at the edge.
    val pitchPx = with(density) { m.pagePitch().toPx() }
    // The search page does not peek in at the left of home: it goes the whole width of the screen.
    val screenPx = with(density) { (m.canvasX * 2f + m.canvasW).toPx() }
    // The edges of the tiles' area, which the page next to the one in view is drawn back from, so its column at the edge stays put.
    val areaLeftPx = with(density) { (m.canvasX + m.margin).toPx() }
    val areaRightPx = with(density) { (m.canvasX + m.canvasW - m.margin).toPx() }
    val parallaxPx = with(density) { m.px(24f).toPx() }
    val entryPx = with(density) { m.px(260f).toPx() }
    // A finger dragging the channels sideways, in pages.
    val drag = remember { mutableFloatStateOf(0f) }
    val position = remember { derivedStateOf { pagePos.value + drag.floatValue } }
    val visible by remember(pages.size) {
        derivedStateOf { val p = position.value; pages.indices.filter { abs(it - p) < 1.1f } }
    }
    val focus = remember { FocusRequester() }
    val repeat = remember { NavRepeat() }
    val sound = LocalX360Sound.current

    fun focusKey(page: X360Page): String? =
        picks[page.channel]?.takeIf { k -> page.tiles.any { it.key == k } } ?: page.tiles.firstOrNull()?.key

    val current = pages.getOrNull(channel)
    val currentSpec = current?.let { page -> focusKey(page)?.let { k -> page.tiles.firstOrNull { it.key == k } } }

    // In quarter steps, so channels laid on different grids can be moved between.
    fun cells(page: X360Page) = page.tiles.map { m.cell(it.cell).normalized() }
    // Home's bigger grid.
    val wideM = remember(m) { m.wide() }

    fun move(dir: X360Dir) {
        val page = current ?: return
        if (headerFocused) {
            when (dir) {
                X360Dir.LEFT -> if (channel > 0) onChannel(channel - 1) else sound(X360Sound.EDGE)
                X360Dir.RIGHT -> if (channel < pages.lastIndex) onChannel(channel + 1) else sound(X360Sound.EDGE)
                X360Dir.DOWN -> { sound(X360Sound.MOVE); onHeaderFocused(false) }
                X360Dir.UP -> sound(X360Sound.EDGE)
            }
            return
        }
        val cs = cells(page)
        val from = page.tiles.indexOfFirst { it.key == focusKey(page) }
        if (from < 0) return
        val next = X360Grid.move(cs, from, dir)
        if (next != null) {
            sound(X360Sound.MOVE)
            picks[page.channel] = page.tiles[next].key
            return
        }
        when (dir) {
            X360Dir.UP -> { sound(X360Sound.HEADER); onHeaderFocused(true) }
            X360Dir.LEFT, X360Dir.RIGHT -> {
                // Past the edge the stick carries on into the next channel, at the same height.
                val target = channel + if (dir == X360Dir.RIGHT) 1 else -1
                val nextPage = pages.getOrNull(target)
                if (nextPage == null) {
                    sound(X360Sound.EDGE)
                    return
                }
                val c = cs[from]
                X360Grid.enter(cells(nextPage), dir, 2 * c.row + c.h)?.let { picks[nextPage.channel] = nextPage.tiles[it].key }
                onChannel(target)
            }
            X360Dir.DOWN -> sound(X360Sound.EDGE)
        }
    }

    // A: from the channel names, down into the tiles; on a tile, open it.
    fun select() {
        if (headerFocused) {
            sound(X360Sound.MOVE)
            onHeaderFocused(false)
        } else currentSpec?.let { sound(it.sound); it.onActivate() }
    }

    // X: a game's details; on a tile without any, its own picture and name.
    fun details() {
        val spec = currentSpec ?: return
        val d = spec.onDetails
        if (d != null) { sound(X360Sound.OPEN); d() } else onCustomize(spec)
    }

    fun onKey(e: KeyEvent): Boolean {
        if (paused) return false
        val code = e.nativeKeyEvent.keyCode
        val dir = when (code) {
            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> X360Dir.LEFT
            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> X360Dir.RIGHT
            AndroidKeyEvent.KEYCODE_DPAD_UP -> X360Dir.UP
            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> X360Dir.DOWN
            else -> null
        }
        if (dir != null) {
            if (e.type == KeyEventType.KeyUp) repeat.release()
            else if (e.type == KeyEventType.KeyDown && repeat.press(dir.ordinal + 1, SystemClock.uptimeMillis())) move(dir)
            return true
        }
        // A arrives as DPAD_CENTER (MainActivity turns the pad's confirm button into it).
        if (code == AndroidKeyEvent.KEYCODE_DPAD_CENTER || code == AndroidKeyEvent.KEYCODE_ENTER || code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) select()
            return true
        }
        return when (padButtonOf(e)) {
            PadButton.LB -> { if (channel > 0) onChannel(channel - 1) else sound(X360Sound.EDGE); true }
            PadButton.RB -> { if (channel < pages.lastIndex) onChannel(channel + 1) else sound(X360Sound.EDGE); true }
            PadButton.X -> if (currentSpec != null) { details(); true } else false
            PadButton.Y -> currentSpec?.onPin?.let { it(); true } ?: false
            else -> false
        }
    }

    fun settle() {
        val moved = drag.floatValue
        val target = when {
            moved > 0.16f -> channel + 1
            moved < -0.16f -> channel - 1
            else -> channel
        }.coerceIn(0, pages.lastIndex)
        scope.launch {
            pagePos.snapTo(pagePos.value + moved)
            drag.floatValue = 0f
            if (target != channel) onChannel(target)
            else pagePos.animateTo(channel.toFloat(), tween(X360_CHANNEL_MS, easing = X360Ease))
        }
    }

    fun tap(index: Int, page: X360Page, spec: X360TileSpec) {
        onHeaderFocused(false)
        if (index != channel) {
            // A tile of the next channel peeking in: go there, selecting it.
            picks[page.channel] = spec.key
            onChannel(index)
            return
        }
        val already = focusKey(page) == spec.key
        picks[page.channel] = spec.key
        if (!spec.selectFirst || already) {
            sound(spec.sound)
            spec.onActivate()
        } else sound(X360Sound.MOVE)
    }

    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .onPreviewKeyEvent { onKey(it) }
            .focusable()
            .pointerInput(pages.size, pitchPx, channel) {
                detectHorizontalDragGestures(onDragEnd = { settle() }, onDragCancel = { settle() }) { change, amount ->
                    change.consume()
                    val p = pagePos.value
                    drag.floatValue = (drag.floatValue - amount / pitchPx).coerceIn(-0.35f - p, pages.lastIndex + 0.35f - p)
                }
            },
    ) {
        for (i in visible) {
            val page = pages[i]
            val selected = focusKey(page)
            key(page.channel) {
                // Above the tab labels (a selected tile that grows is not crossed by their text), under the legend.
                // Home's is over the next one's, so its visitor passes in front of the tiles that peek in as it leaves.
                val layer = if (page.channel == X360Channel.HOME) 1.5f else 1f
                Box(Modifier.fillMaxSize().zIndex(layer).graphicsLayer {
                    val delta = i - position.value
                    translationX = x360PageShift(delta, pitchPx, screenPx, page.channel == X360Channel.SEARCH)
                    // The pages beside this one lie further back: smaller and dim, growing as they slide in.
                    val far = x360PageScale(delta)
                    scaleX = far
                    scaleY = far
                    transformOrigin = TransformOrigin((if (delta > 0f) areaLeftPx else areaRightPx) / size.width, 0.5f)
                }) {
                    val pm = if (page.wide) wideM else m
                    for (spec in page.tiles) {
                        val cell = pm.cell(spec.cell)
                        // The column it stands in, whole or part of one.
                        val column = cell.col.toFloat() / cell.sx
                        key(spec.key) {
                            X360TileView(
                                spec = spec,
                                m = pm,
                                focused = i == channel && !headerFocused && spec.key == selected,
                                onTap = { tap(i, page, spec) },
                                onLongPress = {
                                    picks[page.channel] = spec.key
                                    spec.onDetails?.invoke() ?: onCustomize(spec)
                                },
                                modifier = Modifier
                                    .offset(pm.left(cell), pm.top(cell))
                                    .graphicsLayer {
                                        // Columns trail a little while a channel slides, and fly in at first.
                                        val delta = i - position.value
                                        val t = ((entry.value * X360_ENTRY_MS - column * X360_ENTRY_STAGGER_MS) / X360_ENTRY_TILE_MS).coerceIn(0f, 1f)
                                        val arrived = X360Ease.transform(t)
                                        translationX = x360ColumnTrail(delta) * column * parallaxPx + (1f - arrived) * entryPx
                                        alpha = arrived * x360PageBrightness(delta)
                                    },
                            )
                        }
                    }
                    // The player's avatar visits the home page, at the right beside the tiles that peek in.
                    if (page.channel == X360Channel.HOME) X360HomeAvatar(m)
                }
            }
        }
        X360Tabs(
            m, tabLabels, channel,
            onTab = { onHeaderFocused(false); onChannel(it) },
            modifier = Modifier.offset(m.canvasX + m.margin, m.canvasY + m.tabTop).width(m.canvasW - m.margin * 2),
        )
        X360Profile(
            m, profileName, profileLine, onClick = onProfile, picture = profilePicture,
            modifier = Modifier.align(Alignment.TopEnd).padding(end = m.canvasX + m.margin, top = m.canvasY + m.profileTop),
        )
        // The pad's buttons along the foot, under the grid: A select, X details, and Back for the Guide. Each works as a tap
        // too. B (back, with "press again to leave" on home) and Start (the Start menu) are left off the bar to keep it
        // uncluttered; their keys still work, handled above.
        val swap = LocalSwapConfirm.current
        val onSelect: () -> Unit = { select() }
        val onDetails: () -> Unit = { details() }
        // The Guide shows its own hints over this one, so this fades out while it is up (and takes no taps), and fades back as the
        // Guide slides away. The state is read in a flow and in the draw step, so none of it recomposes the channels.
        val hiddenNow by rememberUpdatedState(legendHidden)
        val legendFade = remember { Animatable(1f) }
        LaunchedEffect(Unit) {
            snapshotFlow { hiddenNow() }.collect { hide ->
                scope.launch { legendFade.animateTo(if (hide) 0f else 1f, if (hide) tween(140) else tween(180, easing = X360Ease)) }
            }
        }
        val live: (() -> Unit) -> (() -> Unit) = { act -> { if (!hiddenNow()) act() } }
        val isCustomAction = !headerFocused && currentSpec?.onDetails == null && currentSpec?.look is X360Look.Action
        X360Legend(
            m,
            listOf(
                Triple(if (swap) "B" else "A", stringResource(R.string.x360_select), live(onSelect)),
                Triple("X", stringResource(if (isCustomAction) R.string.x360_tile_edit else R.string.x360_details), live(onDetails)),
                Triple("Back", stringResource(R.string.x360_legend_guide), live(onProfile)),
            ),
            modifier = Modifier.zIndex(2f).graphicsLayer {
                val f = legendFade.value
                alpha = f
                translationY = (1f - f) * 8.dp.toPx()
            }
                .offset(m.canvasX + m.margin, m.canvasY + m.canvasH - m.px(56f)),
        )
    }
    LaunchedEffect(paused) { if (!paused) runCatching { focus.requestFocus() } }
}

/** The volume buttons change the media volume while the dashboard is up, where its sounds play. */
@Composable
private fun ConsoleVolumeButtons() {
    val view = LocalView.current
    DisposableEffect(view) {
        val activity = view.context.findActivity()
        val before = activity?.volumeControlStream ?: AudioManager.USE_DEFAULT_STREAM_TYPE
        activity?.volumeControlStream = AudioManager.STREAM_MUSIC
        onDispose { activity?.volumeControlStream = before }
    }
}

/**
 * A console has no phone status bar: the system bars hide while the dashboard is on screen
 * (a swipe from the edge shows them for a moment) and come back with any other screen.
 */
@Composable
private fun ConsoleImmersive() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * The dashboard's Back. The device's Back (its own key, or the back gesture) opens the Guide, as it opens a game's menu; B, which
 * [PadBack] marks as a button turned into Back, goes [onHome] where it has somewhere to go, and otherwise passes on to the
 * next Back (home, where the app asks to press again before it leaves).
 */
@Composable
private fun DashboardBack(enabled: Boolean, guideFree: Boolean, bHasWay: Boolean, onGuide: () -> Unit, onHome: () -> Unit) {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher ?: return
    // This Back is added to the dispatcher with no lifecycle owner, so it stays until the dashboard leaves the composition: that
    // is after the screen opening over it has slid in. Until then a B for that screen went home on the dashboard behind it, and
    // only the next B reached the screen. The dashboard takes Back only while it is the one on top.
    val owner = LocalLifecycleOwner.current
    var onTop by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ -> onTop = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val active = enabled && onTop
    val guideFreeNow by rememberUpdatedState(guideFree)
    val bHasWayNow by rememberUpdatedState(bHasWay)
    val onGuideNow by rememberUpdatedState(onGuide)
    val onHomeNow by rememberUpdatedState(onHome)
    val enabledNow by rememberUpdatedState(active)
    val callback = remember {
        object : OnBackPressedCallback(active) {
            override fun handleOnBackPressed() {
                val fromB = PadBack.fromButton
                when {
                    fromB && bHasWayNow -> onHomeNow()
                    !fromB && guideFreeNow -> onGuideNow()
                    else -> {
                        // Nothing here for this Back: the next one takes it.
                        isEnabled = false
                        dispatcher.onBackPressed()
                        isEnabled = enabledNow
                    }
                }
            }
        }
    }
    SideEffect { callback.isEnabled = active }
    DisposableEffect(dispatcher) {
        dispatcher.addCallback(callback)
        onDispose { callback.remove() }
    }
}
