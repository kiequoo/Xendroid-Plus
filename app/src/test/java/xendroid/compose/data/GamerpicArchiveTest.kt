package xendroid.compose.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GamerpicArchiveTest {
    private val page = """
        {"titles":[
          {"_id":"584109a8","id":"584109a8","name":"0D Beat Drop ","type":"games","slug":"0d-beat-drop",
           "url":"/titles/games/0d-beat-drop","image":"https://assets.xboxgamer.pics/titles/584109a8/8000.png",
           "gamerpics":[{"id":"584109a8-2000d","likes":11,"url":"https://assets.xboxgamer.pics/titles/584109a8/2000d.png"}]},
          {"id":"../etc","name":"Bad","type":"games","gamerpics":[{"id":"../etc-1","likes":0}]},
          {"id":"4d4207d1","name":"Two","type":"promotional",
           "gamerpics":[{"id":"4d4207d1-2032f","likes":1},{"id":"4D4207D1-2032F","likes":1},{"id":"deadbeef-1","likes":1},{"id":"4d4207d1-zz","likes":1}]},
          {"id":"11111111","name":"Empty","type":"unknown","gamerpics":[]}
        ],"page":2,"pages":95,"prev_page":1,"next_page":3,"total":1894}
    """.trimIndent()

    @Test fun aPageKeepsTheGamesWithUsableIds() {
        val p = GamerpicArchive.parsePage(page)!!
        assertEquals(2, p.page)
        assertEquals(95, p.pages)
        assertEquals(listOf("584109a8", "4d4207d1"), p.titles.map { it.id })
        assertEquals("0D Beat Drop", p.titles[0].name)
        assertEquals(listOf("2000d"), p.titles[0].imageIds)
        // Upper-case twice over is one picture; another game's id and a non-hex one are not this game's.
        assertEquals(listOf("2032f"), p.titles[1].imageIds)
    }

    private fun rejected(titleId: String, imageId: String): Boolean =
        runCatching { GamerpicArchive.Pic(titleId, imageId) }.exceptionOrNull() is IllegalArgumentException

    @Test fun aPageThatIsNotOneIsNull() {
        assertNull(GamerpicArchive.parsePage("<html>Page not found</html>"))
        assertNull(GamerpicArchive.parsePage("{\"nothing\":1}"))
    }

    @Test fun addressesAreBuiltOnlyFromHexIds() {
        val pic = GamerpicArchive.Pic("584109a8", "2000d")
        assertEquals("584109a8-2000d", pic.key)
        assertEquals("https://assets.xboxgamer.pics/titles/584109a8/2000d.png", pic.url)
        assertTrue(rejected("../x", "1"))
        assertTrue(rejected("584109a8", "1/../../2"))
        assertTrue(rejected("584109A8", "2000d"))
        assertTrue(rejected("584109a8", ""))
        assertFalse(rejected("584109a8", "2000d"))
        assertEquals("https://assets.xboxgamer.pics/titles/584109a8/8000.png",
            GamerpicArchive.Title("584109a8", "x", "games", listOf("2000d")).tileUrl)
    }

    @Test fun aSiteIdBecomesALowerCasePicture() {
        assertEquals(GamerpicArchive.Pic("fffe07d1", "2000a"), GamerpicArchive.picOf(" FFFE07D1-2000A "))
        assertNull(GamerpicArchive.picOf(null))
        assertNull(GamerpicArchive.picOf("nonsense"))
        assertNull(GamerpicArchive.picOf("fffe07d1-2000a-3"))
        assertNull(GamerpicArchive.picOf("fffe07d1-"))
        assertNull(GamerpicArchive.picOf("123456789-1"))
    }

    @Test fun thePopularListKeepsItsOrderAndDropsWhatIsNotAPicture() {
        val text = """[{"id":"fffe07d1-20002","likes":1231},{"id":"nonsense","likes":9},{"id":"fffe07d1-21019","likes":814},{"id":"fffe07d1-20002","likes":1}]"""
        assertEquals(listOf("fffe07d1-20002", "fffe07d1-21019"), GamerpicArchive.parsePopular(text).map { it.key })
        assertTrue(GamerpicArchive.parsePopular("{}").isEmpty())
        assertTrue(GamerpicArchive.parsePopular("").isEmpty())
    }

    @Test fun theKeptListReadsBackAsItWasWritten() {
        val titles = GamerpicArchive.parsePage(page)!!.titles
        val (at, back) = GamerpicArchive.decodeIndex(GamerpicArchive.encodeIndex(titles, 1234L))!!
        assertEquals(1234L, at)
        assertEquals(titles, back)
        assertNull(GamerpicArchive.decodeIndex("not json"))
        assertNull(GamerpicArchive.decodeIndex("{\"titles\":[]}"))
    }

    @Test fun aKeptListWithBadIdsKeepsOnlyTheGoodOnes() {
        val text = """{"fetched":5,"titles":[{"i":"584109a8","n":"A","t":"games","p":"2000d,../x,2000e"},{"i":"../x","n":"B","t":"games","p":"1"},{"i":"4d4207d1","n":"C","t":"games","p":"zz"}]}"""
        val (_, titles) = GamerpicArchive.decodeIndex(text)!!
        assertEquals(1, titles.size)
        assertEquals(listOf("2000d", "2000e"), titles[0].imageIds)
    }

    @Test fun searchNeedsEveryWordInTheNameInAnyCase() {
        val titles = listOf(
            GamerpicArchive.Title("1", "Halo 3", "games", listOf("1")),
            GamerpicArchive.Title("2", "Halo: Reach", "games", listOf("1")),
            GamerpicArchive.Title("3", "Gears of War", "games", listOf("1")),
        )
        assertEquals(titles, GamerpicArchive.search(titles, "  "))
        assertEquals(listOf("1", "2"), GamerpicArchive.search(titles, "HALO").map { it.id })
        assertEquals(listOf("2"), GamerpicArchive.search(titles, "halo reach").map { it.id })
        assertEquals(listOf("3"), GamerpicArchive.search(titles, "war gears").map { it.id })
        assertTrue(GamerpicArchive.search(titles, "forza").isEmpty())
    }
}
