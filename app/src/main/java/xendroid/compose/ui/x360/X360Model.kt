package xendroid.compose.ui.x360

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import xendroid.compose.R
import xendroid.compose.data.Game
import xendroid.compose.ui.library.CoverArt

/**
 * The channels across the top, in the 2012 dashboard's order: search where Bing sat (left of
 * home), then home, social, games, apps and settings. TV, movies and music have no counterpart
 * in an emulator and are left out.
 */
internal enum class X360Channel(val label: Int) {
    SEARCH(R.string.x360_tab_search),
    HOME(R.string.x360_tab_home),
    SOCIAL(R.string.x360_tab_social),
    GAMES(R.string.x360_tab_games),
    APPS(R.string.x360_tab_apps),
    SETTINGS(R.string.x360_tab_settings),
}

/** What a tile shows. */
internal sealed interface X360Look {
    /** Spoken by screen readers. */
    val spoken: String

    /** A flat green tile: a white glyph (or a few small covers) and a lowercase label. */
    class Action(
        val label: String,
        val icon: ImageVector,
        val detail: String? = null,
        val thumbs: List<Any> = emptyList(),
        val color: Color = X360Colors.green,
        /** A light tile with a grey glyph and its name on a dark strip along the foot (the games page's last tile). */
        val light: Boolean = false,
    ) : X360Look {
        override val spoken: String get() = listOfNotNull(label, detail).joinToString(", ")
    }

    /** A game: its box art (or its icon on its own colour), title and a line under it. */
    class GameArt(
        val game: Game, val art: CoverArt, val title: String, val line: String?, val big: Boolean = false,
        /** Shown as a line of a list: a light tile, the cover small at its left, the title beside it. */
        val list: Boolean = false,
    ) : X360Look {
        override val spoken: String get() = listOfNotNull(title, line).joinToString(", ")
    }

    /**
     * Who plays, standing on the background as the social channel showed them: the name and a line,
     * and [covers], the nine games played last, in the place of the nine latest achievements.
     */
    class Avatar(val name: String, val line: String, val covers: List<CoverArt> = emptyList()) : X360Look {
        override val spoken: String get() = "$name, $line"
    }

    /** The search box of the search channel. */
    class Search(val query: String, val hint: String) : X360Look {
        override val spoken: String get() = query.ifBlank { hint }
    }

    /** A frosted placeholder with a short text (still looking, nothing found). */
    class Note(val text: String) : X360Look {
        override val spoken: String get() = text
    }
}

/**
 * One tile: its [key] (a slot, so the selection stays put when what fills it changes), where it
 * sits, what it shows and what A, X and Y do on it. [selectFirst]: a tap on a tile that is not
 * selected yet only selects it (games), so a stray touch never starts one.
 */
internal class X360TileSpec(
    val key: String,
    val cell: X360Cell,
    val look: X360Look,
    val onActivate: () -> Unit,
    val onDetails: (() -> Unit)? = null,
    val onPin: (() -> Unit)? = null,
    val selectFirst: Boolean = false,
    /** What A on it sounds like: a game launches; every green tile selects. */
    val sound: X360Sound = X360Sound.SELECT,
)

internal class X360Page(
    val channel: X360Channel,
    val tiles: List<X360TileSpec>,
    /** Laid on the bigger grid of four columns by three rows (home). */
    val wide: Boolean = false,
)
