package xendroid.compose.ui

import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xendroid.compose.R
import xendroid.compose.core.EmuProcessLink
import xendroid.compose.core.MultiplayerDesyncGuard
import xendroid.compose.core.StagedP2pInviteStore
import xendroid.compose.core.SystemLink
import xendroid.compose.ui.design.NoteTone
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.XdButton
import xendroid.compose.ui.design.XdButtonKind
import xendroid.compose.ui.design.XdKv
import xendroid.compose.ui.design.XdNote
import xendroid.compose.ui.design.XdSheet
import xendroid.compose.ui.design.XdText
import xendroid.compose.ui.design.InputMode
import xendroid.compose.ui.design.InputModePref
import xendroid.compose.ui.design.InputModeStore
import xendroid.compose.ui.design.ProvideXdNavigation
import xendroid.compose.ui.design.XdArea
import xendroid.compose.ui.design.XdNavigator
import xendroid.compose.ui.design.XdShortcut
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import xendroid.compose.AppContainer
import xendroid.compose.data.GameFormat
import xendroid.compose.gamepad.GamepadController
import xendroid.compose.gamepad.GamepadEditorScreen
import xendroid.compose.settings.GameSettingsViewModel
import xendroid.compose.settings.SettingsViewModel
import xendroid.compose.ui.compress.GameCompressViewModel
import xendroid.compose.ui.content.ContentManagerViewModel
import xendroid.compose.ui.content.ContentScreen
import xendroid.compose.ui.content.InstallContentViewModel
import xendroid.compose.ui.content.InstallContentScreen
import xendroid.compose.ui.library.GameLibraryScreen
import xendroid.compose.ui.library.GameLibraryViewModel
import xendroid.compose.ui.settings.PerGameSettingsScreen
import xendroid.compose.ui.settings.SettingsScreen
import xendroid.compose.ui.about.AboutScreen
import xendroid.compose.ui.keymap.KeymapScreen
import xendroid.compose.ui.keymap.KeymapViewModel
import xendroid.compose.ui.profile.ProfileManagerViewModel
import xendroid.compose.ui.profile.ProfilesScreen
import xendroid.compose.patches.GamePatchesViewModel
import xendroid.compose.ui.patches.GamePatchesScreen
import xendroid.compose.ui.saves.SaveManagerViewModel
import xendroid.compose.ui.saves.SaveManagerScreen
import xendroid.compose.ui.diagnostics.DiagnosticsScreen
import xendroid.compose.ui.companion.PhoneControllerScreen
import xendroid.compose.ui.companion.PhoneControllerViewModel

object Routes {
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val KEYMAP = "keymap"
    const val ABOUT = "about"
    const val PROFILES = "profiles"
    const val USERDATA = "userdata"   // action, not a destination (see GameLibraryScreen)
    const val GAMEPAD_EDITOR = "gamepad_editor"
    // "$PER_GAME_SETTINGS/{titleId}?name={name}&format={format}&uri={uri}"
    const val PER_GAME_SETTINGS = "per_game_settings"
    // "$GAME_PATCHES/{titleId}?name={name}"
    const val GAME_PATCHES = "game_patches"
    // "$CONTENT_MANAGER/{titleId}?name={name}"
    const val CONTENT_MANAGER = "content_manager"
    const val INSTALL_CONTENT = "install_content"
    /** Lote 5: the Content area, "$CONTENT?section={section}" (every game's content). */
    const val CONTENT = "content"
    const val SAVES = "saves"
    const val DIAGNOSTICS = "diagnostics"
    const val PHONE_CONTROLLER = "phone_controller"
    const val CONTROLLER_TEST = "controller_test"
    // "$BENCHMARK?title={title}": compare runs, of that game first
    const val BENCHMARK = "benchmark"
    // "$GAME?key={key}&section={section}": the game sheet, by the game's launch path
    const val GAME = "game"
    /** Batch 1: the drivers area (installed, downloads, sources, Turnip flags). */
    const val DRIVERS = "drivers"
    /** The Controls area (lote 3): its tools are the routes above. */
    const val CONTROLS = "controls"
    /** Top-level Multiplayer Hub (Xbox Live Netplay, zero-relay P2P, lobbies, LAN & NAT diagnostics). */
    const val MULTIPLAYER = "multiplayer"
    /** Lote 6: app updates (channel, version, the offered update and its steps). */
    const val UPDATES = "updates"
    /** Game folders screen reachable from Settings and the controller Start menu (#133). */
    const val GAME_FOLDERS = "game_folders"
}

/** The game sheet's route for [game], opened at [section] (null: the overview). */
fun gameRoute(game: xendroid.compose.data.Game, section: String? = null): String =
    "${Routes.GAME}?key=${Uri.encode(game.stableId)}" + (section?.let { "&section=${Uri.encode(it)}" } ?: "")

private fun NavBackStackEntry.backOnce(nav: NavController): () -> Unit = {
    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) nav.popBackStack()
}

@Composable
fun AppNavHost(
    container: AppContainer,
    pendingJoin: SystemLink.JoinInvite? = null,
    onPendingJoinConsumed: () -> Unit = {},
) {
    val nav = rememberNavController()
    val context = LocalContext.current
    val mode = xendroid.compose.ui.design.LocalInputMode.current
    // Collections is the library's own area: the library entry stays, its filter changes.
    var collectionsArea by rememberSaveable { mutableStateOf(false) }
    // One-shot requests the library consumes: a counter kept its value, so every return to the
    // library started the filter over and (after About) reopened the setup assistant.
    var areaReset by remember { mutableStateOf(false) }
    var gamertag by remember { mutableStateOf<String?>(null) }
    // The active player's picture, for the Start menu of the screens past the dashboard.
    var gamerpic by remember { mutableStateOf<Any?>(null) }
    // The Xbox Guide is up over the screen the player is on (Settings, controls...): Back, past the dashboard.
    var guideHost by remember { mutableStateOf(false) }
    // About asks for the setup assistant again: the library opens it once.
    var assistantRequested by remember { mutableStateOf(false) }
    // The Xbox 360 Experience switch (the side bar, the Start menu) follows the choice as it changes.
    val x360On = rememberUpdatedState(xendroid.compose.ui.x360.rememberX360Experience())
    val navigator = remember(nav, mode) {
        object : XdNavigator {
            /** A top-level area: one entry above the library, never a stack of them. */
            private fun top(route: String) {
                val currentBase = nav.currentDestination?.route?.substringBefore('?')
                if (currentBase == route.substringBefore('?')) return
                nav.navigate(route) {
                    popUpTo(Routes.LIBRARY) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }
            override fun area(area: XdArea) = when (area) {
                XdArea.GAMES, XdArea.COLLECTIONS -> {
                    collectionsArea = area == XdArea.COLLECTIONS
                    areaReset = true
                    nav.popBackStack(Routes.LIBRARY, inclusive = false)
                    Unit
                }
                XdArea.CONTENT -> top(Routes.CONTENT)
                XdArea.PROFILES -> top(Routes.PROFILES)
                XdArea.CONTROLS -> top(Routes.CONTROLS)
                XdArea.MULTIPLAYER -> top(Routes.MULTIPLAYER)
                XdArea.DRIVERS -> top(Routes.DRIVERS)
                XdArea.SETTINGS -> top(Routes.SETTINGS)
            }
            override fun shortcut(shortcut: XdShortcut) = when (shortcut) {
                XdShortcut.FOLDERS -> top(Routes.GAME_FOLDERS)
                XdShortcut.DIAGNOSTICS -> top("${Routes.DIAGNOSTICS}?title=")
                XdShortcut.COMPARE -> top(Routes.BENCHMARK)
                XdShortcut.ABOUT -> top(Routes.ABOUT)
            }
            override val gamertag: String? get() = gamertag
            override val gamerpic: Any? get() = gamerpic
            override fun toggleInputMode() = InputModeStore.write(context,
                if (mode == InputMode.CONTROLLER) InputModePref.TOUCH else InputModePref.CONTROLLER)
            override val x360Available: Boolean get() = true
            override val x360: Boolean get() = x360On.value
            override fun openXboxGuide() {
                if (x360On.value) guideHost = true
            }
            override fun setX360(on: Boolean, open: Boolean) {
                xendroid.compose.ui.x360.X360ExperienceStore.setEnabled(context, on)
                // The dashboard stands in for the library: back there, it starts at once.
                if (open) { collectionsArea = false; nav.popBackStack(Routes.LIBRARY, inclusive = false) }
            }
        }
    }
    // The screens the dashboard's tiles open have the move sound of settings; the dashboard its own.
    val screen = nav.currentBackStackEntryAsState().value?.destination?.route
    var swapConfirm by remember { mutableStateOf(xendroid.compose.gamepad.MenuButtonPrefs.swapConfirm(context)) }
    DisposableEffect(context) {
        val prefs = xendroid.compose.gamepad.MenuButtonPrefs.prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == xendroid.compose.gamepad.MenuButtonPrefs.KEY_SWAP) {
                swapConfirm = xendroid.compose.gamepad.MenuButtonPrefs.swapConfirm(context)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        swapConfirm = xendroid.compose.gamepad.MenuButtonPrefs.swapConfirm(context)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    ProvideXdNavigation(navigator, swapConfirm) {
    xendroid.compose.ui.x360.ProvideSettingsMove(screen, active = x360On.value && screen != null && screen != Routes.LIBRARY) {
    // Round 2: back from a session, what it suggests changing (when there is something).
    xendroid.compose.ui.advice.SessionAdviceHost { titleId, path ->
        val games = runCatching { container.repository.cachedGames() }.getOrDefault(emptyList())
        val game = games.firstOrNull { titleId != null && it.titleId.equals(titleId, ignoreCase = true) } ?: games.firstOrNull { it.launchUri == path }
        game?.titleId to game?.name
    }
    NavHost(navController = nav, startDestination = Routes.LIBRARY) {
        composable(Routes.LIBRARY) { libraryEntry ->
            val vm: GameLibraryViewModel =
                viewModel(factory = container.libraryViewModelFactory())
            val compressVm: GameCompressViewModel =
                viewModel(factory = container.gameCompressViewModelFactory())
            // Guard against duplicate navigation: the library entry drops below RESUMED after the
            // first navigate, so a racy second navigate from the same event is a no-op.
            val navigateOnce: (String) -> Unit = { route ->
                if (libraryEntry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    nav.navigate(route)
                }
            }
            val profile by vm.activeProfile.collectAsStateWithLifecycle()
            LaunchedEffect(profile) { gamertag = profile }
            val player by vm.activePlayer.collectAsStateWithLifecycle()
            // As the dashboard reads it: the picture the profile screen saved; its stamp changes with the file, so a new one replaces the old.
            LaunchedEffect(player) {
                gamerpic = player?.takeIf { it.hasAvatar }?.let { p ->
                    val file = xendroid.compose.core.ProfilePaths.tile64Path(p.xuid)
                    coil.request.ImageRequest.Builder(context).data(file).memoryCacheKey("x360-gamerpic:${file.path}:${p.avatarStamp}").build()
                }
            }
            // The first-run assistant creates the first profile through it.
            val profiles: ProfileManagerViewModel = viewModel(factory = container.profileManagerViewModelFactory())
            // The Xbox 360 Experience (the side bar's switch) stands in for the library once the setup
            // assistant has run; the assistant itself (first run, or asked again from About) stays the
            // library's, and the dashboard comes back when it closes.
            val x360 = xendroid.compose.ui.x360.rememberX360Experience()
            var firstRunDone by remember { mutableStateOf(xendroid.compose.ui.library.FirstRunStore.done(context)) }
            var assistantInLibrary by rememberSaveable { mutableStateOf(false) }
            val dashboard = x360 && firstRunDone && !assistantInLibrary && !assistantRequested
            // The rail's "Games" asks the library to start its filter over; the dashboard has none.
            if (dashboard) LaunchedEffect(areaReset) { if (areaReset) areaReset = false }
            androidx.compose.animation.Crossfade(dashboard, label = "x360-experience") { showDashboard ->
                if (showDashboard) {
                    xendroid.compose.ui.x360.X360Dashboard(
                        viewModel = vm,
                        compressVm = compressVm,
                        links = xendroid.compose.ui.x360.X360Links(
                            onOpenGameSettings = { game -> navigateOnce(gameRoute(game, xendroid.compose.ui.game.GameSections.SETTINGS)) },
                            onOpenSettings = { navigateOnce(Routes.SETTINGS) },
                            onOpenSettingsSection = { section -> navigateOnce("${Routes.SETTINGS}/${Uri.encode(section)}") },
                            onOpenProfiles = { navigateOnce(Routes.PROFILES) },
                            onOpenControls = { navigateOnce(Routes.CONTROLS) },
                            onOpenDrivers = { navigateOnce(Routes.DRIVERS) },
                            onOpenContent = { navigateOnce(Routes.CONTENT) },
                            onOpenInstallContent = { navigateOnce("${Routes.CONTENT}?section=${xendroid.compose.ui.content.ContentSections.INSTALL}") },
                            onOpenGameFolders = { navigateOnce(Routes.GAME_FOLDERS) },
                            onOpenDiagnostics = { navigateOnce("${Routes.DIAGNOSTICS}?title=") },
                            onOpenBenchmark = { navigateOnce(Routes.BENCHMARK) },
                            onOpenPhoneController = { navigateOnce(Routes.PHONE_CONTROLLER) },
                            onOpenControllerTest = { navigateOnce(Routes.CONTROLLER_TEST) },
                            onOpenTouchEditor = { navigateOnce(Routes.GAMEPAD_EDITOR) },
                            onOpenUpdates = { navigateOnce(Routes.UPDATES) },
                            onOpenAbout = { navigateOnce(Routes.ABOUT) },
                            onInstallFromDisc = { path -> navigateOnce("${Routes.INSTALL_CONTENT}?src=" + Uri.encode(path)) },
                            onExitExperience = { xendroid.compose.ui.x360.X360ExperienceStore.setEnabled(context, false) },
                        ),
                    )
                } else GameLibraryScreen(
                    viewModel = vm,
                    compressVm = compressVm,
                    onOpenGame = { game, section -> navigateOnce(gameRoute(game, section)) },
                    gameSettings = { titleId -> viewModel(key = "panel-settings-$titleId", factory = container.gameSettingsViewModelFactory(titleId)) },
                    collectionsArea = collectionsArea,
                    areaReset = areaReset,
                    onAreaHandled = { areaReset = false },
                    onOpenSettings = { navigateOnce(Routes.SETTINGS) },
                    onOpenKeymap = { navigateOnce(Routes.KEYMAP) },
                    onOpenAbout = { navigateOnce(Routes.ABOUT) },
                    onOpenProfiles = { navigateOnce(Routes.PROFILES) },
                    onOpenTouchControls = { navigateOnce(Routes.GAMEPAD_EDITOR) },
                    onOpenPerGameSettings = { titleId, name, format, launchUri ->
                        navigateOnce(
                            "${Routes.PER_GAME_SETTINGS}/$titleId" +
                                "?name=${Uri.encode(name)}" +
                                "&format=${format.name}" +
                                "&uri=${Uri.encode(launchUri)}"
                        )
                    },
                    onOpenGamePatches = { titleId, name ->
                        navigateOnce("${Routes.GAME_PATCHES}/$titleId?name=${Uri.encode(name)}")
                    },
                    onOpenContentManager = { titleId, name ->
                        navigateOnce("${Routes.CONTENT_MANAGER}/$titleId?name=${Uri.encode(name)}")
                    },
                    onOpenSaves = { titleId, name ->
                        navigateOnce("${Routes.SAVES}/$titleId?name=${Uri.encode(name)}")
                    },
                    onOpenDiagnostics = { titleId ->
                        navigateOnce("${Routes.DIAGNOSTICS}?title=${titleId.orEmpty()}")
                    },
                    onOpenInstallContent = { navigateOnce("${Routes.CONTENT}?section=${xendroid.compose.ui.content.ContentSections.INSTALL}") },
                    onInstallFromDisc = { path ->
                        navigateOnce("${Routes.INSTALL_CONTENT}?src=" + Uri.encode(path))
                    },
                    onOpenPhoneController = { navigateOnce(Routes.PHONE_CONTROLLER) },
                    onOpenControllerTest = { navigateOnce(Routes.CONTROLLER_TEST) },
                    onOpenBenchmark = { navigateOnce(Routes.BENCHMARK) },
                    onOpenUpdates = { navigateOnce(Routes.UPDATES) },
                    onCreateProfile = { tag ->
                        val locale = java.util.Locale.getDefault().let { xendroid.compose.ui.library.FirstRun.guestLocale(it.language, it.country) }
                        profiles.create(tag, locale.languageValue?.toIntOrNull() ?: 1, locale.countryValue?.toIntOrNull() ?: 103, null, activate = true)
                    },
                    assistantRequested = assistantRequested,
                    onAssistantHandled = {
                        assistantRequested = false
                        if (x360) assistantInLibrary = true
                    },
                    onAssistantClosed = {
                        firstRunDone = true
                        assistantInLibrary = false
                    },
                )
            }
        }
        composable(
            "${Routes.GAME}?key={key}&section={section}",
            arguments = listOf(
                navArgument("key") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("section") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            val libraryEntry = remember(entry) { nav.getBackStackEntry(Routes.LIBRARY) }
            val library: GameLibraryViewModel = viewModel(libraryEntry, factory = container.libraryViewModelFactory())
            val compressVm: GameCompressViewModel = viewModel(libraryEntry, factory = container.gameCompressViewModelFactory())
            val state by library.state.collectAsStateWithLifecycle()
            val key = entry.arguments?.getString("key")?.let { Uri.decode(it) }
            val game = (state as? xendroid.compose.ui.library.LibraryUiState.Loaded)?.games?.firstOrNull { it.stableId == key }
            val back = entry.backOnce(nav)
            if (game == null) {
                // The list is still loading (process restored) or the game left it: back to the library.
                LaunchedEffect(state) { if (state !is xendroid.compose.ui.library.LibraryUiState.Loading) back() }
                return@composable
            }
            var titleId by remember(game.stableId) { mutableStateOf(game.titleId?.uppercase()?.takeIf { it.matches(Regex("[0-9A-F]{8}")) && it != "00000000" }) }
            LaunchedEffect(game.stableId) { if (titleId == null) titleId = library.resolveTitleId(game) }
            val id = titleId
            val settings: GameSettingsViewModel? = id?.let { viewModel(key = "game-settings-$it", factory = container.gameSettingsViewModelFactory(it)) }
            val patches: GamePatchesViewModel? = id?.let { viewModel(key = "game-patches-$it", factory = container.gamePatchesViewModelFactory(it)) }
            val global: SettingsViewModel = viewModel(key = "global-settings", factory = container.settingsViewModelFactory())
            val go: (String) -> Unit = { route -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) nav.navigate(route) }
            xendroid.compose.ui.game.GameScreen(
                game = game, library = library, compressVm = compressVm, settings = settings, global = global, patches = patches,
                initialSection = entry.arguments?.getString("section"),
                links = xendroid.compose.ui.game.GameScreenLinks(
                    onBack = back,
                    onPatches = { id?.let { go("${Routes.GAME_PATCHES}/$it?name=${Uri.encode(game.name)}") } },
                    onContent = { id?.let { go("${Routes.CONTENT_MANAGER}/$it?name=${Uri.encode(game.name)}") } },
                    onSaves = { id?.let { go("${Routes.SAVES}/$it?name=${Uri.encode(game.name)}") } },
                    onDiagnostics = { go("${Routes.DIAGNOSTICS}?title=${id.orEmpty()}") },
                    onCompare = { go("${Routes.BENCHMARK}?title=${id.orEmpty()}") },
                    onDrivers = { go(Routes.DRIVERS) },
                    onInstallFromDisc = { path -> go("${Routes.INSTALL_CONTENT}?src=" + Uri.encode(path)) },
                    onOpenLobbies = {
                        go("${Routes.MULTIPLAYER}?tab=${xendroid.compose.ui.multiplayer.MultiplayerSections.LOBBIES}&titleId=${id.orEmpty()}")
                    },
                ),
            )
        }
        composable("${Routes.BENCHMARK}?title={title}", arguments = listOf(
            navArgument("title") { nullable = true; defaultValue = null },
        )) { entry ->
            val games = libraryGames(nav, entry, container)
            xendroid.compose.ui.benchmark.BenchmarkScreen(onBack = entry.backOnce(nav),
                titleId = entry.arguments?.getString("title")?.takeIf { it.isNotEmpty() },
                links = xendroid.compose.ui.benchmark.BenchmarkLinks(gameName = { games.byTitle[it]?.name }))
        }
        composable(Routes.CONTROLLER_TEST) { entry ->
            val vm: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory())
            val go: (String) -> Unit = { route -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) nav.navigate(route) }
            xendroid.compose.ui.controllertest.ControllerTestScreen(
                onBack = entry.backOnce(nav),
                global = vm,
                onKeymap = { go(Routes.KEYMAP) },
            )
        }
        composable(Routes.PHONE_CONTROLLER) { entry ->
            val vm: PhoneControllerViewModel = viewModel()
            PhoneControllerScreen(vm = vm, onBack = entry.backOnce(nav))
        }
        composable(Routes.SETTINGS) { entry -> SettingsDestination(nav, entry, container, initialSection = null) }
        // Settings opened at one section ("settings/app:ui"): the Xbox 360 dashboard's tiles.
        composable(
            "${Routes.SETTINGS}/{section}",
            arguments = listOf(navArgument("section") { type = NavType.StringType }),
        ) { entry -> SettingsDestination(nav, entry, container, initialSection = entry.arguments?.getString("section")) }
        composable(Routes.DRIVERS) { entry ->
            val vm: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory())
            val games = libraryGames(nav, entry, container)
            val go: (String) -> Unit = { route -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) nav.navigate(route) }
            xendroid.compose.ui.drivers.DriversScreen(
                global = vm, onBack = entry.backOnce(nav),
                onGameSettings = { title -> games.byTitle[title]?.let { go(gameRoute(it, xendroid.compose.ui.game.GameSections.SETTINGS)) } },
                gameName = { games.byTitle[it]?.name },
                gameArt = { title -> games.byTitle[title]?.let { games.art(it) } },
            )
        }
        composable(Routes.CONTROLS) { entry ->
            val vm: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory())
            val keymap: KeymapViewModel = viewModel(factory = container.keymapViewModelFactory())
            val go: (String) -> Unit = { route -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) nav.navigate(route) }
            xendroid.compose.ui.controls.ControlsScreen(vm, keymap, onBack = entry.backOnce(nav), links = xendroid.compose.ui.controls.ControlsLinks(
                onKeymap = { go(Routes.KEYMAP) },
                onEditor = { go(Routes.GAMEPAD_EDITOR) },
                onTest = { go(Routes.CONTROLLER_TEST) },
                onPhone = { go(Routes.PHONE_CONTROLLER) },
            ))
        }
        composable(Routes.KEYMAP) { entry ->
            val vm: KeymapViewModel =
                viewModel(factory = container.keymapViewModelFactory())
            KeymapScreen(vm = vm, onBack = entry.backOnce(nav))
        }
        composable(Routes.ABOUT) { entry ->
            val go: (String) -> Unit = { route -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) nav.navigate(route) }
            AboutScreen(onBack = entry.backOnce(nav), onUpdates = { go(Routes.UPDATES) }, onDiagnostics = { go("${Routes.DIAGNOSTICS}?title=") },
                onSetup = {
                    assistantRequested = true
                    nav.popBackStack(Routes.LIBRARY, inclusive = false)
                })
        }
        composable(Routes.UPDATES) { entry ->
            xendroid.compose.updater.UpdateScreen(onBack = entry.backOnce(nav))
        }
        composable(Routes.GAME_FOLDERS) { entry ->
            val libraryEntry = remember(entry) { nav.getBackStackEntry(Routes.LIBRARY) }
            val library: GameLibraryViewModel = viewModel(libraryEntry, factory = container.libraryViewModelFactory())
            xendroid.compose.ui.library.ManagedGameFoldersScreen(viewModel = library, onBack = entry.backOnce(nav))
        }
        composable(Routes.PROFILES) { entry ->
            val vm: ProfileManagerViewModel =
                viewModel(factory = container.profileManagerViewModelFactory())
            val games = libraryGames(nav, entry, container)
            val go: (String) -> Unit = { route -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) nav.navigate(route) }
            ProfilesScreen(vm = vm, onBack = entry.backOnce(nav), links = xendroid.compose.ui.profile.ProfilesLinks(
                onSaves = { title -> go("${Routes.SAVES}/$title?name=${Uri.encode(games.byTitle[title]?.name.orEmpty())}") },
                gameName = { games.byTitle[it]?.name },
                gameArt = { title -> games.byTitle[title]?.let { games.art(it) } },
            ))
        }
        composable(Routes.GAMEPAD_EDITOR) { entry ->
            val ctx = LocalContext.current
            val controller = remember { GamepadController(ctx.applicationContext) }
            GamepadEditorScreen(controller = controller, onDone = entry.backOnce(nav))
        }
        composable(
            route = "${Routes.PER_GAME_SETTINGS}/{titleId}?name={name}&format={format}&uri={uri}",
            arguments = listOf(
                navArgument("titleId") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("format") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("uri") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { backStackEntry ->
            val titleId = backStackEntry.arguments?.getString("titleId") ?: return@composable
            val gameName = backStackEntry.arguments?.getString("name") ?: ""
            val vm: GameSettingsViewModel =
                viewModel(factory = container.gameSettingsViewModelFactory(titleId))
            PerGameSettingsScreen(
                vm = vm,
                gameName = gameName,
                onBack = backStackEntry.backOnce(nav),
            )
        }
        composable(
            route = "${Routes.GAME_PATCHES}/{titleId}?name={name}",
            arguments = listOf(
                navArgument("titleId") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { backStackEntry ->
            val titleId = backStackEntry.arguments?.getString("titleId") ?: return@composable
            val gameName = backStackEntry.arguments?.getString("name") ?: ""
            val vm: GamePatchesViewModel =
                viewModel(factory = container.gamePatchesViewModelFactory(titleId))
            GamePatchesScreen(vm = vm, gameName = gameName, onBack = backStackEntry.backOnce(nav))
        }
        composable(
            route = "${Routes.CONTENT_MANAGER}/{titleId}?name={name}",
            arguments = listOf(
                navArgument("titleId") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { backStackEntry ->
            val titleId = backStackEntry.arguments?.getString("titleId") ?: return@composable
            val gameName = backStackEntry.arguments?.getString("name") ?: ""
            val vm: ContentManagerViewModel =
                viewModel(factory = container.gameContentManagerViewModelFactory(titleId))
            val games = libraryGames(nav, backStackEntry, container)
            ContentScreen(vm = vm, onBack = backStackEntry.backOnce(nav), titleId = titleId.uppercase(), gameName = gameName,
                art = games.byTitle[titleId.uppercase()]?.let { games.art(it) },
                links = xendroid.compose.ui.content.ContentLinks(gameName = { games.byTitle[it]?.name }))
        }
        composable("${Routes.CONTENT}?section={section}", arguments = listOf(
            navArgument("section") { nullable = true; defaultValue = null },
        )) { entry ->
            val vm: ContentManagerViewModel = viewModel(factory = container.gameContentManagerViewModelFactory(null))
            val installer: InstallContentViewModel = viewModel(factory = container.installContentViewModelFactory())
            val games = libraryGames(nav, entry, container)
            val go: (String) -> Unit = { route -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) nav.navigate(route) }
            ContentScreen(vm = vm, onBack = entry.backOnce(nav), installer = installer,
                links = xendroid.compose.ui.content.ContentLinks(
                    gameName = { games.byTitle[it]?.name },
                    gameArt = { title -> games.byTitle[title]?.let { games.art(it) } },
                    onOpenGame = { title, name -> go("${Routes.CONTENT_MANAGER}/$title?name=${Uri.encode(name)}") },
                ),
                initialSection = entry.arguments?.getString("section")?.takeIf { it.isNotEmpty() })
        }
        composable(
            "${Routes.INSTALL_CONTENT}?src={src}",
            arguments = listOf(navArgument("src") { nullable = true; defaultValue = null }),
        ) { entry ->
            val vm: InstallContentViewModel =
                viewModel(factory = container.installContentViewModelFactory())
            InstallContentScreen(
                vm = vm,
                onBack = entry.backOnce(nav),
                sourcePath = entry.arguments?.getString("src")?.let { Uri.decode(it) },
            )
        }
        composable("${Routes.SAVES}/{titleId}?name={name}", arguments = listOf(
            navArgument("titleId") { type = NavType.StringType },
            navArgument("name") { nullable = true; defaultValue = null },
        )) { entry ->
            val titleId = entry.arguments?.getString("titleId") ?: return@composable
            val vm: SaveManagerViewModel = viewModel(factory = container.saveManagerViewModelFactory(titleId))
            val games = libraryGames(nav, entry, container)
            SaveManagerScreen(vm, entry.arguments?.getString("name").orEmpty(), entry.backOnce(nav),
                art = games.byTitle[titleId.uppercase()]?.let { games.art(it) })
        }
        composable("${Routes.DIAGNOSTICS}?title={title}", arguments = listOf(
            navArgument("title") { nullable = true; defaultValue = null },
        )) { entry ->
            val games = libraryGames(nav, entry, container)
            DiagnosticsScreen(entry.arguments?.getString("title")?.takeIf { it.isNotEmpty() }, entry.backOnce(nav),
                links = xendroid.compose.ui.diagnostics.DiagnosticsLinks(
                    gameName = { games.byTitle[it]?.name },
                    gameArt = { title -> games.byTitle[title]?.let { games.art(it) } },
                ))
        }
        composable(
            "${Routes.MULTIPLAYER}?tab={tab}&room={room}&relay={relay}&titleId={titleId}&invite={invite}&sig={sig}",
            arguments = listOf(
                navArgument("tab") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("room") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("relay") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("titleId") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("invite") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("sig") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            val libraryEntry = remember(entry) { runCatching { nav.getBackStackEntry(Routes.LIBRARY) }.getOrNull() }
            val library: GameLibraryViewModel? = libraryEntry?.let { viewModel(it, factory = container.libraryViewModelFactory()) }
            val libState = library?.state?.collectAsStateWithLifecycle()?.value
            val games = (libState as? xendroid.compose.ui.library.LibraryUiState.Loaded)?.games.orEmpty()
            val vm: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory())
            val launchScope = rememberCoroutineScope()
            fun arg(name: String): String? =
                entry.arguments?.getString(name)?.takeIf { it.isNotEmpty() }?.let { raw ->
                    runCatching { Uri.decode(raw) }.getOrDefault(raw)
                }
            xendroid.compose.ui.multiplayer.MultiplayerScreen(
                settingsVm = vm,
                games = games,
                onBack = entry.backOnce(nav),
                onPlayGame = { game, autoHostP2p ->
                    val lib = library ?: return@MultiplayerScreen
                    launchScope.launch {
                        runCatching {
                            EmuProcessLink.killStaleEmu(context)
                            context.startActivity(lib.buildLaunchIntent(game, autoHostP2p = autoHostP2p))
                        }
                    }
                },
                initialTab = arg("tab"),
                initialRoom = arg("room"),
                initialRelay = arg("relay"),
                initialTitleId = arg("titleId"),
                initialInvite = arg("invite"),
                initialSignalingUrl = arg("sig"),
            )
        }
    }
    if (pendingJoin != null) {
        val libraryEntry = remember(screen) { runCatching { nav.getBackStackEntry(Routes.LIBRARY) }.getOrNull() }
        val library: GameLibraryViewModel? = libraryEntry?.let { viewModel(it, factory = container.libraryViewModelFactory()) }
        val libState = library?.state?.collectAsStateWithLifecycle()?.value
        val games = (libState as? xendroid.compose.ui.library.LibraryUiState.Loaded)?.games.orEmpty()
        val matchedGame = remember(pendingJoin, games) {
            val tid = pendingJoin.titleId ?: return@remember null
            games.firstOrNull { it.titleId.equals(tid, ignoreCase = true) }
        }
        var desyncReport by remember(pendingJoin, matchedGame) {
            mutableStateOf<MultiplayerDesyncGuard.DesyncReport?>(null)
        }
        LaunchedEffect(pendingJoin, matchedGame) {
            desyncReport = matchedGame?.let { MultiplayerDesyncGuard.inspect(context, it) }
        }
        val sheetScope = rememberCoroutineScope()
        XdSheet(
            onDismiss = onPendingJoinConsumed,
            title = stringResource(R.string.mp_deeplink_title),
            subtitle = matchedGame?.name ?: pendingJoin.titleId,
            actions = {
                if (matchedGame != null && library != null) {
                    XdButton(
                        text = stringResource(R.string.mp_lobbies_join_play),
                        kind = XdButtonKind.GHOST,
                        onClick = {
                            val inviteToPlay = pendingJoin
                            onPendingJoinConsumed()
                            sheetScope.launch {
                                withContext(Dispatchers.IO) {
                                    applyJoinInviteForDirectPlay(context, inviteToPlay)
                                }
                                runCatching {
                                    EmuProcessLink.killStaleEmu(context)
                                    context.startActivity(library.buildLaunchIntent(matchedGame))
                                }
                            }
                        },
                    )
                }
                XdButton(
                    text = stringResource(R.string.mp_deeplink_confirm),
                    kind = XdButtonKind.PRIMARY,
                    onClick = {
                        val route = buildJoinMultiplayerRoute(pendingJoin)
                        when (pendingJoin) {
                            is SystemLink.JoinInvite.P2pOffer -> StagedP2pInviteStore.stage(context, pendingJoin.invite)
                            is SystemLink.JoinInvite.P2pAnswer -> StagedP2pInviteStore.stage(context, pendingJoin.invite)
                            else -> Unit
                        }
                        onPendingJoinConsumed()
                        nav.navigate(route) { launchSingleTop = true }
                    },
                )
            },
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val rows = buildList {
                    when (pendingJoin) {
                        is SystemLink.JoinInvite.P2pOffer -> add("P2P Offer" to "XDP2O:…")
                        is SystemLink.JoinInvite.P2pAnswer -> add("P2P Answer" to "XDP2A:…")
                        is SystemLink.JoinInvite.WorkerRoom -> {
                            add("Room" to pendingJoin.room)
                            pendingJoin.signalingUrl?.let { add("Worker" to it) }
                        }
                        is SystemLink.JoinInvite.RelayRoom -> {
                            add("Room" to pendingJoin.room)
                            add("Relay" to pendingJoin.relay)
                        }
                    }
                    pendingJoin.titleId?.let { add("Title ID" to it) }
                    matchedGame?.let { add("Game" to it.name) }
                }
                XdKv(rows)
                desyncReport?.let { report ->
                    val tuText = if (report.installedTuVersions.isNotEmpty()) {
                        stringResource(R.string.mp_guard_tu_info, report.installedTuVersions.joinToString(", "), report.mediaId ?: "—")
                    } else {
                        stringResource(R.string.mp_guard_tu_none, report.mediaId ?: "—")
                    }
                    Text(tuText, style = XdText.small, color = Xd.colors.fg2)
                    if (!report.applyTitleUpdate) {
                        XdNote(stringResource(R.string.mp_guard_tu_disabled), tone = NoteTone.WARN)
                    }
                    if (report.hasPatchWarning) {
                        XdNote(stringResource(R.string.mp_guard_patch_warn, report.flaggedPatches.joinToString(", ")), tone = NoteTone.WARN)
                    }
                    if (report.hasPluginWarning) {
                        XdNote(stringResource(R.string.mp_guard_plugin_warn, report.activePluginCount), tone = NoteTone.WARN)
                    }
                    if (report.isReady && report.applyTitleUpdate) {
                        XdNote(stringResource(R.string.mp_guard_ok), tone = NoteTone.INFO)
                    }
                }
            }
        }
    }
    // In the Xbox 360 Experience, Back (the device's key or the pad's Back button; B still goes back one step) opens the
    // Xbox Guide from the screens the dashboard's tiles open: Settings and the rest. After the NavHost, so it comes before
    // the host's own pop; a screen's own handler (a dialog, the section history in Settings) is registered later and goes first.
    val away = screen != null && screen != Routes.LIBRARY
    // B going back plays the dashboard's back sound, from the player of these screens (the Guide's sounds come from it too).
    val backSound = xendroid.compose.ui.x360.LocalX360Sound.current
    androidx.activity.compose.BackHandler(enabled = x360On.value && away) {
        if (!xendroid.compose.PadBack.fromButton) navigator.openXboxGuide()
        else {
            backSound(xendroid.compose.ui.x360.X360Sound.BACK)
            nav.popBackStack()
        }
    }
    // Select is bound to nothing in the Xbox 360 Experience: MainActivity drops the Back that a Select no screen takes turns into (see X360PadKeys).
    androidx.compose.runtime.DisposableEffect(x360On.value) {
        xendroid.compose.ui.x360.X360PadKeys.selectIsNothing = x360On.value
        onDispose { xendroid.compose.ui.x360.X360PadKeys.selectIsNothing = false }
    }
    // The Guide itself, in place over that screen: the dashboard's own Guide. Its lines that lead to a screen go there (one entry
    // above the library, as the Start menu's do); the ones only the dashboard can do take the player back to it.
    LaunchedEffect(away, x360On.value) { if (!away || !x360On.value) guideHost = false }
    if (guideHost && x360On.value && away) {
        val libraryEntry = remember(screen) { runCatching { nav.getBackStackEntry(Routes.LIBRARY) }.getOrNull() }
        if (libraryEntry != null) {
            val library: GameLibraryViewModel = viewModel(libraryEntry, factory = container.libraryViewModelFactory())
            val go: (String) -> Unit = { route ->
                if (nav.currentDestination?.route != route) nav.navigate(route) {
                    popUpTo(Routes.LIBRARY) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }
            val links = xendroid.compose.ui.x360.X360Links(
                onOpenGameSettings = { game -> go(gameRoute(game, xendroid.compose.ui.game.GameSections.SETTINGS)) },
                onOpenSettings = { go(Routes.SETTINGS) },
                onOpenSettingsSection = { section -> go("${Routes.SETTINGS}/${Uri.encode(section)}") },
                onOpenProfiles = { go(Routes.PROFILES) },
                onOpenControls = { go(Routes.CONTROLS) },
                onOpenDrivers = { go(Routes.DRIVERS) },
                onOpenContent = { go(Routes.CONTENT) },
                onOpenInstallContent = { go("${Routes.CONTENT}?section=${xendroid.compose.ui.content.ContentSections.INSTALL}") },
                onOpenGameFolders = { go(Routes.GAME_FOLDERS) },
                onOpenDiagnostics = { go("${Routes.DIAGNOSTICS}?title=") },
                onOpenBenchmark = { go(Routes.BENCHMARK) },
                onOpenPhoneController = { go(Routes.PHONE_CONTROLLER) },
                onOpenControllerTest = { go(Routes.CONTROLLER_TEST) },
                onOpenTouchEditor = { go(Routes.GAMEPAD_EDITOR) },
                onOpenUpdates = { go(Routes.UPDATES) },
                onOpenAbout = { go(Routes.ABOUT) },
                onInstallFromDisc = { path -> go("${Routes.INSTALL_CONTENT}?src=" + Uri.encode(path)) },
                onExitExperience = { xendroid.compose.ui.x360.X360ExperienceStore.setEnabled(context, false) },
            )
            xendroid.compose.ui.x360.X360GuideHost(
                library = library,
                gamertag = gamertag,
                picture = gamerpic,
                links = links,
                toDashboard = { collectionsArea = false; nav.popBackStack(Routes.LIBRARY, inclusive = false) },
                onClose = { guideHost = false },
            )
        }
    }
    }
    }
}

/** Settings, at its summary or at [initialSection]. */
@Composable
private fun SettingsDestination(nav: NavController, entry: NavBackStackEntry, container: AppContainer, initialSection: String?) {
    val vm: SettingsViewModel = viewModel(factory = container.settingsViewModelFactory())
    val games = libraryGames(nav, entry, container)
    val go: (String) -> Unit = { route -> if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) nav.navigate(route) }
    SettingsScreen(vm = vm, onBack = entry.backOnce(nav), links = xendroid.compose.ui.settings.SettingsLinks(
        onDrivers = { go(Routes.DRIVERS) },
        onGameFolders = { go(Routes.GAME_FOLDERS) },
        onGameSettings = { title -> games.byTitle[title]?.let { go(gameRoute(it, xendroid.compose.ui.game.GameSections.SETTINGS)) } },
        onDiagnostics = { go("${Routes.DIAGNOSTICS}?title=") },
        onCompare = { go(Routes.BENCHMARK) },
        onControllerTest = { go(Routes.CONTROLLER_TEST) },
        onAbout = { go(Routes.ABOUT) },
        gameName = { games.byTitle[it]?.name },
        gameArt = { title -> games.byTitle[title]?.let { games.art(it) } },
    ), initialSection = initialSection)
}

/** The library's games by Title ID (and their art), for screens that name games: Settings, Drivers. */
private class LibraryGames(val byTitle: Map<String, xendroid.compose.data.Game>, val art: (xendroid.compose.data.Game) -> Any)

@Composable
private fun libraryGames(nav: NavController, entry: NavBackStackEntry, container: AppContainer): LibraryGames {
    val libraryEntry = remember(entry) { runCatching { nav.getBackStackEntry(Routes.LIBRARY) }.getOrNull() } ?: return LibraryGames(emptyMap()) { it }
    val library: GameLibraryViewModel = viewModel(libraryEntry, factory = container.libraryViewModelFactory())
    val state by library.state.collectAsStateWithLifecycle()
    val games = (state as? xendroid.compose.ui.library.LibraryUiState.Loaded)?.games.orEmpty()
    return remember(games) {
        LibraryGames(games.filter { !it.titleId.isNullOrBlank() }.groupBy { it.titleId!!.uppercase() }.mapValues { it.value.first() }) { library.iconFileOrFallback(it) }
    }
}

private fun buildJoinMultiplayerRoute(join: SystemLink.JoinInvite): String {
    val params = mutableListOf<String>()
    fun add(k: String, v: String?) {
        if (!v.isNullOrBlank()) params += "$k=${Uri.encode(v)}"
    }
    when (join) {
        is SystemLink.JoinInvite.P2pOffer -> {
            add("tab", xendroid.compose.ui.multiplayer.MultiplayerSections.P2P)
            add("invite", join.invite)
        }
        is SystemLink.JoinInvite.P2pAnswer -> {
            add("tab", xendroid.compose.ui.multiplayer.MultiplayerSections.P2P)
            add("invite", join.invite)
        }
        is SystemLink.JoinInvite.WorkerRoom -> {
            add("tab", xendroid.compose.ui.multiplayer.MultiplayerSections.P2P)
            add("room", join.room)
            add("sig", join.signalingUrl)
        }
        is SystemLink.JoinInvite.RelayRoom -> {
            add("tab", xendroid.compose.ui.multiplayer.MultiplayerSections.LAN)
            add("room", join.room)
            add("relay", join.relay)
        }
    }
    add("titleId", join.titleId)
    return "${Routes.MULTIPLAYER}?${params.joinToString("&")}"
}

private fun applyJoinInviteForDirectPlay(context: android.content.Context, join: SystemLink.JoinInvite) {
    when (join) {
        is SystemLink.JoinInvite.P2pOffer -> StagedP2pInviteStore.stage(context, join.invite)
        is SystemLink.JoinInvite.P2pAnswer -> StagedP2pInviteStore.stage(context, join.invite)
        else -> Unit
    }
    runCatching {
        xendroid.compose.settings.ConfigStore(context.applicationContext).editLiveConfig { handle ->
            handle.putBool("Kernel", "network_enabled", true)
            handle.putBool(SystemLink.SECTION, SystemLink.ENABLED, true)
            when (join) {
                is SystemLink.JoinInvite.P2pOffer,
                is SystemLink.JoinInvite.P2pAnswer -> {
                    handle.putString(SystemLink.SECTION, SystemLink.MODE, "p2p")
                }
                is SystemLink.JoinInvite.WorkerRoom -> {
                    handle.putString(SystemLink.SECTION, SystemLink.MODE, "p2p")
                    handle.putString(SystemLink.SECTION, SystemLink.ROOM, SystemLink.normalizeRoomCode(join.room))
                    join.signalingUrl?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        handle.putString(SystemLink.SECTION, SystemLink.SIGNALING_URL, it)
                    }
                }
                is SystemLink.JoinInvite.RelayRoom -> {
                    handle.putString(SystemLink.SECTION, SystemLink.MODE, "relay")
                    handle.putString(SystemLink.SECTION, SystemLink.RELAY, join.relay.trim())
                    handle.putString(SystemLink.SECTION, SystemLink.ROOM, SystemLink.normalizeRoomCode(join.room))
                }
            }
        }
    }
}
