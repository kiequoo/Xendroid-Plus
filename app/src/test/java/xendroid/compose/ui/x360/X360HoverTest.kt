package xendroid.compose.ui.x360

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class X360HoverTest {
    @Test
    fun aFigureOnTheFloorDoesNotHover() {
        assertEquals(0f, x360Hover(0f, 0f), 0f)
        assertEquals(0f, x360Hover(0f, 1f), 0f)
    }

    @Test
    fun aSelectedFigureHoversAndSwellsAboutThatHeight() {
        assertEquals(X360_FLOAT, x360Hover(1f, 0f), 1e-6f)
        assertEquals(X360_FLOAT + X360_BOB, x360Hover(1f, 1f), 1e-6f)
        assertTrue(x360Hover(1f, 0.5f) in X360_FLOAT..(X360_FLOAT + X360_BOB))
    }

    @Test
    fun theSpringsUndershootNeverSinksTheFigureBelowTheFloor() {
        assertEquals(0f, x360Hover(-0.08f, 0.7f), 0f)
    }

    @Test
    fun aPressSetsTheFigureBackTowardTheFloor() {
        assertTrue(x360Hover(0.35f, 0f) < x360Hover(1f, 0f))
        assertTrue(x360Hover(0.35f, 0f) > 0f)
    }

    @Test
    fun theShadowTightensAndFadesAsTheFigureRises() {
        val low = 0f
        val mid = X360_FLOAT / 2
        val high = X360_FLOAT
        assertEquals(1f, x360ShadowSpread(low), 1e-6f)
        assertEquals(1f, x360ShadowStrength(low), 1e-6f)
        assertTrue(x360ShadowSpread(mid) < x360ShadowSpread(low) && x360ShadowSpread(high) < x360ShadowSpread(mid))
        assertTrue(x360ShadowStrength(mid) < x360ShadowStrength(low) && x360ShadowStrength(high) < x360ShadowStrength(mid))
    }

    @Test
    fun theShadowStaysVisibleEvenAtTheTopOfAnOvershoot() {
        val top = x360Hover(1.4f, 1f)
        assertTrue(x360ShadowSpread(top) > 0.5f)
        assertTrue(x360ShadowStrength(top) > 0.2f)
    }

    @Test
    fun aPagesColumnsAreInLineWhereThePageRestsAndWhereTheNextOneDoes() {
        assertEquals(0f, x360ColumnTrail(0f), 0f)
        // The next page and the one before it peek in at the edge with their columns where the page put them.
        assertEquals(0f, x360ColumnTrail(1f), 1e-6f)
        assertEquals(0f, x360ColumnTrail(-1f), 1e-6f)
        assertEquals(0f, x360ColumnTrail(1.1f), 1e-6f)
    }

    @Test
    fun aPagesColumnsTrailTheWayThePageMovesWhileItSlides() {
        assertTrue(x360ColumnTrail(0.5f) > 0f)
        assertTrue(x360ColumnTrail(-0.5f) < 0f)
        assertEquals(-x360ColumnTrail(0.3f), x360ColumnTrail(-0.3f), 1e-6f)
        // Just off rest it follows the slide one for one, as it always did.
        assertEquals(0.02f, x360ColumnTrail(0.02f), 1e-3f)
    }

    @Test
    fun pagesAreAPitchApartSoTheNextOnesFirstColumnPeeksIn() {
        assertEquals(0f, x360PageShift(0f, 1000f, 1200f, false), 0f)
        assertEquals(1000f, x360PageShift(1f, 1000f, 1200f, false), 0f)
        assertEquals(-1000f, x360PageShift(-1f, 1000f, 1200f, false), 0f)
        assertEquals(-500f, x360PageShift(-0.5f, 1000f, 1200f, false), 0f)
    }

    @Test
    fun aPageThatDoesNotPeekInIsAWholeScreenAwayOnceItIsBehind() {
        assertEquals(-1200f, x360PageShift(-1f, 1000f, 1200f, true), 0f)
        assertEquals(-600f, x360PageShift(-0.5f, 1000f, 1200f, true), 0f)
        assertEquals(0f, x360PageShift(0f, 1000f, 1200f, true), 0f)
        // Ahead of the page in view (or dragged past the end) it is where any page is.
        assertEquals(1000f, x360PageShift(1f, 1000f, 1200f, true), 0f)
        assertEquals(200f, x360PageShift(0.2f, 1000f, 1200f, true), 0f)
    }

    @Test
    fun theOnePageInViewIsFullSizeAndBright() {
        assertEquals(1f, x360PageScale(0f), 0f)
        assertEquals(1f, x360PageBrightness(0f), 0f)
    }

    @Test
    fun theNextPageAndThePreviousLieAsFarBackAsEachOther() {
        assertEquals(X360_FAR_SCALE, x360PageScale(1f), 1e-6f)
        assertEquals(X360_FAR_SCALE, x360PageScale(-1f), 1e-6f)
        assertEquals(X360_FAR_ALPHA, x360PageBrightness(1f), 1e-6f)
        assertEquals(X360_FAR_ALPHA, x360PageBrightness(-1f), 1e-6f)
        // And no further for the pages beyond.
        assertEquals(X360_FAR_SCALE, x360PageScale(2.5f), 1e-6f)
        assertEquals(X360_FAR_ALPHA, x360PageBrightness(-3f), 1e-6f)
    }

    @Test
    fun aPageGrowsAndBrightensAsItSlidesIn() {
        assertTrue(x360PageScale(0.5f) > x360PageScale(1f) && x360PageScale(0.5f) < 1f)
        assertTrue(x360PageBrightness(0.25f) > x360PageBrightness(0.75f))
        assertEquals(x360PageScale(0.4f), x360PageScale(-0.4f), 1e-6f)
    }
}
