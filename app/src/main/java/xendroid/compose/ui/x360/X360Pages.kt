package xendroid.compose.ui.x360

import android.content.res.Resources
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import xendroid.compose.R
import xendroid.compose.data.Game
import xendroid.compose.sessions.formatPlayTime
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.library.CoverArt
import xendroid.compose.ui.library.LibraryData
import xendroid.compose.ui.library.LibraryFilter
import xendroid.compose.ui.library.LibrarySort
import xendroid.compose.ui.library.LibraryUiState
import xendroid.compose.ui.settings.SettingsSectionIds

/** What the tiles do, handed in by the dashboard. */
internal class X360PageActions(
    val play: (Game) -> Unit,
    val details: (Game) -> Unit,
    val pin: (Game) -> Unit,
    /** "my games & apps" (or my pins, recent, a collection), with a search when [String] is not blank. */
    val openView: (LibraryFilter, String) -> Unit,
    val search: () -> Unit,
    val addGames: () -> Unit,
    val retry: () -> Unit,
    val userData: () -> Unit,
    /** The dashboard's sounds: whether they play, and the switch on the settings channel. */
    val soundsOn: Boolean,
    val toggleSounds: () -> Unit,
    /** The settings channel's "turn off": the app closes, as the console's tile turned it off. */
    val turnOff: () -> Unit,
    /** The Guide's "sign in or out": the profile picker, as at the start. */
    val signInOrOut: () -> Unit,
    val links: X360Links,
)

/** "42 games · 3 h 05 min played": the player's line, in the header and on the social channel. */
internal fun x360ProfileLine(res: Resources, data: LibraryData): String =
    x360ProfileLine(res, data.games.size, data.activity.values.sumOf { it.playedMs })

/** The same line for [games] games and [playedMs] of play: what the sign-in page writes under each name. */
internal fun x360ProfileLine(res: Resources, games: Int, playedMs: Long): String {
    val count = res.getQuantityString(R.plurals.x360_games, games, games)
    if (playedMs <= 0L) return count
    return res.getString(R.string.x360_profile_line, count, res.getString(R.string.x360_played, formatPlayTime(playedMs)))
}

/**
 * The channels and their tiles, laid on the 2012 grid of five columns by three rows: a large tile
 * at the left of the main channels, wide and square tiles beside it. The library fills the game
 * slots (last played first, then pins, then A–Z); the app's own screens fill the rest.
 */
@Composable
internal fun x360Pages(
    data: LibraryData,
    state: LibraryUiState,
    art: (Game) -> CoverArt,
    gamertag: String?,
    query: String,
    a: X360PageActions,
): List<X360Page> {
    val res = LocalContext.current.resources
    val now = System.currentTimeMillis()
    fun s(id: Int) = res.getString(id)
    fun count(n: Int) = res.getQuantityString(R.plurals.x360_games, n, n)
    fun gameLine(g: Game): String = data.played(g)?.let {
        res.getString(R.string.x360_last_played,
            DateUtils.getRelativeTimeSpanString(it.lastPlayedAt, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString())
    } ?: s(R.string.x360_not_played)

    fun game(key: String, g: Game, cell: X360Cell, big: Boolean = false, line: String? = gameLine(g), list: Boolean = false) = X360TileSpec(
        key, cell, X360Look.GameArt(g, art(g), g.name, line, big, list),
        onActivate = { a.play(g) }, onDetails = { a.details(g) }, onPin = { a.pin(g) }, selectFirst = true,
        sound = X360Sound.LAUNCH,
    )

    /** A green tile. A: the select sound, whichever tile it is; only one that starts a game says [sound] otherwise. */
    fun action(
        key: String, cell: X360Cell, label: String, icon: ImageVector, detail: String? = null,
        thumbs: List<Any> = emptyList(), sound: X360Sound = X360Sound.SELECT, light: Boolean = false, go: () -> Unit,
    ) = X360TileSpec(key, cell, X360Look.Action(label, icon, detail, thumbs, light = light), onActivate = go, sound = sound)

    /** A tile that drills into "my games & apps" (or pins, recent, a collection, results). */
    fun panel(key: String, cell: X360Cell, label: String, icon: ImageVector, detail: String? = null,
              thumbs: List<Any> = emptyList(), light: Boolean = false, go: () -> Unit) = action(key, cell, label, icon, detail, thumbs, light = light, go = go)

    /** No game for the big tile yet: still looking, a failed scan, or no folder chosen. */
    fun stateTile(key: String, cell: X360Cell): X360TileSpec = when (state) {
        LibraryUiState.Loading -> X360TileSpec(key, cell, X360Look.Note(s(R.string.x360_looking)), onActivate = {})
        is LibraryUiState.Error -> action(key, cell, s(R.string.x360_retry), XdIcons.refresh, detail = state.message) { a.retry() }
        else -> action(key, cell, s(R.string.x360_add_games), XdIcons.plus, detail = s(R.string.x360_add_games_sub)) { a.addGames() }
    }

    val recent = data.shown(LibraryFilter.Recent, "")
    val pins = data.shown(LibraryFilter.Favorites, "")
    val byName = data.sorted(data.games, LibrarySort.NAME_ASC)
    val featured = (recent + pins + byName).distinctBy { it.stableId }
    val myGames = s(R.string.x360_my_games)
    val pinsLabel = s(R.string.x360_pins)
    val recentLabel = s(R.string.x360_recent)
    val folders = s(R.string.x360_game_folders)
    val content = s(R.string.x360_content)
    val install = s(R.string.x360_install)
    val drivers = s(R.string.x360_drivers)
    val controls = s(R.string.x360_controls)
    val about = s(R.string.x360_about)

    // ---- search: the box across the page, as Bing's was; under it, once something is typed, what matches. Nothing
    // else before, and the box then stands in the middle of the page, as the console's did; it goes up to make room for
    // what matches.
    val search = buildList {
        add(X360TileSpec(SEARCH_BOX, X360Cell(0, if (query.isBlank()) 1 else 0, 5, 1), X360Look.Search(query, s(R.string.x360_search_hint)),
            onActivate = { a.search() }, sound = X360Sound.OPEN))
        val results = if (query.isBlank()) emptyList() else data.shown(LibraryFilter.All, query)
        if (query.isNotBlank() && results.isEmpty()) {
            add(X360TileSpec("search:none", X360Cell(0, 1, 5, 1), X360Look.Note(s(R.string.x360_no_match)), onActivate = {}))
        }
        val overflow = results.size > SEARCH_SLOTS.size
        val shown = if (overflow) results.take(SEARCH_SLOTS.size - 1) else results
        shown.forEachIndexed { i, g -> add(game("search:$i", g, SEARCH_SLOTS[i])) }
        if (overflow) add(panel("search:all", SEARCH_SLOTS.last(), s(R.string.x360_see_all), XdIcons.grid, detail = count(results.size)) {
            a.openView(LibraryFilter.All, query)
        })
    }

    // ---- home, as the 2012 home laid it out on its bigger grid of four by three: three green
    // tiles down the left (continue in the disc tray's place, my pins, recent), the game you were playing big
    // in the middle, two more games under it, and three down the right where the console showed
    // its picks. A short library leaves the app's own tiles in the game slots.
    val home = buildList {
        // Continue: straight back into the game played last (my games & apps before anything is played).
        val last = recent.firstOrNull()
        add(
            if (last != null) action("home:continue", X360Cell(0, 0), s(R.string.x360_continue), XdIcons.disc, detail = last.name,
                sound = X360Sound.LAUNCH) { a.play(last) }
            else action("home:continue", X360Cell(0, 0), s(R.string.x360_continue), XdIcons.disc, detail = s(R.string.x360_continue_none)) {
                a.openView(LibraryFilter.All, "")
            },
        )
        add(action("home:pins", X360Cell(0, 1), pinsLabel, XdIcons.pin) { a.openView(LibraryFilter.Favorites, "") })
        add(action("home:recent", X360Cell(0, 2), recentLabel, XdIcons.clock) { a.openView(LibraryFilter.Recent, "") })
        val hero = featured.getOrNull(0)
        add(if (hero != null) game("home:hero", hero, X360Cell(1, 0, 2, 2), big = true) else stateTile("home:hero", X360Cell(1, 0, 2, 2)))
        // One of your games picked for the day first, then the ones you played and pinned.
        val pool = byName.filter { it.stableId != hero?.stableId }
        val daily = pool.getOrNull(((now / DateUtils.DAY_IN_MILLIS) % pool.size.coerceAtLeast(1)).toInt())
        val more = (listOfNotNull(daily) + recent + pins + byName).distinctBy { it.stableId }.filter { it.stableId != hero?.stableId }
        val fillers = listOf<(X360Cell) -> X360TileSpec>(
            { cell -> panel("home:mine", cell, myGames, XdIcons.controller, detail = count(data.games.size)) { a.openView(LibraryFilter.All, "") } },
            { cell -> action("home:install", cell, install, XdIcons.download) { a.links.onOpenInstallContent() } },
            { cell -> action("home:test", cell, s(R.string.x360_controller_test), XdIcons.controller) { a.links.onOpenControllerTest() } },
            { cell -> action("home:content", cell, content, XdIcons.box) { a.links.onOpenContent() } },
            { cell -> action("home:phone", cell, s(R.string.x360_phone), XdIcons.phone) { a.links.onOpenPhoneController() } },
        )
        listOf(X360Cell(3, 0), X360Cell(3, 1), X360Cell(3, 2), X360Cell(1, 2), X360Cell(2, 2)).forEachIndexed { i, cell ->
            val g = more.getOrNull(i)
            add(if (g != null) game("home:g$i", g, cell, line = if (i == 0 && g == daily) s(R.string.x360_spotlight) else gameLine(g)) else fillers[i](cell))
        }
    }

    // ---- social, laid out as the 2012 social page was: three green tiles stacked down the left
    // (who plays, where friends sat, then the ways to play with others' hardware) and the player
    // standing on the rest of the page. The tiles come first, so the top one is the one selected.
    val social = listOf(
        action("social:profiles", X360Cell(0, 0), s(R.string.x360_profiles), XdIcons.user, detail = s(R.string.x360_profiles_sub)) {
            a.links.onOpenProfiles()
        },
        action("social:phone", X360Cell(0, 1), s(R.string.x360_phone), XdIcons.phone) { a.links.onOpenPhoneController() },
        action("social:controls", X360Cell(0, 2), controls, XdIcons.controller) { a.links.onOpenControls() },
        // The player is the last stop of the page and has no tile of its own: it stands on the floor, and
        // the selection lifts it. A opens the profiles, X the settings where its avatar is chosen, and a
        // touch only selects it first, so a stray one never leaves the page.
        X360TileSpec("social:me", X360Cell(1, 0, 4, 3),
            X360Look.Avatar(gamertag ?: s(R.string.x360_player), x360ProfileLine(res, data), featured.take(9).map(art)),
            onActivate = { a.links.onOpenProfiles() },
            onDetails = { a.links.onOpenSettingsSection(SettingsSectionIds.INTERFACE) },
            selectFirst = true),
    )

    // ---- games, as the 2012 games page laid it out: three green tiles down the left (my games, my
    // pins, search), two columns of bigger tiles beside them (the game you play most, then more of
    // yours; each a column and a half wide and a row and a half tall) and three lighter tiles down
    // the right (two more games as lines of a list, and recent). A short library leaves the app's
    // own tiles in the game slots. The cells count in quarter columns and half rows.
    val games = buildList {
        fun at(col: Int, row: Int, w: Int, h: Int) = X360Cell(col, row, w, h, sx = 4, sy = 2)
        val mostPlayed = data.games.filter { (data.played(it)?.playedMs ?: 0L) > 0L }.maxByOrNull { data.played(it)?.playedMs ?: 0L }
        val hero = mostPlayed ?: byName.firstOrNull()
        val heroCell = at(4, 0, 6, 3)
        if (hero != null) {
            val line = mostPlayed?.let { res.getString(R.string.x360_most_played, formatPlayTime(data.played(it)?.playedMs ?: 0L)) } ?: gameLine(hero)
            add(game("games:hero", hero, heroCell, big = true, line = line))
        } else add(stateTile("games:hero", heroCell))
        add(panel("games:mine", at(0, 0, 4, 2), myGames, XdIcons.controller, detail = count(data.games.size)) { a.openView(LibraryFilter.All, "") })
        add(panel("games:pins", at(0, 2, 4, 2), pinsLabel, XdIcons.pin, detail = pins.size.takeIf { it > 0 }?.let(::count)) {
            a.openView(LibraryFilter.Favorites, "")
        })
        add(action("games:search", at(0, 4, 4, 2), s(R.string.x360_search_games), XdIcons.search) { a.search() })
        val others = (pins + recent + byName).distinctBy { it.stableId }.filter { it.stableId != hero?.stableId }
        val bigSlots = listOf(at(4, 3, 6, 3), at(10, 0, 6, 3), at(10, 3, 6, 3))
        val bigFill = listOf<(X360Cell) -> X360TileSpec>(
            { c -> action("games:install", c, install, XdIcons.download) { a.links.onOpenInstallContent() } },
            { c -> action("games:content", c, content, XdIcons.box) { a.links.onOpenContent() } },
            { c -> action("games:folders", c, folders, XdIcons.folder) { a.links.onOpenGameFolders() } },
        )
        bigSlots.forEachIndexed { i, c ->
            val g = others.getOrNull(i)
            add(if (g != null) game("games:g$i", g, c) else bigFill[i](c))
        }
        val lineSlots = listOf(at(16, 0, 5, 2), at(16, 2, 5, 2))
        val lineFill = listOf<(X360Cell) -> X360TileSpec>(
            { c -> action("games:test", c, s(R.string.x360_controller_test), XdIcons.controller, light = true) { a.links.onOpenControllerTest() } },
            { c -> action("games:phone", c, s(R.string.x360_phone), XdIcons.phone, light = true) { a.links.onOpenPhoneController() } },
        )
        lineSlots.forEachIndexed { i, c ->
            val g = others.getOrNull(bigSlots.size + i)
            add(if (g != null) game("games:g${bigSlots.size + i}", g, c, list = true) else lineFill[i](c))
        }
        add(panel("games:recent", at(16, 4, 5, 2), recentLabel, XdIcons.clock, light = true) { a.openView(LibraryFilter.Recent, "") })
    }

    // ---- apps: the app's tools, as the console listed its apps.
    val apps = listOf(
        action("apps:content", X360Cell(0, 0, 2, 1), content, XdIcons.box) { a.links.onOpenContent() },
        action("apps:install", X360Cell(2, 0), install, XdIcons.download) { a.links.onOpenInstallContent() },
        action("apps:drivers", X360Cell(3, 0), drivers, XdIcons.chip) { a.links.onOpenDrivers() },
        action("apps:controls", X360Cell(0, 1), controls, XdIcons.controller) { a.links.onOpenControls() },
        action("apps:touch", X360Cell(1, 1), s(R.string.x360_touch), XdIcons.hand) { a.links.onOpenTouchEditor() },
        action("apps:diagnostics", X360Cell(2, 1, 2, 1), s(R.string.x360_diagnostics), XdIcons.bug) { a.links.onOpenDiagnostics() },
        action("apps:compare", X360Cell(0, 2), s(R.string.x360_compare), XdIcons.ab) { a.links.onOpenBenchmark() },
        action("apps:data", X360Cell(1, 2), s(R.string.x360_user_data), XdIcons.folder) { a.userData() },
        action("apps:updates", X360Cell(2, 2), s(R.string.x360_app_updates), XdIcons.refresh) { a.links.onOpenUpdates() },
        action("apps:about", X360Cell(3, 2), about, XdIcons.info) { a.links.onOpenAbout() },
        action("apps:folders", X360Cell(4, 0), folders, XdIcons.folder) { a.links.onOpenGameFolders() },
        action("apps:phone", X360Cell(4, 1), s(R.string.x360_phone), XdIcons.phone) { a.links.onOpenPhoneController() },
        action("apps:test", X360Cell(4, 2), s(R.string.x360_controller_test), XdIcons.controller) { a.links.onOpenControllerTest() },
    )

    // ---- settings: system, preferences, profile… and the way back to the standard interface.
    val settings = listOf(
        action("settings:system", X360Cell(0, 0, 2, 1), s(R.string.x360_system), XdIcons.gear, detail = s(R.string.x360_system_sub)) {
            a.links.onOpenSettings()
        },
        action("settings:preferences", X360Cell(2, 0), s(R.string.x360_preferences), XdIcons.sliders) {
            a.links.onOpenSettingsSection(SettingsSectionIds.INTERFACE)
        },
        action("settings:profile", X360Cell(3, 0), s(R.string.x360_profile), XdIcons.user) { a.links.onOpenProfiles() },
        action("settings:language", X360Cell(0, 1), s(R.string.x360_language), XdIcons.globe) {
            a.links.onOpenSettingsSection(SettingsSectionIds.LANGUAGE)
        },
        action("settings:data", X360Cell(1, 1), s(R.string.x360_data), XdIcons.save) { a.links.onOpenSettingsSection(SettingsSectionIds.DATA) },
        action("settings:folders", X360Cell(2, 1), folders, XdIcons.folder) { a.links.onOpenGameFolders() },
        action("settings:drivers", X360Cell(3, 1), drivers, XdIcons.chip) { a.links.onOpenDrivers() },
        action("settings:standard", X360Cell(0, 2, 2, 1), s(R.string.x360_standard), XdIcons.exit, detail = s(R.string.x360_standard_sub)) {
            a.links.onExitExperience()
        },
        action("settings:about", X360Cell(2, 2), about, XdIcons.info) { a.links.onOpenAbout() },
        action("settings:sounds", X360Cell(3, 2), s(if (a.soundsOn) R.string.x360_sounds_on else R.string.x360_sounds_off),
            if (a.soundsOn) XdIcons.speaker else XdIcons.mute) { a.toggleSounds() },
        action("settings:updates", X360Cell(4, 0), s(R.string.x360_app_updates), XdIcons.refresh) { a.links.onOpenUpdates() },
        action("settings:controls", X360Cell(4, 1), controls, XdIcons.controller) { a.links.onOpenControls() },
        // The console's own tile for switching it off: here, the app closes.
        action("settings:off", X360Cell(4, 2), s(R.string.x360_turn_off), XdIcons.power) { a.turnOff() },
    )

    return listOf(
        X360Page(X360Channel.SEARCH, search),
        X360Page(X360Channel.HOME, home, wide = true),
        X360Page(X360Channel.SOCIAL, social),
        X360Page(X360Channel.GAMES, games),
        X360Page(X360Channel.APPS, apps),
        X360Page(X360Channel.SETTINGS, settings),
    )
}

/** The search box's key: the search tile and "search games" select it. */
internal const val SEARCH_BOX = "search:box"

/** Where results go under the search box, in reading order. */
private val SEARCH_SLOTS = listOf(
    X360Cell(0, 1), X360Cell(1, 1), X360Cell(2, 1), X360Cell(3, 1), X360Cell(4, 1),
    X360Cell(0, 2), X360Cell(1, 2), X360Cell(2, 2), X360Cell(3, 2), X360Cell(4, 2),
)
