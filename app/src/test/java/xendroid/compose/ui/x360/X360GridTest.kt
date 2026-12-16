package xendroid.compose.ui.x360

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class X360GridTest {
    /** The home channel's shape: a 2×2 tile, two under it, then square, wide and tall tiles. */
    private val home = listOf(
        X360Cell(0, 0, 2, 2), // 0 hero
        X360Cell(0, 2),       // 1 pins
        X360Cell(1, 2),       // 2 recent
        X360Cell(2, 0),       // 3
        X360Cell(3, 0),       // 4
        X360Cell(2, 1, 2, 1), // 5 wide
        X360Cell(2, 2),       // 6
        X360Cell(3, 2),       // 7
        X360Cell(4, 0, 1, 2), // 8 tall
        X360Cell(4, 2),       // 9
    )

    /** The games channel: three green tiles, two columns of tiles a column and a half wide and a row and a half tall, three lighter ones. */
    private val games = listOf(
        X360Cell(4, 0, 6, 3, 4, 2),  // 0 the big game
        X360Cell(0, 0, 4, 2, 4, 2),  // 1 my games
        X360Cell(0, 2, 4, 2, 4, 2),  // 2 pins
        X360Cell(0, 4, 4, 2, 4, 2),  // 3 search
        X360Cell(4, 3, 6, 3, 4, 2),  // 4
        X360Cell(10, 0, 6, 3, 4, 2), // 5
        X360Cell(10, 3, 6, 3, 4, 2), // 6
        X360Cell(16, 0, 5, 2, 4, 2), // 7 a game as a line
        X360Cell(16, 2, 5, 2, 4, 2), // 8
        X360Cell(16, 4, 5, 2, 4, 2), // 9 recent
    ).map { it.normalized() }

    @Test fun cellsCountedInFinerStepsAreComparedInQuarters() {
        assertEquals(X360Cell(4, 8, 4, 8, 4, 4), X360Cell(1, 2, 1, 2).normalized())
        assertEquals(X360Cell(0, 2, 4, 2, 4, 4), X360Cell(0, 1, 4, 1, 4, 2).normalized())
        // Turning one on its side swaps its steps too.
        assertEquals(X360Cell(3, 4, 2, 6, 2, 4), X360Cell(4, 3, 6, 2, 4, 2).transposed())
    }

    @Test fun theGamesChannelMovesAlongItsColumnsAndRows() {
        assertEquals(1, X360Grid.move(games, 0, X360Dir.LEFT))
        assertEquals(4, X360Grid.move(games, 0, X360Dir.DOWN))
        assertEquals(5, X360Grid.move(games, 0, X360Dir.RIGHT))
        assertEquals(7, X360Grid.move(games, 5, X360Dir.RIGHT))
        assertEquals(9, X360Grid.move(games, 6, X360Dir.RIGHT))
        assertEquals(2, X360Grid.move(games, 1, X360Dir.DOWN))
        assertEquals(3, X360Grid.move(games, 2, X360Dir.DOWN))
        assertNull(X360Grid.move(games, 3, X360Dir.DOWN))
        assertNull(X360Grid.move(games, 9, X360Dir.RIGHT))
    }

    @Test fun rightFromTheBigTileTakesTheTopOfTheNextColumn() {
        assertEquals(3, X360Grid.move(home, 0, X360Dir.RIGHT))
    }

    @Test fun downFromTheBigTileTakesTheFirstTileUnderIt() {
        assertEquals(1, X360Grid.move(home, 0, X360Dir.DOWN))
    }

    @Test fun movesKeepTheRowTheyStartedOn() {
        assertEquals(6, X360Grid.move(home, 2, X360Dir.RIGHT))
        assertEquals(2, X360Grid.move(home, 6, X360Dir.LEFT))
        assertEquals(9, X360Grid.move(home, 7, X360Dir.RIGHT))
        assertEquals(8, X360Grid.move(home, 5, X360Dir.RIGHT))
    }

    @Test fun upAndDownGoThroughWideTiles() {
        assertEquals(5, X360Grid.move(home, 3, X360Dir.DOWN))
        assertEquals(3, X360Grid.move(home, 5, X360Dir.UP))
        assertEquals(6, X360Grid.move(home, 5, X360Dir.DOWN))
    }

    @Test fun theChannelsEdgesHaveNothingBeyondThem() {
        assertNull(X360Grid.move(home, 0, X360Dir.LEFT))
        assertNull(X360Grid.move(home, 0, X360Dir.UP))
        assertNull(X360Grid.move(home, 9, X360Dir.RIGHT))
        assertNull(X360Grid.move(home, 9, X360Dir.DOWN))
        assertNull(X360Grid.move(home, 99, X360Dir.DOWN))
    }

    @Test fun enteringAChannelLandsOnItsNearEdgeAtTheSameHeight() {
        // From a bottom-row tile (centre 2×2+1 = 5) going right: the first column's bottom tile.
        assertEquals(1, X360Grid.enter(home, X360Dir.RIGHT, 5))
        // From the top going right: the big tile.
        assertEquals(0, X360Grid.enter(home, X360Dir.RIGHT, 1))
        // Going left into it: its last column, top (the tall tile) or bottom.
        assertEquals(8, X360Grid.enter(home, X360Dir.LEFT, 1))
        assertEquals(9, X360Grid.enter(home, X360Dir.LEFT, 5))
        assertNull(X360Grid.enter(emptyList(), X360Dir.LEFT, 1))
    }

    @Test fun portraitLaysTheGridOnItsSide() {
        val side = home.map { it.transposed() }
        assertEquals(X360Cell(1, 2, 1, 2), home[5].transposed())
        // The wide tile stands up; going down from the big tile now meets the third row's first tile.
        assertEquals(3, X360Grid.move(side, 0, X360Dir.DOWN))
        assertEquals(1, X360Grid.move(side, 0, X360Dir.RIGHT))
    }

    @Test fun latticeOfASidewaysListGoesDownColumnsThenAcross() {
        // Two rows: 0 2 4 / 1 3 (five items).
        assertEquals(1, X360Grid.lattice(0, 5, 2, horizontal = true, dir = X360Dir.DOWN))
        assertNull(X360Grid.lattice(1, 5, 2, horizontal = true, dir = X360Dir.DOWN))
        assertEquals(2, X360Grid.lattice(0, 5, 2, horizontal = true, dir = X360Dir.RIGHT))
        assertEquals(4, X360Grid.lattice(3, 5, 2, horizontal = true, dir = X360Dir.RIGHT))
        assertNull(X360Grid.lattice(4, 5, 2, horizontal = true, dir = X360Dir.RIGHT))
        assertNull(X360Grid.lattice(4, 5, 2, horizontal = true, dir = X360Dir.DOWN))
        assertNull(X360Grid.lattice(1, 5, 2, horizontal = true, dir = X360Dir.LEFT))
    }

    @Test fun latticeOfAListThatScrollsDownGoesAlongRows() {
        // Three columns: 0 1 2 / 3 4.
        assertEquals(1, X360Grid.lattice(0, 5, 3, horizontal = false, dir = X360Dir.RIGHT))
        assertNull(X360Grid.lattice(2, 5, 3, horizontal = false, dir = X360Dir.RIGHT))
        assertEquals(4, X360Grid.lattice(2, 5, 3, horizontal = false, dir = X360Dir.DOWN))
        assertEquals(0, X360Grid.lattice(3, 5, 3, horizontal = false, dir = X360Dir.UP))
        assertNull(X360Grid.lattice(4, 5, 3, horizontal = false, dir = X360Dir.RIGHT))
        assertNull(X360Grid.lattice(0, 0, 3, horizontal = false, dir = X360Dir.RIGHT))
    }
}
