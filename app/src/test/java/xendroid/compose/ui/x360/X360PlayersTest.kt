package xendroid.compose.ui.x360

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class X360PlayersTest {
    @Test
    fun theRowShowsThreeProfilesInFullOnALandscapeScreenAndTwoOnAPortraitOne() {
        assertEquals(3, X360Players.readableCount(9, portrait = false))
        assertEquals(2, X360Players.readableCount(9, portrait = true))
        assertEquals(2, X360Players.readableCount(2, portrait = false))
        assertEquals(1, X360Players.readableCount(1, portrait = true))
        assertEquals(0, X360Players.readableCount(0, portrait = false))
    }

    @Test
    fun aLandscapeRowDrawsOneMoreStandingHalfOutOfViewWhenThereIsOne() {
        assertEquals(4, X360Players.shownCount(9, 0, portrait = false))
        assertEquals(4, X360Players.shownCount(4, 0, portrait = false))
        assertEquals(3, X360Players.shownCount(4, 1, portrait = false))
        assertEquals(3, X360Players.shownCount(3, 0, portrait = false))
        assertEquals(1, X360Players.shownCount(9, 8, portrait = false))
        assertEquals(0, X360Players.shownCount(0, 0, portrait = false))
    }

    @Test
    fun aPortraitRowDrawsOnlyWhatItShowsInFull() {
        assertEquals(2, X360Players.shownCount(9, 0, portrait = true))
        assertEquals(2, X360Players.shownCount(9, 7, portrait = true))
        assertEquals(1, X360Players.shownCount(9, 8, portrait = true))
    }

    @Test
    fun theWindowStaysPutWhileTheSelectionIsInsideIt() {
        assertEquals(0, X360Players.windowStart(0, 3, 4, 9))
        assertEquals(2, X360Players.windowStart(2, 4, 4, 9))
        assertEquals(2, X360Players.windowStart(2, 2, 4, 9))
    }

    @Test
    fun theWindowMovesOnlyAsFarAsTheSelectionNeeds() {
        assertEquals(1, X360Players.windowStart(0, 4, 4, 9))
        assertEquals(1, X360Players.windowStart(2, 1, 4, 9))
        assertEquals(5, X360Players.windowStart(0, 8, 4, 9))
    }

    @Test
    fun theSelectionNeverReachesTheProfileStandingHalfOutOfView() {
        val readable = X360Players.readableCount(5, portrait = false)
        assertEquals(0, X360Players.windowStart(0, 2, readable, 5))
        assertEquals(1, X360Players.windowStart(0, 3, readable, 5))
        assertEquals(2, X360Players.windowStart(1, 4, readable, 5))
    }

    @Test
    fun theWindowNeverShowsPastEitherEnd() {
        assertEquals(0, X360Players.windowStart(7, 1, 4, 3))
        assertEquals(5, X360Players.windowStart(9, 8, 4, 9))
        assertEquals(0, X360Players.windowStart(3, 0, 0, 0))
    }

    @Test
    fun theSelectionStopsAtEitherEnd() {
        assertEquals(1, X360Players.step(0, 1, 3))
        assertEquals(0, X360Players.step(0, -1, 3))
        assertEquals(2, X360Players.step(2, 1, 3))
        assertEquals(0, X360Players.step(0, 1, 0))
    }

    @Test
    fun theSelectionStartsOnWhoIsSignedInOrTheFirst() {
        val ids = listOf("E000000000000001", "E000000000000002", "E000000000000003")
        assertEquals(1, X360Players.startAt(ids, "e000000000000002"))
        assertEquals(0, X360Players.startAt(ids, null))
        assertEquals(0, X360Players.startAt(ids, "E0000000000000FF"))
        assertEquals(0, X360Players.startAt(emptyList(), "E000000000000002"))
    }

    @Test
    fun aProfilesAvatarIsKeptUnderItsOwnIdWhateverTheLetterCase() {
        assertEquals("E00012345ABCDEF0.glb", X360Players.avatarFileName("E00012345ABCDEF0"))
        assertEquals("E00012345ABCDEF0.glb", X360Players.avatarFileName("e00012345abcdef0"))
        assertEquals("E00012345ABCDEF0.glb", X360Players.avatarFileName(" e00012345abcdef0 "))
    }

    @Test
    fun twoProfilesNeverShareAnAvatarFile() {
        assertTrue(X360Players.avatarFileName("E000000000000001") != X360Players.avatarFileName("E000000000000002"))
    }

    @Test
    fun nothingButAProfilesIdBecomesPartOfAPath() {
        assertNull(X360Players.avatarFileName(null))
        assertNull(X360Players.avatarFileName(""))
        assertNull(X360Players.avatarFileName("../../avatar"))
        assertNull(X360Players.avatarFileName("E0001/..\\2345ABCDEF0"))
        assertNull(X360Players.avatarFileName("E00012345ABCDEF"))
        assertNull(X360Players.avatarFileName("E00012345ABCDEF00"))
        assertNull(X360Players.avatarFileName("G00012345ABCDEF0"))
    }
}
